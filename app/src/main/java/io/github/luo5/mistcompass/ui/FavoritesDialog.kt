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
import io.github.luo5.mistcompass.util.CoordinateConverter
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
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
            onSetStart = onSetStart?.let { cb ->
                { fav ->
                    cb(fav)
                    bottomSheet.dismiss()
                }
            },
            onSetEnd = onSetEnd?.let { cb ->
                { fav ->
                    cb(fav)
                    bottomSheet.dismiss()
                }
            },
            onDelete = { fav ->
                MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.title_delete_favorite)
                    .setMessage(activity.getString(R.string.msg_delete_favorite_confirm, fav.name))
                    .setNegativeButton(R.string.btn_cancel, null)
                    .setPositiveButton(R.string.btn_delete) { _, _ ->
                        FavoriteLocationStore.delete(activity, fav.id)
                        val idx = list.indexOfFirst { it.id == fav.id }
                        if (idx >= 0) {
                            list.removeAt(idx)
                            adapter.notifyItemRemoved(idx)
                        }
                        updateEmptyState()
                        onFavoritesChanged?.invoke()
                    }
                    .show()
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
        if (!CoordinateConverter.isValidCoordinate(lat, lng)) {
            Snackbar.make(
                activity.findViewById(android.R.id.content),
                R.string.msg_invalid_coords,
                Snackbar.LENGTH_SHORT
            ).show()
            return
        }
        val input = EditText(activity).apply {
            hint = activity.getString(R.string.hint_favorite_name)
            setSingleLine(true)
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.title_add_favorite)
            .setMessage(String.format(Locale.ROOT, activity.getString(R.string.favorite_coordinates), crs.name, lat, lng))
            .setView(input)
            .setPositiveButton(R.string.btn_confirm, null)
            .setNegativeButton(R.string.btn_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!CoordinateConverter.isValidCoordinate(lat, lng)) {
                    input.error = activity.getString(R.string.msg_invalid_coords)
                    return@setOnClickListener
                }
                val name = input.text?.toString()?.trim().orEmpty()
                val item = try {
                    FavoriteLocationStore.add(activity, name, lat, lng, crs)
                } catch (_: Throwable) {
                    input.error = activity.getString(R.string.msg_invalid_coords)
                    return@setOnClickListener
                }
                onAdded(item)
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private class FavAdapter(
        private val items: List<FavoriteLocation>,
        private val onApply: (FavoriteLocation) -> Unit,
        private val onSetStart: ((FavoriteLocation) -> Unit)?,
        private val onSetEnd: ((FavoriteLocation) -> Unit)?,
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
            if (onSetStart != null) {
                holder.binding.btnFavSetStart.visibility = View.VISIBLE
                holder.binding.btnFavSetStart.setOnClickListener { onSetStart.invoke(item) }
            } else {
                holder.binding.btnFavSetStart.visibility = View.GONE
                holder.binding.btnFavSetStart.setOnClickListener(null)
            }
            if (onSetEnd != null) {
                holder.binding.btnFavSetEnd.visibility = View.VISIBLE
                holder.binding.btnFavSetEnd.setOnClickListener { onSetEnd.invoke(item) }
            } else {
                holder.binding.btnFavSetEnd.visibility = View.GONE
                holder.binding.btnFavSetEnd.setOnClickListener(null)
            }
            holder.binding.btnFavDelete.setOnClickListener { onDelete(item) }
        }

        override fun getItemCount(): Int = items.size
    }
}
