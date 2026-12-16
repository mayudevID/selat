package com.ppm.selat.home

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.ppm.selat.R
import com.ppm.selat.core.domain.model.CarCatalogItem
import java.text.NumberFormat
import java.util.Locale

class CatalogCarAdapter(private val onClick: (CarCatalogItem) -> Unit) : RecyclerView.Adapter<CatalogCarAdapter.Holder>() {
    private val items = mutableListOf<CarCatalogItem>()
    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.carImage)
        val name: TextView = view.findViewById(R.id.carName)
        val type: TextView = view.findViewById(R.id.carType)
        val rate: TextView = view.findViewById(R.id.carRate)
    }
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_catalog_car, parent, false))
    override fun getItemCount() = items.size
    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.name.text = "${item.manufacturer.name} ${item.name}"
        holder.type.text = item.vehicleType.replaceFirstChar(Char::uppercase)
        holder.rate.text = "${NumberFormat.getCurrencyInstance(Locale.forLanguageTag("id-ID")).format(item.dailyRate)} / hari"
        Glide.with(holder.itemView).load(item.primaryImage?.publicUrl)
            .placeholder(R.drawable.ic_catalog_placeholder)
            .error(R.drawable.ic_catalog_placeholder)
            .centerCrop().into(holder.image)
        holder.itemView.setOnClickListener { onClick(item) }
    }
    fun setItems(values: List<CarCatalogItem>) {
        items.clear(); items.addAll(values); notifyDataSetChanged()
    }
}
