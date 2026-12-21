package com.example

import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import kotlin.math.abs

object SignatureUtil {

    /**
     * Xác thực chữ ký RSA (PKCS#1 v1.5 SHA-1) từ thẻ thông minh.
     * @param publicKeyStr Hex string format [2B expLen][exp][2B modLen][mod]
     */
    fun verifyCardSignature(publicKeyStr: String, message: ByteArray, signature: ByteArray): Boolean {
        return try {
            val keyBytes = publicKeyStr.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            var pos = 0

            val expLen = ((keyBytes[pos].toInt() and 0xFF) shl 8) or (keyBytes[pos + 1].toInt() and 0xFF)
            pos += 2
            val expBytes = keyBytes.copyOfRange(pos, pos + expLen)
            pos += expLen

            val modLen = ((keyBytes[pos].toInt() and 0xFF) shl 8) or (keyBytes[pos + 1].toInt() and 0xFF)
            pos += 2
            val modBytes = keyBytes.copyOfRange(pos, pos + modLen)

            val keyFactory = KeyFactory.getInstance("RSA")
            val pubKeySpec = RSAPublicKeySpec(
                BigInteger(1, modBytes),
                BigInteger(1, expBytes)
            )
            val publicKey = keyFactory.generatePublic(pubKeySpec) as RSAPublicKey

            val sigBigInt = BigInteger(1, signature)
            val decrypted = sigBigInt.modPow(publicKey.publicExponent, publicKey.modulus)
            val decryptedBytes = decrypted.toByteArray()

            var idx = 0
            if (idx < decryptedBytes.size && decryptedBytes[idx] == 0x00.toByte()) {
                idx++
            }
            if (idx >= decryptedBytes.size || decryptedBytes[idx] != 0x01.toByte()) {
                return false
            }
            idx++

            var paddingCount = 0
            while (idx < decryptedBytes.size && decryptedBytes[idx] == 0xFF.toByte()) {
                idx++
                paddingCount++
            }
            if (paddingCount < 8 || idx >= decryptedBytes.size || decryptedBytes[idx] != 0x00.toByte()) {
                return false
            }
            idx++

            val extractedHash = extractHashFromDigestInfo(decryptedBytes, idx) ?: run {
                println("[RSA] VERIFY FAILED (invalid DigestInfo) msg='${String(message, Charsets.UTF_8).take(80)}'")
                return false
            }
            val md = MessageDigest.getInstance("SHA-1")
            val computedHash = md.digest(message)
            val ok = extractedHash.contentEquals(computedHash)
            val msgPreview = String(message, Charsets.UTF_8).replace(Regex("[^\\x20-\\x7E]"), ".")
            println("[RSA] VERIFY ${if (ok) "OK" else "FAILED"} | msg='$msgPreview' | sigLen=${signature.size}")
            ok
        } catch (e: Exception) {
            println("[RSA] VERIFY ERROR: ${e.message}")
            false
        }
    }

    private fun extractHashFromDigestInfo(decryptedBytes: ByteArray, startIdx: Int): ByteArray? {
        return try {
            var idx = startIdx
            if (idx >= decryptedBytes.size || decryptedBytes[idx] != 0x30.toByte()) return null
            idx++
            if (idx >= decryptedBytes.size) return null
            idx++ // skip total length

            if (idx >= decryptedBytes.size || decryptedBytes[idx] != 0x30.toByte()) return null
            idx++
            if (idx >= decryptedBytes.size) return null
            val algIdLen = decryptedBytes[idx].toInt() and 0xFF
            idx++
            idx += algIdLen

            if (idx >= decryptedBytes.size || decryptedBytes[idx] != 0x04.toByte()) return null
            idx++
            if (idx >= decryptedBytes.size) return null
            val hashLen = decryptedBytes[idx].toInt() and 0xFF
            idx++
            if (hashLen != 20 || idx + hashLen > decryptedBytes.size) return null

            decryptedBytes.copyOfRange(idx, idx + hashLen)
        } catch (e: Exception) {
            null
        }
    }

    fun isTimestampFresh(tsStr: String, maxAgeSeconds: Long = 120L): Boolean {
        val ts = tsStr.toLongOrNull() ?: return false
        val diffMs = abs(System.currentTimeMillis() - ts)
        return diffMs <= maxAgeSeconds * 1000L
    }
}
