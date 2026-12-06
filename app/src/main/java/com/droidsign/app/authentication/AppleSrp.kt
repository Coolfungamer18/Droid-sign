package com.droidsign.app.authentication

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays

/**
 * SRP-6a client in the exact mode Apple's GrandSlam (GSA) authentication expects:
 * RFC5054 2048-bit group, SHA-256, username excluded from the private key x
 * (but still included in the final proof M), and zero-padding applied to u and k
 * the way python-srp's `rfc5054_enable()` does it.
 *
 * This math was verified locally (client/server round trip, matching session keys,
 * wrong-password rejection) before being wired into the real network calls in
 * [GsaAuthClient]. It has NOT been tested against Apple's live servers from this
 * environment, which has no network access.
 */
internal class AppleSrp(private val username: String) {

    companion object {
        private val N = BigInteger(
            "AC6BDB41324A9A9BF166DE5E1389582FAF72B6651987EE07FC3192943DB56050A37329CBB4" +
                "A099ED8193E0757767A13DD52312AB4B03310DCD7F48A9DA04FD50E8083969EDB767B0CF60" +
                "95179A163AB3661A05FBD5FAAAE82918A9962F0B93B855F97993EC975EEAA80D740ADBF4FF" +
                "747359D041D5C33EA71D281E446B14773BCA97B43A23FB801676BD207A436C6481F1D2B907" +
                "8717461A5B9D32E688F87748544523B524B0D57D5EA77A2775D2ECFA032CFBDBF52FB37861" +
                "60279004E57AE6AF874E7303CE53299CCC041C7BC308D82A5698F3A8D0C38271AE35F8E9DB" +
                "FBB694B5C803D89F7AE435DE236D525F54759B65E372FCD68EF20FA7111F9E4AFF73",
            16
        )
        private val G = BigInteger.valueOf(2)
        private val NB = (N.bitLength() + 7) / 8

        private fun unsigned(v: BigInteger): ByteArray {
            val b = v.toByteArray()
            return if (b.size > 1 && b[0] == 0.toByte()) b.copyOfRange(1, b.size) else b
        }

        private fun leftPad(b: ByteArray, width: Int): ByteArray {
            if (b.size >= width) return b
            val p = ByteArray(width)
            System.arraycopy(b, 0, p, width - b.size, b.size)
            return p
        }

        private fun sha256(vararg parts: ByteArray): ByteArray {
            val md = MessageDigest.getInstance("SHA-256")
            for (p in parts) md.update(p)
            return md.digest()
        }

        /** H(..., width): left-pad each operand's natural bytes to `width` before hashing. */
        private fun hWidth(width: Int, vararg parts: Any): ByteArray {
            val md = MessageDigest.getInstance("SHA-256")
            for (o in parts) {
                val raw = if (o is BigInteger) unsigned(o) else o as ByteArray
                md.update(leftPad(raw, width))
            }
            return md.digest()
        }

        private fun hnXorG(): ByteArray {
            val binN = unsigned(N)
            val hN = sha256(binN)
            val hg = sha256(leftPad(unsigned(G), binN.size))
            val out = ByteArray(hN.size)
            for (i in out.indices) out[i] = (hN[i].toInt() xor hg[i].toInt()).toByte()
            return out
        }

        /** x = H(salt, H(":" + processedPassword)). Username is deliberately excluded (no_username_in_x). */
        private fun genX(salt: ByteArray, processedPassword: ByteArray): BigInteger {
            val inner = sha256(":".toByteArray(Charsets.UTF_8), processedPassword)
            val md = MessageDigest.getInstance("SHA-256")
            md.update(salt)
            md.update(inner)
            return BigInteger(1, md.digest())
        }

        private fun k(): BigInteger = BigInteger(1, hWidth(NB, N, G))
    }

    private val a: BigInteger = BigInteger(256 * 8, SecureRandom())
    val publicA: BigInteger = G.modPow(a, N)

    private var sessionKey: ByteArray? = null
    private var expectedServerProof: ByteArray? = null

    /**
     * Given the server's salt/B and the already-processed password (sha256 of the
     * real password, per Apple's "s2k"/"s2k_fo" protocols — see [GsaAuthClient]),
     * returns our proof M to send back. Call this once per login attempt.
     */
    fun processChallenge(salt: ByteArray, bBytes: ByteArray, processedPassword: ByteArray): ByteArray {
        val B = BigInteger(1, bBytes)
        if (B.mod(N) == BigInteger.ZERO) throw IllegalStateException("SRP safety check failed (B % N == 0)")

        val u = BigInteger(1, hWidth(NB, publicA, B))
        if (u == BigInteger.ZERO) throw IllegalStateException("SRP safety check failed (u == 0)")

        val x = genX(salt, processedPassword)
        val kk = k()
        val S = B.subtract(kk.multiply(G.modPow(x, N))).mod(N).modPow(a.add(u.multiply(x)), N)
        val K = sha256(unsigned(S))
        sessionKey = K

        val M = MessageDigest.getInstance("SHA-256").apply {
            update(hnXorG())
            update(sha256(username.toByteArray(Charsets.UTF_8)))
            update(salt)
            update(unsigned(publicA))
            update(unsigned(B))
            update(K)
        }.digest()

        expectedServerProof = MessageDigest.getInstance("SHA-256").apply {
            update(unsigned(publicA))
            update(M)
            update(K)
        }.digest()

        return M
    }

    fun getSessionKey(): ByteArray =
        sessionKey ?: throw IllegalStateException("processChallenge() has not been called yet")

    /** Verifies the server's M2 matches what we expect, proving it knows the same password. */
    fun verifySession(serverM2: ByteArray): Boolean {
        val expected = expectedServerProof ?: return false
        return Arrays.equals(expected, serverM2)
    }
}
