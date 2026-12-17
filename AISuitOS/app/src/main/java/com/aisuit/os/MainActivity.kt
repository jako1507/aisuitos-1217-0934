package com.aisuit.os

import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent

class MainActivity : ComponentActivity() {

    private lateinit var controller: AppController

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = AndroidColor.parseColor("#181715")
        window.navigationBarColor = AndroidColor.parseColor("#181715")
        controller = AppController(this)
        setContent {
            AiSuitTheme {
                AppRoot(controller)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) controller.shutdown()
    }
}
