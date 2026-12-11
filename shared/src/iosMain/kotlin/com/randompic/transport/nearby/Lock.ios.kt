package com.randompic.transport.nearby

import platform.Foundation.NSRecursiveLock

internal actual fun newReentrantLock(): ReentrantLock = object : ReentrantLock {
    private val lock = NSRecursiveLock()
    override fun lock() = lock.lock()
    override fun unlock() = lock.unlock()
}
