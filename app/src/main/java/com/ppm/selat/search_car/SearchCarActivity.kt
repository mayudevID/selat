package com.ppm.selat.search_car

import com.ppm.selat.SelatActivity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.widget.doOnTextChanged
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.domain.model.Car
import com.ppm.selat.navigation.toNavigationData
import com.ppm.selat.core.ui.pick_car.ListAvailableCarAdapter
import com.ppm.selat.databinding.ActivitySearchCarBinding
import com.ppm.selat.detail_car.DetailCarActivity
import com.ppm.selat.home.CatalogHomeViewModel
import com.ppm.selat.core.domain.model.CarCatalogFilter
import com.ppm.selat.core.domain.result.Resource as CatalogResource
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.util.*
import kotlin.collections.ArrayList

class SearchCarActivity : SelatActivity() {

    private val searchCarViewModel: SearchCarViewModel by viewModel()
    private val catalogViewModel: CatalogHomeViewModel by viewModel()
    private lateinit var binding: ActivitySearchCarBinding
    private lateinit var listAvailableCarAdapter: ListAvailableCarAdapter
    private var carDataList: ArrayList<Car> = ArrayList()
    private var searchJob: Job? = null
    private lateinit var catalogAdapter: CatalogSearchAdapter
    private var catalogItemCount = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySearchCarBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.hide()

        if (com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED) {
            setUpSupabaseSearch()
            return
        }

        setEmpty()
        setUpAdapter()
        setUpListener()
        initFocus()

        //BackSystemPressed
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                backFromPage()
            }
        })
    }

    private fun setUpSupabaseSearch() {
        binding.rvListAvailableCarSearch.layoutManager = LinearLayoutManager(this)
        catalogAdapter = CatalogSearchAdapter { item ->
            startActivity(Intent(this, DetailCarActivity::class.java).putExtra(DetailCarActivity.EXTRA_CAR_ID, item.id))
        }
        binding.rvListAvailableCarSearch.adapter = catalogAdapter
        binding.rvListAvailableCarSearch.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(view: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && view.canScrollVertically(1).not()) catalogViewModel.loadMore()
            }
        })
        binding.backButton.setOnClickListener { backFromPage() }
        binding.searchBarT.doOnTextChanged { text, _, _, _ ->
            val query = text?.toString().orEmpty()
            searchJob?.cancel()
            if (query.isBlank()) {
                catalogViewModel.clearResults()
                setEmpty()
            } else {
                catalogItemCount = 0
                catalogAdapter.submit(emptyList())
                binding.dataSearchInit.visibility = View.GONE
                binding.rvListAvailableCarSearch.visibility = View.GONE
                binding.dataSearchLoading.visibility = View.VISIBLE
                catalogViewModel.search(CarCatalogFilter(query = query))
            }
        }
        catalogViewModel.cars.observe(this) { state ->
            when (state) {
                is CatalogResource.Loading -> {
                    if (catalogItemCount == 0) {
                        binding.dataSearchInit.visibility = View.GONE
                        binding.rvListAvailableCarSearch.visibility = View.GONE
                        binding.dataSearchLoading.visibility = View.VISIBLE
                    }
                }
                is CatalogResource.Success -> {
                    if (binding.searchBarT.text.isNullOrBlank()) {
                        catalogItemCount = 0
                        catalogAdapter.submit(emptyList())
                        setEmpty()
                        return@observe
                    }
                    val cars = state.data?.items.orEmpty()
                    catalogItemCount = cars.size
                    binding.dataSearchLoading.visibility = View.GONE
                    if (cars.isEmpty()) {
                        showCatalogMessage("Tidak ada kendaraan yang cocok.")
                    } else {
                        binding.dataSearchInit.visibility = View.GONE
                        binding.rvListAvailableCarSearch.visibility = View.VISIBLE
                        catalogAdapter.submit(cars)
                    }
                }
                is CatalogResource.Error -> {
                    binding.dataSearchLoading.visibility = View.GONE
                    showCatalogMessage(state.message ?: "Pencarian belum dapat dimuat.")
                }
            }
        }
        catalogViewModel.paginationError.observe(this) { message ->
            if (message != null) {
                binding.paginationFooter.text = "$message · Ketuk untuk mencoba kembali"
                binding.paginationFooter.visibility = View.VISIBLE
                binding.paginationFooter.setOnClickListener { catalogViewModel.retryLoadMore() }
            } else {
                binding.paginationFooter.visibility = View.GONE
                binding.paginationFooter.setOnClickListener(null)
            }
        }
        catalogViewModel.paginationLoading.observe(this) { loading ->
            if (loading) {
                binding.paginationFooter.text = "Memuat kendaraan berikutnya..."
                binding.paginationFooter.visibility = View.VISIBLE
                binding.paginationFooter.setOnClickListener(null)
            }
        }
        setEmpty()
        initFocus()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = backFromPage()
        })
    }

    private fun showCatalogMessage(message: String) {
        binding.rvListAvailableCarSearch.visibility = View.GONE
        binding.dataSearchInit.visibility = View.VISIBLE
        binding.dataSearchInit.findViewById<TextView>(com.ppm.selat.R.id.catalog_search_message)?.text = message
    }

    private fun initFocus() {
        val imm =
            getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        Handler(Looper.getMainLooper()).postDelayed({
            binding.searchBarT.requestFocus();
            imm.showSoftInput(binding.searchBarT, 0);
        }, 100)
    }

    private fun setUpAdapter() {
        listAvailableCarAdapter = ListAvailableCarAdapter(carDataList)
        binding.rvListAvailableCarSearch.layoutManager = LinearLayoutManager(this)
        binding.rvListAvailableCarSearch.setHasFixedSize(false)
        binding.rvListAvailableCarSearch.adapter = listAvailableCarAdapter
    }

    private fun setUpListener() {
        binding.backButton.setOnClickListener {
            backFromPage()
        }

        listAvailableCarAdapter.setOnItemClickCallback(object :
            ListAvailableCarAdapter.OnItemClickCallback {
            override fun onItemClicked(data: Car) {
                val intent = Intent(this@SearchCarActivity, DetailCarActivity::class.java)
                intent.putExtra("CAR_DATA", data.toNavigationData())
                startActivity(intent)
            }

            override fun onItemDeleted(data: Car) {

            }
        })

        binding.searchBarT.doOnTextChanged { text, _, _, _ ->
            val valTemp = text.toString().trim()
            if (valTemp.isEmpty() || valTemp == "") {
                searchJob?.cancel()
                carDataList.clear()
                setEmpty()
            } else {
                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    delay(300)
                    getData(valTemp)
                }
            }
        }
    }

    private fun setEmpty() {
        binding.rvListAvailableCarSearch.visibility = View.GONE
        binding.dataSearchLoading.visibility = View.GONE
        binding.dataSearchInit.visibility = View.VISIBLE
    }

    private fun getData(valTemp: String) {
        searchCarViewModel.getDataBySearch(capitalize(valTemp)!!).observe(this) { result ->
            if (result != null) {
                when (result) {
                    is Resource.Loading -> {
                        binding.dataSearchInit.visibility = View.GONE
                        binding.rvListAvailableCarSearch.visibility = View.GONE
                        binding.dataSearchLoading.visibility = View.VISIBLE
                    }
                    is Resource.Success -> {
                        carDataList.clear()
                        carDataList = ArrayList(result.data!!)
                        listAvailableCarAdapter.refreshList(carDataList)
                        binding.dataSearchLoading.visibility = View.GONE
                        binding.dataSearchInit.visibility = View.GONE
                        binding.rvListAvailableCarSearch.visibility = View.VISIBLE
                    }
                    is Resource.Error -> {

                    }
                }
            }
        }
    }

    private fun backFromPage() {
        window.setWindowAnimations(0);
        finish()
    }

    private fun capitalize(str: String): String? {
        return str.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() }
    }
}
