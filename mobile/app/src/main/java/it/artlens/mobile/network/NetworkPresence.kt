package it.artlens.mobile.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * False when the phone has no network at all, such as in airplane mode. True does not prove that the Internet answers: only
 * a request can.
 */
fun Context.hasNetwork(): Boolean = connectivity.activeNetwork != null

/** `wifi`, `cellular` or another kind, with `+vpn` when the traffic goes through one. Only for the measures. */
fun Context.networkKind(): String {
    val capabilities = connectivity.activeNetwork?.let(connectivity::getNetworkCapabilities) ?: return "none"
    val kind = when {
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
        else -> "other"
    }
    return if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) "$kind+vpn" else kind
}

/** [hasNetwork], now and at every change. */
fun Context.networkPresence(): Flow<Boolean> = callbackFlow {
    val listener = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            trySend(true)
        }

        // Not called when another network takes its place.
        override fun onLost(network: Network) {
            trySend(false)
        }
    }
    // Without a network the listener is not called.
    trySend(hasNetwork())
    connectivity.registerDefaultNetworkCallback(listener)
    awaitClose { connectivity.unregisterNetworkCallback(listener) }
}.distinctUntilChanged()

private val Context.connectivity get() = getSystemService(ConnectivityManager::class.java)
