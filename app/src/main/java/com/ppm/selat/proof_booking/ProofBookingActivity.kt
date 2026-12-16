package com.ppm.selat.proof_booking

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.ppm.selat.SelatActivity
import com.ppm.selat.core.domain.model.OrderData
import com.ppm.selat.core.domain.model.UserData
import com.ppm.selat.databinding.ActivityProofBookingBinding
import com.ppm.selat.navigation.requireOrderData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.io.IOException
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols

class ProofBookingActivity : SelatActivity() {
    private val proofBookingViewModel: ProofBookingViewModel by viewModel()
    private lateinit var binding: ActivityProofBookingBinding
    private lateinit var orderData: OrderData
    private lateinit var fileName: String
    private var invoiceBitmap: Bitmap? = null

    private val pdfDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val bitmap = invoiceBitmap
        if (uri != null && bitmap != null) exportPdf(uri, bitmap)
        else invoiceBitmap?.recycle().also { invoiceBitmap = null }
    }

    private val imageDocumentLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("image/jpeg")
    ) { uri ->
        val bitmap = invoiceBitmap
        if (uri != null && bitmap != null) exportImage(uri, bitmap)
        else invoiceBitmap?.recycle().also { invoiceBitmap = null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (blockLegacyCatalogFlow()) return
        binding = ActivityProofBookingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.hide()

        orderData = intent.requireOrderData()
        fileName = "invoice_selat_${orderData.id.replace(Regex("[^A-Za-z0-9_-]"), "_")}"
        setInvoice()
        setUpListener()
    }

    private fun setInvoice() {
        val paymentParts = orderData.paymentTypeName.split(" ++ ", limit = 2)
        val methodName = paymentParts.getOrElse(0) { "" }
        val method = paymentParts.getOrElse(1) { "" }
        val currency = DecimalFormat.getCurrencyInstance() as DecimalFormat
        val symbols = DecimalFormatSymbols().apply {
            currencySymbol = "Rp"
            monetaryDecimalSeparator = ','
            groupingSeparator = '.'
        }
        currency.decimalFormatSymbols = symbols
        val userData: UserData = proofBookingViewModel.getUser.value

        binding.userName.text = listOfNotNull(userData.name, userData.email).joinToString("\n")
        binding.invoiceNo.text = "Invoice/Order No: ${orderData.id}"
        binding.dateOrder.text = "Date Order: ${orderData.dateOrder}"
        binding.numberValuePrice.text = orderData.paymentNumber
        binding.jnsPembayaran.text = if (method.isBlank()) methodName else "$method ($methodName)"
        binding.brandManufacturerTarget.text = "${orderData.manufacturer} - ${orderData.brand}"
        binding.priceTarget.text = currency.format(orderData.price)
        binding.rentDaysTargetInvoice.text = "${orderData.rentDays} hari"
        binding.totalPrice.text = currency.format(orderData.rentDays.toLong() * orderData.price)
    }

    private fun setUpListener() {
        val currency = DecimalFormat.getCurrencyInstance() as DecimalFormat
        val symbols = DecimalFormatSymbols().apply {
            currencySymbol = ""
            monetaryDecimalSeparator = ','
            groupingSeparator = '.'
        }
        currency.decimalFormatSymbols = symbols
        val total = currency.format(orderData.rentDays.toLong() * orderData.price).substringBefore(',')
        val paymentParts = orderData.paymentTypeName.split(" ++ ", limit = 2)
        with(binding) {
            backButtonBp.setOnClickListener { finish() }
            buttonSaveInvoice.setOnClickListener {
                if (invoiceDetail.width <= 0 || invoiceDetail.height <= 0) {
                    showExportError()
                    return@setOnClickListener
                }
                invoiceBitmap = renderView(invoiceDetail)
                pdfDocumentLauncher.launch("$fileName.pdf")
            }
            tanggal.text = orderData.dateOrder
            orderNum.text = orderData.id
            brandTarget.text = orderData.brand
            manufacturerTarget.text = orderData.manufacturer
            rentDaysTarget.text = "${orderData.rentDays} Hari"
            priceTotalTarget.text = total
            priceTotalTarget2.text = total
            orderNumAccount.text = "Bayar Menggunakan\n${orderData.paymentNumber}\n${paymentParts.getOrElse(1) { "" }}\n(${paymentParts.first()})"
        }
    }

    private fun renderView(view: View): Bitmap = Bitmap.createBitmap(
        view.width, view.height, Bitmap.Config.ARGB_8888
    ).also { bitmap ->
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        view.draw(canvas)
    }

    private fun exportPdf(uri: Uri, bitmap: Bitmap) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val document = PdfDocument()
                    try {
                        val page = document.startPage(
                            PdfDocument.PageInfo.Builder(PDF_PAGE_WIDTH, PDF_PAGE_HEIGHT, 1).create()
                        )
                        val margin = 28f
                        val scale = minOf(
                            (PDF_PAGE_WIDTH - margin * 2) / bitmap.width,
                            (PDF_PAGE_HEIGHT - margin * 2) / bitmap.height
                        )
                        val width = bitmap.width * scale
                        val height = bitmap.height * scale
                        val left = (PDF_PAGE_WIDTH - width) / 2f
                        page.canvas.drawBitmap(bitmap, null, android.graphics.RectF(left, margin, left + width, margin + height), null)
                        document.finishPage(page)
                        val output = contentResolver.openOutputStream(uri)
                            ?: throw IOException("Output stream is unavailable")
                        output.use(document::writeTo)
                    } finally {
                        document.close()
                    }
                }
                imageDocumentLauncher.launch("$fileName.jpg")
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                showExportError()
                bitmap.recycle()
                invoiceBitmap = null
            }
        }
    }

    private fun exportImage(uri: Uri, bitmap: Bitmap) {
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = contentResolver.openOutputStream(uri)
                        ?: throw IOException("Output stream is unavailable")
                    output.use {
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) {
                            throw IOException("Invoice image could not be encoded")
                        }
                    }
                }
                Toast.makeText(this@ProofBookingActivity, "Invoice PDF dan gambar berhasil disimpan", Toast.LENGTH_LONG).show()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                showExportError()
            } finally {
                bitmap.recycle()
                invoiceBitmap = null
            }
        }
    }

    private fun showExportError() {
        Toast.makeText(this, "Invoice gagal disimpan", Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        invoiceBitmap?.takeUnless(Bitmap::isRecycled)?.recycle()
        invoiceBitmap = null
        super.onDestroy()
    }

    private companion object {
        const val PDF_PAGE_WIDTH = 595
        const val PDF_PAGE_HEIGHT = 842
    }
}
