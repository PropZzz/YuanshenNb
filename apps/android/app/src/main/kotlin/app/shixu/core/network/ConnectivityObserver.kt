package app.shixu.core.network

import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

interface ConnectivityObserver {
    val isOnline: StateFlow<Boolean>
    val onlineRestoredSignal: SharedFlow<Unit>
}
