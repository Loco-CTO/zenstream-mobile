package com.zenstream.zenstreammobile.offline

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec

@UnstableApi
internal class OfflineMediaDataSource(
    private val delegate: DataSource,
    private val requireStreamingAllowed: () -> Unit = {},
) : DataSource by delegate {
    private var network = false

    override fun open(dataSpec: DataSpec): Long {
        network = dataSpec.uri.scheme in setOf("http", "https")
        if (network) requireNetwork()
        return delegate.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (network) requireNetwork()
        return delegate.read(buffer, offset, length)
    }

    private fun requireNetwork() {
        OfflineNetworkPolicy.requireNetwork()
        requireStreamingAllowed()
    }

    override fun close() {
        try {
            delegate.close()
        } finally {
            network = false
        }
    }
}
