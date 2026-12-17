package com.ppm.selat.transaction

import com.ppm.selat.SelatActivity

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ppm.selat.BuildConfig
import com.ppm.selat.booking.BookingActivity
import com.ppm.selat.booking.BookingHistoryAdapter
import com.ppm.selat.booking.BookingScreen
import com.ppm.selat.booking.BookingViewModel
import com.ppm.selat.booking.bookingSessionAllowed
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import androidx.recyclerview.widget.LinearLayoutManager
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.domain.model.OrderData
import com.ppm.selat.navigation.toNavigationData
import com.ppm.selat.core.ui.transaction.ListTransactionAdapter
import com.ppm.selat.core.utils.isNetworkAvailable
import com.ppm.selat.databinding.ActivityTransactionBinding
import com.ppm.selat.payment.PaymentActivity
import com.ppm.selat.proof_booking.ProofBookingActivity
import com.ppm.selat.startLoadingDialog
import com.ppm.selat.widget.onSnackError
import org.koin.androidx.viewmodel.ext.android.viewModel

class TransactionActivity : SelatActivity() {

    private val transactionViewModel: TransactionViewModel by viewModel()
    private val bookingViewModel: BookingViewModel by viewModel()
    private lateinit var binding: ActivityTransactionBinding
    private lateinit var listTransactionAdapter: ListTransactionAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTransactionBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.hide()
        if (BuildConfig.SUPABASE_AUTH_ENABLED) {
            setUpBookingHistory()
            return
        }

        binding.errorMessageLoadTransaction.visibility = View.GONE
        binding.rvTransaction.visibility = View.GONE
        binding.emptyTransaction.visibility = View.GONE

        binding.rvTransaction.layoutManager = LinearLayoutManager(this)
        binding.rvTransaction.setHasFixedSize(true)

        setUpListener()
        loadData()
    }

    private fun setUpBookingHistory() {
        binding.transactionTitle.text = "Riwayat pemesanan"
        binding.emptyTransaction.text = "Belum ada pemesanan"
        binding.backButtonTransaction.setOnClickListener { finish() }
        binding.retryTransactionButton.setOnClickListener { bookingViewModel.refreshHistory() }
        binding.bookingHistoryRefresh.setOnClickListener { bookingViewModel.refreshHistory() }
        binding.bookingHistoryMore.setOnClickListener { bookingViewModel.nextHistory() }
        val adapter = BookingHistoryAdapter { id ->
            val state = bookingViewModel.state.value
            if (state.owner != null && !state.sessionChanged) {
                startActivity(Intent(this, BookingActivity::class.java).putExtra(BookingActivity.EXTRA_BOOKING_ID, id))
            }
        }
        binding.rvTransaction.layoutManager = LinearLayoutManager(this)
        binding.rvTransaction.adapter = adapter
        binding.errorMessageLoadTransaction.visibility = View.GONE
        binding.emptyTransaction.visibility = View.GONE
        binding.rvTransaction.visibility = View.GONE
        bookingViewModel.open(BookingScreen.History)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                bookingViewModel.foregroundStarted()
                try {
                    launch {
                        bookingViewModel.state.collect { state ->
                            if (!bookingSessionAllowed(state)) {
                                adapter.submitList(emptyList())
                                binding.rvTransaction.visibility = View.GONE
                                binding.bookingHistoryFooter.visibility = View.GONE
                                return@collect
                            }
                            adapter.submitList(state.records)
                            val hasRows = state.records.isNotEmpty()
                            binding.rvTransaction.visibility = if (hasRows) View.VISIBLE else View.GONE
                            binding.loadTransaction.visibility = if (state.busy && !hasRows) View.VISIBLE else View.GONE
                            binding.emptyTransaction.visibility = if (!state.busy && state.historyLoaded && !hasRows && state.message == null) View.VISIBLE else View.GONE
                            binding.errorMessageLoadTransaction.visibility = if (!state.busy && !hasRows && state.message != null) View.VISIBLE else View.GONE
                            binding.transactionErrorText.text = state.message.orEmpty()
                            binding.bookingHistoryFooter.visibility = if (hasRows || state.historyLoaded) View.VISIBLE else View.GONE
                            val message = if (state.busy) "Memuat..." else listOfNotNull(state.message,
                                state.lifecycleError?.let { "Sinkronisasi status: $it" }).joinToString("\n")
                            binding.bookingHistoryMessage.text = message
                            binding.bookingHistoryMessage.visibility = if (message.isNotBlank()) View.VISIBLE else View.GONE
                            binding.bookingHistoryMore.visibility = if (state.nextOffset != null) View.VISIBLE else View.GONE
                            binding.bookingHistoryMore.isEnabled = !state.busy
                            binding.bookingHistoryRefresh.isEnabled = !state.busy
                        }
                    }
                    while (isActive) {
                        bookingViewModel.tickLifecycle()
                        delay(1_000)
                    }
                } finally {
                    bookingViewModel.foregroundStopped()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (BuildConfig.SUPABASE_AUTH_ENABLED && bookingViewModel.state.value.historyLoaded) {
            bookingViewModel.refreshHistory()
        }
    }

    private fun setUpListener() {
        binding.backButtonTransaction.setOnClickListener {
            finish()
        }

        binding.retryTransactionButton.setOnClickListener {
            loadData()
        }
    }

    private fun loadData() {
        transactionViewModel.getHistoryOrder().observe(this) {
            result ->
            if (result != null) {
                when (result) {
                    is Resource.Loading -> {
                        binding.errorMessageLoadTransaction.visibility = View.GONE
                        binding.rvTransaction.visibility = View.GONE
                        binding.emptyTransaction.visibility = View.GONE
                        binding.loadTransaction.visibility = View.VISIBLE
                    }
                    is Resource.Success -> {
                        val listData = result.data!!
                        if (listData.isEmpty()) {
                            binding.loadTransaction.visibility = View.GONE
                            binding.emptyTransaction.visibility = View.VISIBLE
                        } else {
                            listTransactionAdapter = ListTransactionAdapter(ArrayList(listData))
                            binding.rvTransaction.adapter = listTransactionAdapter
                            binding.loadTransaction.visibility = View.GONE
                            binding.rvTransaction.visibility = View.VISIBLE

                            listTransactionAdapter.setOnItemClickCallback(object : ListTransactionAdapter.OnItemClickCallback {
                                override fun onItemCheckedClicked(data: OrderData) {
                                    val intent = Intent(this@TransactionActivity, ProofBookingActivity::class.java)
                                    intent.putExtra("ORDER_DATA", data.toNavigationData())
                                    startActivity(intent)
                                }

                                override fun onItemRentClicked(data: OrderData) {
                                    getDataToRentAgain(data.idCar)
                                }
                            })
                        }
                    }
                    is Resource.Error -> {
                        binding.rvTransaction.visibility = View.GONE
                        binding.emptyTransaction.visibility = View.GONE
                        binding.loadTransaction.visibility = View.GONE
                        binding.errorMessageLoadTransaction.visibility = View.VISIBLE
                    }
                }
            }
        }
    }

    private fun getDataToRentAgain(idCar: String) {
        if (isNetworkAvailable(this@TransactionActivity)) {
            val dialog = startLoadingDialog("Sedang mengambil data mobil...", this@TransactionActivity)
            transactionViewModel.getSingleCarData(idCar).observe(this) {
                    result ->
                if (result != null) {
                    when (result) {
                        is Resource.Loading -> {
                        }
                        is Resource.Success -> {
                            dialog.dismiss()
                            finish()
                            val intent = Intent(this@TransactionActivity, PaymentActivity::class.java)
                            intent.putExtra("CAR_DATA", result.data!!.toNavigationData())
                            startActivity(intent)
                        }
                        is Resource.Error -> {
                            dialog.dismiss()
                            onSnackError(result.message.toString(), binding.root, this@TransactionActivity)
                        }
                    }
                }
            }
        } else {
            onSnackError("Tidak dapat terhubung ke internet", binding.root, this@TransactionActivity)
        }
    }
}
