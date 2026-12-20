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

    override fun onResume() {
        super.onResume()
        // 回到前台：根界面据此重新校验数据（离开不到一分钟的不算）
        ForegroundSignal.onForeground()
    }
}
