package dev.skyfall.portal.streaming

import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A one-shot handoff from the visible consent activity to exactly one capture owner. */
internal class ProjectionGate<T : Any> {
    class Request<T> internal constructor() {
        val id = UUID.randomUUID().toString()
        internal val latch = CountDownLatch(1)
        internal var result: T? = null
    }
    private var current: Request<T>? = null

    @Synchronized
    fun begin(): Request<T> {
        check(current == null) { "Another capture request is active" }
        return Request<T>().also { current = it }
    }

    @Synchronized
    fun complete(id: String?, result: T?): Boolean {
        val pending = current ?: return false
        if (pending.id != id || pending.latch.count == 0L) return false
        pending.result = result
        pending.latch.countDown()
        return true
    }

    fun await(request: Request<T>, seconds: Long): T? {
        if (!request.latch.await(seconds, TimeUnit.SECONDS)) return null
        synchronized(this) {
            if (current !== request) return null
            return request.result.also { request.result = null }
        }
    }

    @Synchronized
    fun release(request: Request<T>) {
        if (current === request) {
            current = null
            request.result = null
            request.latch.countDown()
        }
    }

    @Synchronized
    fun active() = current != null
}
