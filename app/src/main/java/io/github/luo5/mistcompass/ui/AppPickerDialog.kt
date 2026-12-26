// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import androidx.activity.ComponentActivity
import androidx.core.graphics.drawable.toBitmap
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.RestrictedPackages
import io.github.luo5.mistcompass.databinding.BottomSheetAppPickerBinding
import io.github.luo5.mistcompass.databinding.ItemAppPickerBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.FutureTask
import kotlin.math.roundToInt

object AppPickerDialog {

    private data class AppEntry(
        val appName: String,
        val packageName: String,
        val isSystemApp: Boolean,
        val appInfo: ApplicationInfo,
        val selected: Boolean = false
    )

    fun show(
        activity: ComponentActivity,
        initialSelection: Set<String>,
        onConfirm: (Set<String>) -> Unit
    ) {
        val bottomSheet = BottomSheetDialog(activity)
        val binding = BottomSheetAppPickerBinding.inflate(LayoutInflater.from(activity))
        bottomSheet.setContentView(binding.root)

        val selected = LinkedHashSet(RestrictedPackages.filterAllowed(initialSelection).first)
        var allApps: List<AppEntry> = emptyList()
        val mainHandler = Handler(Looper.getMainLooper())
        val callbacks = UiCallbacks({ mainHandler.post(it) }, { mainHandler.removeCallbacksAndMessages(null) })
        val loadExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "MistCompass-AppListLoader").apply { isDaemon = true }
        }
        val pm = activity.applicationContext.packageManager
        val selfPkg = activity.packageName
        fun alive() = !callbacks.closed && bottomSheet.isShowing && !activity.isFinishing && !activity.isDestroyed

        fun updateCountLabel() {
            binding.tvSelectedCount.text =
                activity.getString(R.string.label_selected_count, selected.size)
        }

        lateinit var adapter: AppListAdapter

        fun applyFilter() {
            val query = binding.etAppSearch.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val showSystem = binding.cbShowSystemApps.isChecked

            val filteredApps = allApps.asSequence().filter { app ->
                val passesSystem = showSystem || !app.isSystemApp || app.packageName in selected
                if (!passesSystem) return@filter false
                if (query.isEmpty()) return@filter true
                app.appName.lowercase(Locale.ROOT).contains(query) ||
                    app.packageName.lowercase(Locale.ROOT).contains(query)
            }.map { if (it.packageName in selected) it.copy(selected = true) else it }.toList()
            adapter.submitList(filteredApps)

            if (filteredApps.isEmpty()) {
                binding.layoutEmptyState.visibility = View.VISIBLE
                binding.rvApps.visibility = View.GONE
            } else {
                binding.layoutEmptyState.visibility = View.GONE
                binding.rvApps.visibility = View.VISIBLE
            }
        }

        adapter = AppListAdapter(
            pm = pm,
            callbacks = callbacks,
            isAlive = ::alive,
            onToggle = { pkg ->
                if (!selected.add(pkg)) {
                    selected.remove(pkg)
                }
                updateCountLabel()
                applyFilter()
            }
        )

        binding.rvApps.layoutManager = LinearLayoutManager(activity)
        binding.rvApps.adapter = adapter
        updateCountLabel()

        binding.btnClearSelection.setOnClickListener {
            selected.clear()
            updateCountLabel()
            applyFilter()
        }

        val filter = Runnable { if (alive()) applyFilter() }
        val watcher = binding.etAppSearch.doAfterTextChanged {
            mainHandler.removeCallbacks(filter)
            mainHandler.postDelayed(filter, 120L)
        }

        binding.cbShowSystemApps.setOnCheckedChangeListener { _, _ ->
            applyFilter()
        }

        binding.btnCancelPicker.setOnClickListener {
            bottomSheet.dismiss()
        }

        binding.btnConfirmPicker.setOnClickListener {
            onConfirm(selected.toSet())
            bottomSheet.dismiss()
        }

        fun startLoad() {
            if (!alive()) return
            binding.progressLoading.visibility = View.VISIBLE
            binding.layoutEmptyState.visibility = View.GONE
            binding.rvApps.visibility = View.GONE
            val selectedAtLoad = selected.toSet()
            loadExecutor.execute {
                try {
                    val installed = pm.getInstalledApplications(0)

                    val entries = ArrayList<AppEntry>(installed.size)
                    for (info in installed) {
                        if (callbacks.closed || Thread.currentThread().isInterrupted) return@execute
                        if (info.packageName == selfPkg) continue
                        val name = try {
                            info.loadLabel(pm)?.toString() ?: info.packageName
                        } catch (_: Throwable) {
                            info.packageName
                        }
                        val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                        entries.add(AppEntry(name, info.packageName, isSys, info))
                    }

                    entries.sortWith(
                        compareByDescending<AppEntry> { it.packageName in selectedAtLoad }
                            .thenBy { it.isSystemApp }
                            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.appName }
                    )

                    callbacks.post {
                        if (!alive()) return@post
                        allApps = entries
                        binding.progressLoading.visibility = View.GONE
                        applyFilter()
                    }
                } catch (_: Throwable) {
                    callbacks.post {
                        if (!alive()) return@post
                        binding.progressLoading.visibility = View.GONE
                        binding.layoutEmptyState.visibility = View.VISIBLE
                        binding.rvApps.visibility = View.GONE
                        binding.tvEmptyStateText.text = activity.getString(R.string.msg_app_list_load_failed)
                        binding.layoutEmptyState.setOnClickListener {
                            binding.tvEmptyStateText.setText(R.string.msg_empty_apps)
                            binding.layoutEmptyState.setOnClickListener(null)
                            startLoad()
                        }
                    }
                }
            }
        }

        val owner = object : DefaultLifecycleObserver {
            fun release() {
                if (callbacks.closed) return
                callbacks.close()
                activity.lifecycle.removeObserver(this)
                loadExecutor.shutdownNow()
                binding.etAppSearch.removeTextChangedListener(watcher)
                binding.cbShowSystemApps.setOnCheckedChangeListener(null)
                binding.rvApps.adapter = null
                adapter.release()
                allApps = emptyList()
            }

            override fun onDestroy(owner: LifecycleOwner) {
                release()
                bottomSheet.dismiss()
            }
        }
        activity.lifecycle.addObserver(owner)
        bottomSheet.setOnDismissListener { owner.release() }
        bottomSheet.show()
        startLoad()
    }

    private class AppListAdapter(
        private val pm: PackageManager,
        private val callbacks: UiCallbacks,
        private val isAlive: () -> Boolean,
        private val onToggle: (String) -> Unit
    ) : ListAdapter<AppEntry, AppListAdapter.ViewHolder>(object : DiffUtil.ItemCallback<AppEntry>() {
        override fun areItemsTheSame(oldItem: AppEntry, newItem: AppEntry) =
            oldItem.packageName == newItem.packageName

        override fun areContentsTheSame(oldItem: AppEntry, newItem: AppEntry) = oldItem == newItem
    }) {
        private val iconCache = IconCache<Bitmap> { it.allocationByteCount }
        private val icons = IconLoader()

        class ViewHolder(val binding: ItemAppPickerBinding) : RecyclerView.ViewHolder(binding.root) {
            var task: FutureTask<Unit>? = null
        }

        fun release() {
            submitList(null)
            icons.close()
            iconCache.clear()
        }

        override fun onViewRecycled(holder: ViewHolder) {
            icons.cancel(holder.task)
            holder.task = null
            holder.binding.ivAppIcon.tag = null
            holder.binding.ivAppIcon.setImageDrawable(null)
            holder.itemView.setOnClickListener(null)
            super.onViewRecycled(holder)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemAppPickerBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = getItem(position)
            holder.binding.tvAppName.text = item.appName
            val isRestricted = RestrictedPackages.isRestricted(item.packageName)
            holder.binding.tvPackageName.text = if (isRestricted) {
                holder.itemView.context.getString(R.string.restricted_package, item.packageName)
            } else {
                item.packageName
            }
            holder.itemView.alpha = if (isRestricted) 0.45f else 1.0f
            holder.binding.cbSelected.isEnabled = !isRestricted

            icons.cancel(holder.task)
            holder.task = null
            val image = holder.binding.ivAppIcon
            image.tag = item.packageName
            val cachedIcon = iconCache[item.packageName]
            if (cachedIcon != null) {
                image.setImageBitmap(cachedIcon)
            } else {
                image.setImageResource(android.R.drawable.sym_def_app_icon)
                val side = (40 * image.resources.displayMetrics.density).roundToInt().coerceIn(1, 160)
                holder.task = icons.load {
                    if (callbacks.closed) return@load
                    val icon = runCatching { item.appInfo.loadIcon(pm).toBitmap(side, side) }.getOrNull()
                        ?: return@load
                    callbacks.post {
                        if (!isAlive()) return@post
                        iconCache[item.packageName] = icon
                        if (image.tag == item.packageName) image.setImageBitmap(icon)
                    }
                }
            }

            val checked = !isRestricted && item.selected
            holder.binding.cbSelected.isChecked = checked
            holder.itemView.contentDescription = when {
                isRestricted -> holder.itemView.context.getString(R.string.restricted_label, item.appName)
                checked -> holder.itemView.context.getString(R.string.selected_label, item.appName)
                else -> holder.itemView.context.getString(R.string.unselected_label, item.appName)
            }

            holder.itemView.setOnClickListener {
                if (isRestricted) {
                    Toast.makeText(
                        holder.itemView.context,
                        holder.itemView.context.getString(R.string.restricted_notice),
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnClickListener
                }
                onToggle(item.packageName)
            }
        }
    }
}
