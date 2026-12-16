package com.ppm.selat.migration

import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.snackbar.Snackbar
import com.ppm.selat.SelatActivity
import com.ppm.selat.auth.login.LoginActivity
import com.ppm.selat.core.domain.model.TypeDataEdit
import com.ppm.selat.core.domain.model.ProfileUpdate
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.databinding.ActivitySupabaseAccountBinding
import com.ppm.selat.profile.ProfileViewModel
import com.ppm.selat.edit_profile.EmailChangePresentation
import org.koin.androidx.viewmodel.ext.android.viewModel

/** Isolated migration shell: Firebase catalog and transaction screens are intentionally unreachable. */
class SupabaseAccountActivity : SelatActivity() {
    private val viewModel: ProfileViewModel by viewModel()
    private lateinit var binding: ActivitySupabaseAccountBinding
    private var handledCallbackCode: String? = null
    private var loadedAvatarPath: String? = null
    private var profileOwnerId: String? = null
    private var callbackPending = false
    private var authenticationGateHandled = false
    private var redirectingToLogin = false
    private val photoPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@registerForActivityResult
        viewModel.photoFlow.value = uri
        binding.avatarButton.isEnabled = false
        viewModel.saveNewProfile().observe(this) { result ->
            when (result) {
                is Resource.Loading -> Unit
                is Resource.Success -> {
                    binding.avatarButton.isEnabled = true
                    loadedAvatarPath = null
                    loadAvatar()
                    Snackbar.make(binding.root, "Foto profil diperbarui", Snackbar.LENGTH_SHORT).show()
                }
                is Resource.Error -> {
                    binding.avatarButton.isEnabled = true
                    Snackbar.make(binding.root, result.message ?: "Upload foto gagal", Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySupabaseAccountBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.hide()

        viewModel.userDataStream.observe(this) { user ->
            if (user.id != profileOwnerId) {
                profileOwnerId = user.id
                loadedAvatarPath = null
                binding.avatarImage.setImageResource(com.ppm.selat.core.R.drawable.temp_pp)
            }
            if (user.id == null) return@observe
            val emailState = EmailChangePresentation.from(user)
            binding.emailText.text = emailState.verifiedEmail.orEmpty()
            binding.pendingEmailText.visibility = if (emailState.pendingMessage == null) android.view.View.GONE else android.view.View.VISIBLE
            binding.pendingEmailText.text = emailState.pendingMessage.orEmpty()
            if (!binding.emailInput.hasFocus()) binding.emailInput.setText(user.email.orEmpty())
            if (!binding.nameInput.hasFocus()) binding.nameInput.setText(user.name.orEmpty())
            if (!binding.phoneInput.hasFocus()) binding.phoneInput.setText(user.phone.orEmpty())
            if (!user.photoUrl.isNullOrBlank() && user.photoUrl != loadedAvatarPath) loadAvatar()
        }
        binding.avatarButton.setOnClickListener { photoPicker.launch("image/*") }
        binding.retryAvatarButton.setOnClickListener { loadAvatar(force = true) }
        binding.retryProfileButton.setOnClickListener {
            binding.retryProfileButton.isEnabled = false
            viewModel.retrieveProfile().observe(this) { result ->
                when (result) {
                    is Resource.Loading -> Unit
                    is Resource.Success -> binding.retryProfileButton.isEnabled = true
                    is Resource.Error -> {
                        binding.retryProfileButton.isEnabled = true
                        Snackbar.make(binding.root, result.message ?: "Profil belum dapat dimuat", Snackbar.LENGTH_LONG).show()
                    }
                }
            }
        }
        binding.saveButton.setOnClickListener { saveProfile() }
        binding.emailButton.setOnClickListener { updateEmail() }
        binding.passwordButton.setOnClickListener { updatePassword() }
        binding.logoutButton.setOnClickListener { signOut() }
        handleAuthCallback(intent)
        viewModel.authenticationState.observe(this) { state ->
            if (callbackPending || state == null || state == AuthenticationState.Initializing) return@observe
            when (state) {
                is AuthenticationState.Authenticated, AuthenticationState.PasswordRecovery -> {
                    authenticationGateHandled = true
                    redirectingToLogin = false
                    applyRecoveryMode(state == AuthenticationState.PasswordRecovery)
                }
                is AuthenticationState.SessionError -> {
                    if (!authenticationGateHandled) {
                        Snackbar.make(binding.root, "Sesi belum dapat dipulihkan. Periksa koneksi lalu coba lagi.", Snackbar.LENGTH_LONG).show()
                    }
                }
                else -> redirectToLogin()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthCallback(intent)
    }

    private fun handleAuthCallback(callbackIntent: Intent) {
        val uri = callbackIntent.data ?: return
        callbackIntent.data = null
        when (val callback = parseAuthCallback(uri.toString())) {
            is AuthCallback.PkceCode -> {
                if (callback.code == handledCallbackCode) return
                handledCallbackCode = callback.code
                callbackPending = true
                viewModel.processAuthCallback(callback.code, callback.recovery).observe(this) { result ->
                    when (result) {
                        is Resource.Loading -> Unit
                        is Resource.Success -> {
                            callbackPending = false
                            authenticationGateHandled = true
                            Snackbar.make(binding.root, "Email berhasil diverifikasi. Anda dapat memperbarui password jika diminta.", Snackbar.LENGTH_LONG).show()
                        }
                        is Resource.Error -> {
                            callbackPending = false
                            Snackbar.make(binding.root, "Tautan kedaluwarsa atau tidak valid. Minta tautan baru.", Snackbar.LENGTH_LONG).show()
                            redirectToLogin()
                        }
                    }
                }
            }
            AuthCallback.EmailChangeInformation -> {
                callbackPending = true
                viewModel.refreshAuthIdentity().observe(this) { result ->
                    when (result) {
                        is Resource.Loading -> Unit
                        is Resource.Success -> {
                            callbackPending = false
                            authenticationGateHandled = true
                            Snackbar.make(binding.root, "Konfirmasi diproses. Status email diperbarui dari server.", Snackbar.LENGTH_LONG).show()
                        }
                        is Resource.Error -> {
                            callbackPending = false
                            Snackbar.make(binding.root, "Konfirmasi diterima, tetapi status email belum dapat disinkronkan. Periksa koneksi lalu buka ulang akun.", Snackbar.LENGTH_LONG).show()
                        }
                    }
                }
            }
            is AuthCallback.Error -> {
                Snackbar.make(binding.root, "Tautan autentikasi kedaluwarsa atau tidak valid. Minta tautan baru.", Snackbar.LENGTH_LONG).show()
            }
            AuthCallback.Invalid -> {
                Snackbar.make(binding.root, "Tautan autentikasi tidak valid.", Snackbar.LENGTH_LONG).show()
            }
        }
    }

    private fun loadAvatar(force: Boolean = false) {
        val ownerId = viewModel.userDataStream.value?.id ?: return
        val path = viewModel.userDataStream.value?.photoUrl ?: return
        if (!force && path == loadedAvatarPath) return
        viewModel.downloadAvatar().observe(this) { result ->
            val current = viewModel.userDataStream.value
            if (result is Resource.Success && current?.id == ownerId && profileOwnerId == ownerId && current.photoUrl == path) {
                result.data?.let { bytes ->
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let {
                        binding.avatarImage.setImageBitmap(it)
                        loadedAvatarPath = path
                    }
                }
            }
        }
    }

    private fun saveProfile() {
        binding.saveButton.isEnabled = false
        viewModel.updateProfile(ProfileUpdate(binding.nameInput.text.toString(), binding.phoneInput.text.toString())).observe(this) { result ->
            when (result) {
                is Resource.Loading -> Unit
                is Resource.Success -> {
                    binding.saveButton.isEnabled = true
                    Snackbar.make(binding.root, "Profil tersimpan", Snackbar.LENGTH_SHORT).show()
                }
                is Resource.Error -> showFailure(result.message)
            }
        }
    }

    private fun applyRecoveryMode(recoveryOnly: Boolean) {
        val visibility = if (recoveryOnly) android.view.View.GONE else android.view.View.VISIBLE
        binding.avatarButton.visibility = visibility
        binding.retryAvatarButton.visibility = visibility
        binding.emailInput.visibility = visibility
        binding.emailButton.visibility = visibility
        binding.nameInput.visibility = visibility
        binding.phoneInput.visibility = visibility
        binding.saveButton.visibility = visibility
        binding.passwordInput.visibility = android.view.View.VISIBLE
        binding.confirmPasswordInput.visibility = android.view.View.VISIBLE
        binding.passwordButton.visibility = android.view.View.VISIBLE
        binding.logoutButton.visibility = android.view.View.VISIBLE
        if (recoveryOnly) {
            Snackbar.make(binding.root, "Tetapkan password baru untuk menyelesaikan pemulihan akun.", Snackbar.LENGTH_LONG).show()
        }
    }

    private fun showFailure(message: String?) {
        binding.saveButton.isEnabled = true
        Snackbar.make(binding.root, message ?: "Perubahan profil gagal", Snackbar.LENGTH_LONG).show()
    }

    private fun signOut() {
        binding.logoutButton.isEnabled = false
        viewModel.signOut().observe(this) { result ->
            when (result) {
                is Resource.Loading -> Unit
                is Resource.Success -> redirectToLogin()
                is Resource.Error -> {
                    binding.logoutButton.isEnabled = true
                    Snackbar.make(binding.root, result.message ?: "Keluar gagal", Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun redirectToLogin() {
        if (redirectingToLogin) return
        redirectingToLogin = true
        startActivity(Intent(this, LoginActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }

    private fun updatePassword() {
        val password = binding.passwordInput.text.toString()
        if (password.length < 8 || password != binding.confirmPasswordInput.text.toString()) {
            Snackbar.make(binding.root, "Password minimal 8 karakter dan harus cocok dengan konfirmasi.", Snackbar.LENGTH_LONG).show()
            return
        }
        binding.passwordButton.isEnabled = false
        viewModel.updatePassword(password).observe(this) { result ->
            when (result) {
                is Resource.Loading -> Unit
                is Resource.Success -> {
                    binding.passwordInput.text?.clear()
                    binding.confirmPasswordInput.text?.clear()
                    binding.passwordButton.isEnabled = true
                    Snackbar.make(binding.root, "Password berhasil diperbarui", Snackbar.LENGTH_LONG).show()
                }
                is Resource.Error -> {
                    binding.passwordButton.isEnabled = true
                    Snackbar.make(binding.root, result.message ?: "Password gagal diperbarui", Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun updateEmail() {
        val requestedEmail = binding.emailInput.text.toString().trim()
        if (requestedEmail.isBlank() || !android.util.Patterns.EMAIL_ADDRESS.matcher(requestedEmail).matches()) {
            Snackbar.make(binding.root, "Masukkan email yang valid.", Snackbar.LENGTH_LONG).show()
            return
        }
        binding.emailButton.isEnabled = false
        viewModel.updateProfile(TypeDataEdit.EMAIL, requestedEmail).observe(this) { result ->
            when (result) {
                is Resource.Loading -> Unit
                is Resource.Success -> {
                    binding.emailButton.isEnabled = true
                    Snackbar.make(binding.root, "Permintaan dikirim. Konfirmasi tautan dari alamat email lama dan alamat email baru untuk menyelesaikan perubahan.", Snackbar.LENGTH_LONG).show()
                }
                is Resource.Error -> {
                    binding.emailButton.isEnabled = true
                    Snackbar.make(binding.root, result.message ?: "Perubahan email gagal", Snackbar.LENGTH_LONG).show()
                }
            }
        }
    }
}
