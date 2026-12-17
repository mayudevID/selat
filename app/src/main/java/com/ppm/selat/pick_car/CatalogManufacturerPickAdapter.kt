package com.ppm.selat.pick_car

import android.graphics.Color
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.recyclerview.widget.RecyclerView
import com.ppm.selat.R
import com.ppm.selat.core.domain.model.CatalogManufacturer

/** Dynamic manufacturer options rendered in the original Selat logo-card selector. */
class CatalogManufacturerPickAdapter(
    manufacturers: List<CatalogManufacturer>,
    selectedId: String?,
    private val onSelected: (String?) -> Unit,
) : RecyclerView.Adapter<CatalogManufacturerPickAdapter.Holder>() {
    private var entries = listOf<CatalogManufacturer?>(null) + manufacturers
    private var selectedManufacturerId = selectedId

    fun submit(manufacturers: List<CatalogManufacturer>, selectedId: String?) {
        val previousEntries = entries
        val previousSelection = selectedManufacturerId
        val nextEntries = listOf<CatalogManufacturer?>(null) + manufacturers
        entries = nextEntries
        selectedManufacturerId = selectedId
        if (previousEntries != nextEntries) {
            androidx.recyclerview.widget.DiffUtil.calculateDiff(object : androidx.recyclerview.widget.DiffUtil.Callback() {
                override fun getOldListSize() = previousEntries.size
                override fun getNewListSize() = nextEntries.size
                override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                    previousEntries[oldItemPosition]?.id == nextEntries[newItemPosition]?.id
                override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                    val old = previousEntries[oldItemPosition]
                    val new = nextEntries[newItemPosition]
                    return old == new && (old?.id == previousSelection) == (new?.id == selectedId)
                        && (oldItemPosition == 0) == (newItemPosition == 0)
                }
            }).dispatchUpdatesTo(this)
        } else if (previousSelection != selectedId) {
            notifySelection(previousSelection, selectedId)
        }
    }

    private fun notifySelection(previous: String?, current: String?) {
        listOf(previous, current).distinct().forEach { id ->
            entries.indexOfFirst { it?.id == id }.takeIf { it >= 0 }?.let { notifyItemChanged(it) }
        }
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val card = view as CardView
        val logo: ImageView = view.findViewById(com.ppm.selat.core.R.id.logo_base)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
        LayoutInflater.from(parent.context).inflate(com.ppm.selat.core.R.layout.list_car_brands_to_pick_cardview, parent, false),
    )

    override fun getItemCount() = entries.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val entry = entries[position]
        val logoResource = entry?.slug?.let(::logoForSlug) ?: R.drawable.all_brands_pick
        if (entry != null && logoResource == R.drawable.all_brands_pick) {
            holder.logo.visibility = View.GONE
            val label = TextView(holder.itemView.context).apply {
                text = entry.name.trim()
                gravity = Gravity.CENTER
                setTextColor(Color.DKGRAY)
                textSize = 11f
                maxLines = 2
                setPadding(4, 4, 4, 4)
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                contentDescription = entry.name
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            holder.card.findViewWithTag<View>(FALLBACK_TAG)?.let { (it.parent as? ViewGroup)?.removeView(it) }
            label.tag = FALLBACK_TAG
            holder.card.addView(label)
        } else {
            holder.card.findViewWithTag<View>(FALLBACK_TAG)?.let { (it.parent as? ViewGroup)?.removeView(it) }
            holder.logo.visibility = View.VISIBLE
            holder.logo.setImageResource(logoResource)
            holder.logo.contentDescription = entry?.name ?: "Semua merek"
        }
        holder.card.setCardBackgroundColor(if (entry?.id == selectedManufacturerId) 0xFFFDC500.toInt() else Color.WHITE)
        holder.card.isSelected = entry?.id == selectedManufacturerId
        holder.itemView.setOnClickListener {
            val clicked = holder.bindingAdapterPosition
            if (clicked != RecyclerView.NO_POSITION) {
                val id = entries[clicked]?.id
                if (id != selectedManufacturerId) {
                    val previous = selectedManufacturerId
                    selectedManufacturerId = id
                    notifySelection(previous, id)
                    onSelected(id)
                }
            }
        }
        val density = holder.itemView.resources.displayMetrics.density
        holder.itemView.layoutParams = (holder.itemView.layoutParams as RecyclerView.LayoutParams).apply {
            marginEnd = (10 * density).toInt()
            marginStart = if (position == 0) (20 * density).toInt() else 0
        }
    }

    private fun logoForSlug(slug: String) = when (slug.lowercase()) {
        "toyota" -> R.drawable.toyota_only_logo
        "honda" -> R.drawable.honda_only_logo
        "suzuki" -> R.drawable.suzuki_only_logo
        "daihatsu" -> R.drawable.daihatsu_only_logo
        "mitsubishi" -> R.drawable.mitsubishi_only_logo
        "hyundai" -> R.drawable.hyundai_only_logo
        "nissan" -> R.drawable.nissan_only_logo
        else -> R.drawable.all_brands_pick
    }

    private companion object { const val FALLBACK_TAG = "catalog-manufacturer-fallback" }
}
