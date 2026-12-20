package com.oddbitlab.hox.keyboard

import android.content.SharedPreferences

/** A SharedPreferences in memory whose reads can be counted and whose listeners fire as Android's do. Tests use it to
 * measure how often a hot path looks at settings, and to prove a cached value goes when its own key changes. */
internal class CountingPrefs : SharedPreferences {
    private val lock = Any()
    private val values = HashMap<String, Any?>()
    private val listeners = LinkedHashSet<SharedPreferences.OnSharedPreferenceChangeListener>()
    private val counts = LinkedHashMap<String, Int>()

    val reads: Int get() = synchronized(lock) { counts.values.sum() }
    val readsByKey: Map<String, Int> get() = synchronized(lock) { LinkedHashMap(counts) }
    fun resetReads() = synchronized(lock) { counts.clear() }

    private fun <T> read(key: String, value: () -> T): T {
        synchronized(lock) { counts[key] = (counts[key] ?: 0) + 1 }
        return value()
    }

    override fun getAll(): MutableMap<String, *> = synchronized(lock) { HashMap(values) }
    override fun getString(key: String, def: String?): String? = read(key) { synchronized(lock) { values[key] as String? ?: def } }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, def: MutableSet<String>?): MutableSet<String>? =
        read(key) { synchronized(lock) { (values[key] as MutableSet<String>?)?.toMutableSet() ?: def } }
    override fun getInt(key: String, def: Int): Int = read(key) { synchronized(lock) { values[key] as Int? ?: def } }
    override fun getLong(key: String, def: Long): Long = read(key) { synchronized(lock) { values[key] as Long? ?: def } }
    override fun getFloat(key: String, def: Float): Float = read(key) { synchronized(lock) { values[key] as Float? ?: def } }
    override fun getBoolean(key: String, def: Boolean): Boolean = read(key) { synchronized(lock) { values[key] as Boolean? ?: def } }
    override fun contains(key: String): Boolean = read(key) { synchronized(lock) { values.containsKey(key) } }

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        synchronized(lock) { listeners.add(listener) }
    }
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) {
        synchronized(lock) { listeners.remove(listener) }
    }

    private fun fire(key: String?) {
        val snapshot = synchronized(lock) { listeners.toList() }
        for (listener in snapshot) listener.onSharedPreferenceChanged(this, key)
    }

    private inner class Editor : SharedPreferences.Editor {
        private val writes = LinkedHashMap<String, Any?>()
        private val removals = LinkedHashSet<String>()
        private var clearing = false

        override fun putString(key: String, value: String?) = apply { writes[key] = value; removals.remove(key) }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { writes[key] = values?.toMutableSet(); removals.remove(key) }
        override fun putInt(key: String, value: Int) = apply { writes[key] = value; removals.remove(key) }
        override fun putLong(key: String, value: Long) = apply { writes[key] = value; removals.remove(key) }
        override fun putFloat(key: String, value: Float) = apply { writes[key] = value; removals.remove(key) }
        override fun putBoolean(key: String, value: Boolean) = apply { writes[key] = value; removals.remove(key) }
        override fun remove(key: String) = apply { writes.remove(key); removals.add(key) }
        override fun clear() = apply { clearing = true; writes.clear(); removals.clear() }

        override fun commit(): Boolean {
            val changed = ArrayList<String>()
            var cleared = false
            synchronized(lock) {
                if (clearing) {
                    cleared = values.isNotEmpty()
                    values.clear()
                }
                for ((key, value) in writes) {
                    values[key] = value
                    changed.add(key)
                }
                for (key in removals) {
                    values.remove(key)
                    changed.add(key)
                }
            }
            if (cleared) fire(null)
            for (key in changed) fire(key)
            return true
        }
        override fun apply() { commit() }
    }
}
