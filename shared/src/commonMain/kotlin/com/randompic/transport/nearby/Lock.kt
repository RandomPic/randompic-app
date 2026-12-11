package com.randompic.transport.nearby

/**
 * A reentrant lock. Nearby calls back on its own thread while the session controller calls from
 * another, and a simulated radio calls back from inside a call: the same thread must be able to
 * take the lock again.
 */
internal interface ReentrantLock {
    fun lock()
    fun unlock()
}

internal expect fun newReentrantLock(): ReentrantLock

internal inline fun <T> ReentrantLock.withLock(block: () -> T): T {
    lock()
    try {
        return block()
    } finally {
        unlock()
    }
}
