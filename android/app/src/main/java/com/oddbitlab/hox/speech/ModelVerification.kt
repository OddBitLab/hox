package com.oddbitlab.hox.speech

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.Locale

/** Reuses a successful SHA-256 check across process starts, keyed by the file's absolute path, length, lastModified
 * and expected hash, so an unchanged model is not hashed again at startup. A failed check is remembered in memory
 * for path, length, lastModified and expected hash, but only when the file was read to the end and its digest did not
 * match: a read error is not cached so the next check hashes again. */
internal object ModelVerification {
    private const val PREFS = "modelVerification"
    private val lock = Any()
    private val verified = object : LinkedHashMap<String, Boolean>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 32
    }
    private val failed = object : LinkedHashMap<String, Boolean>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 32
    }
    /** One counter per path, bumped by [clear], so a hash in flight cannot cache or persist a result cleared meanwhile. */
    private val clears = HashMap<String, Long>()
    /** The preferences last used by [matches], so [clear] can remove persisted markers without a Context. */
    @Volatile private var knownPrefs: SharedPreferences? = null

    private fun pathIdentity(file: File): String {
        val path = file.absolutePath
        return path.length.toString() + ":" + path + "|"
    }

    private fun identity(file: File): String = pathIdentity(file) + file.length() + "|" + file.lastModified()

    private enum class HashResult { Match, Mismatch, Unreadable }

    fun matches(file: File, context: Context?, size: Long, sha256: String, prefix: String,
                open: (File) -> InputStream = { it.inputStream() }): Boolean {
        if (!file.isFile || file.length() != size) return false
        val pathKey = prefix + pathIdentity(file)
        val expected = sha256.lowercase(Locale.ROOT)
        val startIdentity = identity(file)
        val markerKey = prefix + startIdentity + "|" + expected
        val failedKey = markerKey
        val generation = synchronized(lock) {
            if (failed.containsKey(failedKey)) return false
            clears[pathKey] ?: 0L
        }
        val prefs = context?.let { (it.applicationContext ?: it).getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
            ?.also { knownPrefs = it }
        if (prefs != null) {
            if (prefs.getBoolean(markerKey, false)) return true
        } else {
            synchronized(lock) { if (verified.containsKey(markerKey)) return true }
        }
        when (hashMatches(file, expected, open)) {
            HashResult.Match -> {
                synchronized(lock) {
                    if ((clears[pathKey] ?: 0L) == generation && identity(file) == startIdentity) {
                        verified.keys.removeAll { it.startsWith(pathKey) && it != markerKey }
                        verified[markerKey] = true
                        if (prefs != null) writeMarker(prefs, pathKey, markerKey)
                    }
                }
                return true
            }
            HashResult.Mismatch -> {
                synchronized(lock) {
                    if ((clears[pathKey] ?: 0L) == generation && identity(file) == startIdentity) failed[failedKey] = true
                }
                return false
            }
            HashResult.Unreadable -> return false
        }
    }

    /** Writes [markerKey] and drops older persisted markers for the same path, so stale keys do not pile up. */
    private fun writeMarker(prefs: SharedPreferences, pathKey: String, markerKey: String) {
        val edit = prefs.edit()
        prefs.all.keys.forEach { key ->
            if (key.startsWith(pathKey) && key != markerKey) edit.remove(key)
        }
        edit.putBoolean(markerKey, true).apply()
    }

    /** Forgets every in-memory and persisted result for [file]'s path, whatever its length, time or expected hash. */
    fun clear(file: File, prefix: String, context: Context? = null) {
        val pathKey = prefix + pathIdentity(file)
        val prefs = context?.let { (it.applicationContext ?: it).getSharedPreferences(PREFS, Context.MODE_PRIVATE) }
            ?.also { knownPrefs = it } ?: knownPrefs
        synchronized(lock) {
            clears[pathKey] = (clears[pathKey] ?: 0L) + 1
            verified.keys.removeAll { it.startsWith(pathKey) }
            failed.keys.removeAll { it.startsWith(pathKey) }
            if (prefs != null) {
                val edit = prefs.edit()
                var removed = false
                prefs.all.keys.forEach { key ->
                    if (key.startsWith(pathKey)) {
                        edit.remove(key)
                        removed = true
                    }
                }
                if (removed) edit.apply()
            }
        }
    }

    private fun hashMatches(file: File, expected: String, open: (File) -> InputStream): HashResult {
        val digest = MessageDigest.getInstance("SHA-256")
        val completed = runCatching {
            open(file).use { input ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
        }.isSuccess
        if (!completed) return HashResult.Unreadable
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return if (actual.equals(expected, ignoreCase = true)) HashResult.Match else HashResult.Mismatch
    }
}
