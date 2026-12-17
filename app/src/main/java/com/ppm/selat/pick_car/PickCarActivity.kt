package com.ppm.selat.pick_car

import com.ppm.selat.SelatActivity

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import androidx.recyclerview.widget.LinearLayoutManager
import com.ppm.selat.R
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.domain.model.Car
import com.ppm.selat.navigation.toNavigationData
import com.ppm.selat.core.ui.pick_car.ListAvailableCarAdapter
import com.ppm.selat.core.ui.pick_car.ListCarManufacturerToPickAdapter
import com.ppm.selat.core.utils.*
import com.ppm.selat.databinding.ActivityPickCarBinding
import com.ppm.selat.detail_car.DetailCarActivity
import com.ppm.selat.search_car.SearchCarActivity
import org.koin.androidx.viewmodel.ext.android.viewModel
import kotlin.properties.Delegates
import com.ppm.selat.home.CatalogHomeViewModel
import com.ppm.selat.core.domain.model.CarCatalogFilter
import com.ppm.selat.core.domain.model.CatalogManufacturer
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.result.Resource as CatalogResource
import com.ppm.selat.search_car.CatalogSearchAdapter
import com.ppm.selat.migration.SupabaseAccountActivity
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar


class PickCarActivity : SelatActivity() {

    private val pickCarViewModel: PickCarViewModel by viewModel()
    private val catalogViewModel: CatalogHomeViewModel by viewModel()
    private lateinit var binding: ActivityPickCarBinding
    private lateinit var listAvailableCarAdapter: ListAvailableCarAdapter
    private lateinit var listCarManufacturerToPickAdapter: ListCarManufacturerToPickAdapter
    private var carDataList: ArrayList<Car> = ArrayList()

    private var manufacturer: Manufacturer? = null
    private var typeCar: TypeCar? = null
    private lateinit var catalogAdapter: CatalogSearchAdapter
    private var catalogManufacturers = emptyList<CatalogManufacturer>()
    private var vehicleTypes: List<String?> = listOf(null)
    private var selectedManufacturerId: String? = null
    private var selectedVehicleType: String? = null
    private var updatingCatalogFilters = false
    private var catalogItemCount = 0
    private var paginationSnackbar: Snackbar? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPickCarBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.hide()

        if (com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED) {
            setupSupabasePickCar(savedInstanceState)
            return
        }

        typeCar = intent.getEnumExtra<TypeCar>()
        manufacturer = intent.getEnumExtra<Manufacturer>()

        binding.typeCarRecent.text = convertTypeCarToString(typeCar!!)

        setAppBarTitle()
        setUpInitialAdapter()
        setUpListener()

        getDataByParams()
    }

    private fun setupSupabasePickCar(savedInstanceState: Bundle?) {
        selectedManufacturerId = if (savedInstanceState?.containsKey(STATE_MANUFACTURER) == true) {
            savedInstanceState.getString(STATE_MANUFACTURER)
        } else intent.getStringExtra(EXTRA_MANUFACTURER_ID)
        selectedVehicleType = if (savedInstanceState?.containsKey(STATE_TYPE) == true) {
            savedInstanceState.getString(STATE_TYPE)?.trim()?.lowercase()
        } else intent.getStringExtra(EXTRA_VEHICLE_TYPE)?.trim()?.lowercase()
        binding.typeCarRecent.text = selectedVehicleType?.replaceFirstChar(Char::uppercase) ?: "Semua tipe"
        // Keep the selector and filter visible while the catalog results scroll.
        (binding.collapisngToolbar.layoutParams as com.google.android.material.appbar.AppBarLayout.LayoutParams).let {
            it.scrollFlags = 0
            binding.collapisngToolbar.layoutParams = it
        }
        binding.appBarLayout.setExpanded(true, false)
        binding.rvListManufacturerCarToPick.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvListManufacturerCarToPick.isNestedScrollingEnabled = false
        binding.rvListManufacturerCarToPick.itemAnimator = null
        val manufacturerAdapter = CatalogManufacturerPickAdapter(emptyList(), selectedManufacturerId) { value ->
            if (selectedManufacturerId != value) {
                selectedManufacturerId = value
                loadCatalogSelection()
            }
        }
        binding.rvListManufacturerCarToPick.adapter = manufacturerAdapter
        catalogAdapter = CatalogSearchAdapter { item ->
            startActivity(Intent(this, DetailCarActivity::class.java).putExtra(DetailCarActivity.EXTRA_CAR_ID, item.id))
        }
        binding.rvListAvailableCarToPick.layoutManager = LinearLayoutManager(this)
        binding.rvListAvailableCarToPick.adapter = catalogAdapter
        binding.rvListAvailableCarToPick.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && !view.canScrollVertically(1)) catalogViewModel.loadMore()
            }
        })
        binding.backButtonFromPick.setOnClickListener { finish() }
        binding.searchButton.setOnClickListener { startActivity(Intent(this, SearchCarActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)) }
        binding.filterButton.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (updatingCatalogFilters) return
                val selected = vehicleTypes.getOrNull(position)
                if (selectedVehicleType == selected) return
                selectedVehicleType = selected
                binding.typeCarRecent.text = selected?.replaceFirstChar(Char::uppercase) ?: "Semua tipe"
                loadCatalogSelection()
            }
        }
        catalogViewModel.authentication.observe(this) { state ->
            when (state) {
                is AuthenticationState.Authenticated, AuthenticationState.Initializing, null -> Unit
                AuthenticationState.PasswordRecovery -> {
                    startActivity(Intent(this, SupabaseAccountActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                    finish()
                }
                else -> finish()
            }
        }
        catalogViewModel.manufacturers.observe(this) { state ->
            if (state is CatalogResource.Success) {
                catalogManufacturers = state.data.orEmpty()
                manufacturerAdapter.submit(catalogManufacturers, selectedManufacturerId)
            }
        }
        catalogViewModel.vehicleTypes.observe(this) { state ->
            if (state is CatalogResource.Success) {
                val previous = selectedVehicleType
                val values = state.data.orEmpty().map { it.trim().lowercase() }.filter(String::isNotEmpty).distinct().sorted()
                vehicleTypes = listOf(null) + values
                val labels = listOf("Semua tipe") + values.map { it.replaceFirstChar(Char::uppercase) }
                val position = vehicleTypes.indexOf(previous).coerceAtLeast(0)
                updatingCatalogFilters = true
                selectedVehicleType = vehicleTypes[position]
                binding.filterButton.adapter = CustomTypeCarAdapter(this, labels)
                binding.filterButton.setSelection(position, false)
                binding.typeCarRecent.text = labels[position]
                updatingCatalogFilters = false
            }
        }
        catalogViewModel.cars.observe(this) { state ->
            when (state) {
                is CatalogResource.Loading -> {
                    if (catalogItemCount == 0) {
                        binding.nsvDataLoading.visibility = View.VISIBLE
                        binding.nsvDataMissing.visibility = View.GONE
                        binding.nsvDataLoad.visibility = View.GONE
                    }
                }
                is CatalogResource.Success -> {
                    val cars = state.data?.items.orEmpty()
                    catalogItemCount = cars.size
                    catalogAdapter.submit(cars)
                    binding.nsvDataLoading.visibility = View.GONE
                    if (cars.isEmpty()) {
                        binding.manufacturerTarget.text = catalogManufacturers.firstOrNull { it.id == selectedManufacturerId }?.name ?: "Kendaraan"
                        binding.typeTarget.text = selectedVehicleType?.replaceFirstChar(Char::uppercase) ?: "semua tipe"
                        binding.nsvDataMissing.visibility = View.VISIBLE
                        binding.nsvDataLoad.visibility = View.GONE
                    } else {
                        binding.nsvDataMissing.visibility = View.GONE
                        binding.nsvDataLoad.visibility = View.VISIBLE
                    }
                }
                is CatalogResource.Error -> {
                    binding.nsvDataLoading.visibility = View.GONE
                    binding.manufacturerTarget.text = state.message ?: "Katalog"
                    binding.nsvDataMissing.visibility = View.VISIBLE
                    binding.nsvDataLoad.visibility = View.GONE
                }
            }
        }
        catalogViewModel.paginationError.observe(this) { message ->
            if (message != null) {
                paginationSnackbar?.dismiss()
                paginationSnackbar = Snackbar.make(binding.rvListAvailableCarToPick, message, Snackbar.LENGTH_INDEFINITE)
                    .setAction("Coba lagi") { catalogViewModel.retryLoadMore() }
                paginationSnackbar?.show()
            } else {
                paginationSnackbar?.dismiss()
                paginationSnackbar = null
            }
        }
        catalogViewModel.loadManufacturers()
        catalogViewModel.loadVehicleTypes()
        loadCatalogSelection()
    }

    private fun loadCatalogSelection() {
        catalogItemCount = 0
        binding.nsvDataLoading.visibility = View.VISIBLE
        binding.nsvDataMissing.visibility = View.GONE
        binding.nsvDataLoad.visibility = View.GONE
        catalogViewModel.search(CarCatalogFilter(manufacturerId = selectedManufacturerId, vehicleType = selectedVehicleType), debounce = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_MANUFACTURER, selectedManufacturerId)
        outState.putString(STATE_TYPE, selectedVehicleType)
        super.onSaveInstanceState(outState)
    }

    companion object {
        const val EXTRA_MANUFACTURER_ID = "catalog_manufacturer_id"
        const val EXTRA_VEHICLE_TYPE = "catalog_vehicle_type"
        private const val STATE_MANUFACTURER = "catalog_selected_manufacturer"
        private const val STATE_TYPE = "catalog_selected_type"
    }

    private fun setAppBarTitle() {
        var isShow = true
        var scrollRange = -1
        binding.appBarLayout.addOnOffsetChangedListener { barLayout, verticalOffset ->
            if (scrollRange == -1) {
                scrollRange = barLayout?.totalScrollRange!!
            }

            if (scrollRange + verticalOffset == 0) {
                binding.collapisngToolbar.title = "Mobil yang tersedia"
                isShow = true
            } else if (isShow) {
                binding.collapisngToolbar.title =
                    " "
                isShow = false
            }
        }


    }

    private fun setUpListener() {

        val adapter = CustomTypeCarAdapter(this, arrayListOf("ALL", "SEDAN", "SUV - MPV"))

        val pos: Int = when (binding.typeCarRecent.text) {
            "SEDAN" -> 1
            "SUV - MPV" -> 2
            else -> 0
        }

        binding.filterButton.adapter = adapter
        binding.filterButton.setSelection(pos, false)
        binding.filterButton.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p0: AdapterView<*>?, p1: View?, p2: Int, p3: Long) {
                typeCar = convertStringToTypeCar(p0?.selectedItem.toString())
                binding.typeCarRecent.text = p0?.selectedItem.toString()
                getDataByParams()
            }

            override fun onNothingSelected(p0: AdapterView<*>?) {

            }

        }

        binding.searchButton.setOnClickListener {
            val intent = Intent(
                this,
                SearchCarActivity::class.java
            ).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            startActivity(intent)
        }

        listCarManufacturerToPickAdapter.setOnItemClickCallback(object :
            ListCarManufacturerToPickAdapter.OnItemClickCallback {
            override fun onItemClicked(data: Int) {
                manufacturer = convertIntToManufacturer(data)
                getDataByParams()
            }

            override fun onItemDeleted(data: Int) {

            }

        })

        listAvailableCarAdapter.setOnItemClickCallback(object :
            ListAvailableCarAdapter.OnItemClickCallback {
            override fun onItemClicked(data: Car) {
                val intent = Intent(this@PickCarActivity, DetailCarActivity::class.java)
                intent.putExtra("CAR_DATA", data.toNavigationData())
                startActivity(intent)
            }

            override fun onItemDeleted(data: Car) {

            }
        })

        binding.backButtonFromPick.setOnClickListener {
            finish()
        }
    }

    private fun setUpInitialAdapter() {
        val listImage = arrayListOf(
            R.drawable.all_brands_pick,
            R.drawable.toyota_only_logo,
            R.drawable.honda_only_logo,
            R.drawable.nissan_only_logo,
            R.drawable.hyundai_only_logo,
            R.drawable.suzuki_only_logo,
        )

        listCarManufacturerToPickAdapter = ListCarManufacturerToPickAdapter(
            listImage,
            convertManufacturerToInt(manufacturer!!)
        )
        binding.rvListManufacturerCarToPick.layoutManager = LinearLayoutManager(
            this,
            LinearLayoutManager.HORIZONTAL,
            false,
        )
        binding.rvListManufacturerCarToPick.setHasFixedSize(true)
        binding.rvListManufacturerCarToPick.adapter = listCarManufacturerToPickAdapter

        listAvailableCarAdapter = ListAvailableCarAdapter(carDataList)
        binding.rvListAvailableCarToPick.layoutManager = LinearLayoutManager(this)
        binding.rvListAvailableCarToPick.setHasFixedSize(false)
        binding.rvListAvailableCarToPick.adapter = listAvailableCarAdapter
    }

    private fun getDataByParams() {
        pickCarViewModel.getCarDataByParams(manufacturer!!, typeCar!!)
            .observe(this) { result ->
                if (result != null) {
                    when (result) {
                        is Resource.Loading -> {
                            binding.nsvDataMissing.visibility = View.GONE
                            binding.nsvDataLoad.visibility = View.GONE
                            binding.nsvDataLoading.visibility = View.VISIBLE
                        }
                        is Resource.Success -> {
                            carDataList.clear()
                            carDataList = ArrayList(result.data!!)
                            if (carDataList.isEmpty() || carDataList.size == 0) {
                                binding.manufacturerTarget.text =
                                    convertManufacturerToString(manufacturer!!)
                                binding.typeTarget.text = convertTypeCarToString(typeCar!!)
                                binding.nsvDataLoading.visibility = View.GONE
                                binding.nsvDataMissing.visibility = View.VISIBLE
                            } else {
                                listAvailableCarAdapter.refreshList(carDataList)
                                binding.nsvDataLoading.visibility = View.GONE
                                binding.nsvDataLoad.visibility = View.VISIBLE
                            }
                        }
                        is Resource.Error -> {
                        }
                    }
                }
            }
    }
}
