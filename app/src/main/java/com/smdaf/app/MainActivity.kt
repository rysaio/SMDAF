package com.smdaf.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.smdaf.app.SmdafApp
import com.smdaf.app.ui.theme.SmdafTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as SmdafApplication).container
        setContent {
            SmdafTheme {
                SmdafApp(container)
            }
        }
    }
}

