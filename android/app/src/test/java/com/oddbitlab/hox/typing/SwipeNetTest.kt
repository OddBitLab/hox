package com.oddbitlab.hox.typing

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

// The Kotlin forward pass against torch's probabilities for 50 dev swipes (work folder's py/netref.py).
class SwipeNetTest {
    @Test fun emissionsMatchTorch() {
        val net = SwipeNet.load(File("src/main/assets/typing/swipe.bin").readBytes())
        val bytes = GZIPInputStream(javaClass.getResourceAsStream("/swipe-net-ref.bin.gz")!!).use { it.readBytes() }
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val swipes = data.int
        assertEquals(50, swipes)
        var worst = 0f
        repeat(swipes) {
            val count = data.int; val keys = data.int
            val keyX = DoubleArray(keys); val keyY = DoubleArray(keys)
            for (k in 0 until keys) { keyX[k] = data.float.toDouble(); keyY[k] = data.float.toDouble() }
            val xs = DoubleArray(count); val ys = DoubleArray(count); val times = DoubleArray(count)
            for (i in 0 until count) { xs[i] = data.float.toDouble(); ys[i] = data.float.toDouble(); times[i] = data.float.toDouble() }
            val read = net.emissions(xs, ys, times, count, keyX, keyY)
            assertEquals(SwipeNet.STEPS * (1 + keys), read.size)
            for (v in read) worst = maxOf(worst, abs(v - (data.short.toInt() and 0xffff) / 65535f))
        }
        assertTrue("worst difference $worst", worst < 2e-3f)
    }
}
