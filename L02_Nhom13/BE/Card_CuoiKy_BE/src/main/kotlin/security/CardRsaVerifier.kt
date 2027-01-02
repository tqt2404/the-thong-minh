package com.example.security

import com.example.db.CardDAO
import com.example.model.CardModel
import io.ktor.http.HttpStatusCode
import java.math.BigInteger
import java.security.KeyFactory
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

sealed class CardVerifyResult {
    data class Ok(val card: CardModel, val parts: List<String>) : CardVerifyResult()
    data class Fail(val status: HttpStatusCode, val error: String) : CardVerifyResult()
}

object CardRsaVerifier {

    // Chống phát lại (replay) theo từng phạm vi endpoint (replayScope:signature) trong cửa sổ hiệu lực
    private val usedSignatures = ConcurrentHashMap<String, Long>()
    private const val MAX_AGE_MS = 120_000L

    /**
     * Xác thực hành động do thẻ ký bằng khóa RSA-1024 (chiều Card -> Backend):
     * 1. Tìm thẻ, kiểm tra trạng thái ACTIVE (nếu yêu cầu) và khóa công khai đã khởi tạo.
     * 2. Giải mã Base64 và kiểm tra chữ ký SHA1withRSA của thẻ.
     * 3. Kiểm tra đúng tiền tố action, đúng số trường expectedParts, khớp cardId, timestamp trong biên ±120s và chống replay.
     */
    fun verifyCardSignedAction(
        cardId: Int,
        expectedAction: String,
        msgB64: String?,
        sigB64: String?,
        requireActive: Boolean = true,
        expectedParts: Int = 3,
        replayScope: String = expectedAction.uppercase()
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
            println("[RSA] $replayScope REJECTED: missing signature for card #$cardId")
            return CardVerifyResult.Fail(HttpStatusCode.Unauthorized, "Thiếu chữ ký RSA của thẻ")
        }
        val msgBytes = runCatching { Base64.getDecoder().decode(msgB64) }.getOrNull()
        val sigBytes = runCatching { Base64.getDecoder().decode(sigB64) }.getOrNull()
        if (msgBytes == null || sigBytes == null || !verifyCardRsaSignature(card.publicKey, msgBytes, sigBytes)) {
            println("[RSA] $replayScope REJECTED: invalid signature for card #$cardId")
            return CardVerifyResult.Fail(HttpStatusCode.Unauthorized, "Chữ ký RSA của thẻ không hợp lệ")
        }
        val parts = String(msgBytes, Charsets.UTF_8).split(":")
        val tsIndex = expectedParts - 1
        if (parts.size != expectedParts || parts[0] != expectedAction || parts[1] != cardId.toString() ||
            !isTimestampFresh(parts[tsIndex])
        ) {
            println("[RSA] $replayScope REJECTED: message mismatch/expired for card #$cardId")
            return CardVerifyResult.Fail(HttpStatusCode.BadRequest, "Dữ liệu ký không hợp lệ hoặc đã hết hạn")
        }
        if (!tryRecordFreshSignature(replayScope, sigB64)) {
            println("[RSA] $replayScope REJECTED: replay detected for card #$cardId")
            return CardVerifyResult.Fail(HttpStatusCode.Conflict, "Chữ ký giao dịch đã được sử dụng (chống replay)")
        }
        return CardVerifyResult.Ok(card, parts)
    }

    private fun tryRecordFreshSignature(replayScope: String, sigB64: String): Boolean {
        val now = System.currentTimeMillis()
        if (usedSignatures.size > 1000) {
            usedSignatures.entries.removeIf { it.value < now }
        }
        val key = "$replayScope:$sigB64"
        val expiry = now + MAX_AGE_MS + 10_000L
        var recorded = false
        usedSignatures.compute(key) { _, prev ->
            if (prev == null || prev < now) {
                recorded = true
                expiry
            } else {
                prev
            }
        }
        return recorded
    }

    /**
     * Xác thực chữ ký RSA-1024 (PKCS#1 v1.5 SHA-1) từ thẻ thông minh bằng JCA chuẩn.
     * @param cardPublicKeyHex Chuỗi hex theo định dạng thẻ [2B expLen][exp][2B modLen][mod]
     */
    fun verifyCardRsaSignature(cardPublicKeyHex: String, message: ByteArray, signature: ByteArray): Boolean {
        return try {
            val keyBytes = cardPublicKeyHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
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

            val verifier = Signature.getInstance("SHA1withRSA")
            verifier.initVerify(publicKey)
            verifier.update(message)
            val ok = verifier.verify(signature)

            val rawStr = String(message, Charsets.UTF_8)
            val safeStr = if (rawStr.startsWith("update_pin:")) {
                val p = rawStr.split(":")
                if (p.size >= 4) "${p[0]}:${p[1]}:******${p.drop(3).joinToString(":", prefix = ":")}" else "update_pin:***"
            } else rawStr
            val msgPreview = safeStr.replace(Regex("[^\\x20-\\x7E]"), ".")
            println("[RSA] VERIFY ${if (ok) "OK" else "FAILED"} | msg='$msgPreview' | sigLen=${signature.size}")
            ok
        } catch (e: Exception) {
            println("[RSA] VERIFY ERROR: ${e.message}")
            false
        }
    }

    fun isTimestampFresh(tsStr: String, maxAgeSeconds: Long = 120L): Boolean {
        val ts = tsStr.toLongOrNull() ?: return false
        val diffMs = abs(System.currentTimeMillis() - ts)
        return diffMs <= maxAgeSeconds * 1000L
    }
}
