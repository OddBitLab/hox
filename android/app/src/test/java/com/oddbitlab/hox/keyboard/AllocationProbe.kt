package com.oddbitlab.hox.keyboard

/** Bytes the current test thread has allocated. java.lang.management is not in Android's compile stubs, so the JDK's
 * interface is reached reflectively; unit tests run on the host JVM, where it exists. */
internal object AllocationProbe {
    private val read: (() -> Long)? = build()

    private fun build(): (() -> Long)? = try {
        val factory = Class.forName("java.lang.management.ManagementFactory")
        val bean = factory.getMethod("getThreadMXBean").invoke(null)
        val type = Class.forName("com.sun.management.ThreadMXBean")
        if (!type.isInstance(bean)) null else {
            val method = type.getMethod("getCurrentThreadAllocatedBytes")
            val reader: () -> Long = { method.invoke(bean) as Long }
            reader
        }
    } catch (_: Throwable) {
        null
    }

    fun bytes(): Long = read?.invoke() ?: -1L
}
