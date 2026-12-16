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
import com.ppm.selat.navigation.SessionDestination
import com.ppm.selat.navigation.SessionNavigationPolicy

@SuppressLint("CustomSplashScreen")
class SplashActivity : SelatActivity() {

    private val splashViewModel: SplashViewModel by viewModel()
    private val navigationPolicy = SessionNavigationPolicy()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_splash)

        supportActionBar?.hide()

        splashViewModel.authenticationState.observe(this) { state ->
            if (state == null) return@observe
            val target = when (navigationPolicy.next(state, com.ppm.selat.BuildConfig.SUPABASE_AUTH_ENABLED)) {
                SessionDestination.PASSWORD_RECOVERY -> com.ppm.selat.migration.SupabaseAccountActivity::class.java
                SessionDestination.HOME -> HomeActivity::class.java
                SessionDestination.LOGIN -> com.ppm.selat.auth.login.LoginActivity::class.java
                SessionDestination.ONBOARD -> OnboardActivity::class.java
                null -> return@observe
            }
            startActivity(Intent(this, target))
            finish()
        }
    }
}
