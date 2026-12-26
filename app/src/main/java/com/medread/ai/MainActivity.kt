package com.medread.ai

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.medread.ai.ui.MedReadApp

class MainActivity : ComponentActivity() {
    private val viewModel: MedReadViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent { MedReadApp(viewModel) }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppForeground(true)
    }

    override fun onStop() {
        viewModel.onAppForeground(false)
        super.onStop()
    }
}
