package com.d2pulse.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Activity 回到前台的次数。根界面据此在"离开超过一分钟"时重新校验数据，
 * 并为已绑定的账号触发一次自动刷新（有 10 分钟节流），不依赖任何界面框架之外的生命周期组件。
 */
object ForegroundSignal {
    private val _ticks = MutableStateFlow(0)
    val ticks: StateFlow<Int> = _ticks

    fun onForeground() {
        _ticks.value = _ticks.value + 1
    }
}
