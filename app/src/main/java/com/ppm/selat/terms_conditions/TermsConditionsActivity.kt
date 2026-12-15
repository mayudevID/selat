package com.ppm.selat.terms_conditions

import com.ppm.selat.SelatActivity

import android.os.Bundle
import com.ppm.selat.databinding.ActivityTermsConditionsBinding

class TermsConditionsActivity : SelatActivity() {

    private lateinit var binding: ActivityTermsConditionsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTermsConditionsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        supportActionBar?.hide()

        setUpListener()
    }

    fun setUpListener() {
        binding.backButtonTc.setOnClickListener {
            finish()
        }
    }
}