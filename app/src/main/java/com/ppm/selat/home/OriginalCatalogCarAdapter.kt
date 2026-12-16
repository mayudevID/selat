package com.ppm.selat.home

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.ppm.selat.core.domain.model.CarCatalogItem
import com.ppm.selat.R
import java.text.NumberFormat
import java.util.Locale

/** Catalog data rendered with Selat's original horizontal vehicle card. */
class OriginalCatalogCarAdapter(
    private val onClick: (CarCatalogItem) -> Unit,
) : RecyclerView.Adapter<OriginalCatalogCarAdapter.Holder>() {
    private val items = mutableListOf<CarCatalogItem>()

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val name: TextView = view.findViewById(com.ppm.selat.core.R.id.sedan_name)
        val rate: TextView = view.findViewById(com.ppm.selat.core.R.id.sedan_price_per_day)
        val image: ImageView = view.findViewById(com.ppm.selat.core.R.id.image_sedan)
        val loading: ProgressBar = view.findViewById(com.ppm.selat.core.R.id.load_image_sedan)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(
        LayoutInflater.from(parent.context).inflate(com.ppm.selat.core.R.layout.card_view_sedan, parent, false),
    )

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val car = items[position]
        val imageUrl = car.primaryImage?.publicUrl
        val hasImage = !imageUrl.isNullOrBlank()
        holder.name.text = "${car.manufacturer.name} ${car.name}"
        holder.rate.text = "${NumberFormat.getCurrencyInstance(Locale.forLanguageTag("id-ID")).format(car.dailyRate)} / hari"
        holder.loading.visibility = View.VISIBLE
        holder.itemView.findViewById<View>(com.ppm.selat.core.R.id.star).visibility = View.GONE
        holder.itemView.findViewById<View>(com.ppm.selat.core.R.id.sedan_rating).visibility = View.GONE
        holder.image.scaleX = if (hasImage) 1.6f else 1f
        holder.image.scaleY = if (hasImage) 1.6f else 1f
        holder.image.translationX = if (hasImage) 48 * holder.itemView.resources.displayMetrics.density else 0f
        Glide.with(holder.itemView)
            .load(imageUrl)
            .placeholder(R.drawable.ic_catalog_placeholder)
            .error(R.drawable.ic_catalog_placeholder)
            .let { request -> if (hasImage) request.centerCrop() else request.fitCenter() }
            .into(holder.image)
        holder.loading.visibility = View.GONE
        holder.itemView.setOnClickListener { onClick(car) }
        val params = holder.itemView.layoutParams as? ViewGroup.MarginLayoutParams
        params?.let {
            val margin = (19 * holder.itemView.resources.displayMetrics.density).toInt()
            it.marginEnd = margin
            it.marginStart = if (position == 0) (36 * holder.itemView.resources.displayMetrics.density).toInt() else 0
            holder.itemView.layoutParams = it
        }
    }

    fun submit(values: List<CarCatalogItem>) {
        items.clear()
        items.addAll(values)
        notifyDataSetChanged()
    }
}
