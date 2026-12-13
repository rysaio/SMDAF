package com.smdaf.app.data.bilibili

class TtlLruCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private data class Entry<V>(val value: V, val expiresAtMs: Long)

    private val store = object : LinkedHashMap<K, Entry<V>>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, Entry<V>>?): Boolean =
            size > maxEntries
    }

    @Synchronized
    fun get(key: K): V? {
        val entry = store[key] ?: return null
        if (entry.expiresAtMs <= nowMs()) {
            store.remove(key)
            return null
        }
        return entry.value
    }

    @Synchronized
    fun put(key: K, value: V, ttlMs: Long) {
        if (ttlMs <= 0L) return remove(key)
        store[key] = Entry(value, nowMs() + ttlMs)
    }

    @Synchronized
    fun putUntil(key: K, value: V, expiresAtMs: Long) {
        if (expiresAtMs <= nowMs()) return remove(key)
        store[key] = Entry(value, expiresAtMs)
    }

    @Synchronized
    fun take(key: K): V? {
        val entry = store.remove(key) ?: return null
        return if (entry.expiresAtMs <= nowMs()) null else entry.value
    }

    @Synchronized
    fun remove(key: K) {
        store.remove(key)
    }

    @Synchronized
    fun clear() {
        store.clear()
    }
}
