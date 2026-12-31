package dev.apkworkbench.runtime.store

import dev.apkworkbench.runtime.engine.RuntimeEventSink
import dev.apkworkbench.runtime.model.RuntimeEvent

/** Bridges collectors to durable storage. Collector failures should be handled by coordinator. */
class DatabaseRuntimeEventSink(private val database: RuntimeEventDatabase) : RuntimeEventSink {
    override fun emit(event: RuntimeEvent) {
        database.insertEvent(event)
    }
}