package com.moguru.game.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.net.Inet4Address
import java.util.concurrent.Executor
import kotlin.random.Random

/** The kind of service rooms are announced and looked for as on the local network (DNS-SD). */
private const val WIFI_SERVICE_TYPE = "_moguragame._tcp"

/**
 * How long a room whose name has gone stays listed. A room that only changed goes out under its new name
 * after the host's system has made sure, for about a second, that nobody else uses that name.
 */
private const val WIFI_ROOM_GONE_MILLIS = 2_000L

/** What a network needs to count as the user's Wi-Fi. A [NetworkRequest] asks for the same by itself. */
private val WIFI_CAPABILITIES = listOf(
    NetworkCapabilities.NET_CAPABILITY_NOT_VPN,
    NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED,
    NetworkCapabilities.NET_CAPABILITY_TRUSTED,
)

/**
 * The Wi-Fi network the device is on (requirements 17.8): its address from the system, rooms announced
 * and found on the local network, and connections tied to Wi-Fi so that nothing goes over the mobile
 * network. Nothing here runs before Wi-Fi play asks for it. Used from the main thread.
 */
internal class AndroidWifiNetwork(context: Context) : WifiNetwork {
    private val connectivity by lazy { context.getSystemService(ConnectivityManager::class.java) }
    private val nsd by lazy { context.getSystemService(NsdManager::class.java) }
    private val wifiManager by lazy { context.getSystemService(WifiManager::class.java) }
    private val main = Handler(Looper.getMainLooper())
    private val onMain = Executor { main.post(it) }

    /** The network last reported as gone: asked at that moment, the system may still name it. */
    private var lost: Network? = null

    override val address: WifiAddress?
        get() = wifi()?.second

    override fun watch(changed: () -> Unit): AutoCloseable {
        var open = true
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (network == lost) lost = null
                told()
            }

            override fun onLost(network: Network) {
                lost = network
                told()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = told()

            private fun told() {
                if (open) changed()
            }
        }
        // A Wi-Fi network counts whether or not it reaches the internet (17.1).
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        // Some devices refuse this for reasons of their own. The address is then only read when it is needed.
        runCatching { connectivity.registerNetworkCallback(request, callback, main) }
        return AutoCloseable {
            open = false
            runCatching { connectivity.unregisterNetworkCallback(callback) }
        }
    }

    override fun listen(events: WifiHostEvents, port: Int?): WifiHostTransport {
        val own = wifi()?.second ?: throw IOException("Not on a Wi-Fi network")
        // Bound to the device's address on the Wi-Fi network: nothing listens anywhere else.
        return WifiSocketHost(own.address, port, onMain, events)
    }

    override fun announce(port: Int, notice: WifiRoomNotice): AutoCloseable {
        val (network, own) = wifi() ?: return AutoCloseable {}
        val service = NsdServiceInfo().apply {
            serviceName = wifiRoomName(notice, WifiEndpoint(own.address, port), Random.nextInt())
            serviceType = WIFI_SERVICE_TYPE
            setPort(port)
            if (Build.VERSION.SDK_INT >= 33) setNetwork(network)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(registered: NsdServiceInfo) {}
            override fun onRegistrationFailed(failed: NsdServiceInfo, errorCode: Int) {}
            override fun onServiceUnregistered(unregistered: NsdServiceInfo) {}
            override fun onUnregistrationFailed(failed: NsdServiceInfo, errorCode: Int) {}
        }
        val hearing = hearEveryone()
        return try {
            nsd.registerService(service, NsdManager.PROTOCOL_DNS_SD, listener)
            AutoCloseable {
                runCatching { nsd.unregisterService(listener) }
                hearing.close()
            }
        } catch (e: RuntimeException) {
            // The room is still reached at the address its host shows.
            hearing.close()
            AutoCloseable {}
        }
    }

    override fun search(found: (List<WifiFoundRoom>) -> Unit): AutoCloseable {
        val (network, own) = wifi() ?: return AutoCloseable {}
        return Search(network, own, found)
    }

    override fun connect(endpoint: WifiEndpoint, events: WifiClientEvents): WifiClientTransport {
        val network = wifi()?.first
        return WifiSocketClient(
            endpoint,
            bind = { socket -> (network ?: throw IOException("Not on a Wi-Fi network")).bindSocket(socket) },
            main = onMain,
            events = events,
        )
    }

    /**
     * The Wi-Fi network the device is connected to, and its IPv4 address there. Asked for when it is needed,
     * so nothing is registered with the system outside Wi-Fi play. A device that refuses to say is not on Wi-Fi.
     */
    private fun wifi(): Pair<Network, WifiAddress>? = runCatching {
        @Suppress("DEPRECATION")
        connectivity.allNetworks.filter { it != lost }.firstNotNullOfOrNull { network ->
            val capabilities = connectivity.getNetworkCapabilities(network)
            if (capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true ||
                !WIFI_CAPABILITIES.all(capabilities::hasCapability)
            ) {
                return@firstNotNullOfOrNull null
            }
            connectivity.getLinkProperties(network)?.linkAddresses
                ?.firstOrNull { it.address is Inet4Address }
                ?.let { network to WifiAddress(it.address as Inet4Address, it.prefixLength) }
        }
    }.getOrNull()

    /**
     * Lets in what other devices send to everyone on the network until closed: rooms are announced and looked
     * for that way. Android filters it out by itself until an app asks, up to version 12 and on 13 without its
     * later updates, even for the app on screen. Newer versions do not need to be asked, and asking is harmless.
     */
    private fun hearEveryone(): AutoCloseable = try {
        val lock = wifiManager.createMulticastLock("moguragame-rooms").apply { acquire() }
        AutoCloseable { runCatching { lock.release() } }
    } catch (e: RuntimeException) {
        // Rooms are still reached at the address their host shows.
        AutoCloseable {}
    }

    /**
     * One look for rooms. A name says all there is to know of its room, so no device is asked about one:
     * the system may wait for ever for the answer of a device that has gone, and older versions do not
     * let the app ask about any other room meanwhile.
     */
    private inner class Search(
        network: Network,
        own: WifiAddress,
        private val found: (List<WifiFoundRoom>) -> Unit,
    ) : AutoCloseable, NsdManager.DiscoveryListener {
        private val rooms = WifiRoomList(own)
        private val hearing = hearEveryone()
        private var open = true

        init {
            try {
                if (Build.VERSION.SDK_INT >= 33) {
                    nsd.discoverServices(WIFI_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, network, onMain, this)
                } else {
                    nsd.discoverServices(WIFI_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, this)
                }
            } catch (e: RuntimeException) {
                // Nothing is listed; the address a host shows can still be typed in.
            }
        }

        override fun close() {
            open = false
            runCatching { nsd.stopServiceDiscovery(this) }
            hearing.close()
        }

        override fun onDiscoveryStarted(serviceType: String) {}
        override fun onDiscoveryStopped(serviceType: String) {}
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}

        override fun onServiceFound(service: NsdServiceInfo) {
            val name = service.serviceName.orEmpty()
            report { rooms.add(name) }
        }

        override fun onServiceLost(service: NsdServiceInfo) {
            val name = service.serviceName.orEmpty()
            main.post { rooms.withdraw(name) }
            report(WIFI_ROOM_GONE_MILLIS) { rooms.remove(name) }
        }

        /** The system reports on a thread of its own: [changed] runs on the main thread. */
        private fun report(delayMillis: Long = 0, changed: () -> Boolean) {
            main.postDelayed({ if (open && changed()) found(rooms.all) }, delayMillis)
        }
    }
}
