package com.ppm.selat.home

import com.ppm.selat.SelatActivity

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.PointerIconCompat.TYPE_NULL
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.ui.home.ListCarManufacturerAdapter
import com.ppm.selat.core.ui.home.ListSedanAdapter
import com.ppm.selat.core.ui.home.ListSuvAdapter
import com.ppm.selat.databinding.ActivityHomeBinding
import com.ppm.selat.core.domain.model.Car
import com.ppm.selat.navigation.toNavigationData
import com.ppm.selat.core.utils.*
import com.ppm.selat.detail_car.DetailCarActivity
import com.ppm.selat.profile.ProfileActivity
import com.ppm.selat.pick_car.PickCarActivity
import com.ppm.selat.search_car.SearchCarActivity
import org.koin.androidx.viewmodel.ext.android.viewModel
import com.ppm.selat.BuildConfig
import com.ppm.selat.core.domain.model.CarCatalogFilter
import com.ppm.selat.core.domain.model.CarCatalogItem
import com.ppm.selat.core.domain.model.CatalogManufacturer
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.auth.login.LoginActivity
import com.ppm.selat.migration.SupabaseAccountActivity
import com.ppm.selat.navigation.SessionDestination
import com.ppm.selat.navigation.SessionNavigationPolicy
import com.ppm.selat.avatar.PrivateAvatarRequestGate


class HomeActivity : SelatActivity() {

    private val homeViewModel: HomeViewModel by viewModel()
    private val catalogViewModel: CatalogHomeViewModel by viewModel()
    private lateinit var binding: ActivityHomeBinding
    private lateinit var listSedanAdapter: ListSedanAdapter
    private lateinit var listSuvAdapter: ListSuvAdapter
    private lateinit var listCarManufacturerAdapter: ListCarManufacturerAdapter
    private val sedanData = ArrayList<Car>()
    private val suvData = ArrayList<Car>()
    private var originalCatalogCars = emptyList<CarCatalogItem>()
    private var originalCatalogManufacturers = emptyList<CatalogManufacturer>()
    private lateinit var originalSedanAdapter: OriginalCatalogCarAdapter
    private lateinit var originalOtherAdapter: OriginalCatalogCarAdapter
    private var avatarRequest: Job? = null
    private var avatarOwner: String? = null
    private var avatarPath: String? = null
    private val avatarRequestGate = PrivateAvatarRequestGate()
    private val sessionNavigationPolicy = SessionNavigationPolicy()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.hide()
        if (BuildConfig.SUPABASE_AUTH_ENABLED) {
            setUpSupabaseCatalogOnOriginalHome()
            return
        }
        binding.searchBar.inputType = TYPE_NULL

        setUpAdapterInit()
        setUpListener()
        setUpProfile()
        getDataSedanSUV()

        Handler(Looper.getMainLooper()).postDelayed({
            setUpAnimation()
        }, 10)
    }

    private fun setUpSupabaseCatalogOnOriginalHome() {
        binding.searchBar.inputType = TYPE_NULL
        binding.suvText.text = "Kendaraan lainnya"
        binding.rvListCarBrands.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        originalSedanAdapter = OriginalCatalogCarAdapter(::openCatalogDetail)
        originalOtherAdapter = OriginalCatalogCarAdapter(::openCatalogDetail)
        binding.rvListSedan.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvListSuv.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvListSedan.adapter = originalSedanAdapter
        binding.rvListSuv.adapter = originalOtherAdapter
        listOf(binding.rvListCarBrands, binding.rvListSedan, binding.rvListSuv).forEach {
            it.isNestedScrollingEnabled = false
            it.itemAnimator = null
        }
        // Catalog visibility must not depend on the legacy entrance animation.
        listOf(
            binding.layoutSearchBar, binding.profileBanner, binding.rvListCarBrands,
            binding.sedanText, binding.expandSedan, binding.rvListSedan,
            binding.suvText, binding.expandSuv, binding.rvListSuv,
            binding.loadSedanCar, binding.loadSuvCar, binding.errorMessage,
        ).forEach { it.alpha = 1F }
        listOf(
            binding.sedanText, binding.expandSedan, binding.rvListSedan,
            binding.suvText, binding.expandSuv, binding.rvListSuv,
            binding.loadSedanCar, binding.loadSuvCar, binding.errorMessage,
        ).forEach { it.visibility = View.GONE }
        val manufacturerAdapter = ListCarManufacturerAdapter(arrayListOf())
        manufacturerAdapter.setOnItemClickCallback(object : ListCarManufacturerAdapter.OnItemClickCallback {
            override fun onItemClicked(data: String) {
                originalCatalogManufacturers.firstOrNull { it.name == data }?.let { openCatalogSelection(it.id) }
            }
            override fun onItemDeleted(data: String) = Unit
        })
        binding.rvListCarBrands.adapter = manufacturerAdapter

        val openSearch = View.OnClickListener {
            startActivity(Intent(this, SearchCarActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
        binding.layoutSearchBar.setOnClickListener(openSearch)
        binding.searchBar.setOnClickListener(openSearch)
        binding.profileBanner.setOnClickListener { startActivity(Intent(this, ProfileActivity::class.java)) }
        binding.expandSedan.setOnClickListener { openCatalogSelection(vehicleType = "sedan") }
        binding.expandSuv.setOnClickListener { openCatalogSelection() }
        binding.retryButton.setOnClickListener { catalogViewModel.search(CarCatalogFilter(), debounce = false) }

        catalogViewModel.user.observe(this) { user ->
            binding.userName.text = user.name?.takeIf(String::isNotBlank) ?: "Selamat datang"
            if (user.id != avatarOwner) {
                avatarOwner = user.id
                avatarPath = null
                avatarRequest?.cancel()
                binding.profileImage.setImageResource(com.ppm.selat.core.R.drawable.temp_pp)
            }
            val path = avatarRequestGate.update(user.id, user.photoUrl)?.path
            if (path == null) {
                avatarRequest?.cancel()
                avatarPath = null
                binding.profileImage.setImageResource(com.ppm.selat.core.R.drawable.temp_pp)
                return@observe
            }
            val ownerId = user.id ?: return@observe
            if (avatarPath == path) return@observe
            if (avatarPath != null) binding.profileImage.setImageResource(com.ppm.selat.core.R.drawable.temp_pp)
            avatarRequest?.cancel()
            val token = avatarRequestGate.beginRequest(ownerId, path) ?: return@observe
            avatarRequest = lifecycleScope.launch {
                catalogViewModel.downloadAvatar().collect { state ->
                    val latest = catalogViewModel.user.value
                    if (state is Resource.Success && latest != null && avatarRequestGate.isCurrent(token, latest.id, latest.photoUrl) && avatarOwner == ownerId) {
                        state.data?.let { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bitmap ->
                            binding.profileImage.setImageBitmap(bitmap)
                            avatarPath = path
                        } }
                    }
                }
            }
        }
        catalogViewModel.authentication.observe(this) { state ->
            when (sessionNavigationPolicy.next(state ?: return@observe, supabaseMode = true)) {
                SessionDestination.HOME, null -> Unit
                SessionDestination.PASSWORD_RECOVERY -> {
                    startActivity(Intent(this, SupabaseAccountActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                    finish()
                }
                SessionDestination.LOGIN -> {
                    startActivity(Intent(this, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                    finish()
                }
                SessionDestination.ONBOARD -> Unit
            }
        }
        catalogViewModel.manufacturers.observe(this) { state ->
            if (state is Resource.Success) {
                originalCatalogManufacturers = state.data.orEmpty()
                manufacturerAdapter.submit(originalCatalogManufacturers.map { it.name })
            }
        }
        catalogViewModel.cars.observe(this) { state ->
            when (state) {
                is Resource.Loading -> {
                    binding.loadSedanCar.visibility = if (originalCatalogCars.isEmpty()) View.VISIBLE else View.GONE
                    binding.loadSuvCar.visibility = View.GONE
                    binding.errorMessage.visibility = View.GONE
                }
                is Resource.Success -> {
                    binding.loadSedanCar.visibility = View.GONE
                    binding.loadSuvCar.visibility = View.GONE
                    binding.errorMessage.visibility = View.GONE
                    originalCatalogCars = state.data?.items.orEmpty()
                    val sedans = originalCatalogCars.filter { it.vehicleType == "sedan" }
                    val others = originalCatalogCars.filterNot { it.vehicleType == "sedan" }
                    val otherTypes = others.map { it.vehicleType }.distinct().sorted()
                    binding.suvText.text = otherTypes.joinToString(" · ") { it.replaceFirstChar(Char::uppercase) }
                    originalSedanAdapter.submit(sedans)
                    originalOtherAdapter.submit(others)
                    binding.sedanText.visibility = if (sedans.isEmpty()) View.GONE else View.VISIBLE
                    binding.expandSedan.visibility = if (sedans.isEmpty()) View.GONE else View.VISIBLE
                    binding.rvListSedan.visibility = if (sedans.isEmpty()) View.GONE else View.VISIBLE
                    binding.suvText.visibility = if (others.isEmpty()) View.GONE else View.VISIBLE
                    binding.expandSuv.visibility = if (others.isEmpty()) View.GONE else View.VISIBLE
                    binding.rvListSuv.visibility = if (others.isEmpty()) View.GONE else View.VISIBLE
                    binding.suvText.updateLayoutParams<ConstraintLayout.LayoutParams> {
                        topToBottom = if (sedans.isEmpty()) binding.rvListCarBrands.id else binding.rvListSedan.id
                    }
                }
                is Resource.Error -> {
                    binding.loadSedanCar.visibility = View.GONE
                    binding.loadSuvCar.visibility = View.GONE
                    binding.sedanText.visibility = View.GONE
                    binding.suvText.visibility = View.GONE
                    binding.expandSedan.visibility = View.GONE
                    binding.expandSuv.visibility = View.GONE
                    binding.rvListSedan.visibility = View.GONE
                    binding.rvListSuv.visibility = View.GONE
                    binding.errorMessage.visibility = View.VISIBLE
                }
            }
        }
        catalogViewModel.loadManufacturers()
        catalogViewModel.search(CarCatalogFilter(), debounce = false)
    }

    private fun openCatalogDetail(item: CarCatalogItem) {
        startActivity(Intent(this, DetailCarActivity::class.java).putExtra(DetailCarActivity.EXTRA_CAR_ID, item.id))
    }

    override fun onDestroy() {
        avatarRequest?.cancel()
        avatarRequestGate.invalidate()
        super.onDestroy()
    }

    private fun openCatalogSelection(manufacturerId: String? = null, vehicleType: String? = null) {
        val intent = Intent(this, PickCarActivity::class.java)
        manufacturerId?.let { intent.putExtra(PickCarActivity.EXTRA_MANUFACTURER_ID, it) }
        vehicleType?.let { intent.putExtra(PickCarActivity.EXTRA_VEHICLE_TYPE, it) }
        startActivity(intent)
    }

    private fun setUpProfile() {
        homeViewModel.userDataStream.observe(this) {
            binding.userName.text = it.name
            Glide.with(this)
                .load(it.photoUrl)
                .diskCacheStrategy(DiskCacheStrategy.ALL)
                .into(binding.profileImage)
        }
    }

    private fun setUpAdapterInit() {
        val linearLayoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvListCarBrands.layoutManager = linearLayoutManager
        binding.rvListCarBrands.setHasFixedSize(true)

        val listBrands = arrayListOf(
            "Toyota",
            "Honda",
            "Suzuki",
            "Nissan",
            "Hyundai",
        )

        listCarManufacturerAdapter = ListCarManufacturerAdapter(listBrands)
        binding.rvListCarBrands.adapter = listCarManufacturerAdapter

        val sedanLayoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvListSedan.layoutManager = sedanLayoutManager
        binding.rvListSedan.setHasFixedSize(false)

        val suvLayoutManager =
            LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvListSuv.layoutManager = suvLayoutManager
        binding.rvListSuv.setHasFixedSize(false)


    }

    private fun setUpListener() {
        binding.layoutSearchBar.setOnClickListener {
            val intent = Intent(
                this,
                SearchCarActivity::class.java
            ).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            startActivity(intent)
        }

        binding.searchBar.setOnClickListener {
            val intent = Intent(
                this,
                SearchCarActivity::class.java
            ).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
            startActivity(intent)
        }

        binding.profileBanner.setOnClickListener {
            val intent = Intent(this, ProfileActivity::class.java)
            startActivity(intent)
        }

        listCarManufacturerAdapter.setOnItemClickCallback(object :
            ListCarManufacturerAdapter.OnItemClickCallback {
            override fun onItemClicked(data: String) {
                val intent = Intent(this@HomeActivity, PickCarActivity::class.java)
                intent.putExtra(convertStringToManufacturer(data))
                intent.putExtra(TypeCar.ALL)
                startActivity(intent)
            }

            override fun onItemDeleted(data: String) {
            }
        })

        binding.expandSedan.setOnClickListener {
            val intent = Intent(this@HomeActivity, PickCarActivity::class.java)
            intent.putExtra(Manufacturer.ALL)
            intent.putExtra(TypeCar.SEDAN)
            startActivity(intent)
        }

        binding.expandSuv.setOnClickListener {
            val intent = Intent(this@HomeActivity, PickCarActivity::class.java)
            intent.putExtra(Manufacturer.ALL)
            intent.putExtra(TypeCar.SUV)
            startActivity(intent)
        }

        binding.retryButton.setOnClickListener {
            getDataSedanSUV()
        }
    }

    private fun getDataSedanSUV() {
        if (isNetworkAvailable(this@HomeActivity)) {
            with(binding) {
                sedanText.visibility = View.VISIBLE
                suvText.visibility = View.VISIBLE
                expandSuv.visibility = View.VISIBLE
                expandSedan.visibility = View.VISIBLE
            }
            homeViewModel.getAllCars().observe(this) { result ->
                if (result != null) {
                    when (result) {
                        is Resource.Success -> {
                            val dataCar = result.data!!
                            sedanData.clear()
                            suvData.clear()

                            for (data in dataCar) {
                                if (data.typeCar == "SEDAN") {
                                    sedanData.add(data)
                                } else {
                                    suvData.add(data)
                                }
                            }
                            binding.suvText.updateLayoutParams<ConstraintLayout.LayoutParams> {
                                topToBottom = binding.rvListSedan.id
                                topMargin = 30
                            }

                            binding.errorMessage.visibility = View.GONE
                            if (sedanData.isEmpty()) {
                            } else {
                                listSedanAdapter = ListSedanAdapter(sedanData)
                                binding.rvListSedan.adapter = listSedanAdapter
                                binding.loadSedanCar.visibility = View.GONE
                                binding.rvListSedan.visibility = View.VISIBLE
                            }

                            if (suvData.isEmpty()) {
                                errorPage()
                            } else {
                                listSuvAdapter = ListSuvAdapter(suvData)
                                binding.rvListSuv.adapter = listSuvAdapter
                                binding.loadSuvCar.visibility = View.GONE
                                binding.rvListSuv.visibility = View.VISIBLE
                                setUpAdapterNext()
                            }
                        }
                        is Resource.Loading -> {
                            binding.rvListSedan.visibility = View.GONE
                            binding.rvListSuv.visibility = View.GONE
                            binding.errorMessage.visibility = View.GONE
                            binding.loadSedanCar.visibility = View.VISIBLE
                            binding.loadSuvCar.visibility = View.VISIBLE
                            binding.suvText.updateLayoutParams<ConstraintLayout.LayoutParams> {
                                topToBottom = binding.loadSedanCar.id
                                topMargin = 64
                            }
                        }
                        is Resource.Error -> {
                            errorPage()
                        }
                    }
                }
            }
        } else {
            errorPage()
        }
    }

    private fun errorPage() {
        with(binding) {
            sedanText.visibility = View.GONE
            suvText.visibility = View.GONE
            expandSuv.visibility = View.GONE
            expandSedan.visibility = View.GONE
            rvListSedan.visibility = View.GONE
            loadSedanCar.visibility = View.GONE
            loadSuvCar.visibility = View.GONE
            rvListSuv.visibility = View.GONE
            errorMessage.visibility = View.VISIBLE
        }
    }

    private fun setUpAdapterNext() {
        listSedanAdapter.setOnItemClickCallback(object : ListSedanAdapter.OnItemClickCallback {
            override fun onItemClicked(data: Car) {
                val intent = Intent(this@HomeActivity, DetailCarActivity::class.java)
                intent.putExtra("CAR_DATA", data.toNavigationData())
                startActivity(intent)
            }

            override fun onItemDeleted(data: Car) {
            }
        })

        listSuvAdapter.setOnItemClickCallback(object : ListSuvAdapter.OnItemClickCallback {
            override fun onItemClicked(data: Car) {
                val intent = Intent(this@HomeActivity, DetailCarActivity::class.java)
                intent.putExtra("CAR_DATA", data.toNavigationData())
                startActivity(intent)
            }

            override fun onItemDeleted(data: Car) {
            }
        })
    }

    private fun setUpAnimation() {
        val search =
            ObjectAnimator.ofFloat(binding.layoutSearchBar, View.ALPHA, 1F).setDuration(100)
        val profileBanner =
            ObjectAnimator.ofFloat(binding.profileBanner, View.ALPHA, 1F).setDuration(100)
        val rvListCarBrands =
            ObjectAnimator.ofFloat(binding.rvListCarBrands, View.ALPHA, 1F).setDuration(100)
        val sedanText = ObjectAnimator.ofFloat(binding.sedanText, View.ALPHA, 1F).setDuration(100)
        val suvText = ObjectAnimator.ofFloat(binding.suvText, View.ALPHA, 1F).setDuration(100)
        val expandSedan =
            ObjectAnimator.ofFloat(binding.expandSedan, View.ALPHA, 1F).setDuration(100)
        val expandSuv = ObjectAnimator.ofFloat(binding.expandSuv, View.ALPHA, 1F).setDuration(100)
        val rvListSedan =
            ObjectAnimator.ofFloat(binding.rvListSedan, View.ALPHA, 1F).setDuration(100)
        val rvListSuv = ObjectAnimator.ofFloat(binding.rvListSuv, View.ALPHA, 1F).setDuration(100)
        val loadSuv = ObjectAnimator.ofFloat(binding.loadSuvCar, View.ALPHA, 1F).setDuration(100)
        val loadSedan =
            ObjectAnimator.ofFloat(binding.loadSedanCar, View.ALPHA, 1F).setDuration(100)
        val errorLayout =
            ObjectAnimator.ofFloat(binding.errorMessage, View.ALPHA, 1F).setDuration(100)

        val together = AnimatorSet().apply {
            playTogether(sedanText, expandSedan)
        }

        val togetherSecond = AnimatorSet().apply {
            playTogether(suvText, expandSuv)
        }

        val loadSedanTogether = AnimatorSet().apply {
            playTogether(rvListSedan, loadSedan, errorLayout)
        }

        val loadSuvTogether = AnimatorSet().apply {
            playTogether(rvListSuv, loadSuv)
        }

        AnimatorSet().apply {
            playSequentially(
                search,
                profileBanner,
                rvListCarBrands,
                together,
                loadSedanTogether,
                togetherSecond,
                loadSuvTogether,
            )
            start()
        }
    }
}
