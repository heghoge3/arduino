package com.vabugeode.app.data

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Loopback only. Keep at most four workers and let idle workers go between map visits. */
internal class LocalTileServer(private val serve: (Socket) -> Unit) : Closeable {
    private val listener = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
    val localPort get() = listener.localPort
    val isClosed get() = listener.isClosed
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private val workers = ThreadPoolExecutor(4, 4, 20L, TimeUnit.SECONDS, ArrayBlockingQueue(32),
        java.util.concurrent.ThreadFactory { task -> Thread(task, "sat-tile").apply { isDaemon = true } }
    ).apply { allowCoreThreadTimeOut(true) }

    init {
        Thread(::acceptLoop, "sat-tiles").apply { isDaemon = true }.start()
    }

    private fun acceptLoop() {
        while (!listener.isClosed) {
            val client = try { listener.accept() } catch (_: IOException) {
                if (!listener.isClosed) close()
                return
            }
            clients.add(client)
            if (listener.isClosed) {
                release(client)
                return
            }
            try {
                workers.execute {
                    try {
                        client.soTimeout = 5_000
                        serve(client)
                    } catch (_: IOException) {
                        // MapLibre cancelled the request or the layer was closed.
                    } finally {
                        release(client)
                    }
                }
            } catch (_: RejectedExecutionException) {
                release(client)
            }
        }
    }

    private fun release(client: Socket) {
        clients.remove(client)
        runCatching { client.close() }
    }

    override fun close() {
        runCatching { listener.close() }
        workers.shutdownNow()
        // Interrupt alone cannot wake a blocking socket read.
        clients.forEach(::release)
    }
}
