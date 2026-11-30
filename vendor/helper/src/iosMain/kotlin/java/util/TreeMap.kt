package java.util

/** java.util.TreeMap for comparable keys: iteration in ascending key order. */
class TreeMap<K : Comparable<K>, V> : AbstractMutableMap<K, V>() {
    private val backing = HashMap<K, V>()

    override fun put(key: K, value: V): V? = backing.put(key, value)

    override val entries: MutableSet<MutableMap.MutableEntry<K, V>>
        get() = SortedEntries()

    private inner class SortedEntries : AbstractMutableSet<MutableMap.MutableEntry<K, V>>() {
        override val size: Int get() = backing.size
        override fun add(element: MutableMap.MutableEntry<K, V>): Boolean {
            val had = backing.containsKey(element.key)
            backing[element.key] = element.value
            return !had
        }

        override fun iterator(): MutableIterator<MutableMap.MutableEntry<K, V>> {
            val sorted = backing.entries.sortedBy { it.key }.toMutableList()
            val it = sorted.iterator()
            return object : MutableIterator<MutableMap.MutableEntry<K, V>> {
                var last: MutableMap.MutableEntry<K, V>? = null
                override fun hasNext() = it.hasNext()
                override fun next() = it.next().also { last = it }
                override fun remove() { backing.remove(last!!.key) }
            }
        }
    }
}
