package com.randompic.transport.nearby

internal actual fun newReentrantLock(): ReentrantLock = object : ReentrantLock {
    private val lock = java.util.concurrent.locks.ReentrantLock()
    override fun lock() = lock.lock()
    override fun unlock() = lock.unlock()
}
