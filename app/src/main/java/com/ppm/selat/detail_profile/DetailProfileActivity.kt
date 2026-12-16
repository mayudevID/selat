package com.ppm.selat.detail_profile

import com.ppm.selat.SelatActivity

import android.content.Intent
import android.os.Bundle
import androidx.lifecycle.lifecycleScope
import com.ppm.selat.core.utils.TypeDataEdit
import com.ppm.selat.core.utils.putExtra
import com.ppm.selat.databinding.ActivityDetailProfileBinding
import com.ppm.selat.edit_profile.EditAddressActivity
import com.ppm.selat.edit_profile.EditProfileActivity
import com.ppm.selat.auth.login.LoginActivity
import com.ppm.selat.core.domain.model.AuthenticationState
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.util.Locale

class DetailProfileActivity : SelatActivity() {

    private val detailProfileViewModel: DetailProfileViewModel by viewModel()
    private lateinit var binding: ActivityDetailProfileBinding
    private var profileLoadStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityDetailProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.hide()

        if (com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED) {
            detailProfileViewModel.authenticationState().observe(this) { state ->
                when (state) {
                    is AuthenticationState.Authenticated -> loadProfileOnce()
                    AuthenticationState.Initializing, null -> Unit
                    AuthenticationState.PasswordRecovery -> {
                        startActivity(Intent(this, com.ppm.selat.migration.SupabaseAccountActivity::class.java))
                        finish()
                    }
                    else -> {
                        startActivity(Intent(this, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                        finish()
                    }
                }
            }
        }

        if (!com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED) loadProfileOnce()
        setUpListener()
    }

    private fun loadProfileOnce() {
        if (profileLoadStarted) return
        profileLoadStarted = true
        setUpData()
    }

    private fun setUpData() {
        lifecycleScope.launch {
            detailProfileViewModel.getDataStream().collect {
                    data ->
                binding.namaLengkapData.text = data.name
                binding.ttlData.text = data.birthInformation?.display(Locale.getDefault()) ?: data.placeDateOfBirth
                binding.emailData.text = data.email
                binding.nomorTelponData.text = data.phone
                binding.pekerjaanData.text = data.job
                binding.alamatData.text = data.address
            }
        }
    }

    private fun setUpListener() {
        binding.backButtonTrans.setOnClickListener {
            finish()
        }

        binding.namaLengkapEdit.setOnClickListener {
            val intent = Intent(this@DetailProfileActivity, EditProfileActivity::class.java)
            intent.putExtra(TypeDataEdit.NAME)
            startActivity(intent)
        }

        binding.ttlEdit.setOnClickListener {
            val intent = Intent(this@DetailProfileActivity, EditProfileActivity::class.java)
            intent.putExtra(TypeDataEdit.PDOB)
            startActivity(intent)
        }

        binding.emailEdit.setOnClickListener {
            val intent = Intent(this@DetailProfileActivity, EditProfileActivity::class.java)
            intent.putExtra(TypeDataEdit.EMAIL)
            startActivity(intent)
        }

        binding.nomorTelponEdit.setOnClickListener {
            val intent = Intent(this@DetailProfileActivity, EditProfileActivity::class.java)
            intent.putExtra(TypeDataEdit.PHONE)
            startActivity(intent)
        }

        binding.pekerjaanEdit.setOnClickListener {
            val intent = Intent(this@DetailProfileActivity, EditProfileActivity::class.java)
            intent.putExtra(TypeDataEdit.JOB)
            startActivity(intent)
        }

        binding.alamatEdit.setOnClickListener {
            val intent = Intent(this@DetailProfileActivity, EditAddressActivity::class.java)
            intent.putExtra(TypeDataEdit.ADDRESS)
            startActivity(intent)
        }
    }
}
