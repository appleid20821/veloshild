package com.hiddify.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.hiddify.app.ui.HiddifyApp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val importUri = intent?.dataString
        setContent {
            HiddifyApp(initialImportUri = importUri)
        }
    }
}
