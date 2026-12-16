package com.ppm.selat.change_password

import com.ppm.selat.SelatActivity

import android.os.Bundle
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ppm.selat.databinding.ActivityChangePasswordBinding
import com.ppm.selat.widget.onSnackError
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel

class ChangePasswordActivity : SelatActivity() {

    private val changePasswordViewModel: ChangePasswordViewModel by viewModel()
    private lateinit var binding: ActivityChangePasswordBinding
    private var successHandled = false
    private var lastShownError: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityChangePasswordBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.hide()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                changePasswordViewModel.uiState.collect { state ->
                    binding.buttonSendEmail.isEnabled = state.canSubmit
                    binding.buttonSendEmail.alpha = if (state.canSubmit) 1f else 0.4f
                    state.error?.takeIf { it != lastShownError }?.let {
                        lastShownError = it
                        onSnackError(it, binding.root, applicationContext)
                    }
                    if (state.error == null) lastShownError = null
                    if (state.requestSent && !successHandled) {
                        successHandled = true
                        Toast.makeText(
                            this@ChangePasswordActivity,
                            "Email konfirmasi untuk reset password telah terkirim. Silakan cek kotak masuk atau spam lebih lanjut",
                            Toast.LENGTH_LONG
                        ).show()
                        finish()
                    }
                }
            }
        }
        setUpListener()
    }

    private fun setUpListener() {
        binding.backButtonChangePassword.setOnClickListener {
            finish()
        }

        binding.buttonSendEmail.setOnClickListener {
            changePasswordViewModel.submit()
        }
    }
}
