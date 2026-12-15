package com.ppm.selat

import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** Keeps the existing screen bounds clear of the system bars on Android 15 and newer. */
open class SelatActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
    }

    override fun setContentView(view: View?) {
        if (view == null) {
            super.setContentView(view)
            return
        }

        val contentFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        ViewCompat.setOnApplyWindowInsetsListener(contentFrame) { frame, windowInsets ->
            val safeInsets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            (view.layoutParams as? FrameLayout.LayoutParams)?.let { params ->
                params.setMargins(safeInsets.left, safeInsets.top, safeInsets.right, safeInsets.bottom)
                view.layoutParams = params
            }
            windowInsets
        }

        super.setContentView(contentFrame)
        ViewCompat.requestApplyInsets(contentFrame)
    }

    override fun setContentView(layoutResID: Int) {
        setContentView(layoutInflater.inflate(layoutResID, null))
    }
}
