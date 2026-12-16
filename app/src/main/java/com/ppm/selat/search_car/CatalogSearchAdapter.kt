package com.ppm.selat.search_car

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.ppm.selat.core.domain.model.CarCatalogItem
import com.ppm.selat.R
import java.text.NumberFormat
import java.util.Locale

class CatalogSearchAdapter(private val onClick: (CarCatalogItem) -> Unit) : RecyclerView.Adapter<CatalogSearchAdapter.Holder>() {
    private val items = mutableListOf<CarCatalogItem>()

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(com.ppm.selat.core.R.id.car_image)
        val name: TextView = view.findViewById(com.ppm.selat.core.R.id.name_car)
        val year: TextView = view.findViewById(com.ppm.selat.core.R.id.id_year)
        val price: TextView = view.findViewById(com.ppm.selat.core.R.id.id_price)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        LayoutInflater.from(parent.context).inflate(com.ppm.selat.core.R.layout.list_available_car_cardview, parent, false),
    )

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val car = items[position]
        holder.name.text = "${car.manufacturer.name} ${car.name}"
        holder.year.text = car.productionYear?.toString().orEmpty()
        holder.year.visibility = if (car.productionYear == null) View.GONE else View.VISIBLE
        holder.price.text = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("id-ID")).format(car.dailyRate)
        Glide.with(holder.itemView)
            .load(car.primaryImage?.publicUrl)
            .placeholder(R.drawable.ic_catalog_placeholder)
            .error(R.drawable.ic_catalog_placeholder)
            .centerCrop()
            .into(holder.image)
        holder.itemView.setOnClickListener { onClick(car) }
    }

    fun submit(values: List<CarCatalogItem>) {
        items.clear()
        items.addAll(values)
        notifyDataSetChanged()
    }
}
