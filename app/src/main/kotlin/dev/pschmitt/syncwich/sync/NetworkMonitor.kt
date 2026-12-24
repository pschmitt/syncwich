package dev.pschmitt.syncwich.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/** What the current connection means for a sync the user asked for. */
enum class NetworkState {
    OFFLINE,
    ROAMING,
    CONNECTED,
}

/** Follows the default network, to explain why a sync is waiting. */
@Singleton
class NetworkMonitor @Inject constructor(@ApplicationContext private val context: Context) {

    val state: Flow<NetworkState> =
        callbackFlow {
                val connectivity = context.getSystemService(ConnectivityManager::class.java)
                val callback =
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onCapabilitiesChanged(
                            network: Network,
                            networkCapabilities: NetworkCapabilities,
                        ) {
                            trySend(networkCapabilities.toNetworkState())
                        }

                        override fun onLost(network: Network) {
                            trySend(NetworkState.OFFLINE)
                        }
                    }
                // The callback stays silent when there is no network to begin with.
                trySend(
                    connectivity.getNetworkCapabilities(connectivity.activeNetwork).toNetworkState()
                )
                connectivity.registerDefaultNetworkCallback(callback)
                awaitClose { connectivity.unregisterNetworkCallback(callback) }
            }
            .conflate()
            .distinctUntilChanged()
}

private fun NetworkCapabilities?.toNetworkState(): NetworkState =
    networkState(
        isOnline = this?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true,
        // Android 8 does not report roaming here; the pull then shows the general message.
        isRoaming =
            this != null &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                !hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING),
    )

internal fun networkState(isOnline: Boolean, isRoaming: Boolean): NetworkState =
    when {
        !isOnline -> NetworkState.OFFLINE
        isRoaming -> NetworkState.ROAMING
        else -> NetworkState.CONNECTED
    }
