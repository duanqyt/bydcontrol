package com.dphonor.roadbook

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView

/**
 * B0 walking skeleton.
 * T003 will replace this with the Compose AppShell; keep T001 dependency-free.
 */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tv = TextView(this).apply {
            text = getString(R.string.b0_status)
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#15181D"))
            setBackgroundColor(Color.parseColor("#F6F4EE"))
        }
        setContentView(tv)
    }
}
