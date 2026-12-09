package app.shixu.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidNetworkMonitor @Inject constructor(
    @ApplicationContext context: Context,
) : ConnectivityObserver {

    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(ConnectivityManager::class.java)

    private val _isOnline = MutableStateFlow(readCurrentOnline())
    override val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _onlineRestoredSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    override val onlineRestoredSignal: SharedFlow<Unit> = _onlineRestoredSignal.asSharedFlow()

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            val caps = connectivityManager?.getNetworkCapabilities(network)
            updateOnline(caps.isAvailableOnline())
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            updateOnline(networkCapabilities.isAvailableOnline())
        }

        override fun onLost(network: Network) {
            updateOnline(readCurrentOnline())
        }

        override fun onUnavailable() {
            updateOnline(false)
        }
    }

    init {
        runCatching {
            connectivityManager?.registerDefaultNetworkCallback(callback)
        }
    }

    private fun readCurrentOnline(): Boolean {
        val cm = connectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(active).isAvailableOnline()
    }

    @Synchronized
    private fun updateOnline(online: Boolean) {
        val previous = _isOnline.value
        if (previous == online) return
        _isOnline.value = online
        if (!previous && online) {
            _onlineRestoredSignal.tryEmit(Unit)
        }
    }

    private fun NetworkCapabilities?.isAvailableOnline(): Boolean =
        this != null && hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}
