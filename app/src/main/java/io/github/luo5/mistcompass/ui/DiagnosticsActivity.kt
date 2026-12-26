// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import io.github.luo5.mistcompass.util.NmeaGenerator
import io.github.luo5.mistcompass.util.MockLocationFactory
import android.content.ClipboardManager
import android.content.ClipData
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.snackbar.Snackbar
import io.github.luo5.mistcompass.BuildConfig
import io.github.luo5.mistcompass.util.DiagnosticsBundleBuilder
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.AppPolicyResolver.Kind
import io.github.luo5.mistcompass.config.AutoStop
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.EffectiveScopeEvaluator
import io.github.luo5.mistcompass.config.EffectiveScopeEvaluator.Reason
import io.github.luo5.mistcompass.databinding.ActivityDiagnosticsBinding
import io.github.luo5.mistcompass.service.StandaloneLocationService
import io.github.luo5.mistcompass.util.RootShellHelper
import java.util.concurrent.Executors
import java.util.concurrent.Future

class DiagnosticsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityDiagnosticsBinding
    private val worker = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())
    private val callbacks = UiCallbacks({ main.post(it) }, { main.removeCallbacksAndMessages(null) })
    private var previewTask: Future<*>? = null
    private var checkTask: Future<*>? = null
    private var revision = 0

    private var report: String? = null
    private var pendingExport: String? = null
    private val export = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val snapshot = pendingExport
        pendingExport = null
        if (uri != null && snapshot != null && !callbacks.closed) worker.execute {
            val result = runCatching { Documents.write(applicationContext, uri, snapshot) }
            callbacks.post {
                if (!isDestroyed && !isFinishing) Snackbar.make(binding.root,
                    if (result.isSuccess) R.string.report_saved else R.string.report_failed,
                    Snackbar.LENGTH_LONG).show()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("report", pendingExport)
        super.onSaveInstanceState(outState)
    }

    private data class Entry(val label: String, val pkg: String) {
        override fun toString() = "$label · $pkg"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDiagnosticsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        binding.back.setOnClickListener { finish() }
        binding.check.setOnClickListener { refresh() }
        pendingExport = savedInstanceState?.getString("report")
        binding.copyNmea.setOnClickListener {
            val text = sentences ?: return@setOnClickListener
            val clip = ClipData.newPlainText(getString(R.string.sky_title), text)
            if (Build.VERSION.SDK_INT >= 33) {
                clip.description.extras = android.os.PersistableBundle().apply {
                    putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
            getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            Snackbar.make(binding.root, R.string.sky_copied, Snackbar.LENGTH_SHORT).show()
        }
        binding.reportCopy.setOnClickListener {
            val text = report ?: return@setOnClickListener
            getSystemService(ClipboardManager::class.java).setPrimaryClip(
                ClipData.newPlainText(getString(R.string.report_title), text)
            )
            Snackbar.make(binding.root, R.string.report_copied, Snackbar.LENGTH_SHORT).show()
        }
        binding.reportExport.setOnClickListener {
            pendingExport = report ?: return@setOnClickListener
            export.launch("MistCompass-diagnostics.txt")
        }
        binding.target.setOnItemClickListener { parent, _, index, _ ->
            binding.target.setText((parent.getItemAtPosition(index) as Entry).pkg, false)
            refresh()
        }
        worker.execute {
            val apps = runCatching {
                packageManager.getInstalledApplications(0).map {
                    if (callbacks.closed || Thread.currentThread().isInterrupted) return@execute
                    val label = runCatching { it.loadLabel(packageManager).toString() }.getOrDefault(it.packageName)
                    Entry(label, it.packageName)
                }.sortedBy { it.label }
            }.getOrDefault(emptyList())
            callbacks.post {
                if (!isDestroyed && !isFinishing) {
                    binding.target.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, apps))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        main.post(preview)
        refresh()
    }

    private var sentences: String? = null
    private var previewRevision = 0

    private val preview = object : Runnable {
        override fun run() {
            val request = previewRevision
            if (callbacks.closed || isFinishing) return
            previewTask = worker.submit {
                val frame = runCatching {
                    val config = ConfigManager.AppConfigStore.loadPrivate(applicationContext)
                    if (config.fuzzyMode.isNotEmpty()) return@runCatching null
                    val utc = System.currentTimeMillis()
                    val now = SystemClock.elapsedRealtime()
                    val active = config.enabled && !AutoStop.expired(config, utc, now)
                    val seconds = if (active) MockLocationFactory.computeElapsedRouteSeconds(config, utc, now)
                        else config.routeOffsetMs / 1000.0
                    val sample = MockLocationFactory.computeSample("gps", config, seconds, nowElapsedMs = now)
                    // Keep the constellation stable across samples, independent of provider jitter.
                    NmeaGenerator.generate(sample.copy(satellites = 12), utc)
                }.getOrNull()
                callbacks.post {
                    if (isDestroyed || isFinishing || request != previewRevision) return@post
                    val satellites = frame?.satellites.orEmpty()
                    binding.sky.satellites = satellites
                    sentences = frame?.sentences?.joinToString("\r\n", postfix = "\r\n")
                    binding.nmea.text = sentences ?: getString(R.string.sky_unavailable)
                    binding.copyNmea.isEnabled = sentences != null
                    main.postDelayed(this, 1000L)
                }
            }
        }
    }

    override fun onPause() {
        previewRevision++
        revision++
        main.removeCallbacks(preview)
        previewTask?.cancel(true)
        checkTask?.cancel(true)
        sentences = null
        binding.copyNmea.isEnabled = false
        binding.nmea.text = ""
        binding.sky.satellites = emptyList()
        super.onPause()
    }

    private fun refresh() {
        checkTask?.cancel(true)
        val request = ++revision
        val pkg = binding.target.text.toString().trim()
        binding.result.text = ""
        binding.status.setText(R.string.diag_checking)
        report = null
        binding.reportCopy.isEnabled = false
        binding.reportExport.isEnabled = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (request != revision || isDestroyed || isFinishing) return
                val active = resultCode == ConfigManager.PROBE_ACTIVE
                val version = resultData?.toLongOrNull()
                checkTask = worker.submit {
                    val result = runCatching { inspect(pkg, active, version) }.getOrNull()
                    callbacks.post {
                        if (request != revision || isDestroyed || isFinishing) return@post
                        if (result == null) {
                            binding.status.setText(R.string.diag_failed)
                            return@post
                        }
                        binding.status.text = result.status
                        binding.result.text = result.finding
                        report = result.report
                        binding.reportCopy.isEnabled = true
                        binding.reportExport.isEnabled = true
                    }
                }
            }
        }
        try {
            sendOrderedBroadcast(Intent(ConfigManager.ACTION_CHECK).setPackage("android"), null,
                receiver, null, 0, null, null)
        } catch (_: RuntimeException) {
            binding.status.setText(R.string.diag_failed)
        }
    }

    private data class Snapshot(val status: String, val report: String, val finding: String = "")

    private fun inspect(pkg: String, active: Boolean, version: Long?): Snapshot {
        val rawCfg = ConfigManager.AppConfigStore.load(this)
        val cfg = if (AutoStop.expired(rawCfg, System.currentTimeMillis(), SystemClock.elapsedRealtime())) {
            rawCfg.copy(enabled = false)
        } else {
            rawCfg
        }
        val state = EffectiveScopeEvaluator.Runtime(
            RootShellHelper.hasMockLocationPermission(this), StandaloneLocationService.isRunning,
            active, active && version != null && version == rawCfg.configVersion && version > 0
        )
        fun flag(value: Boolean) = getString(if (value) R.string.diag_yes else R.string.diag_no)
        val standalone = cfg.workMode == ConfigManager.WorkMode.STANDALONE
        val status = getString(R.string.diag_summary,
            getString(if (standalone) R.string.mode_standalone else R.string.mode_lsposed),
            flag(cfg.enabled), flag(state.mockAllowed), flag(active), flag(state.configReadable), flag(state.running))
        val summary = DiagnosticsBundleBuilder.build(
            cfg, state, BuildConfig.VERSION_NAME, Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
            ConfigManager.AppConfigStore.isWorldReadableAvailable(this),
            NotificationManagerCompat.from(this).areNotificationsEnabled(), ConsentDialog.isAccepted(this)
        )
        if (pkg.isEmpty()) return Snapshot(status, summary)
        val uid = runCatching { packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull()
        val packages = uid?.let { runCatching { packageManager.getPackagesForUid(it)?.toSet() }.getOrNull() }
        val finding = EffectiveScopeEvaluator.explain(cfg, pkg, uid, state, packages.orEmpty())
        val message = when (finding.reason) {
            Reason.UNKNOWN -> R.string.diag_unknown
            Reason.RESTRICTED -> R.string.diag_restricted
            Reason.SELF -> R.string.diag_self
            Reason.CORE -> R.string.diag_core
            Reason.DISABLED -> R.string.diag_off
            Reason.PERMISSION -> R.string.diag_permission
            Reason.STOPPED -> R.string.diag_stopped
            Reason.MODULE_UNCONFIRMED -> R.string.diag_module
            Reason.CONFIG_UNAVAILABLE -> R.string.diag_prefs
            Reason.STANDALONE -> R.string.diag_standalone
            Reason.GLOBAL -> R.string.diag_global
            Reason.SELECTED -> R.string.diag_selected
            Reason.OUTSIDE -> R.string.diag_outside
            Reason.APP_POLICY -> R.string.diag_policy
            Reason.EXPLICIT_PASS -> R.string.diag_pass
            Reason.POLICY_UNAVAILABLE -> R.string.diag_policy_conflict
        }
        val strategy = finding.policy?.let { policy ->
            when (policy.kind) {
                Kind.FIXED_POINT -> getString(R.string.strategy_fixed)
                Kind.ROUTE -> getString(R.string.strategy_route)
                Kind.FUZZY_PRIVACY -> {
                    val radius = when (policy.radius) {
                        500L -> R.string.radius_500
                        3000L -> R.string.radius_3000
                        5000L -> R.string.radius_5000
                        else -> R.string.radius_1000
                    }
                    getString(R.string.strategy_fuzzy) + " · " + getString(radius)
                }
                Kind.PASSTHROUGH -> getString(R.string.diag_pass)
            }
        }
        val description = listOfNotNull(pkg, getString(message), strategy,
            if (standalone) getString(R.string.notice_standalone_apps_scope) else null).joinToString("\n\n")
        return Snapshot(status, summary, description)
    }

    override fun onDestroy() {
        callbacks.close()
        binding.target.setOnItemClickListener(null)
        binding.target.setAdapter<ArrayAdapter<Entry>>(null)
        worker.shutdownNow()
        super.onDestroy()
    }
}
