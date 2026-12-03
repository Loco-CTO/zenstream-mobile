package com.zenstream.zenstreammobile.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** Android's downstream estimate is a hint, not measured throughput or a wire bitrate cap. */
internal fun currentVideoNetworkHint(context: Context): VideoNetworkHint? {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return null
    return try {
        val network = connectivity.activeNetwork ?: return null
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return null
        VideoNetworkHint(
            validated =
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
            metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
            downstreamKbps = capabilities.linkDownstreamBandwidthKbps,
        )
    } catch (_: SecurityException) {
        null
    }
}
