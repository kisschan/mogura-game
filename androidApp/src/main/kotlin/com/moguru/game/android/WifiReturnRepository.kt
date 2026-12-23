package com.moguru.game.android

import android.content.Context
import android.util.AtomicFile
import com.moguru.game.wifi.WifiReturnInfo
import java.io.File
import java.io.IOException

/**
 * What a participant's device keeps to get back to its room or match (requirements 17.7): the match ID
 * and the secret of its seat, and nothing of the game. It is a file of its own and never touches the
 * match save of this device.
 */
interface WifiReturnRepository {
    /** Null when there is nothing to return to, or when what was stored cannot be read. */
    fun load(): WifiReturnInfo?

    /** Replaces what was stored; null removes it. Returns only when that has been committed. */
    fun save(info: WifiReturnInfo?)
}

class MemoryWifiReturnRepository(private var value: WifiReturnInfo? = null) : WifiReturnRepository {
    override fun load() = value
    override fun save(info: WifiReturnInfo?) { value = info }
}

private const val WIFI_RETURN_FORMAT = "1"

internal fun encodeWifiReturn(info: WifiReturnInfo): String = "$WIFI_RETURN_FORMAT\n${info.matchId}\n${info.secret}\n"

/** Anything else than what [encodeWifiReturn] writes is nothing to return with. */
internal fun decodeWifiReturn(text: String): WifiReturnInfo? {
    val lines = text.split("\n")
    if (lines.size != 4 || lines[0] != WIFI_RETURN_FORMAT || lines[3].isNotEmpty()) return null
    return runCatching { WifiReturnInfo(lines[1], lines[2]) }.getOrNull()
}

/** All instances share one lock, like the match save. */
internal class AtomicWifiReturnRepository(file: File) : WifiReturnRepository {
    private val atomic = AtomicFile(file)

    override fun load(): WifiReturnInfo? = synchronized(lock) {
        val bytes = try {
            atomic.openRead().use { it.readBytes() }
        } catch (e: IOException) {
            // Nothing was stored, or it cannot be read: either way there is nothing to return with.
            return@synchronized null
        }
        decodeWifiReturn(bytes.toString(Charsets.UTF_8))
    }

    override fun save(info: WifiReturnInfo?): Unit = synchronized(lock) {
        if (info == null) {
            atomic.delete()
            if (atomic.baseFile.exists()) throw IOException("Wi-Fi return information could not be removed")
            return@synchronized
        }
        val bytes = encodeWifiReturn(info).toByteArray(Charsets.UTF_8)
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            stream.fd.sync()
            atomic.finishWrite(stream)
        } catch (e: Exception) {
            atomic.failWrite(stream)
            throw e
        }
        if (!atomic.openRead().use { it.readBytes() }.contentEquals(bytes)) {
            throw IOException("Wi-Fi return information could not be verified")
        }
    }

    companion object {
        private val lock = Any()
    }
}

internal fun defaultWifiReturnRepository(context: Context): WifiReturnRepository =
    AtomicWifiReturnRepository(File(context.applicationContext.filesDir, "wifi/return.txt"))
