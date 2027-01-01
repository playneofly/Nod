package com.nod.vpn.data.warp

import java.math.BigInteger
import java.security.SecureRandom
import java.util.Base64

/**
 * Pure-Kotlin RFC 7748 X25519 key pair generator (works across API 26+).
 * Used exclusively to register a free Cloudflare WARP WireGuard device key locally.
 */
object X25519KeyGen {

    private val P = BigInteger.valueOf(2).pow(255).subtract(BigInteger.valueOf(19))
    private val A24 = BigInteger.valueOf(121665)
    private val BASE_POINT = ByteArray(32).apply { this[0] = 9 }

    data class KeyPair(
        val privateKeyBase64: String,
        val publicKeyBase64: String
    )

    fun generateKeyPair(random: SecureRandom = SecureRandom()): KeyPair {
        val priv = ByteArray(32)
        random.nextBytes(priv)
        // RFC 7748 scalar clamping
        priv[0] = (priv[0].toInt() and 248).toByte()
        priv[31] = (priv[31].toInt() and 127).toByte()
        priv[31] = (priv[31].toInt() or 64).toByte()

        val pub = scalarMult(priv, BASE_POINT)
        val enc = Base64.getEncoder()
        return KeyPair(
            privateKeyBase64 = enc.encodeToString(priv),
            publicKeyBase64 = enc.encodeToString(pub)
        )
    }

    internal fun scalarMult(scalarBytes: ByteArray, uBytes: ByteArray): ByteArray {
        val k = decodeLittleEndian(scalarBytes)
        val u = decodeLittleEndian(uBytes).mod(P)

        var x1 = u
        var x2 = BigInteger.ONE
        var z2 = BigInteger.ZERO
        var x3 = u
        var z3 = BigInteger.ONE
        var swap = 0

        for (t in 254 downTo 0) {
            val kt = if (k.testBit(t)) 1 else 0
            swap = swap xor kt
            if (swap == 1) {
                val tx = x2; x2 = x3; x3 = tx
                val tz = z2; z2 = z3; z3 = tz
            }
            swap = kt

            val a = x2.add(z2).mod(P)
            val aa = a.multiply(a).mod(P)
            val b = x2.subtract(z2).mod(P)
            val bb = b.multiply(b).mod(P)
            val e = aa.subtract(bb).mod(P)
            val c = x3.add(z3).mod(P)
            val d = x3.subtract(z3).mod(P)
            val da = d.multiply(a).mod(P)
            val cb = c.multiply(b).mod(P)

            val daPlusCb = da.add(cb).mod(P)
            val daMinusCb = da.subtract(cb).mod(P)
            x3 = daPlusCb.multiply(daPlusCb).mod(P)
            z3 = x1.multiply(daMinusCb.multiply(daMinusCb).mod(P)).mod(P)
            x2 = aa.multiply(bb).mod(P)
            z2 = e.multiply(aa.add(A24.multiply(e)).mod(P)).mod(P)
        }

        if (swap == 1) {
            val tx = x2; x2 = x3; x3 = tx
            val tz = z2; z2 = z3; z3 = tz
        }

        val result = x2.multiply(z2.modPow(P.subtract(BigInteger.TWO), P)).mod(P)
        return encodeLittleEndian(result)
    }

    private fun decodeLittleEndian(bytes: ByteArray): BigInteger {
        val copy = bytes.copyOf(32)
        copy[31] = (copy[31].toInt() and 0x7f).toByte()
        copy.reverse()
        return BigInteger(1, copy)
    }

    private fun encodeLittleEndian(value: BigInteger): ByteArray {
        val be = value.toByteArray()
        val out = ByteArray(32)
        var i = be.lastIndex
        var j = 0
        while (i >= 0 && j < 32) {
            out[j] = be[i]
            i--
            j++
        }
        return out
    }
}
