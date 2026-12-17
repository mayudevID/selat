package com.ppm.selat.home

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.ppm.selat.R
import com.ppm.selat.booking.formatBookingMoney
import com.ppm.selat.core.domain.model.CarCatalogItem

/** Catalog cards show only actual server-supplied vehicle data. */
class OriginalCatalogCarAdapter(private val onClick: (CarCatalogItem) -> Unit) : RecyclerView.Adapter<OriginalCatalogCarAdapter.Holder>() {
    private val items = mutableListOf<CarCatalogItem>()

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.catalog_card_image)
        val name: TextView = view.findViewById(R.id.catalog_card_name)
        val meta: TextView = view.findViewById(R.id.catalog_card_meta)
        val price: TextView = view.findViewById(R.id.catalog_card_price)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        LayoutInflater.from(parent.context).inflate(R.layout.item_catalog_featured, parent, false),
    )

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val car = items[position]
        holder.name.text = "${car.manufacturer.name} ${car.name}"
        holder.meta.text = buildList {
            add(car.vehicleType.uppercase(java.util.Locale.ROOT))
            car.productionYear?.let { add(it.toString()) }
            if (car.seatingCapacity > 0) add("${car.seatingCapacity} kursi")
        }.joinToString(" · ")
        holder.price.text = formatBookingMoney(car.dailyRate)
        Glide.with(holder.itemView)
            .load(car.primaryImage?.publicUrl)
            .placeholder(R.drawable.ic_catalog_placeholder)
            .error(R.drawable.ic_catalog_placeholder)
            .fitCenter()
            .into(holder.image)
        holder.itemView.setOnClickListener { onClick(car) }
        (holder.itemView.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
            val density = holder.itemView.resources.displayMetrics.density
            it.marginStart = if (position == 0) (20 * density).toInt() else 0
            it.marginEnd = (12 * density).toInt()
            holder.itemView.layoutParams = it
        }
    }

    fun submit(values: List<CarCatalogItem>) {
        if (items == values) return
        val previous = items.toList()
        val next = values.toList()
        val diff = androidx.recyclerview.widget.DiffUtil.calculateDiff(object : androidx.recyclerview.widget.DiffUtil.Callback() {
            override fun getOldListSize() = previous.size
            override fun getNewListSize() = next.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                previous[oldItemPosition].id == next[newItemPosition].id
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                previous[oldItemPosition] == next[newItemPosition]
                    && (oldItemPosition == 0) == (newItemPosition == 0)
        })
        items.clear()
        items.addAll(next)
        diff.dispatchUpdatesTo(this)
    }
}
