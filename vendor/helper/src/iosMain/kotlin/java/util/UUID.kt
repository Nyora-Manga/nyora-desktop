package java.util

import platform.Foundation.NSUUID

class UUID private constructor(private val value: String) {
    override fun toString(): String = value
    override fun equals(other: Any?): Boolean = other is UUID && other.value == value
    override fun hashCode(): Int = value.hashCode()

    companion object {
        /** Random (version 4) UUID, lower-case like Java's toString. */
        fun randomUUID(): UUID = UUID(NSUUID().UUIDString.lowercase())
    }
}
