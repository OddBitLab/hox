package com.oddbitlab.hox.update

import java.math.BigInteger
import java.security.MessageDigest

/** Small, dependency-free Ed25519 verifier (RFC 8032). Only verification is implemented; Hox never handles a private key. */
internal object Ed25519 {
    private val P = BigInteger.valueOf(2).pow(255).subtract(BigInteger.valueOf(19))
    private val Q = BigInteger.valueOf(2).pow(252).add(BigInteger("27742317777372353535851937790883648493"))
    private val D = BigInteger("37095705934669439343138083508754565189542113879843219016388785533085940283555")
    private val I = BigInteger("19681161376707505956807079304988542015446066515923890162744021073123829784752")
    private val ZERO = BigInteger.ZERO
    private val ONE = BigInteger.ONE

    private data class Point(val x: BigInteger, val y: BigInteger)
    private val base = run {
        val y = BigInteger("4").multiply(BigInteger("5").modInverse(P)).mod(P)
        val x = recoverX(y, false) ?: throw IllegalStateException()
        Point(x, y)
    }
    private val identity = Point(ZERO, ONE)

    val publicKey: ByteArray = java.util.Base64.getDecoder().decode(UPDATE_PUBLIC_KEY_BASE64)

    fun verify(signature: ByteArray, message: ByteArray, key: ByteArray = publicKey): Boolean {
        if (signature.size != 64 || key.size != 32) return false
        val rBytes = signature.copyOfRange(0, 32)
        val s = littleEndian(signature.copyOfRange(32, 64))
        if (s >= Q) return false
        val a = decodePoint(key) ?: return false
        val r = decodePoint(rBytes) ?: return false
        val digest = MessageDigest.getInstance("SHA-512")
        digest.update(rBytes); digest.update(key); digest.update(message)
        val h = littleEndian(digest.digest()).mod(Q)
        return multiply(base, s) == add(r, multiply(a, h))
    }

    private fun littleEndian(bytes: ByteArray) = BigInteger(1, bytes.reversedArray())

    private fun recoverX(y: BigInteger, odd: Boolean): BigInteger? {
        if (y >= P) return null
        val yy = y.multiply(y).mod(P)
        val numerator = yy.subtract(ONE).mod(P)
        val denominator = D.multiply(yy).add(ONE).mod(P)
        val v = numerator.multiply(denominator.modInverse(P)).mod(P)
        var x = v.modPow(P.add(BigInteger.valueOf(3)).divide(BigInteger.valueOf(8)), P)
        if (x.multiply(x).subtract(v).mod(P) != ZERO) x = x.multiply(I).mod(P)
        if (x.multiply(x).subtract(v).mod(P) != ZERO) return null
        if (x.testBit(0) != odd) x = P.subtract(x).mod(P)
        if (x == ZERO && odd) return null
        return x
    }

    private fun decodePoint(encoded: ByteArray): Point? {
        if (encoded.size != 32) return null
        val bytes = encoded.copyOf()
        val odd = (bytes[31].toInt() and 0x80) != 0
        bytes[31] = (bytes[31].toInt() and 0x7f).toByte()
        val y = littleEndian(bytes)
        if (y >= P) return null
        val x = recoverX(y, odd) ?: return null
        return Point(x, y)
    }

    private fun add(a: Point, b: Point): Point {
        val xxyy = a.x.multiply(b.x).multiply(a.y).multiply(b.y).mod(P)
        val dxxyy = D.multiply(xxyy).mod(P)
        val xNum = a.x.multiply(b.y).add(b.x.multiply(a.y)).mod(P)
        val xDen = ONE.add(dxxyy).mod(P).modInverse(P)
        val yNum = a.y.multiply(b.y).add(a.x.multiply(b.x)).mod(P)
        val yDen = ONE.subtract(dxxyy).mod(P).modInverse(P)
        return Point(xNum.multiply(xDen).mod(P), yNum.multiply(yDen).mod(P))
    }

    private fun multiply(point: Point, scalar: BigInteger): Point {
        var result = identity
        var addend = point
        for (bit in 0 until scalar.bitLength()) {
            if (scalar.testBit(bit)) result = add(result, addend)
            if (bit + 1 < scalar.bitLength()) addend = add(addend, addend)
        }
        return result
    }
}
