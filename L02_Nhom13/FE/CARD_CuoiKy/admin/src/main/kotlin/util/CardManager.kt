package utils

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import java.io.File
import java.util.*
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import javax.smartcardio.*

object CardManager {
    private val envProperties = Properties().apply {
        try {
            val envFile = File(".env")
            if (envFile.exists()) {
                envFile.inputStream().use { load(it) }
            } else {
                println("Warning: .env file not found, using default values")
            }
        } catch (e: Exception) {
            println("Error loading .env file: ${e.message}")
        }
    }

    // System Secret quản trị để mở khóa Master Key trên thẻ (Slot 2)
    private val SYSTEM_SECRET_STRING: String = envProperties.getProperty("SYSTEM_SECRET_STRING", "")

    // Khóa AES-128 bảo vệ PIN và System Secret trên đường truyền APDU
    private val TRANSPORT_KEY_STRING: String = envProperties.getProperty("TRANSPORT_KEY_STRING", "")

    @Volatile
    var activeCard: Card? = null
    @Volatile
    var activeChannel: CardChannel? = null
    var isConnectedState by mutableStateOf(false)
    var connectedCardLabel by mutableStateOf<String?>(null)
    var watcherJob: Job? = null
    private val watcherScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile
    var isWatcherPaused: Boolean = false
    var onCardRemoved: (() -> Unit)? = null

    // Mã hóa 1 khối dữ liệu thành 16 bytes AES/ECB để truyền an toàn xuống thẻ: [len(1)][data...][padding 0...]
    private fun encryptTransportBlock(data: ByteArray): ByteArray {
        if (data.size > 15) throw IllegalArgumentException("Data too long for transport block")

        val block = ByteArray(16)
        block[0] = data.size.toByte()
        System.arraycopy(data, 0, block, 1, data.size)

        val keyBytes = TRANSPORT_KEY_STRING.toByteArray(Charsets.UTF_8)
        if (keyBytes.size != 16) {
            throw IllegalStateException("Thiếu cấu hình TRANSPORT_KEY_STRING (16 bytes) trong file .env")
        }
        val keySpec = SecretKeySpec(keyBytes, "AES")
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec)

        return cipher.doFinal(block)
    }

    fun disconnect() {
        isWatcherPaused = true
        watcherJob?.cancel()
        watcherJob = null

        try {
            activeCard?.disconnect(false)
        } catch (_: Exception) {
        }

        activeCard = null
        activeChannel = null
        isConnectedState = false
        connectedCardLabel = null
        onCardRemoved?.invoke()
    }

    /** Dịch lỗi PC/SC (nhất là SCARD_W_RESET_CARD) sang thông báo tiếng Việt và tự xóa handle cũ. */
    fun formatCardError(e: Exception): String {
        val raw = e.toString()
        if (raw.contains("SCARD_W_RESET_CARD", ignoreCase = true) ||
            raw.contains("SCARD_W_REMOVED_CARD", ignoreCase = true)
        ) {
            disconnect()
            return "Thẻ vừa bị reset hoặc bị ứng dụng khác tác động. Vui lòng bấm 'Kết nối thẻ' lại!"
        }
        return e.message ?: raw
    }

    data class CardConnectResult(val isBlank: Boolean, val dbId: Int? = null)

    fun connectAndInspectCard(): CardConnectResult {
        val factory = TerminalFactory.getDefault()
        val terminals = factory.terminals().list()
        if (terminals.isEmpty()) throw Exception("Không tìm thấy đầu đọc thẻ!")
        val validTerminals = terminals.filter { !it.name.contains("Windows Hello", ignoreCase = true) }
        if (validTerminals.isEmpty()) throw Exception("Không tìm thấy đầu đọc thẻ hợp lệ!")
        val terminal = validTerminals.firstOrNull { it.isCardPresent }
            ?: validTerminals.firstOrNull { it.name.contains("Oracle", ignoreCase = true) }
            ?: validTerminals.first()

        if (!terminal.isCardPresent) {
            terminal.waitForCardPresent(3000)
        }
        if (!terminal.isCardPresent) {
            throw Exception("Không phát hiện thẻ trên đầu đọc (${terminal.name})")
        }

        val card = terminal.connect("*")
        val aidBytes = "112233445500".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        val resp = card.basicChannel.transmit(CommandAPDU(0x00, 0xA4, 0x04, 0x00, aidBytes))
        if (resp.sw != 0x9000) {
            runCatching { card.disconnect(true) }
            throw Exception("Không chọn được Applet trên thẻ (SW=${"%04X".format(resp.sw)})")
        }

        activeCard = card
        activeChannel = card.basicChannel
        isConnectedState = true
        startCardWatcher(terminal = terminal)

        val blank = isCardBlank()
        return if (blank) {
            connectedCardLabel = "Đang cắm: Thẻ trắng (Chưa tạo)"
            CardConnectResult(isBlank = true)
        } else {
            val secretOk = runCatching { unlockMasterKeyWithAdminSecret() }.getOrDefault(false)
            if (!secretOk) {
                disconnect()
                throw Exception("Thẻ không hợp lệ (sai System Secret)")
            }
            val dbId = runCatching { readCardIdFromChip().toIntOrNull() }.getOrNull()
            connectedCardLabel = if (dbId != null) "Đang cắm: Thẻ #$dbId" else "Đang cắm: Thẻ đã kích hoạt"
            CardConnectResult(isBlank = false, dbId = dbId)
        }
    }

    fun startCardWatcher(terminal: CardTerminal) {
        watcherJob?.cancel()
        isWatcherPaused = false
        watcherJob = watcherScope.launch {
            while (isActive) {
                if (!isWatcherPaused) {
                    val present = try {
                        terminal.isCardPresent
                    } catch (_: Exception) {
                        false
                    }
                    if (!present) {
                        withContext(Dispatchers.Main) {
                            disconnect()
                        }
                        break
                    }
                }
                delay(500)
            }
        }
    }

    fun sendApdu(cmd: CommandAPDU): ResponseAPDU {
        val ch = activeChannel ?: throw IllegalStateException("No card connected!")
        return ch.transmit(cmd)
    }

    private fun interpretSW(sw: Int): String {
        return when (sw) {
            0x9000 -> "Success"
            0x6982 -> "Security condition not met / Access denied"
            0x6984 -> "Invalid data (length/format) or security error"
            0x6A82 -> "File not found"
            0x63C0 -> "Pin retry counter exhausted"
            else -> "Unknown error"
        }
    }

    fun sendCreateCardCommand(cardDataBuffer: ByteArray): String {
        val cmd = CommandAPDU(0x00, 0x02, 0x00, 0x00, cardDataBuffer)
        val resp = sendApdu(cmd)

        if (resp.sw != 0x9000) {
            val swHex = String.format("%04X", resp.sw)
            val swMsg = interpretSW(resp.sw)
            throw Exception("Card returned error SW=$swHex ($swMsg)")
        }

        return resp.data.joinToString("") { "%02X".format(it) }
    }

    fun readCardIdFromChip(): String {
        val cmd = CommandAPDU(0x00, 0x18, 0x00, 0x00)
        val resp = sendApdu(cmd)
        if (resp.sw != 0x9000) {
            throw Exception("Không đọc được DB ID từ thẻ (SW=${String.format("%04X", resp.sw)})")
        }
        return resp.data.toString(Charsets.UTF_8)
            .replace("\u0000", "")
            .replace(Regex("[^a-zA-Z0-9]"), "")
            .trim()
    }

    fun isCardBlank(): Boolean {
        // INS_CHECK_EMPTY (0x27): byte đầu tiên = 1 là phôi thẻ trắng, 0 là thẻ đã khởi tạo
        val cmd = CommandAPDU(0x00, 0x27, 0x00, 0x00)
        val resp = sendApdu(cmd)

        if (resp.sw == 0x9000 && resp.data.isNotEmpty()) {
            return resp.data[0] == 0x01.toByte()
        }
        return false
    }

    fun unlockMasterKeyWithAdminSecret(): Boolean {
        val secretBytes = SYSTEM_SECRET_STRING.toByteArray(Charsets.UTF_8)
        val encryptedSecret = encryptTransportBlock(secretBytes)

        // INS_VERIFY_SECRET (0x0A): mở khóa Master Key qua KEK quản trị trong phiên làm việc hiện tại
        val cmd = CommandAPDU(0x00, 0x0A, 0x00, 0x00, encryptedSecret)
        val resp = sendApdu(cmd)
        return resp.sw == 0x9000
    }

    fun createPinOnCard(pinBytes: ByteArray): Boolean {
        val secretBytes = SYSTEM_SECRET_STRING.toByteArray(Charsets.UTF_8)

        val encryptedPin = encryptTransportBlock(pinBytes)       // 16 bytes
        val encryptedSecret = encryptTransportBlock(secretBytes) // 16 bytes

        // APDU Data: [EncryptedPIN (16)] [EncryptedSecret (16)]
        val buffer = ByteArray(encryptedPin.size + encryptedSecret.size)
        System.arraycopy(encryptedPin, 0, buffer, 0, encryptedPin.size)
        System.arraycopy(encryptedSecret, 0, buffer, encryptedPin.size, encryptedSecret.size)

        // INS_CREATE_PIN (0x01)
        val cmd = CommandAPDU(0x00, 0x01, 0x00, 0x00, buffer)
        val resp = sendApdu(cmd)

        return if (resp.sw == 0x9000) {
            true
        } else {
            val swHex = String.format("%04X", resp.sw)
            throw Exception("Failed to create PIN. SW=$swHex")
        }
    }

    fun verifyPinOnCard(pinBytes: ByteArray): Boolean {
        val encryptedPin = encryptTransportBlock(pinBytes)
        val cmd = CommandAPDU(0x00, 0x00, 0x00, 0x00, encryptedPin)
        val resp = sendApdu(cmd)

        return if (resp.sw == 0x9000) {
            true
        } else {
            val swHex = String.format("%04X", resp.sw)
            val triesRemaining = if (resp.data.isNotEmpty()) resp.data[0].toInt() else -1
            throw Exception("Xác thực PIN thất bại (SW=$swHex, còn $triesRemaining lần thử)")
        }
    }

    fun setBackendPublicKeyOnCard(backendPubKeyFormatted: String): Boolean {
        val parts = backendPubKeyFormatted.split(":")
        if (parts.size != 4) {
            throw IllegalArgumentException("Invalid backend public key format")
        }

        val modulusHex = parts[1]
        val exponentHex = parts[3]

        var modulus = modulusHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        var exponent = exponentHex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        if (modulus.isNotEmpty() && modulus[0] == 0x00.toByte()) {
            modulus = modulus.copyOfRange(1, modulus.size)
        }
        if (exponent.isNotEmpty() && exponent[0] == 0x00.toByte()) {
            exponent = exponent.copyOfRange(1, exponent.size)
        }

        // Format cho thẻ: [modLen(1)][modulus][expLen(1)][exponent]
        val keyBuffer = ByteArray(1 + modulus.size + 1 + exponent.size)
        var pos = 0

        keyBuffer[pos++] = modulus.size.toByte()
        System.arraycopy(modulus, 0, keyBuffer, pos, modulus.size)
        pos += modulus.size

        keyBuffer[pos++] = exponent.size.toByte()
        System.arraycopy(exponent, 0, keyBuffer, pos, exponent.size)

        val cmd = CommandAPDU(0x00, 0x16, 0x00, 0x00, keyBuffer)
        val resp = sendApdu(cmd)

        if (resp.sw != 0x9000) {
            val swHex = String.format("%04X", resp.sw)
            throw Exception("Failed to set backend public key. SW=$swHex")
        }

        return true
    }

    fun updateAvatarOnCard(avatarBytes: ByteArray): Boolean {
        val maxChunkLen = 240
        var offset = 0
        while (offset < avatarBytes.size) {
            val chunkSize = minOf(maxChunkLen, avatarBytes.size - offset)
            val chunk = avatarBytes.copyOfRange(offset, offset + chunkSize)
            val cmd = CommandAPDU(
                0x00, 0x10,
                (offset shr 8) and 0xFF,
                offset and 0xFF,
                chunk
            )
            val resp = sendApdu(cmd)
            if (resp.sw != 0x9000) {
                val swHex = String.format("%04X", resp.sw)
                throw Exception("Failed to write avatar at offset $offset. SW=$swHex")
            }
            offset += chunkSize
        }
        return true
    }

    fun buildUpdateInfoBuffer(
        backendCmdBytes: ByteArray,
        backendSigBytes: ByteArray,
        fullName: String,
        dateOfBirth: String,
        address: String,
        phoneNumber: String
    ): ByteArray {
        val fnBytes = fullName.encodeToByteArray()
        val dobBytes = dateOfBirth.encodeToByteArray()
        val addrBytes = address.encodeToByteArray()
        val phoneBytes = phoneNumber.encodeToByteArray()

        val totalSize = 2 + backendCmdBytes.size + 2 + backendSigBytes.size +
            1 + fnBytes.size + 1 + dobBytes.size +
            1 + addrBytes.size + 1 + phoneBytes.size

        val buf = ByteArray(totalSize)
        var pos = 0

        buf[pos++] = (backendCmdBytes.size shr 8).toByte()
        buf[pos++] = backendCmdBytes.size.toByte()
        backendCmdBytes.copyInto(buf, pos)
        pos += backendCmdBytes.size

        buf[pos++] = (backendSigBytes.size shr 8).toByte()
        buf[pos++] = backendSigBytes.size.toByte()
        backendSigBytes.copyInto(buf, pos)
        pos += backendSigBytes.size

        buf[pos++] = fnBytes.size.toByte()
        fnBytes.copyInto(buf, pos)
        pos += fnBytes.size

        buf[pos++] = dobBytes.size.toByte()
        dobBytes.copyInto(buf, pos)
        pos += dobBytes.size

        buf[pos++] = addrBytes.size.toByte()
        addrBytes.copyInto(buf, pos)
        pos += addrBytes.size

        buf[pos++] = phoneBytes.size.toByte()
        phoneBytes.copyInto(buf, pos)

        return buf
    }

    fun updateCardInfoToCard(buffer: ByteArray): Boolean {
        val ch = activeChannel ?: throw Exception("No card channel!")
        val cmd = CommandAPDU(0x00, 0x04, 0x00, 0x00, buffer)
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Update failed. SW=${String.format("%04X", resp.sw)}")
        }
        return true
    }

    fun updatePinOnCard(
        backendCmdBytes: ByteArray,
        backendSigBytes: ByteArray,
        newPin: String
    ): Boolean {
        val ch = activeChannel ?: throw Exception("No card channel!")
        val pinBytes = newPin.toByteArray(Charsets.UTF_8)

        // Mã hóa khối PIN 16 bytes bằng Transport Key trước khi gửi xuống chip
        val encryptedPin = encryptTransportBlock(pinBytes)

        // Buffer: [cmdLen(2)][backendCmd][sigLen(2)][backendSig][EncryptedPIN (16 bytes)]
        val buffer = ByteArray(2 + backendCmdBytes.size + 2 + backendSigBytes.size + encryptedPin.size)
        var pos = 0

        buffer[pos++] = (backendCmdBytes.size shr 8).toByte()
        buffer[pos++] = backendCmdBytes.size.toByte()
        backendCmdBytes.copyInto(buffer, pos)
        pos += backendCmdBytes.size

        buffer[pos++] = (backendSigBytes.size shr 8).toByte()
        buffer[pos++] = backendSigBytes.size.toByte()
        backendSigBytes.copyInto(buffer, pos)
        pos += backendSigBytes.size

        encryptedPin.copyInto(buffer, pos)

        val cmd = CommandAPDU(0x00, 0x03, 0x00, 0x00, buffer)
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Update PIN failed. SW=${String.format("%04X", resp.sw)}")
        }
        return true
    }

    fun getMoneyFromCard(): Long {
        val ch = activeChannel ?: throw Exception("No card channel!")

        val cmd = CommandAPDU(0x00, 0x07, 0x00, 0x00) // INS_GET_MONEY
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Get money failed. SW=${String.format("%04X", resp.sw)}")
        }

        val moneyStr = String(resp.data, Charsets.UTF_8).trim()
        return moneyStr.toLongOrNull() ?: 0L
    }

    fun updateMoneyOnCard(
        backendCmdBytes: ByteArray,
        backendSigBytes: ByteArray,
        newMoney: String
    ): Boolean {
        val ch = activeChannel ?: throw Exception("No card channel!")
        val moneyBytes = newMoney.toByteArray(Charsets.UTF_8)

        // Buffer: [cmdLen(2)][backendCmd][sigLen(2)][backendSig][money]
        val buffer = ByteArray(2 + backendCmdBytes.size + 2 + backendSigBytes.size + moneyBytes.size)
        var pos = 0

        buffer[pos++] = (backendCmdBytes.size shr 8).toByte()
        buffer[pos++] = backendCmdBytes.size.toByte()
        backendCmdBytes.copyInto(buffer, pos)
        pos += backendCmdBytes.size

        buffer[pos++] = (backendSigBytes.size shr 8).toByte()
        buffer[pos++] = backendSigBytes.size.toByte()
        backendSigBytes.copyInto(buffer, pos)
        pos += backendSigBytes.size

        moneyBytes.copyInto(buffer, pos)

        val cmd = CommandAPDU(0x00, 0x06, 0x00, 0x00, buffer) // INS_UPDATE_MONEY
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Update money failed. SW=${String.format("%04X", resp.sw)}")
        }
        return true
    }

    fun signChallengeWithCardRsa(challengeBytes: ByteArray): ByteArray {
        val ch = activeChannel ?: throw Exception("No card channel!")
        val cmd = CommandAPDU(0x00, 0x12, 0x00, 0x00, challengeBytes) // INS_SIGN_WITH_CARD_KEY (0x12)
        val resp = ch.transmit(cmd)
        if (resp.sw != 0x9000) {
            throw Exception("Sign failed. SW=${String.format("%04X", resp.sw)}")
        }
        return resp.data
    }

    fun writeMonthlyPassExpiryToCard(newExpiryDate: String): Boolean {
        val ch = activeChannel ?: throw Exception("No card channel!")

        val normalizedExpired = if (Regex("""^\d{2}/\d{2}/\d{4}$""").matches(newExpiryDate.trim())) {
            val parts = newExpiryDate.trim().split("/")
            "${parts[2]}-${parts[1]}-${parts[0]}"
        } else {
            newExpiryDate.trim()
        }
        val expiredBytes = normalizedExpired.toByteArray(Charsets.UTF_8)
        val cmd = CommandAPDU(0x00, 0x08, 0x00, 0x00, expiredBytes) // INS_UPDATE_EXPIRED (0x08)
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Update expired failed. SW=${String.format("%04X", resp.sw)}")
        }
        return true
    }

    fun resetPinTriesOnCard(backendCmdBytes: ByteArray, backendSigBytes: ByteArray): Boolean {
        val ch = activeChannel ?: throw Exception("No card channel!")

        // Buffer: [cmdLen(2)][backendCmd][sigLen(2)][backendSig]
        val buffer = ByteArray(2 + backendCmdBytes.size + 2 + backendSigBytes.size)
        var offset = 0

        buffer[offset++] = ((backendCmdBytes.size shr 8) and 0xFF).toByte()
        buffer[offset++] = (backendCmdBytes.size and 0xFF).toByte()
        System.arraycopy(backendCmdBytes, 0, buffer, offset, backendCmdBytes.size)
        offset += backendCmdBytes.size

        buffer[offset++] = ((backendSigBytes.size shr 8) and 0xFF).toByte()
        buffer[offset++] = (backendSigBytes.size and 0xFF).toByte()
        System.arraycopy(backendSigBytes, 0, buffer, offset, backendSigBytes.size)

        val cmd = CommandAPDU(0x00, 0x09, 0x00, 0x00, buffer) // INS_RESET_PIN (0x09): khôi phục bộ đếm thử PIN về 3
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Reset PIN tries failed. SW=${String.format("%04X", resp.sw)}")
        }
        return true
    }
}
