package java.util.concurrent

import app.nyora.data.engine.synchronized

/** java.util.concurrent.ConcurrentHashMap as a lock-guarded map (the engines use it as a small cache). */
class ConcurrentHashMap<K : Any, V : Any> : AbstractMutableMap<K, V>() {
    private val backing = LinkedHashMap<K, V>()

    override val size: Int get() = synchronized(this) { backing.size }
    override fun get(key: K): V? = synchronized(this) { backing[key] }
    override fun containsKey(key: K): Boolean = synchronized(this) { backing.containsKey(key) }
    override fun put(key: K, value: V): V? = synchronized(this) { backing.put(key, value) }
    override fun remove(key: K): V? = synchronized(this) { backing.remove(key) }
    override fun clear() = synchronized(this) { backing.clear() }
    fun putIfAbsent(key: K, value: V): V? = synchronized(this) { backing[key] ?: run { backing[key] = value; null } }

    fun compute(key: K, remapping: (K, V?) -> V?): V? = synchronized(this) {
        val next = remapping(key, backing[key])
        if (next == null) backing.remove(key) else backing[key] = next
        next
    }

    fun computeIfAbsent(key: K, mapping: (K) -> V?): V? = synchronized(this) {
        backing[key] ?: mapping(key)?.also { backing[key] = it }
    }

    override val entries: MutableSet<MutableMap.MutableEntry<K, V>>
        get() = synchronized(this) { LinkedHashMap(backing).entries }
}
