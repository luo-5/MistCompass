// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.app.Activity
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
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
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object AppPickerDialog {

    private data class AppEntry(
        val appName: String,
        val packageName: String,
        val isSystemApp: Boolean,
        val appInfo: ApplicationInfo
    )

    fun show(
        activity: Activity,
        initialSelection: Set<String>,
        onConfirm: (Set<String>) -> Unit
    ) {
        val bottomSheet = BottomSheetDialog(activity)
        val binding = BottomSheetAppPickerBinding.inflate(LayoutInflater.from(activity))
        bottomSheet.setContentView(binding.root)

        val selected = LinkedHashSet(RestrictedPackages.filterAllowed(initialSelection).first)
        var allApps: List<AppEntry> = emptyList()
        var filteredApps: List<AppEntry> = emptyList()

        fun updateCountLabel() {
            binding.tvSelectedCount.text =
                activity.getString(R.string.label_selected_count, selected.size)
        }

        lateinit var adapter: AppListAdapter

        fun applyFilter() {
            val query = binding.etAppSearch.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val showSystem = binding.cbShowSystemApps.isChecked

            filteredApps = allApps.filter { app ->
                val passesSystem = showSystem || !app.isSystemApp || app.packageName in selected
                if (!passesSystem) return@filter false
                if (query.isEmpty()) return@filter true
                app.appName.lowercase(Locale.ROOT).contains(query) ||
                    app.packageName.lowercase(Locale.ROOT).contains(query)
            }
            adapter.submitList(filteredApps)

            if (filteredApps.isEmpty()) {
                binding.layoutEmptyState.visibility = View.VISIBLE
                binding.rvApps.visibility = View.GONE
            } else {
                binding.layoutEmptyState.visibility = View.GONE
                binding.rvApps.visibility = View.VISIBLE
            }
        }

        val iconCache = LruCache<String, Drawable>(96)
        val mainHandler = Handler(Looper.getMainLooper())
        val dismissed = AtomicBoolean(false)
        var loadExecutor: ExecutorService? = null
        val iconExecutor: ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "MistCompass-IconLoader").apply { isDaemon = true }
        }

        adapter = AppListAdapter(
            pm = activity.packageManager,
            iconCache = iconCache,
            iconExecutor = iconExecutor,
            mainHandler = mainHandler,
            isAlive = { !dismissed.get() && bottomSheet.isShowing && !activity.isFinishing && !activity.isDestroyed },
            isSelected = { pkg -> pkg in selected },
            onToggle = { pkg ->
                if (!selected.add(pkg)) {
                    selected.remove(pkg)
                }
                updateCountLabel()
            }
        )

        binding.rvApps.layoutManager = LinearLayoutManager(activity)
        binding.rvApps.adapter = adapter
        updateCountLabel()

        binding.btnClearSelection.setOnClickListener {
            selected.clear()
            updateCountLabel()
            adapter.notifyDataSetChanged()
        }

        binding.etAppSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                applyFilter()
            }
        })

        binding.cbShowSystemApps.setOnCheckedChangeListener { _, _ ->
            applyFilter()
        }

        binding.btnCancelPicker.setOnClickListener {
            bottomSheet.dismiss()
        }

        binding.btnConfirmPicker.setOnClickListener {
            onConfirm(selected)
            bottomSheet.dismiss()
        }

        fun startLoad() {
            if (dismissed.get()) return
            binding.progressLoading.visibility = View.VISIBLE
            binding.layoutEmptyState.visibility = View.GONE
            binding.rvApps.visibility = View.GONE
            loadExecutor?.shutdownNow()
            val exec = Executors.newSingleThreadExecutor { r ->
                Thread(r, "MistCompass-AppListLoader").apply { isDaemon = true }
            }
            loadExecutor = exec
            exec.execute {
                try {
                    val pm = activity.packageManager
                    val installed = pm.getInstalledApplications(0)
                    val selfPkg = activity.packageName

                    val entries = ArrayList<AppEntry>(installed.size)
                    for (info in installed) {
                        if (dismissed.get() || Thread.currentThread().isInterrupted) return@execute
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
                        compareByDescending<AppEntry> { it.packageName in selected }
                            .thenBy { it.isSystemApp }
                            .thenBy(String.CASE_INSENSITIVE_ORDER) { it.appName }
                    )

                    mainHandler.post {
                        if (dismissed.get() || !bottomSheet.isShowing || activity.isFinishing || activity.isDestroyed) return@post
                        allApps = entries
                        binding.progressLoading.visibility = View.GONE
                        applyFilter()
                    }
                } catch (_: Throwable) {
                    mainHandler.post {
                        if (dismissed.get() || !bottomSheet.isShowing || activity.isFinishing || activity.isDestroyed) return@post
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
                } finally {
                    exec.shutdownNow()
                }
            }
        }

        bottomSheet.setOnDismissListener {
            dismissed.set(true)
            loadExecutor?.shutdownNow()
            iconExecutor.shutdownNow()
            mainHandler.removeCallbacksAndMessages(null)
        }

        bottomSheet.show()
        startLoad()
    }

    private class AppListAdapter(
        private val pm: PackageManager,
        private val iconCache: LruCache<String, Drawable>,
        private val iconExecutor: ExecutorService,
        private val mainHandler: Handler,
        private val isAlive: () -> Boolean,
        private val isSelected: (String) -> Boolean,
        private val onToggle: (String) -> Unit
    ) : RecyclerView.Adapter<AppListAdapter.ViewHolder>() {

        private var items: List<AppEntry> = emptyList()

        fun submitList(newItems: List<AppEntry>) {
            items = newItems
            notifyDataSetChanged()
        }

        inner class ViewHolder(val binding: ItemAppPickerBinding) :
            RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemAppPickerBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.binding.tvAppName.text = item.appName
            val isRestricted = RestrictedPackages.isRestricted(item.packageName)
            holder.binding.tvPackageName.text = if (isRestricted) {
                holder.itemView.context.getString(R.string.restricted_package, item.packageName)
            } else {
                item.packageName
            }
            holder.itemView.alpha = if (isRestricted) 0.45f else 1.0f
            holder.binding.cbSelected.isEnabled = !isRestricted

            holder.binding.ivAppIcon.tag = item.packageName
            val cachedIcon = iconCache.get(item.packageName)
            if (cachedIcon != null) {
                holder.binding.ivAppIcon.setImageDrawable(cachedIcon)
            } else {
                holder.binding.ivAppIcon.setImageResource(android.R.drawable.sym_def_app_icon)
                try {
                    iconExecutor.execute {
                        if (!isAlive()) return@execute
                        val loaded = try {
                            item.appInfo.loadIcon(pm)
                        } catch (_: Throwable) {
                            null
                        } ?: return@execute
                        iconCache.put(item.packageName, loaded)
                        mainHandler.post {
                            if (isAlive() && holder.binding.ivAppIcon.tag == item.packageName) {
                                holder.binding.ivAppIcon.setImageDrawable(loaded)
                            }
                        }
                    }
                } catch (_: Throwable) {
                }
            }

            val checked = !isRestricted && isSelected(item.packageName)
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
                val nowChecked = isSelected(item.packageName)
                holder.binding.cbSelected.isChecked = nowChecked
                holder.itemView.contentDescription = if (nowChecked) {
                    holder.itemView.context.getString(R.string.selected_label, item.appName)
                } else {
                    holder.itemView.context.getString(R.string.unselected_label, item.appName)
                }
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
