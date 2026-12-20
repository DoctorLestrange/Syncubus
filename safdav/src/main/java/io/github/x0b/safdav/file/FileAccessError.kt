package io.github.x0b.safdav.file

/**
 * A general file access error, often a result of an [java.io.IOException].
 */
class FileAccessError : SafException {
    /**
     * Create a new FileAccessError with cause
     * @param cause the actual Throwable
     */
    constructor(cause: Throwable?) : super(cause)

    /**
     * Create a new FileAccessError without a specific cause
     */
    constructor() : super("Could not access file")
}
