package com.ppm.selat.booking

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.ppm.selat.core.domain.model.BookingRecord
import com.ppm.selat.databinding.ItemBookingRecordBinding

internal class BookingHistoryAdapter(private val open: (String) -> Unit) :
    ListAdapter<BookingRecord, BookingHistoryAdapter.Holder>(DIFF) {

    class Holder(val binding: ItemBookingRecordBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        ItemBookingRecordBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val record = getItem(position)
        val receipt = record.receipt
        with(holder.binding) {
            bookingRowName.text = "${record.manufacturer} ${record.carName}"
            bookingRowNumber.text = receipt.number
            bookingRowStatus.renderBookingStatus(receipt.status)
            bookingRowPeriod.text = "${record.locationName}\nPengambilan: " +
                formatBookingTime(receipt.period.pickup, record.timezone) +
                "\nPengembalian: " + formatBookingTime(receipt.period.returned, record.timezone)
            bookingRowPrice.text = formatBookingMoney(receipt.total)
            root.setOnClickListener { open(receipt.id) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<BookingRecord>() {
            override fun areItemsTheSame(oldItem: BookingRecord, newItem: BookingRecord) =
                oldItem.receipt.id == newItem.receipt.id
            override fun areContentsTheSame(oldItem: BookingRecord, newItem: BookingRecord) = oldItem == newItem
        }
    }
}
