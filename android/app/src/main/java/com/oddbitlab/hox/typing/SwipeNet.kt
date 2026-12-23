package com.oddbitlab.hox.typing

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** The network that reads a swipe for [SwipeDecoder]: from the finger's path and where the letter keys are, never
 * which letters they are, the probability at each of 64 moments that the finger is on each key or between
 * letters (the blank). Our own training; this is the forward pass alone, of the file the trainer exports (a
 * little-endian uint32, that many bytes of JSON naming each tensor's shape and offset in floats, then the floats;
 * BatchNorm already folded into the depthwise convolutions). Each channel is its own array of the 64 moments, so
 * the inner loops are `out[t] += w * in[t]` with one index, which the compilers (ART's too) turn into vector code.
 * One set of buffers per thread: the preview and the lift may read at the same time. */
internal class SwipeNet private constructor(
    private val width: Int, private val blocks: Int, private val expand: Int, private val components: Int,
    private val dilations: IntArray, private val seesPosition: Boolean, private val tensors: Map<String, FloatArray>,
) {
    private class Block(val dw: FloatArray, val dwBias: FloatArray, val up: FloatArray, val upBias: FloatArray,
                        val down: FloatArray, val downBias: FloatArray, val se1: FloatArray, val se1Bias: FloatArray,
                        val se2: FloatArray, val se2Bias: FloatArray, val dilation: Int)

    private fun tensor(name: String, size: Int): FloatArray {
        val found = requireNotNull(tensors[name]) { "no tensor $name" }
        require(found.size == size) { "tensor $name holds ${found.size}, not $size" }
        return found
    }

    private val outputs = 1 + 5 * components
    private val stem = tensor("stem.weight", width * FEATURES * 5)
    private val stemBias = tensor("stem.bias", width)
    private val layers = Array(blocks) { i ->
        val n = "blocks.$i."
        val wide = expand * width
        Block(tensor(n + "dw.weight", width * 7), tensor(n + "dw.bias", width),
            tensor(n + "up.weight", wide * width), tensor(n + "up.bias", wide),
            tensor(n + "down.weight", width * wide), tensor(n + "down.bias", width),
            tensor(n + "se1.weight", width / 4 * width), tensor(n + "se1.bias", width / 4),
            tensor(n + "se2.weight", width * (width / 4)), tensor(n + "se2.bias", width),
            dilations[i % dilations.size])
    }
    private val head = tensor("head.weight", outputs * width)
    private val headBias = tensor("head.bias", outputs)

    private inner class Scratch {
        val features = channels(FEATURES)
        val x = channels(width); val y = channels(width)
        val wide = channels(expand * width)
        val out = channels(outputs)
        val mean = FloatArray(width); val squeezed = FloatArray(width / 4)
        val pathX = DoubleArray(STEPS); val pathY = DoubleArray(STEPS)
        // The last swipe read and its probabilities: with two typing languages both read the same path.
        var input = FloatArray(0)
        var probabilities = FloatArray(0)
    }

    private val scratch = object : ThreadLocal<Scratch>() {
        override fun initialValue() = Scratch()
    }

    /** The probabilities for a swipe along the points ([xs], [ys], the first [count], at [times] seconds) over keys
     * centred at ([keyX], [keyY]), points and keys in key pitches from any common origin: [STEPS] rows of
     * 1 + keys, the blank first, then the keys in the order given; each row sums to 1, or a
     * little more where a key the path crosses is given its share of [crossed] ([SwipeDecoder.Parameters.crossedKey]). */
    fun emissions(xs: DoubleArray, ys: DoubleArray, times: DoubleArray, count: Int, keyX: DoubleArray, keyY: DoubleArray,
                  crossed: Double = 0.0): FloatArray {
        val s = scratch.get() ?: Scratch().also { scratch.set(it) }
        val duration = resample(xs, ys, times, count, s.pathX, s.pathY).toFloat()
        val keys = keyX.size
        // The network sees points and keys from the middle of the keys.
        var left = Float.POSITIVE_INFINITY; var right = Float.NEGATIVE_INFINITY
        var top = Float.POSITIVE_INFINITY; var bottom = Float.NEGATIVE_INFINITY
        for (k in 0 until keys) {
            left = min(left, keyX[k].toFloat()); right = max(right, keyX[k].toFloat())
            top = min(top, keyY[k].toFloat()); bottom = max(bottom, keyY[k].toFloat())
        }
        val centreX = (left + right) / 2; val centreY = (top + bottom) / 2
        val input = FloatArray(2 * STEPS + 1 + 2 * keys)
        for (t in 0 until STEPS) { input[t] = s.pathX[t].toFloat() - centreX; input[STEPS + t] = s.pathY[t].toFloat() - centreY }
        input[2 * STEPS] = duration
        for (k in 0 until keys) {
            input[2 * STEPS + 1 + k] = keyX[k].toFloat() - centreX
            input[2 * STEPS + 1 + keys + k] = keyY[k].toFloat() - centreY
        }
        if (input.contentEquals(s.input)) return s.probabilities.copyOf().also { cross(it, input, keys, crossed.toFloat()) }
        features(input, duration, s.features)
        convolve(s.features, s.x, stem, stemBias, 5)
        for (layer in layers) block(layer, s)
        convolve(s.x, s.out, head, headBias, 1)
        val probabilities = emit(s.out, input, keys)
        s.input = input; s.probabilities = probabilities
        return probabilities.copyOf().also { cross(it, input, keys, crossed.toFloat()) }
    }

    /** Raises each key's probability while the finger is within [REACH] of it to at least its share of [crossed]: the
     * length moved then against the way across, so a fast crossing gets as much as a slow one and a rest nothing. */
    private fun cross(probabilities: FloatArray, input: FloatArray, keys: Int, crossed: Float) {
        if (crossed <= 0) return
        fun step(from: Int): Float {
            val dx = input[from + 1] - input[from]; val dy = input[STEPS + from + 1] - input[STEPS + from]
            return sqrt(dx * dx + dy * dy)
        }
        for (t in 1 until STEPS - 1) {
            val least = crossed * min(1f, (step(t - 1) + step(t)) / 2 / (2 * REACH))
            for (k in 0 until keys) {
                val dx = input[2 * STEPS + 1 + k] - input[t]; val dy = input[2 * STEPS + 1 + keys + k] - input[STEPS + t]
                val at = t * (1 + keys) + 1 + k
                if (dx * dx + dy * dy < REACH * REACH) probabilities[at] = max(probabilities[at], least)
            }
        }
    }

    /** Twelve numbers a moment: where the finger is, its velocity and acceleration, speed (also against the swipe's
     * mean), the turn's sine and cosine, the swipe's duration and its length. */
    private fun features(path: FloatArray, duration: Float, f: Array<FloatArray>) {
        val vx = FloatArray(STEPS); val vy = FloatArray(STEPS)
        val stepX = FloatArray(STEPS - 1); val stepY = FloatArray(STEPS - 1); val steps = FloatArray(STEPS - 1)
        var total = 0f; var length = 0f
        for (t in 0 until STEPS) {
            val before = max(t - 1, 0); val after = min(t + 1, STEPS - 1)
            vx[t] = (path[after] - path[before]) / 2
            vy[t] = (path[STEPS + after] - path[STEPS + before]) / 2
            total += sqrt(vx[t] * vx[t] + vy[t] * vy[t])
            if (t < STEPS - 1) {
                stepX[t] = path[t + 1] - path[t]; stepY[t] = path[STEPS + t + 1] - path[STEPS + t]
                steps[t] = sqrt(stepX[t] * stepX[t] + stepY[t] * stepY[t])
                length += steps[t]
            }
        }
        val mean = max(total / STEPS, 1e-6f)
        val logDuration = ln(max(duration, 0.01f))
        for (t in 0 until STEPS) {
            val before = max(t - 1, 0); val after = min(t + 1, STEPS - 1)
            val speed = sqrt(vx[t] * vx[t] + vy[t] * vy[t])
            var sine = 0f; var cosine = 1f
            if (t > 0 && t < STEPS - 1 && steps[t - 1] >= 1e-3f && steps[t] >= 1e-3f) {
                val den = steps[t - 1] * steps[t]
                sine = (stepX[t - 1] * stepY[t] - stepY[t - 1] * stepX[t]) / den
                cosine = (stepX[t - 1] * stepX[t] + stepY[t - 1] * stepY[t]) / den
            }
            f[0][t] = if (seesPosition) path[t] / 5 else 0f
            f[1][t] = if (seesPosition) path[STEPS + t] / 1.5f else 0f
            f[2][t] = vx[t]
            f[3][t] = vy[t]
            f[4][t] = (vx[after] - vx[before]) / 2
            f[5][t] = (vy[after] - vy[before]) / 2
            f[6][t] = speed
            f[7][t] = speed / mean
            f[8][t] = sine
            f[9][t] = cosine
            f[10][t] = logDuration
            f[11][t] = length / 10
        }
    }

    /** A same-length convolution of the channels of [x] into those of [out], [taps] wide (odd): eight inputs a pass for
     * the one-tap ones, where nearly all the work is, else four. */
    private fun convolve(x: Array<FloatArray>, out: Array<FloatArray>, w: FloatArray, bias: FloatArray, taps: Int) {
        val inputs = x.size
        for (o in out.indices) {
            val to = out[o]
            to.fill(bias[o])
            var at = o * inputs * taps
            var i = 0
            while (taps == 1 && i + 8 <= inputs) {
                add8(to, x, i, w, at)
                at += 8
                i += 8
            }
            while (i + 4 <= inputs) {
                for (tap in 0 until taps) add4(to, x[i], x[i + 1], x[i + 2], x[i + 3],
                    w[at + tap], w[at + taps + tap], w[at + 2 * taps + tap], w[at + 3 * taps + tap], tap - taps / 2)
                at += 4 * taps
                i += 4
            }
            while (i < inputs) {
                for (tap in 0 until taps) add(to, x[i], w[at + tap], tap - taps / 2)
                at += taps
                i++
            }
        }
    }

    /** One residual block on [Scratch.x]: depthwise convolution, two pointwise ones around a SiLU, then each channel
     * scaled by what the whole swipe says of it (squeeze and excitation). */
    private fun block(b: Block, s: Scratch) {
        val x = s.x; val y = s.y
        for (c in 0 until width) {
            y[c].fill(b.dwBias[c])
            for (tap in 0 until 7) add(y[c], x[c], b.dw[c * 7 + tap], (tap - 3) * b.dilation)
        }
        convolve(y, s.wide, b.up, b.upBias, 1)
        for (channel in s.wide) silu(channel)
        convolve(s.wide, y, b.down, b.downBias, 1)
        for (c in 0 until width) {
            val from = y[c]
            var sum = 0f
            for (t in 0 until STEPS) sum += from[t]
            s.mean[c] = sum / STEPS
        }
        for (j in s.squeezed.indices) {
            var sum = b.se1Bias[j]
            for (c in 0 until width) sum += b.se1[j * width + c] * s.mean[c]
            s.squeezed[j] = silu(sum)
        }
        for (c in 0 until width) {
            var sum = b.se2Bias[c]
            for (j in s.squeezed.indices) sum += b.se2[c * s.squeezed.size + j] * s.squeezed[j]
            add(x[c], y[c], sigmoid(sum), 0)
        }
    }

    /** Each moment's head numbers as probabilities: a gate for "on a key", and for each key a mixture of
     * [components] Gaussians of where the finger means to be, offset from where it is. */
    private fun emit(h: Array<FloatArray>, input: FloatArray, keys: Int): FloatArray {
        val row = 1 + keys
        val result = FloatArray(STEPS * row)
        val logit = FloatArray(keys)
        val n = components
        val mx = FloatArray(n); val my = FloatArray(n); val ix = FloatArray(n); val iy = FloatArray(n)
        val weight = FloatArray(n); val term = FloatArray(n)
        for (t in 0 until STEPS) {
            for (j in 0 until n) {
                fun value(group: Int) = h[1 + group * n + j][t]
                mx[j] = input[t] + value(1); my[j] = input[STEPS + t] + value(2)
                val lx = value(3).coerceIn(LOG_SIGMA_MIN, LOG_SIGMA_MAX); val ly = value(4).coerceIn(LOG_SIGMA_MIN, LOG_SIGMA_MAX)
                ix[j] = exp(-lx); iy[j] = exp(-ly)
                weight[j] = value(0) - lx - ly
            }
            var highest = Float.NEGATIVE_INFINITY
            for (k in 0 until keys) {
                val x = input[2 * STEPS + 1 + k]; val y = input[2 * STEPS + 1 + keys + k]
                var peak = Float.NEGATIVE_INFINITY
                for (j in 0 until n) {
                    val ex = (x - mx[j]) * ix[j]; val ey = (y - my[j]) * iy[j]
                    term[j] = weight[j] - 0.5f * (ex * ex + ey * ey)
                    peak = max(peak, term[j])
                }
                var sum = 0f
                for (j in 0 until n) sum += exp(term[j] - peak)
                logit[k] = peak + ln(sum)
                highest = max(highest, logit[k])
            }
            var sum = 0f
            for (k in 0 until keys) { logit[k] = exp(logit[k] - highest); sum += logit[k] }
            val gate = h[0][t]
            val on = sigmoid(gate) / sum
            result[t * row] = sigmoid(-gate)
            for (k in 0 until keys) result[t * row + 1 + k] = on * logit[k]
        }
        return result
    }

    companion object {
        const val STEPS = 64
        private const val FEATURES = 12
        /** How near a key's centre the path crosses it, in key pitches. */
        private const val REACH = .5f
        private const val LOG_SIGMA_MIN = -2.5f
        private const val LOG_SIGMA_MAX = 1.5f
        /** The keyboard's one network, read from its asset off the main thread; null until then, and without it. */
        @Volatile var shared: SwipeNet? = null

        private fun channels(n: Int) = Array(n) { FloatArray(STEPS) }

        /** out[t] += w * x[t + shift], where x has that moment. */
        private fun add(out: FloatArray, x: FloatArray, w: Float, shift: Int) {
            for (t in max(0, -shift) until min(STEPS, STEPS - shift)) out[t] += w * x[t + shift]
        }

        /** [add] of four channels in one pass, so [out] is loaded and stored once for the four. */
        private fun add4(out: FloatArray, a: FloatArray, b: FloatArray, c: FloatArray, d: FloatArray,
                         wa: Float, wb: Float, wc: Float, wd: Float, shift: Int) {
            if (shift == 0) {
                for (t in 0 until STEPS) out[t] += wa * a[t] + wb * b[t] + wc * c[t] + wd * d[t]
            } else {
                for (t in max(0, -shift) until min(STEPS, STEPS - shift))
                    out[t] += wa * a[t + shift] + wb * b[t + shift] + wc * c[t + shift] + wd * d[t + shift]
            }
        }

        /** [add] of the eight channels of [x] from [i], unshifted, with the weights of [w] from [at]. */
        private fun add8(out: FloatArray, x: Array<FloatArray>, i: Int, w: FloatArray, at: Int) {
            val a = x[i]; val b = x[i + 1]; val c = x[i + 2]; val d = x[i + 3]
            val e = x[i + 4]; val f = x[i + 5]; val g = x[i + 6]; val h = x[i + 7]
            val wa = w[at]; val wb = w[at + 1]; val wc = w[at + 2]; val wd = w[at + 3]
            val we = w[at + 4]; val wf = w[at + 5]; val wg = w[at + 6]; val wh = w[at + 7]
            for (t in 0 until STEPS) out[t] += wa * a[t] + wb * b[t] + wc * c[t] + wd * d[t] +
                we * e[t] + wf * f[t] + wg * g[t] + wh * h[t]
        }

        private fun sigmoid(x: Float) = 1f / (1f + exp(-x))
        private fun silu(x: Float) = x / (1f + exp(-x))

        /** [silu] of a whole channel, with e^-x as a power of two: its whole part set in the exponent bits, the rest
         * a polynomial (off by under 1e-6 of the value), several times faster than the library's exp. */
        private fun silu(values: FloatArray) {
            for (t in 0 until STEPS) {
                val x = values[t]
                val power = min(126f, max(-126f, x * -1.4426950f))
                val biased = (power + 127f).toInt()
                val rest = power - (biased - 127)
                val part = 1f + rest * (0.6931531f + rest * (0.2401536f + rest * (0.0558263f +
                    rest * (0.0089893f + rest * 0.0018776f))))
                values[t] = x / (1f + Float.fromBits(biased shl 23) * part)
            }
        }

        /** The network in an exported file's bytes; throws when they aren't one. */
        fun load(bytes: ByteArray): SwipeNet {
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            val length = buffer.getInt(0)
            val header = String(bytes, 4, length, Charsets.UTF_8)
            fun number(name: String) = Regex("\"$name\": (\\d+)").find(header)!!.groupValues[1].toInt()
            fun list(text: String) = text.split(',').map { it.trim().toInt() }
            val floats = ByteBuffer.wrap(bytes, 4 + length, bytes.size - 4 - length).slice().order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val tensors = Regex("\"name\": \"([^\"]+)\", \"shape\": \\[([^]]*)], \"offset\": (\\d+)").findAll(header).associate { match ->
                val (name, shape, offset) = match.destructured
                val values = FloatArray(list(shape).fold(1, Int::times))
                floats.position(offset.toInt()); floats.get(values)
                name to values
            }
            val dilations = list(Regex("\"dilations\": \\[([^]]*)]").find(header)!!.groupValues[1]).toIntArray()
            return SwipeNet(number("W"), number("N"), number("E"), number("C"), dilations, "\"pos\": false" !in header, tensors)
        }

        /** The finger's path at [STEPS] evenly spaced times into the outputs, and how long it took (seconds), as the
         * training data was prepared: of points with one time the last counts (but the first stays where the finger
         * went down), and a path without any time passing is spaced by its length instead. */
        private fun resample(xs: DoubleArray, ys: DoubleArray, times: DoubleArray, count: Int, outX: DoubleArray, outY: DoubleArray): Double {
            var at = DoubleArray(count); var x = DoubleArray(count); var y = DoubleArray(count)
            var n = 0; var latest = 0.0
            for (i in 0 until count) {
                latest = max(latest, times[i] - times[0])
                if (n == 0 || latest > at[n - 1]) { at[n] = latest; x[n] = xs[i]; y[n] = ys[i]; n++ }
                else if (n > 1) { x[n - 1] = xs[i]; y[n - 1] = ys[i] }
            }
            val duration = at[n - 1] - at[0]
            if (n < 2 || duration <= 0) {
                n = count; x = xs; y = ys
                at = DoubleArray(count)
                for (i in 1 until count) {
                    val dx = xs[i] - xs[i - 1]; val dy = ys[i] - ys[i - 1]
                    at[i] = at[i - 1] + sqrt(dx * dx + dy * dy)
                }
            }
            val end = at[n - 1]
            var segment = 0
            for (step in 0 until STEPS) {
                val target = end * step / (STEPS - 1)
                while (segment < n - 2 && at[segment + 1] <= target) segment++
                if (step == STEPS - 1 || target >= end) { outX[step] = x[n - 1]; outY[step] = y[n - 1]; continue }
                val span = at[segment + 1] - at[segment]
                val t = if (span > 0) (target - at[segment]) / span else 0.0
                outX[step] = x[segment] + t * (x[segment + 1] - x[segment]); outY[step] = y[segment] + t * (y[segment + 1] - y[segment])
            }
            return max(duration, 0.0)
        }
    }
}
