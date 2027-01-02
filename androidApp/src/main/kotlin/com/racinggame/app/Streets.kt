package com.racinggame.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import racing.core.CityRoute
import racing.core.CityTracks
import racing.core.FilePart
import racing.core.MapTile
import racing.core.StreetMap
import racing.core.TileArchive
import racing.core.TileBytes
import racing.core.shortenPlaces
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

/**
 * Makes races from the real streets around this phone: finds out where it is, gets that piece of OpenStreetMap, and
 * lets the shared code look for laps. The last map stays on the phone, so racing here again needs no internet.
 */
class Streets(context: Context) {
    sealed interface State {
        data object Idle : State
        data object Locating : State
        data object Downloading : State
        data object Building : State
        class Ready(val routes: List<CityRoute>, val shown: Int) : State {
            val route get() = routes[shown]
        }
        class Failed(val why: String, val fix: Fix? = null) : State
    }

    /** What the player can put right with one button. */
    enum class Fix { PERMISSION, LOCATION }

    private class Problem(message: String) : Exception(message)

    private val context = context.applicationContext
    private val work = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val folder = File(this.context.filesDir, "streets")
    private val version = this.context.packageManager.getPackageInfo(this.context.packageName, 0).versionName
    private val locations = this.context.getSystemService(LocationManager::class.java)
    private var listener: LocationListener? = null

    /** Goes up with each new search, so answers to an old one are ignored. */
    private var search = 0

    var state by mutableStateOf<State>(State.Idle); private set

    val mayLocate: Boolean get() = PERMISSIONS.any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun start() {
        cancel()
        if (!mayLocate) {
            state = State.Failed("The game needs your location to find the streets around you.", Fix.PERMISSION)
            return
        }
        if (locations == null || !isLocationOn()) {
            state = State.Failed("Turn on Location, so the game can find the streets around you.", Fix.LOCATION)
            return
        }
        state = State.Locating
        locate(search)
    }

    /** Stops looking. Races that are ready are forgotten. */
    fun cancel() {
        search++
        listener?.let { locations?.removeUpdates(it) }
        listener = null
        state = State.Idle
    }

    fun anotherRoute() {
        val ready = state as? State.Ready ?: return
        val next = State.Ready(ready.routes, (ready.shown + 1) % ready.routes.size)
        state = next
        work.execute { next.route.layout.prepare() }
    }

    private fun isLocationOn(): Boolean {
        if (Build.VERSION.SDK_INT >= 28) return locations.isLocationEnabled
        return locations.isProviderEnabled(LocationManager.GPS_PROVIDER) || locations.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    }

    // [start] has checked the permission.
    @SuppressLint("MissingPermission")
    private fun locate(current: Int) {
        val providers = locations.getProviders(true).filter { it != LocationManager.PASSIVE_PROVIDER }
        val last = providers.mapNotNull { locations.getLastKnownLocation(it) }.filter { age(it) < RECENT && it.accuracy < GOOD }.minByOrNull { age(it) }
        if (last != null) {
            fetch(last, current)
            return
        }
        var best: Location? = null
        fun finish() {
            if (current != search || listener == null) return
            listener?.let { locations.removeUpdates(it) }
            listener = null
            val found = best ?: providers.mapNotNull { locations.getLastKnownLocation(it) }.minByOrNull { age(it) }
            if (found != null) fetch(found, current)
            else state = State.Failed("Can't find where you are. Try again near a window or outside.")
        }
        // Before Android 11 all of these functions have to be there.
        val hears = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (location.accuracy < (best?.accuracy ?: Float.MAX_VALUE)) best = location
                if (location.accuracy < GOOD) finish()
            }

            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        listener = hears
        for (provider in providers) locations.requestLocationUpdates(provider, 500L, 0f, hears, Looper.getMainLooper())
        main.postDelayed({ finish() }, LOCATE_FOR)
    }

    private fun age(location: Location) = (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000

    private fun fetch(location: Location, current: Int) {
        val latitude = location.latitude
        val longitude = location.longitude
        val tiles = StreetMap.tilesAround(latitude, longitude)
        val known = tiles.all { isFresh(fileOf(it)) && isFresh(placesOf(it)) }
        state = if (known) State.Building else State.Downloading
        work.execute {
            val result = runCatching {
                if (!known) {
                    download(tiles)
                    main.post { if (current == search) state = State.Building }
                }
                val map = try {
                    val places = tiles.filter { placesOf(it).exists() }.associateWith { placesOf(it).readBytes() }
                    StreetMap.read(tiles.associateWith { fileOf(it).readBytes() }, latitude, longitude, places)
                } catch (e: IllegalArgumentException) {
                    folder.deleteRecursively()
                    throw e
                }
                val routes = CityTracks.routes(map)
                if (routes.isEmpty()) throw Problem("The streets here don't make a round trip. Try again in a place with more streets.")
                routes.first().layout.prepare()
                routes
            }
            main.post {
                if (current != search) return@post
                state = result.fold({ State.Ready(it, 0) }) {
                    Log.w("Racing", "Streets", it)
                    State.Failed(if (it is Problem) it.message.orEmpty() else "Can't get the street map now. Check your internet and try again.")
                }
            }
        }
    }

    private fun fileOf(tile: MapTile) = File(folder, "${tile.x}_${tile.y}.pbf")
    private fun placesOf(tile: MapTile) = File(folder, "${tile.x}_${tile.y}.shops")
    private fun isFresh(file: File) = file.exists() && System.currentTimeMillis() - file.lastModified() < KEEP

    /** Gets the squares that are missing or old, and forgets other places. */
    private fun download(tiles: List<MapTile>) {
        folder.mkdirs()
        val wanted = (tiles.map(::fileOf) + tiles.map(::placesOf)).toSet()
        folder.listFiles()?.forEach { if (it !in wanted) it.delete() }
        // A race without shop names is still a race.
        val places = thread { runCatching { downloadPlaces(tiles) }.onFailure { Log.w("Racing", "Places", it) } }
        try {
            if (tiles.any { !isFresh(fileOf(it)) }) downloadStreets(tiles)
        } finally {
            places.join()
        }
    }

    private fun downloadStreets(tiles: List<MapTile>) {
        // The address of the tiles changes with each new edition of the map.
        val address = JSONObject(get(SERVER).decodeToString()).getJSONArray("tiles").getString(0)
        for (tile in tiles) {
            val file = fileOf(tile)
            if (isFresh(file)) continue
            val bytes = get(address.replace("{z}", "${StreetMap.ZOOM}").replace("{x}", "${tile.x}").replace("{y}", "${tile.y}"))
            save(bytes, file)
        }
    }

    private fun save(bytes: ByteArray, file: File) {
        val part = File(folder, "${file.name}.part")
        part.writeBytes(bytes)
        if (!part.renameTo(file)) throw IOException("Can't save the map")
    }

    /** Names of shops, schools and so on. All of the world is in one huge file, so this asks only for the parts with these squares. */
    private fun downloadPlaces(tiles: List<MapTile>) {
        val missing = tiles.filter { !isFresh(placesOf(it)) }
        if (missing.isEmpty()) return
        // There is a new edition each month, and old ones disappear.
        val editions = Regex("<Prefix>tiles/([0-9][^<]*)/</Prefix>").findAll(get("$PLACES?list-type=2&prefix=tiles/&delimiter=/").decodeToString())
        val edition = editions.map { it.groupValues[1] }.maxOrNull() ?: throw IOException("No places")
        fun read(part: FilePart): ByteArray {
            if (part.length !in 1..MOST_BYTES) throw IOException("A part of ${part.length} bytes")
            return get("${PLACES}tiles/$edition/places.pmtiles", part)
        }
        fun unpack(bytes: ByteArray) = if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) GZIPInputStream(bytes.inputStream()).use { it.readBytes() } else bytes
        val archive = TileArchive.read(read(TileArchive.start))
        val root = unpack(read(archive.root))
        for (tile in missing) {
            var step = archive.find(root, StreetMap.ZOOM, tile)
            var depth = 0
            while (step != null && !step.isTile && depth++ < 3) step = archive.find(unpack(read(step.part)), StreetMap.ZOOM, tile)
            save(if (step?.isTile == true) shops("${PLACES}tiles/$edition/places.pmtiles", step.part) else ByteArray(0), placesOf(tile))
        }
    }

    /**
     * What the game needs of one square of places. In the middle of a big city the whole square is 50 MB, more than a phone gives
     * a game, so it goes straight into a file.
     */
    private fun shops(address: String, part: FilePart): ByteArray {
        if (part.length !in 1..MOST_BYTES) throw IOException("A square of ${part.length} bytes")
        val whole = File(folder, "whole.part")
        try {
            get(address, part) { packed -> GZIPInputStream(packed).use { from -> whole.outputStream().use { from.copyTo(it) } } }
            return RandomAccessFile(whole, "r").use { shortenPlaces(BytesInFile(it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()))) }
        } finally {
            whole.delete()
        }
    }

    private class BytesInFile(private val buffer: ByteBuffer) : TileBytes {
        override val size get() = buffer.limit()
        override fun get(at: Int) = buffer.get(at)
        override fun copy(from: Int, until: Int) = ByteArray(until - from).also { (buffer.duplicate().position(from) as ByteBuffer).get(it) }
    }

    private fun get(address: String, part: FilePart? = null): ByteArray = get(address, part) { it.readBytes() } ?: ByteArray(0)

    /** Null when there is nothing at this address. */
    private fun <T> get(address: String, part: FilePart?, read: (InputStream) -> T): T? {
        val connection = URL(address).openConnection() as HttpURLConnection
        // After a good answer the line to the server stays open for the next question, which saves time.
        var isGood = false
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", "racing-game/$version (Android)")
            if (part != null) {
                connection.setRequestProperty("Range", "bytes=${part.offset}-${part.offset + part.length - 1}")
                // Without this answer, the whole file would come.
                if (connection.responseCode != 206) throw IOException("The places server said ${connection.responseCode}")
                return connection.inputStream.use(read).also { isGood = true }
            }
            // Open sea and the like.
            if (connection.responseCode == 204) return null
            if (connection.responseCode != 200) throw IOException("The map server said ${connection.responseCode}")
            return connection.inputStream.use(read).also { isGood = true }
        } finally {
            if (!isGood) connection.disconnect()
        }
    }

    companion object {
        val PERMISSIONS = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

        /** OpenStreetMap as vector tiles, free also for commercial use: https://openfreemap.org */
        private const val SERVER = "https://tiles.openfreemap.org/planet"

        /** Shops, schools and so on from the Overture Maps Foundation, free also for commercial use: https://docs.overturemaps.org */
        private const val PLACES = "https://overturemaps-extras-us-west-2.s3.us-west-2.amazonaws.com/"
        private const val MOST_BYTES = 20_000_000

        /** Milliseconds. */
        private const val RECENT = 120_000L
        private const val LOCATE_FOR = 12_000L
        private const val KEEP = 30L * 24 * 3600 * 1000

        /** Metres. */
        private const val GOOD = 60f
    }
}
