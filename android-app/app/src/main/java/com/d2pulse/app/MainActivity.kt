package com.d2pulse.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.d2pulse.app.data.LocalStore
import com.d2pulse.app.ui.screens.D2PulseRoot

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = LocalStore(applicationContext)
        setContent {
            D2PulseRoot(store = store)
        }
    }
}
