package com.ppm.selat.core.ui.home

import android.annotation.SuppressLint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.ppm.selat.core.R
import com.ppm.selat.margin

class ListCarManufacturerAdapter(private val listSedan: ArrayList<String>) : RecyclerView.Adapter <ListCarManufacturerAdapter.ListCarBrandsViewHolder>() {
    private lateinit var onItemClickCallback: OnItemClickCallback

    interface OnItemClickCallback {
        fun onItemClicked(data: String)
        fun onItemDeleted(data: String)
    }

    fun setOnItemClickCallback(onItemClickCallback: OnItemClickCallback) {
        this.onItemClickCallback = onItemClickCallback
    }

    inner class ListCarBrandsViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView){
        val brand :TextView = itemView.findViewById(R.id.car_brand_name)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ListCarBrandsViewHolder {
        val view: View = LayoutInflater.from(parent.context).inflate(R.layout.list_car_brand, parent, false)
        return ListCarBrandsViewHolder(view)
    }

    @SuppressLint("SetTextI18n")
    override fun onBindViewHolder(holder: ListCarBrandsViewHolder, position: Int) {
        val data = listSedan[position]
        holder.brand.text = data
        holder.itemView.setOnClickListener {
            val clicked = holder.bindingAdapterPosition
            if (clicked != RecyclerView.NO_POSITION) onItemClickCallback.onItemClicked(listSedan[clicked])
        }
        holder.itemView.margin(right = 8F, left = if (position == 0) 20F else 0F)
    }

    fun submit(values: List<String>) {
        if (listSedan == values) return
        val previous = listSedan.toList()
        val next = values.toList()
        val diff = androidx.recyclerview.widget.DiffUtil.calculateDiff(object : androidx.recyclerview.widget.DiffUtil.Callback() {
            override fun getOldListSize() = previous.size
            override fun getNewListSize() = next.size
            override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                previous[oldItemPosition] == next[newItemPosition]
            override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int) =
                (oldItemPosition == 0) == (newItemPosition == 0)
        })
        listSedan.clear()
        listSedan.addAll(next)
        diff.dispatchUpdatesTo(this)
    }

    override fun getItemCount(): Int {
        return listSedan.size
    }
}