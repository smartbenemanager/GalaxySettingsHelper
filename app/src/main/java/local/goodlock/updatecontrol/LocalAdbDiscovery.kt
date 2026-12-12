package local.goodlock.updatecontrol

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import java.net.NetworkInterface

@Suppress("DEPRECATION")
internal class LocalAdbDiscovery(
    context: Context,
    private val type: String,
    private val onPort: (Int?) -> Unit,
) : AutoCloseable {
    private val manager = context.getSystemService(NsdManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var searching = false
    @Volatile private var closed = false
    private var localService: String? = null
    private val pendingServices = ArrayDeque<NsdServiceInfo>()
    private val discoveredNames = mutableSetOf<String>()
    private var resolving = false

    private val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(type: String) = Unit
        override fun onDiscoveryStopped(type: String) = Unit
        override fun onStopDiscoveryFailed(type: String, error: Int) = Unit

        override fun onStartDiscoveryFailed(type: String, error: Int) {
            main.post {
                searching = false
                if (!closed) onPort(null)
            }
        }

        override fun onServiceFound(info: NsdServiceInfo) {
            main.post {
                if (!closed && discoveredNames.add(info.serviceName)) {
                    pendingServices.addLast(info)
                    resolveNext()
                }
            }
        }

        override fun onServiceLost(info: NsdServiceInfo) {
            main.post {
                discoveredNames.remove(info.serviceName)
                if (!closed && info.serviceName == localService) {
                    localService = null
                    onPort(null)
                }
            }
        }
    }

    fun start() {
        searching = runCatching {
            manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
        }.isSuccess
        if (!searching) main.post { if (!closed) onPort(null) }
    }

    private fun resolveNext() {
        if (closed || resolving || pendingServices.isEmpty()) return
        val next = pendingServices.removeFirst()
        resolving = true
        manager.resolveService(next, object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, error: Int) {
                main.post { finishResolve() }
            }

            override fun onServiceResolved(info: NsdServiceInfo) {
                main.post {
                    if (!closed && info.serviceName in discoveredNames && info.port in 1..65535 && isLocal(info)) {
                        localService = info.serviceName
                        onPort(info.port)
                    }
                    finishResolve()
                }
            }
        })
    }

    private fun finishResolve() {
        resolving = false
        resolveNext()
    }

    private fun isLocal(info: NsdServiceInfo): Boolean {
        val address = info.host ?: return false
        return runCatching {
            address.isLoopbackAddress || NetworkInterface.getByInetAddress(address) != null
        }.getOrDefault(false)
    }

    override fun close() {
        closed = true
        main.post {
            pendingServices.clear()
            if (searching) runCatching { manager.stopServiceDiscovery(listener) }
            searching = false
        }
    }

    companion object {
        const val PAIRING = "_adb-tls-pairing._tcp"
        const val CONNECT = "_adb-tls-connect._tcp"
    }
}
