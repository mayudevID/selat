package com.ppm.selat.detail_car

import com.ppm.selat.SelatActivity

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.activity.OnBackPressedCallback
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.ppm.selat.R
import com.ppm.selat.booking.formatBookingMoney
import com.ppm.selat.core.domain.model.Car
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.navigation.requireCarData
import com.ppm.selat.navigation.toNavigationData
import com.ppm.selat.databinding.ActivityDetailCarBinding
import com.ppm.selat.location_car.LocationCarActivity
import com.ppm.selat.home.CatalogHomeViewModel
import com.ppm.selat.core.domain.result.Resource as CatalogResource
import com.ppm.selat.payment.PaymentActivity
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols

class DetailCarActivity : SelatActivity() {

    private val detailCarViewModel: DetailCarViewModel by viewModel()
    private val catalogViewModel: CatalogHomeViewModel by viewModel()
    private lateinit var binding: ActivityDetailCarBinding
    private lateinit var carData: Car

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDetailCarBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.hide()

        if (com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED) {
            setUpSupabaseDetail()
            return
        }
        binding.payButton.visibility = View.VISIBLE
        binding.payButton.isClickable = false
        binding.payButton.alpha = 0.5F

        carData = intent.requireCarData()

        setUpListener()
        setUpPage()

        Handler(Looper.getMainLooper()).postDelayed({
            binding.motionTop.transitionToEnd()
        }, 50)

        //BackSystemPressed
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                backFromPage()
            }
        })
    }

    private fun setUpSupabaseDetail() {
        binding.mapsDisplay.visibility = View.VISIBLE
        binding.mapsDisplay.setOnClickListener {
            startActivity(Intent(this, LocationCarActivity::class.java)
                .putExtra(LocationCarActivity.EXTRA_RENTAL_LOCATIONS, true))
        }
        binding.statusCar.visibility = View.GONE
        binding.payButton.visibility = View.GONE
        binding.payButtonLabel.text = "Sewa mobil"
        binding.payButton.isClickable = false
        binding.location.text = "Deskripsi"
        findViewById<android.widget.ImageView>(R.id.icon_2).setImageResource(R.drawable.fa6_solid_gear)
        binding.icon4.visibility = View.GONE
        binding.specification.text = "Informasi kendaraan"
        binding.backButton.setOnClickListener { finish() }
        val id = intent.getStringExtra(EXTRA_CAR_ID)
        if (id.isNullOrBlank()) {
            binding.typeBrand.text = "Kendaraan tidak ditemukan"
            binding.loadBigImageCar.visibility = View.GONE
            return
        }
        catalogViewModel.car(id).observe(this) { result ->
            when (result) {
                is CatalogResource.Loading -> {
                    binding.payButton.visibility = View.GONE
                    binding.payButton.isClickable = false
                    binding.loadBigImageCar.visibility = View.VISIBLE
                }
                is CatalogResource.Success -> {
                    binding.loadBigImageCar.visibility = View.GONE
                    val car = result.data
                    if (car == null) {
                        binding.payButton.visibility = View.GONE
                        binding.payButton.isClickable = false
                        return@observe
                    }
                    binding.payButton.visibility = View.VISIBLE
                    binding.payButton.isClickable = true
                    binding.payButton.setOnClickListener {
                        startActivity(Intent(this, com.ppm.selat.booking.BookingActivity::class.java)
                            .putExtra(com.ppm.selat.booking.BookingActivity.EXTRA_CAR_ID, car.id)
                            .putExtra(com.ppm.selat.booking.BookingActivity.EXTRA_CAR_NAME, "${car.manufacturer.name} ${car.name}"))
                    }
                    binding.typeBrand.text = "${car.manufacturer.name} ${car.name}"
                    binding.yearProduction.text = car.productionYear?.let { "Tahun $it" }.orEmpty()
                    binding.yearProduction.visibility = if (car.productionYear == null) View.GONE else View.VISIBLE
                    binding.priceData.text = formatBookingMoney(car.dailyRate)
                    binding.desc1.text = "Kapasitas ${car.seatingCapacity} orang"
                    binding.desc2.text = VehicleSpecificationLabels.transmission(car.transmission)
                    binding.desc3.text = VehicleSpecificationLabels.fuelType(car.fuelType)
                    binding.desc4.text = car.description.orEmpty()
                    binding.desc1.visibility = if (car.seatingCapacity > 0) View.VISIBLE else View.GONE
                    binding.desc2.visibility = if (car.transmission.isNullOrBlank()) View.GONE else View.VISIBLE
                    findViewById<View>(R.id.icon_2).visibility = if (car.transmission.isNullOrBlank()) View.GONE else View.VISIBLE
                    binding.desc3.visibility = if (car.fuelType.isNullOrBlank()) View.GONE else View.VISIBLE
                    findViewById<View>(R.id.icon_3).visibility = if (car.fuelType.isNullOrBlank()) View.GONE else View.VISIBLE
                    val description = !car.description.isNullOrBlank()
                    binding.location.visibility = if (description) View.VISIBLE else View.GONE
                    binding.desc4.visibility = if (description) View.VISIBLE else View.GONE
                    binding.logoBrand.visibility = View.GONE
                    val gallery = com.ppm.selat.core.domain.model.CatalogGallery.ordered(car.images)
                    val primaryIndex = com.ppm.selat.core.domain.model.CatalogGallery.primaryIndex(gallery)
                    var selectedImage = primaryIndex
                    fun showGalleryImage() {
                        val image = gallery.getOrNull(selectedImage)
                        binding.bigImageCar.contentDescription = if (gallery.size > 1) {
                            "Foto kendaraan ${selectedImage + 1} dari ${gallery.size}; ketuk untuk foto berikutnya"
                        } else "Foto kendaraan"
                        Glide.with(this)
                            .load(image?.publicUrl)
                            .placeholder(R.drawable.ic_catalog_placeholder)
                            .error(R.drawable.ic_catalog_placeholder)
                            .fitCenter()
                            .into(binding.bigImageCar)
                    }
                    binding.bigImageCar.setOnClickListener {
                        if (gallery.size > 1) {
                            selectedImage = (selectedImage + 1) % gallery.size
                            showGalleryImage()
                        }
                    }
                    showGalleryImage()
                }
                is CatalogResource.Error -> {
                    binding.payButton.visibility = View.GONE
                    binding.payButton.isClickable = false
                    binding.loadBigImageCar.visibility = View.GONE
                    binding.typeBrand.text = "Kendaraan tidak tersedia"
                    binding.bigImageCar.setImageResource(R.drawable.ic_catalog_placeholder)
                }
            }
        }
        Handler(Looper.getMainLooper()).postDelayed({ binding.motionTop.transitionToEnd() }, 50)
    }

    companion object {
        const val EXTRA_CAR_ID = "catalog_car_id"
    }

    private fun setUpPage() {
        val kursIndonesia: DecimalFormat = DecimalFormat.getCurrencyInstance() as DecimalFormat
        val formatRp = DecimalFormatSymbols()

        formatRp.currencySymbol = "Rp"
        formatRp.monetaryDecimalSeparator = ','
        formatRp.groupingSeparator = '.'

        kursIndonesia.decimalFormatSymbols = formatRp

        with(binding) {
            Glide.with(this@DetailCarActivity)
                .load(carData.carImage.primaryPhoto)
                .listener(object : RequestListener<Drawable> {
                    override fun onLoadFailed(
                        e: GlideException?,
                        model: Any?,
                        target: Target<Drawable>,
                        isFirstResource: Boolean
                    ): Boolean {
                        binding.loadBigImageCar.visibility = View.GONE
                        return false
                    }

                    override fun onResourceReady(
                        resource: Drawable,
                        model: Any,
                        target: Target<Drawable>,
                        dataSource: DataSource,
                        isFirstResource: Boolean
                    ): Boolean {
                        binding.loadBigImageCar.visibility = View.GONE
                        return false
                    }

                })
                .into(this.bigImageCar)
            typeBrand.text = carData.carBrand
            yearProduction.text = "Th ${carData.yearProduction}"
            priceData.text = kursIndonesia.format(carData.price)
            desc1.text = carData.spec.a
            desc2.text = carData.spec.b
            desc3.text = carData.spec.c
            desc4.text = carData.location

            if (carData.carManufacturer == "Toyota") {
                logoBrand.setImageResource(R.drawable.toyota_detail_logo)
            } else if (carData.carManufacturer == "Hyundai") {
                logoBrand.setImageResource(R.drawable.hyundai_detail_logo)
            } else if (carData.carManufacturer == "Honda") {
                logoBrand.setImageResource(R.drawable.honda_detail_logo)
            } else if (carData.carManufacturer == "Suzuki") {
                logoBrand.setImageResource(R.drawable.suzuki_detail_logo)
            } else if (carData.carManufacturer == "Nissan") {
                logoBrand.setImageResource(R.drawable.nissan_only_logo)
            }

            detailCarViewModel.getAvailableCar(carData.id).observe(this@DetailCarActivity) {
                result ->
                if (result != null) {
                    when (result) {
                        is Resource.Success -> {
                            val available = result.data ?: 0
                            if (available > 0) {
                                binding.payButton.alpha = 1F
                                availableStatus.text = "Tersedia - $available"
                                availableStatus.setTextColor(Color.parseColor("#228C22"))
                                payButton.isClickable = true
                            } else {
                                binding.payButton.alpha = 0.4F
                                availableStatus.text = "Kosong - $available"
                                availableStatus.setTextColor(Color.parseColor("#FF0000"))
                                payButton.isClickable = false
                            }
                        }
                        is Resource.Error -> {
                            binding.payButton.alpha = 0.4F
                            availableStatus.text = "Ketersediaan tidak dapat dimuat"
                            availableStatus.setTextColor(Color.parseColor("#FF0000"))
                            payButton.isClickable = false
                        }
                        is Resource.Loading -> {
                            binding.payButton.alpha = 0.4F
                            payButton.isClickable = false
                        }
                    }
                }
            }
        }
    }

    private fun setUpListener() {
        binding.backButton.setOnClickListener {
            backFromPage()
        }

        binding.mapsDisplay.setOnClickListener {
            val intent = Intent(this, LocationCarActivity::class.java)
            intent.putExtra("CAR_DATA", carData.toNavigationData())
            startActivity(intent)
        }

        binding.payButton.setOnClickListener {
            val intent = Intent(this, PaymentActivity::class.java)
            intent.putExtra("CAR_DATA", carData.toNavigationData())
            startActivity(intent)
        }
    }

    private fun backFromPage() {
        Handler(Looper.getMainLooper()).postDelayed({
            binding.motionTop.transitionToStart()
        }, 0)
        Handler(Looper.getMainLooper()).postDelayed({
            finish()
        }, 100)
    }
}
