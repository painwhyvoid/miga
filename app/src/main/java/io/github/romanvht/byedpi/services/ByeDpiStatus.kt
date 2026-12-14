package io.github.romanvht.byedpi.services

import io.github.romanvht.byedpi.data.AppStatus
import io.github.romanvht.byedpi.data.Mode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

var appStatus = AppStatus.Halted to Mode.VPN
    private set

private val _appStatusFlow = MutableStateFlow(appStatus)
val appStatusFlow: StateFlow<Pair<AppStatus, Mode>> = _appStatusFlow.asStateFlow()

fun setStatus(status: AppStatus, mode: Mode) {
    appStatus = status to mode
    _appStatusFlow.value = appStatus
}
