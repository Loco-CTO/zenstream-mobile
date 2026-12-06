package com.zenstream.zenstreammobile.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.io.IOException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

internal enum class StreamingTransport {
    WIFI,
    CELLULAR,
    OTHER,
    UNKNOWN,
}

internal data class StreamingConnection(
    val transport: StreamingTransport = StreamingTransport.UNKNOWN,
    val downstreamKbps: Int = 0,
)

internal class WifiStreamingRequired : IOException("Connect to Wi-Fi to stream")

internal class StreamingNetworkPolicy(context: Context) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    @Volatile var settings = MobileStreamingSettings()

    fun current(): StreamingConnection {
        val capabilities =
            try {
                connectivity?.getNetworkCapabilities(connectivity.activeNetwork)
            } catch (_: SecurityException) {
                null
            } ?: return StreamingConnection()
        val transport =
            when {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
                    StreamingTransport.WIFI
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ->
                    StreamingTransport.CELLULAR
                else -> StreamingTransport.OTHER
            }
        return StreamingConnection(transport, capabilities.linkDownstreamBandwidthKbps)
    }

    fun allowsStreaming(transport: StreamingTransport = current().transport): Boolean =
        !settings.wifiOnly || transport == StreamingTransport.WIFI

    fun requireStreamingAllowed() {
        if (settings.wifiOnly && !allowsStreaming()) throw WifiStreamingRequired()
    }

    val transports =
        callbackFlow {
                fun publish() {
                    trySend(current().transport)
                }
                val callback =
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) = publish()

                        override fun onLost(network: Network) = publish()

                        override fun onCapabilitiesChanged(
                            network: Network,
                            capabilities: NetworkCapabilities,
                        ) = publish()
                    }
                val registered =
                    try {
                        connectivity?.registerDefaultNetworkCallback(callback)
                        connectivity != null
                    } catch (_: SecurityException) {
                        false
                    }
                publish()
                awaitClose { if (registered) connectivity?.unregisterNetworkCallback(callback) }
            }
            .distinctUntilChanged()
}
