// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.app.Activity
import android.content.pm.ApplicationInfo
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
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

object AppPickerDialog {

    private data class AppEntry(
        val appName: String,
        val packageName: String,
        val isSystemApp: Boolean,
        val icon: Drawable?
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

        adapter = AppListAdapter(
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

        val executor = Executors.newSingleThreadExecutor()
        val mainHandler = Handler(Looper.getMainLooper())
        binding.progressLoading.visibility = View.VISIBLE

        executor.execute {
            val pm = activity.packageManager
            val installed = pm.getInstalledApplications(0)
            val selfPkg = activity.packageName

            val entries = ArrayList<AppEntry>(installed.size)
            for (info in installed) {
                if (info.packageName == selfPkg) continue
                val name = info.loadLabel(pm)?.toString() ?: info.packageName
                val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                val icon = try {
                    info.loadIcon(pm)
                } catch (_: Throwable) {
                    null
                }
                entries.add(AppEntry(name, info.packageName, isSys, icon))
            }

            entries.sortWith(
                compareByDescending<AppEntry> { it.packageName in selected }
                    .thenBy { it.isSystemApp }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.appName }
            )

            mainHandler.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                allApps = entries
                binding.progressLoading.visibility = View.GONE
                applyFilter()
            }
        }

        bottomSheet.show()
    }

    private class AppListAdapter(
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
                "${item.packageName} · 受合规限制不支持"
            } else {
                item.packageName
            }
            holder.itemView.alpha = if (isRestricted) 0.45f else 1.0f
            holder.binding.cbSelected.isEnabled = !isRestricted

            if (item.icon != null) {
                holder.binding.ivAppIcon.setImageDrawable(item.icon)
            } else {
                holder.binding.ivAppIcon.setImageResource(android.R.drawable.sym_def_app_icon)
            }

            val checked = !isRestricted && isSelected(item.packageName)
            holder.binding.cbSelected.isChecked = checked

            holder.itemView.setOnClickListener {
                if (isRestricted) {
                    Toast.makeText(
                        holder.itemView.context,
                        "该应用受合规保护限制，不支持位置模拟",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@setOnClickListener
                }
                onToggle(item.packageName)
                holder.binding.cbSelected.isChecked = isSelected(item.packageName)
            }
        }

        override fun getItemCount(): Int = items.size
    }
}
