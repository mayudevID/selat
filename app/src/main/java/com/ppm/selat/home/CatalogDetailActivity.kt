package com.ppm.selat.home

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.ppm.selat.SelatActivity
import com.ppm.selat.core.domain.model.CatalogCarImage
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.databinding.ActivityCatalogDetailBinding
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.text.NumberFormat
import java.util.Locale

class CatalogDetailActivity : SelatActivity() {
    private val model: CatalogHomeViewModel by viewModel()
    private lateinit var binding: ActivityCatalogDetailBinding
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCatalogDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.hide()
        binding.back.setOnClickListener { finish() }
        binding.gallery.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        model.authentication.observe(this) { state ->
            if (state != null && state !is com.ppm.selat.core.domain.model.AuthenticationState.Authenticated &&
                state != com.ppm.selat.core.domain.model.AuthenticationState.Initializing
            ) finish()
        }
        val id = intent.getStringExtra(EXTRA_CAR_ID)
        if (id.isNullOrBlank()) { finish(); return }
        model.car(id).observe(this) { result ->
            when (result) {
                is Resource.Loading -> binding.loading.visibility = View.VISIBLE
                is Resource.Success -> {
                    val car = result.data ?: return@observe
                    binding.loading.visibility = View.GONE
                    Glide.with(this).load(car.primaryImage?.publicUrl)
                        .placeholder(com.ppm.selat.R.drawable.ic_catalog_placeholder)
                        .error(com.ppm.selat.R.drawable.ic_catalog_placeholder).centerCrop().into(binding.image)
                    binding.gallery.adapter = CatalogGalleryAdapter(car.images) { selected ->
                        Glide.with(this).load(selected.publicUrl)
                            .placeholder(com.ppm.selat.R.drawable.ic_catalog_placeholder)
                            .error(com.ppm.selat.R.drawable.ic_catalog_placeholder).centerCrop().into(binding.image)
                    }
                    binding.details.text = buildList {
                        add("${car.manufacturer.name} ${car.name}")
                        add("Tipe: ${car.vehicleType}")
                        car.productionYear?.let { add("Tahun: $it") }
                        car.transmission?.let { add("Transmisi: $it") }
                        car.fuelType?.let { add("Bahan bakar: $it") }
                        add("Kapasitas: ${car.seatingCapacity} orang")
                        add("Tarif: ${NumberFormat.getCurrencyInstance(Locale.forLanguageTag("id-ID")).format(car.dailyRate)} / hari")
                        car.description?.let { add("") ; add(it) }
                    }.joinToString("\n")
                }
                is Resource.Error -> { binding.loading.visibility = View.GONE; binding.details.text = result.message ?: "Kendaraan tidak ditemukan atau sudah tidak aktif." }
            }
        }
    }
    companion object { const val EXTRA_CAR_ID = "CAR_ID" }

    private class CatalogGalleryAdapter(
        private val images: List<CatalogCarImage>,
        private val onSelect: (CatalogCarImage) -> Unit,
    ) : RecyclerView.Adapter<CatalogGalleryAdapter.Holder>() {
        class Holder(val image: ImageView) : RecyclerView.ViewHolder(image)
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder = Holder(ImageView(parent.context).apply {
            layoutParams = ViewGroup.LayoutParams(88.dp(parent.context), 72.dp(parent.context))
            scaleType = ImageView.ScaleType.CENTER_CROP
            contentDescription = "Foto galeri kendaraan"
            setPadding(4.dp(parent.context), 4.dp(parent.context), 4.dp(parent.context), 4.dp(parent.context))
        })
        override fun getItemCount() = images.size
        override fun onBindViewHolder(holder: Holder, position: Int) {
            val image = images[position]
            Glide.with(holder.image).load(image.publicUrl)
                .placeholder(com.ppm.selat.R.drawable.ic_catalog_placeholder)
                .error(com.ppm.selat.R.drawable.ic_catalog_placeholder).centerCrop().into(holder.image)
            holder.image.setOnClickListener { onSelect(image) }
        }
        private fun Int.dp(context: android.content.Context) = (this * context.resources.displayMetrics.density).toInt()
    }
}
