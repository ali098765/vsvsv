package com.example.service

import com.example.data.ServiceStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory runtime state bus shared between DubbingForegroundService and UI.
 * Never persists translation text or history.
 */
object ServiceStateBus {
    private val _status = MutableStateFlow(ServiceStatus.STOPPED)
    val status: StateFlow<ServiceStatus> = _status.asStateFlow()

    fun updateStatus(newStatus: ServiceStatus) {
        _status.value = newStatus
    }
}
