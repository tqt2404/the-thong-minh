package com.example.security

import com.example.db.*
import com.example.model.*

import io.ktor.http.HttpStatusCode
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import kotlin.math.abs

sealed class CardVerifyResult {
    data class Ok(val card: CardModel, val parts: List<String>) : CardVerifyResult()
    data class Fail(val status: HttpStatusCode, val error: String) : CardVerifyResult()
}

object SignatureUtil {

    /**
     * Gom toàn bộ kiểm tra bảo mật chung:
     * 1. Tìm thẻ & kiểm tra trạng thái ACTIVE / publicKey.
     * 2. Giải mã Base64 và verify chữ ký RSA của thẻ.
     * 3. Kiểm tra action prefix, cardId khớp và timestamp còn hạn (chống replay).
     */
    fun verifySignedCardAction(
        cardId: Int,
        expectedAction: String,
        msgB64: String?,
        sigB64: String?,
        requireActive: Boolean = true,
        minParts: Int = 3,
        context: String = expectedAction.uppercase()
    ): CardVerifyResult {
        val card = CardDAO.findById(cardId)
            ?: return CardVerifyResult.Fail(HttpStatusCode.NotFound, "Không tìm thấy thẻ")
        if (requireActive && card.status != "ACTIVE") {
            return CardVerifyResult.Fail(HttpStatusCode.Forbidden, card.lockReason ?: "Thẻ đang bị khóa")
        }
        if (card.publicKey.isNullOrBlank()) {
            return CardVerifyResult.Fail(HttpStatusCode.BadRequest, "Thẻ chưa được khởi tạo")
        }
        if (msgB64.isNullOrBlank() || sigB64.isNullOrBlank()) {
            println("[RSA] $context REJECTED: missing signature for card #$cardId")
            return CardVerifyResult.Fail(HttpStatusCode.Unauthorized, "Thiếu chữ ký RSA của thẻ")
        }
        val msgBytes = runCatching { Base64.getDecoder().decode(msgB64) }.getOrNull()
        val sigBytes = runCatching { Base64.getDecoder().decode(sigB64) }.getOrNull()
        if (msgBytes == null || sigBytes == null || !verifyCardSignature(card.publicKey, msgBytes, sigBytes)) {
            println("[RSA] $context REJECTED: invalid signature for card #$cardId")
            return CardVerifyResult.Fail(HttpStatusCode.Unauthorized, "Chữ ký RSA của thẻ không hợp lệ")
        }
        val parts = String(msgBytes, Charsets.UTF_8).split(":")
        val tsIndex = minParts - 1
        if (parts.size < minParts || parts[0] != expectedAction || parts[1] != cardId.toString() ||
            !isTimestampFresh(parts[tsIndex])
        ) {
            println("[RSA] $context REJECTED: message mismatch/expired for card #$cardId")
            return CardVerifyResult.Fail(HttpStatusCode.BadRequest, "Dữ liệu ký không hợp lệ hoặc đã hết hạn")
        }
        return CardVerifyResult.Ok(card, parts)
    }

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
