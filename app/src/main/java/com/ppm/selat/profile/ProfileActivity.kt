package com.ppm.selat.profile

import com.ppm.selat.SelatActivity

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.canhub.cropper.CropImageContract
import com.canhub.cropper.CropImageView
import com.canhub.cropper.options
import com.ppm.selat.R
import com.ppm.selat.auth.login.LoginActivity
import com.ppm.selat.core.domain.result.Resource
import com.ppm.selat.core.utils.isNetworkAvailable
import com.ppm.selat.databinding.ActivityProfileBinding
import com.ppm.selat.detail_profile.DetailProfileActivity
import com.ppm.selat.payment_method.PaymentMethodActivity
import com.ppm.selat.privacy_policy.PrivacyPolicyActivity
import com.ppm.selat.security.SecurityActivity
import com.ppm.selat.startLoadingDialog
import com.ppm.selat.terms_conditions.TermsConditionsActivity
import com.ppm.selat.transaction.TransactionActivity
import com.ppm.selat.location_car.LocationCarActivity
import com.ppm.selat.change_password.ChangePasswordActivity
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.avatar.PrivateAvatarRequestGate
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import com.ppm.selat.core.domain.result.Resource as AvatarResource
import org.koin.androidx.viewmodel.ext.android.viewModel

class ProfileActivity : SelatActivity() {

    private val profileViewModel: ProfileViewModel by viewModel()
    private lateinit var binding: ActivityProfileBinding
    private var avatarRequest: Job? = null
    private var avatarOwner: String? = null
    private var avatarPath: String? = null
    private val avatarRequestGate = PrivateAvatarRequestGate()

    private val cropImage = registerForActivityResult(CropImageContract()) { result ->
        if (result.isSuccessful) {
            val uriContent = result.uriContent
            showPickDialog(uriContent!!)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {

        super.onCreate(savedInstanceState)
        binding = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.hide()

        if (com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED) {
            hideUnsupportedSupabaseEntries()
            profileViewModel.authenticationState.observe(this) { state ->
                when (state) {
                    is AuthenticationState.Authenticated, AuthenticationState.Initializing, null -> Unit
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
        } else if (blockLegacyCatalogFlow(com.ppm.selat.migration.SupabaseAccountActivity::class.java)) {
            return
        }

        setUpProfile()
        setUpListener()
    }

    private fun hideUnsupportedSupabaseEntries() {
        listOf(
            binding.freeUser,
            binding.border1,
        ).forEach { it.visibility = android.view.View.GONE }
        binding.keamananText.text = "Ubah kata sandi"
        binding.transaksiText.text = "Riwayat pemesanan"
        binding.pembayaranText.text = "Lokasi rental"
        binding.keamananButton.contentDescription = binding.keamananText.text
        binding.transaksiButton.contentDescription = binding.transaksiText.text
        binding.pembayaranButton.contentDescription = binding.pembayaranText.text
        binding.pembayaranIcon.setImageResource(R.drawable.ic_baseline_location_on_24)
    }

    private fun setUpProfile() {
        profileViewModel.userDataStream.observe(this) { user ->
            binding.userName.text = user.name
            if (!com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED) {
                Glide.with(this).load(user.photoUrl).diskCacheStrategy(DiskCacheStrategy.ALL)
                    .placeholder(com.ppm.selat.core.R.drawable.temp_pp)
                    .error(com.ppm.selat.core.R.drawable.temp_pp).into(binding.circleImageView)
                return@observe
            }
            if (avatarOwner != user.id) {
                avatarRequest?.cancel()
                avatarOwner = user.id
                avatarPath = null
                binding.circleImageView.setImageResource(com.ppm.selat.core.R.drawable.temp_pp)
            }
            val path = avatarRequestGate.update(user.id, user.photoUrl)?.path
            if (path == null) {
                avatarRequest?.cancel()
                avatarPath = null
                binding.circleImageView.setImageResource(com.ppm.selat.core.R.drawable.temp_pp)
                return@observe
            }
            val ownerId = user.id ?: return@observe
            if (avatarPath != path) {
                if (avatarPath != null) binding.circleImageView.setImageResource(com.ppm.selat.core.R.drawable.temp_pp)
                requestPrivateAvatar(ownerId, path)
            }
        }
        binding.circleImageView.setOnClickListener {
            val user = profileViewModel.userDataStream.value
            val path = user?.photoUrl?.takeIf(String::isNotBlank)
            val ownerId = user?.id
            if (com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED && ownerId != null && path != null) {
                avatarPath = null
                binding.circleImageView.setImageResource(com.ppm.selat.core.R.drawable.temp_pp)
                requestPrivateAvatar(ownerId, path)
            }
        }
    }

    private fun requestPrivateAvatar(ownerId: String, path: String) {
        avatarRequest?.cancel()
        val token = avatarRequestGate.beginRequest(ownerId, path) ?: return
        avatarRequest = lifecycleScope.launch {
            profileViewModel.downloadAvatarFlow().collect { result ->
                val current = profileViewModel.userDataStream.value
                if (current == null || !avatarRequestGate.isCurrent(token, current.id, current.photoUrl) || avatarOwner != ownerId) return@collect
                when (result) {
                    is AvatarResource.Success<*> -> {
                        val bytes = result.data as? ByteArray ?: return@collect
                        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bitmap == null) {
                            binding.circleImageView.setImageResource(com.ppm.selat.core.R.drawable.temp_pp)
                            return@collect
                        }
                        binding.circleImageView.setImageBitmap(bitmap)
                        avatarPath = path
                    }
                    is AvatarResource.Error<*> -> binding.circleImageView.setImageResource(com.ppm.selat.core.R.drawable.temp_pp)
                    is AvatarResource.Loading<*> -> Unit
                }
            }
        }
    }

    override fun onDestroy() {
        avatarRequest?.cancel()
        avatarRequestGate.invalidate()
        super.onDestroy()
    }

    private fun setUpListener() {
        // The entire visible row is tappable; retain each existing action.
        listOf(
            binding.dataPribadiRow to binding.dataPribadiButton,
            binding.keamananRow to binding.keamananButton,
            binding.transaksiRow to binding.transaksiButton,
            binding.pembayaranRow to binding.pembayaranButton,
            binding.sdankRow to binding.sdankButton,
            binding.kebijakanPrivasiRow to binding.kebijakanPrivasiButton,
            binding.pusatBantuanRow to binding.pusatBantuanButton,
            binding.keluarRow to binding.keluarButton,
        ).forEach { (row, action) -> row.setOnClickListener { action.performClick() } }

        binding.backButton.setOnClickListener {
            finish()
        }

        binding.editPhotoButton.setOnClickListener {
            pickImageForProfilePicture()
        }

        binding.keluarButton.setOnClickListener {
            showExitDialog()
        }

        binding.dataPribadiButton.setOnClickListener {
            val intent = Intent(
                this@ProfileActivity,
                DetailProfileActivity::class.java
            )
            startActivity(intent)
        }

        binding.sdankButton.setOnClickListener {
            val intent = Intent(this@ProfileActivity, TermsConditionsActivity::class.java)
            startActivity(intent)
        }

        binding.pembayaranButton.setOnClickListener {
            val intent = if (com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED) {
                Intent(this@ProfileActivity, LocationCarActivity::class.java)
                    .putExtra(LocationCarActivity.EXTRA_RENTAL_LOCATIONS, true)
            } else Intent(this@ProfileActivity, PaymentMethodActivity::class.java)
            startActivity(intent)
        }

        binding.keamananButton.setOnClickListener {
            val intent = Intent(this@ProfileActivity, if (com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED) ChangePasswordActivity::class.java else SecurityActivity::class.java)
            startActivity(intent)
        }

        binding.kebijakanPrivasiButton.setOnClickListener {
            val intent = Intent(this@ProfileActivity, PrivacyPolicyActivity::class.java)
            startActivity(intent)
        }

        binding.pusatBantuanButton.setOnClickListener {
            val url = "https://api.whatsapp.com/send?phone=+6288289992962"
            val i = Intent(Intent.ACTION_VIEW)
            i.data = Uri.parse(url)
            startActivity(i)
        }

        binding.transaksiButton.setOnClickListener {
            startActivity(Intent(this@ProfileActivity, TransactionActivity::class.java))
        }
    }

    private fun pickImageForProfilePicture() {
        cropImage.launch(
            options {
                setToolbarColor(Color.BLACK)
                setImageSource(includeGallery = true, includeCamera = false)
                setCropShape(CropImageView.CropShape.OVAL)
                setGuidelines(CropImageView.Guidelines.ON)
                setAspectRatio(1, 1)
                setFixAspectRatio(true)
                setOutputCompressFormat(Bitmap.CompressFormat.PNG)
            }
        )
    }

    private fun changeProfilePicture(photo: Uri) {
        if (isNetworkAvailable(this@ProfileActivity)) {
            val dialogLoading = startLoadingDialog("Simpan foto...", this)
            profileViewModel.photoFlow.value = photo
            profileViewModel.saveNewProfile().observe(this) { result ->
                if (result != null) {
                    when (result) {
                        is Resource.Loading -> {}
                        is Resource.Success -> {
                            Toast.makeText(this, "Foto profil diperbarui", Toast.LENGTH_SHORT).show()
                            dialogLoading.dismiss()
                            finish()
                        }
                        is Resource.Error -> {
                            Toast.makeText(this, result.message, Toast.LENGTH_SHORT).show()
                            dialogLoading.dismiss()
                        }
                    }
                }
            }
        } else {
            Toast.makeText(this, "Tidak dapat terhubung ke internet", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showPickDialog(photo: Uri)  {
        val dialog: AlertDialog
        val builder = AlertDialog.Builder(this)
        val inflater = this.layoutInflater
        val dialogView = inflater.inflate(R.layout.dialog_pick_photo, null)

        builder.setView(dialogView)

        dialog = builder.create()
        dialog.window?.decorView?.setBackgroundResource(R.drawable.bg_dialog_border)
        dialog.window?.setLayout(800, WindowManager.LayoutParams.WRAP_CONTENT)
        dialog.window?.setGravity(Gravity.CENTER)
        dialog.setCanceledOnTouchOutside(false)

        val cancelButton = dialogView.findViewById<TextView>(R.id.cancel_button)
        cancelButton.setOnClickListener{
            dialog.dismiss()
        }
        val okButton = dialogView.findViewById<TextView>(R.id.ok_button)
        okButton.setOnClickListener{
            dialog.dismiss()
            changeProfilePicture(photo)
        }
        val imageView = dialogView.findViewById<ImageView>(R.id.image_temp)

        Glide.with(dialogView)
            .load(photo)
            .into(imageView)

        dialog.show()
    }

    private fun showExitDialog() {
        val dialog: AlertDialog
        val builder = AlertDialog.Builder(this)
        val inflater = this.layoutInflater
        val dialogView = inflater.inflate(R.layout.dialog_logout, null)

        builder.setView(dialogView)

        dialog = builder.create()
        dialog.window?.decorView?.setBackgroundResource(R.drawable.bg_dialog_border)
        dialog.window?.setLayout(800, WindowManager.LayoutParams.WRAP_CONTENT)
        dialog.window?.setGravity(Gravity.CENTER)
        dialog.setCanceledOnTouchOutside(false)

        val cancelButton = dialogView.findViewById<TextView>(R.id.cancel_button)
        cancelButton.setOnClickListener{
            dialog.dismiss()
        }
        val okButton = dialogView.findViewById<TextView>(R.id.ok_button)
        okButton.setOnClickListener{
            dialog.dismiss()
            val dialogLoading = startLoadingDialog("Proses keluar...", this)
            profileViewModel.signOut().observe(this) { result ->
                if (result != null) {
                    when (result) {
                        is Resource.Loading -> {

                        }
                        is Resource.Success -> {
                            dialogLoading.dismiss()
                            val intent = Intent(this, LoginActivity::class.java)
                            startActivity(intent)
                            finishAffinity()
                        }
                        is Resource.Error -> {

                        }
                    }
                }
            }
        }
        dialog.show()
    }

}
