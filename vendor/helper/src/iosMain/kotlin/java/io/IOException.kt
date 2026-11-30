package java.io

open class IOException(message: String? = null, cause: Throwable? = null) : Exception(message, cause) {
    constructor(cause: Throwable?) : this(cause?.toString(), cause)
}
