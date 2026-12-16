package com.ppm.selat.splash

import com.ppm.selat.SelatActivity

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import com.ppm.selat.R
import com.ppm.selat.home.HomeActivity
import com.ppm.selat.OnboardActivity
import org.koin.androidx.viewmodel.ext.android.viewModel
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.BuildConfig

@SuppressLint("CustomSplashScreen")
class SplashActivity : SelatActivity() {

    private val splashViewModel: SplashViewModel by viewModel()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        supportActionBar?.hide()

        splashViewModel.authenticationState.observe(this) { state ->
            if (state == null || state == AuthenticationState.Initializing) return@observe
            val target = if (state is AuthenticationState.Authenticated || state == AuthenticationState.PasswordRecovery) {
                if (BuildConfig.SUPABASE_AUTH_ENABLED) com.ppm.selat.migration.SupabaseAccountActivity::class.java
                else HomeActivity::class.java
            } else OnboardActivity::class.java
            startActivity(Intent(this, target))
            finish()
        }
    }
}
