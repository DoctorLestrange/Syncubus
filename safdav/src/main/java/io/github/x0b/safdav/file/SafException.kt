package io.github.x0b.safdav.file

open class SafException : RuntimeException {
    constructor() : super("Unknown Error")
    constructor(message: String?) : super(message)
    constructor(cause: Throwable?) : super(cause)
}
