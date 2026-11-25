package com.bartmr.phonekey.keys

import kotlinx.coroutines.sync.Mutex

class CommandLock {
    private val mutex = Mutex()

    fun tryAcquire(): Boolean = mutex.tryLock()

    fun release() {
        mutex.unlock()
    }
}
