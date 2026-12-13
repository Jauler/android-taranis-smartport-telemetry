package crazydude.com.telemetry.ingestion

import java.io.File

/**
 * The last zones document downloaded, kept in [dir] so that the zones are there without a
 * network: the GeoJSON as served, and beside it its ETag and when it was downloaded.
 */
class ZoneStore(private val dir: File) {

    class Stored(val json: String, val etag: String?, val fetchedAtMs: Long)

    private val data = File(dir, "uas.geojson")
    private val meta = File(dir, "uas.meta")

    /** The stored copy, or null if there is none (or it cannot be read). */
    fun load(): Stored? {
        return try {
            if (!data.isFile) return null
            val lines = if (meta.isFile) meta.readLines() else emptyList()
            val fetchedAt = lines.getOrNull(0)?.toLongOrNull() ?: data.lastModified()
            val etag = lines.getOrNull(1)?.takeIf { it.isNotEmpty() }
            Stored(data.readText(), etag, fetchedAt)
        } catch (e: Exception) {
            null
        }
    }

    /** Replaces the stored copy. Atomic: a failed write leaves the old copy as it was. */
    fun save(json: String, etag: String?, fetchedAtMs: Long) {
        dir.mkdirs()
        writeAtomically(data, json)
        saveMeta(etag, fetchedAtMs)
    }

    /** The server says the stored copy is still current: only its time changes. */
    fun touch(etag: String?, fetchedAtMs: Long) {
        if (data.isFile) saveMeta(etag, fetchedAtMs)
    }

    private fun saveMeta(etag: String?, fetchedAtMs: Long) {
        writeAtomically(meta, "$fetchedAtMs\n${etag ?: ""}\n")
    }

    private fun writeAtomically(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            tmp.delete()
            throw java.io.IOException("Cannot replace $target")
        }
    }
}
