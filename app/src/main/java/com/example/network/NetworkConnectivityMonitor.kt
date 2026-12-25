package com.example.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NetworkHealthStatus(
  val isOnline: Boolean = true,
  val transportLabel: String = "Checking..."
)

class NetworkConnectivityMonitor(context: Context) {

  private val connectivityManager =
    context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

  private val _status = MutableStateFlow(readCurrentStatus())
  val status: StateFlow<NetworkHealthStatus> = _status.asStateFlow()

  private val callback = object : ConnectivityManager.NetworkCallback() {
    override fun onAvailable(network: Network) = refresh()
    override fun onLost(network: Network) = refresh()
    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) = refresh()
  }

  init {
    runCatching {
      val request = NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .build()
      connectivityManager?.registerNetworkCallback(request, callback)
    }
  }

  fun refresh() {
    _status.value = readCurrentStatus()
  }

  fun readCurrentStatus(): NetworkHealthStatus {
    val cm = connectivityManager ?: return NetworkHealthStatus(true, "Network Ready")
    val active = cm.activeNetwork ?: return NetworkHealthStatus(false, "No Active Network")
    val caps = cm.getNetworkCapabilities(active) ?: return NetworkHealthStatus(false, "No Internet Signal")
    val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    if (!hasInternet) return NetworkHealthStatus(false, "No Internet Capability")

    val transport = when {
      caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
      caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
      caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
      caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
      else -> "Network"
    }
    return if (validated) {
      NetworkHealthStatus(true, "$transport • Online")
    } else {
      // Allow testing even if captive/unvalidated, but inform user
      NetworkHealthStatus(true, "$transport • Signal Unverified")
    }
  }
}
