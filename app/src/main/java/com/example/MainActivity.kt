package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.ui.KoboInkPadApp
import com.example.ui.KoboInkPadViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: KoboInkPadViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            KoboInkPadApp(viewModel = viewModel)
        }
    }
}
