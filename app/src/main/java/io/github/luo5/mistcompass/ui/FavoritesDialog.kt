// SPDX-License-Identifier: GPL-3.0-only
// Copyright (C) 2026 luo-5
package io.github.luo5.mistcompass.ui

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.core.widget.doAfterTextChanged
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

        var all = FavoriteLocationStore.list(activity)
        val list = all.toMutableList()
        lateinit var adapter: FavAdapter

        fun filter() {
            val query = binding.favSearch.text.toString()
            list.clear()
            list.addAll(FavoriteLocationStore.search(all, query))
            binding.clearFavorites.isEnabled = all.isNotEmpty() && query.isBlank()
            binding.favEmptyText.setText(if (all.isEmpty()) R.string.msg_favorites_empty else R.string.fav_no_match)
            binding.layoutFavEmpty.visibility = if (list.isEmpty()) View.VISIBLE else View.GONE
            binding.rvFavorites.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
            adapter.notifyDataSetChanged()
        }

        fun refresh() {
            all = FavoriteLocationStore.list(activity)
            filter()
            onFavoritesChanged?.invoke()
        }

        fun offerUndo(previous: List<FavoriteLocation>, message: Int) {
            refresh()
            Snackbar.make(binding.root, message, Snackbar.LENGTH_LONG).setAction(R.string.fav_undo) {
                val current = FavoriteLocationStore.list(activity)
                val ids = current.map { it.id }.toSet()
                FavoriteLocationStore.saveList(activity, current + previous.filterNot { it.id in ids })
                refresh()
            }.show()
        }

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
                FavoriteLocationStore.delete(activity, fav.id)
                offerUndo(listOf(fav), R.string.fav_deleted)
            },
            onEdit = { fav ->
                FavoriteLocationStore.update(activity, fav)
                refresh()
            }
        )

        binding.rvFavorites.layoutManager = LinearLayoutManager(activity)
        binding.rvFavorites.adapter = adapter
        binding.favSearch.doAfterTextChanged { filter() }
        binding.clearFavorites.setOnClickListener {
            val previous = all
            FavoriteLocationStore.clear(activity)
            offerUndo(previous, R.string.fav_cleared)
        }
        filter()

        binding.btnAddCurrentFav.setOnClickListener {
            promptAddFavorite(activity, currentLat, currentLng, currentCrs) {
                binding.favSearch.text.clear()
                refresh()
                binding.rvFavorites.scrollToPosition(0)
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
        private val onDelete: (FavoriteLocation) -> Unit,
        private val onEdit: (FavoriteLocation) -> Unit
    ) : RecyclerView.Adapter<FavAdapter.ViewHolder>() {

        private val drafts = mutableMapOf<String, String>()

        inner class ViewHolder(val binding: ItemFavoriteLocationBinding) :
            RecyclerView.ViewHolder(binding.root) {
            var boundId: String? = null

            init {
                binding.favTags.doAfterTextChanged { text -> boundId?.let { drafts[it] = text.toString() } }
            }
        }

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

            holder.boundId = null
            holder.binding.favTags.setText(drafts[item.id] ?: item.tags.joinToString(", "))
            holder.boundId = item.id
            holder.binding.favPin.isChecked = item.pinned
            holder.binding.favPin.setOnClickListener {
                onEdit(item.copy(pinned = holder.binding.favPin.isChecked))
            }
            holder.binding.saveFavTags.setOnClickListener {
                val tags = FavoriteLocationStore.tags(holder.binding.favTags.text.toString())
                drafts.remove(item.id)
                onEdit(item.copy(tags = tags))
            }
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
