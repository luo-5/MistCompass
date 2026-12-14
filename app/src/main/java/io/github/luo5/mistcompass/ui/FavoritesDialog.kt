// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.github.luo5.mistcompass.R
import io.github.luo5.mistcompass.config.ConfigManager
import io.github.luo5.mistcompass.config.FavoriteLocationStore
import io.github.luo5.mistcompass.config.FavoriteLocationStore.FavoriteLocation
import io.github.luo5.mistcompass.databinding.BottomSheetFavoritesBinding
import io.github.luo5.mistcompass.databinding.ItemFavoriteLocationBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.util.Locale

object FavoritesDialog {

    fun show(
        activity: Activity,
        currentLat: Double,
        currentLng: Double,
        currentCrs: ConfigManager.CoordSystem,
        onApply: (FavoriteLocation) -> Unit,
        onSetStart: ((FavoriteLocation) -> Unit)? = null,
        onSetEnd: ((FavoriteLocation) -> Unit)? = null,
        onFavoritesChanged: (() -> Unit)? = null
    ) {
        val bottomSheet = BottomSheetDialog(activity)
        val binding = BottomSheetFavoritesBinding.inflate(LayoutInflater.from(activity))
        bottomSheet.setContentView(binding.root)

        var list = FavoriteLocationStore.list(activity).toMutableList()

        fun updateEmptyState() {
            if (list.isEmpty()) {
                binding.layoutFavEmpty.visibility = View.VISIBLE
                binding.rvFavorites.visibility = View.GONE
            } else {
                binding.layoutFavEmpty.visibility = View.GONE
                binding.rvFavorites.visibility = View.VISIBLE
            }
        }

        lateinit var adapter: FavAdapter
        adapter = FavAdapter(
            items = list,
            onApply = { fav ->
                onApply(fav)
                bottomSheet.dismiss()
            },
            onSetStart = { fav ->
                onSetStart?.invoke(fav)
                bottomSheet.dismiss()
            },
            onSetEnd = { fav ->
                onSetEnd?.invoke(fav)
                bottomSheet.dismiss()
            },
            onDelete = { fav ->
                FavoriteLocationStore.delete(activity, fav.id)
                val idx = list.indexOfFirst { it.id == fav.id }
                if (idx >= 0) {
                    list.removeAt(idx)
                    adapter.notifyItemRemoved(idx)
                }
                updateEmptyState()
                onFavoritesChanged?.invoke()
            }
        )

        binding.rvFavorites.layoutManager = LinearLayoutManager(activity)
        binding.rvFavorites.adapter = adapter
        updateEmptyState()

        binding.btnAddCurrentFav.setOnClickListener {
            promptAddFavorite(activity, currentLat, currentLng, currentCrs) { newFav ->
                list.add(0, newFav)
                adapter.notifyItemInserted(0)
                binding.rvFavorites.scrollToPosition(0)
                updateEmptyState()
                onFavoritesChanged?.invoke()
            }
        }

        binding.btnCloseFavDialog.setOnClickListener {
            bottomSheet.dismiss()
        }

        bottomSheet.show()
    }

    fun promptAddFavorite(
        activity: Activity,
        lat: Double,
        lng: Double,
        crs: ConfigManager.CoordSystem,
        onAdded: (FavoriteLocation) -> Unit
    ) {
        val input = EditText(activity).apply {
            hint = activity.getString(R.string.hint_favorite_name)
            setSingleLine(true)
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.title_add_favorite)
            .setMessage(String.format(Locale.ROOT, "当前坐标 (%s): %.6f, %.6f", crs.name, lat, lng))
            .setView(input)
            .setPositiveButton(R.string.btn_confirm) { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                val item = FavoriteLocationStore.add(activity, name, lat, lng, crs)
                onAdded(item)
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private class FavAdapter(
        private val items: List<FavoriteLocation>,
        private val onApply: (FavoriteLocation) -> Unit,
        private val onSetStart: (FavoriteLocation) -> Unit,
        private val onSetEnd: (FavoriteLocation) -> Unit,
        private val onDelete: (FavoriteLocation) -> Unit
    ) : RecyclerView.Adapter<FavAdapter.ViewHolder>() {

        inner class ViewHolder(val binding: ItemFavoriteLocationBinding) :
            RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val binding = ItemFavoriteLocationBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return ViewHolder(binding)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val item = items[position]
            holder.binding.tvFavName.text = item.name
            holder.binding.tvFavCrs.text = item.coordSystem.name
            holder.binding.tvFavCoords.text = String.format(
                Locale.ROOT,
                "%.6f, %.6f",
                item.lat,
                item.lng
            )

            holder.binding.btnFavApply.setOnClickListener { onApply(item) }
            holder.binding.btnFavSetStart.setOnClickListener { onSetStart(item) }
            holder.binding.btnFavSetEnd.setOnClickListener { onSetEnd(item) }
            holder.binding.btnFavDelete.setOnClickListener { onDelete(item) }
        }

        override fun getItemCount(): Int = items.size
    }
}
