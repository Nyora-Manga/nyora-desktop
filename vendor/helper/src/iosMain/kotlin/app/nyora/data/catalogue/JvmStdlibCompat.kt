package app.nyora.data.catalogue

/** kotlin.collections.sortedMapOf, JVM-only in the standard library. */
internal fun <K : Comparable<K>, V> sortedMapOf(): java.util.TreeMap<K, V> = java.util.TreeMap()
