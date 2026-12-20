package io.github.x0b.safdav.file

class ItemNotFoundException : SafException {
    constructor() : super("Item not found or no longer accessible for user")
    constructor(cause: Throwable?) : super(cause)
}
