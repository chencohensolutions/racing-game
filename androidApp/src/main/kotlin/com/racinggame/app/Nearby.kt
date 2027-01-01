package com.racinggame.app

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.util.Log
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.BandwidthInfo
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionsStatusCodes
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import racing.core.Link

/**
 * Finds phones close by and connects to them, without internet. Google's Nearby Connections does the work:
 * it starts on Bluetooth and moves to direct Wi-Fi by itself when it can. All calls and answers are on the main thread.
 */
internal class NearbyPhones(private val context: Context) {
    class Found(val id: String, val name: String)

    interface Listener {
        fun onFound(rooms: List<Found>)
        fun onConnected(link: Link)
        fun onProblem(problem: Problem, code: Int?)
    }

    enum class Problem { CANNOT_START, CANNOT_JOIN }

    /** Something on this phone that keeps it from finding others. */
    enum class Missing { PLAY_SERVICES, PERMISSION, LOCATION, BLUETOOTH }

    private val client = Nearby.getConnectionsClient(context)
    private val rooms = linkedMapOf<String, Found>()
    private val links = mutableMapOf<String, PhoneLink>()
    private var listener: Listener? = null

    /** For the test display: how fast the slowest connection is. */
    val speed: String
        get() = when (links.values.minOfOrNull { it.quality }) {
            null -> ""
            BandwidthInfo.Quality.LOW -> "Bluetooth"
            BandwidthInfo.Quality.MEDIUM -> "medium link"
            BandwidthInfo.Quality.HIGH -> "Wi-Fi"
            else -> "link"
        }

    /** Lets others find this phone under [name]. */
    fun host(name: String, listener: Listener) {
        this.listener = listener
        client.startAdvertising(name, SERVICE, lifecycle, AdvertisingOptions.Builder().setStrategy(Strategy.P2P_STAR).build())
            .addOnFailureListener { problem(Problem.CANNOT_START, it) }
    }

    fun stopHosting() = client.stopAdvertising()

    fun search(listener: Listener) {
        this.listener = listener
        rooms.clear()
        client.startDiscovery(SERVICE, discovery, DiscoveryOptions.Builder().setStrategy(Strategy.P2P_STAR).build())
            .addOnFailureListener { problem(Problem.CANNOT_START, it) }
    }

    fun join(room: Found) {
        client.stopDiscovery()
        client.requestConnection("Friend", room.id, lifecycle).addOnFailureListener { problem(Problem.CANNOT_JOIN, it) }
    }

    fun stop() {
        listener = null
        client.stopAdvertising()
        client.stopDiscovery()
        client.stopAllEndpoints()
        for (link in links.values) link.isOpen = false
        links.clear()
        rooms.clear()
    }

    private fun problem(problem: Problem, cause: Exception) {
        val code = (cause as? ApiException)?.statusCode
        // Starting twice is fine.
        if (code == ConnectionsStatusCodes.STATUS_ALREADY_ADVERTISING || code == ConnectionsStatusCodes.STATUS_ALREADY_DISCOVERING) return
        Log.w("Racing", "Nearby: $problem", cause)
        listener?.onProblem(problem, code)
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
            rooms[id] = Found(id, info.endpointName.take(40))
            listener?.onFound(rooms.values.toList())
        }

        override fun onEndpointLost(id: String) {
            rooms.remove(id)
            listener?.onFound(rooms.values.toList())
        }
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
            // A phone is only reachable while its player waits for friends, so nobody has to confirm anything.
            if (listener == null) client.rejectConnection(id) else client.acceptConnection(id, payloads)
        }

        override fun onConnectionResult(id: String, result: ConnectionResolution) {
            val to = listener
            if (!result.status.isSuccess) {
                Log.w("Racing", "Nearby: not connected, ${result.status}")
                if (rooms.isNotEmpty()) to?.onProblem(Problem.CANNOT_JOIN, result.status.statusCode)
                return
            }
            if (to == null) return client.disconnectFromEndpoint(id)
            to.onConnected(links.getOrPut(id) { PhoneLink(id) })
        }

        override fun onBandwidthChanged(id: String, info: BandwidthInfo) {
            Log.i("Racing", "Nearby: bandwidth quality ${info.quality}")
            links[id]?.quality = info.quality
        }

        override fun onDisconnected(id: String) {
            links.remove(id)?.isOpen = false
        }
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, payload: Payload) {
            // The first message can be here before onConnectionResult.
            payload.asBytes()?.let { links.getOrPut(id) { PhoneLink(id) }.inbox += it }
        }

        override fun onPayloadTransferUpdate(id: String, update: PayloadTransferUpdate) {}
    }

    private inner class PhoneLink(val id: String) : Link {
        val inbox = ArrayDeque<ByteArray>()
        var quality = BandwidthInfo.Quality.UNKNOWN
        override var isOpen = true

        override fun send(message: ByteArray) {
            if (isOpen) client.sendPayload(id, Payload.fromBytes(message))
        }

        override fun receive(): ByteArray? = inbox.removeFirstOrNull()
    }

    companion object {
        private const val SERVICE = "com.racinggame.app.race"

        /** What Android makes us ask for before phones can find each other. */
        val permissions: Array<String> = when {
            Build.VERSION.SDK_INT >= 33 -> arrayOf(
                Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.NEARBY_WIFI_DEVICES,
            )
            Build.VERSION.SDK_INT >= 31 -> arrayOf(
                Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION,
            )
            else -> arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        }

        /** The first thing to put right, or null when this phone is ready. */
        fun missing(context: Context): Missing? = when {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) != ConnectionResult.SUCCESS -> Missing.PLAY_SERVICES
            permissions.any { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED } -> Missing.PERMISSION
            // Up to Android 12, looking for Bluetooth devices only works with Location turned on.
            Build.VERSION.SDK_INT < 33 && !isLocationOn(context) -> Missing.LOCATION
            context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == false -> Missing.BLUETOOTH
            else -> null
        }

        private fun isLocationOn(context: Context): Boolean {
            val location = context.getSystemService(LocationManager::class.java) ?: return true
            if (Build.VERSION.SDK_INT >= 28) return location.isLocationEnabled
            return location.isProviderEnabled(LocationManager.GPS_PROVIDER) || location.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }
}
