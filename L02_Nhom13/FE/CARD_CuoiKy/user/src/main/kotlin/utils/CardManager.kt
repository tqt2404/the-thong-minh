package utils

import java.io.File
import java.util.*
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import javax.smartcardio.Card
import javax.smartcardio.CardChannel
import javax.smartcardio.CardTerminal
import javax.smartcardio.CommandAPDU
import javax.smartcardio.TerminalFactory

object CardManager {
    @Volatile
    var activeCard: Card? = null
    @Volatile
    var activeChannel: CardChannel? = null
    var lastErrorMessage: String? = null

    private val AID = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x00)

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

    // Khóa bí mật hệ thống (Slot 2 trên thẻ) nạp từ .env
    private val SYSTEM_SECRET_STRING: String = envProperties.getProperty("SYSTEM_SECRET_STRING", "")

    // Khóa AES-128 bảo vệ kênh truyền PIN và System Secret xuống thẻ (nạp từ .env)
    private val TRANSPORT_KEY_STRING: String = envProperties.getProperty("TRANSPORT_KEY_STRING", "")

    /** Mã hóa tối đa 15 bytes thành 1 block AES-ECB 16 bytes ([độ dài][dữ liệu][padding 0]) để gửi xuống thẻ. */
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

    fun getAvailableTerminals(): List<CardTerminal> {
        val factory = TerminalFactory.getDefault()
        val terminals = factory.terminals().list()
        return terminals.toList()
    }

    fun connect(): Boolean {
        lastErrorMessage = null
        return try {
            val terminals = getAvailableTerminals()
            if (terminals.isEmpty()) {
                lastErrorMessage = "Không tìm thấy đầu đọc thẻ!"
                return false
            }

            val validTerminals = terminals.filter { !it.name.contains("Windows Hello", ignoreCase = true) }
            if (validTerminals.isEmpty()) {
                lastErrorMessage = "Không tìm thấy đầu đọc thẻ hợp lệ!"
                return false
            }
            val terminal = validTerminals.firstOrNull { it.isCardPresent }
            if (terminal == null) {
                lastErrorMessage = "Không phát hiện thẻ trên đầu đọc!"
                return false
            }
            activeCard = terminal.connect("*")
            activeChannel = activeCard?.basicChannel

            val selectCmd = CommandAPDU(0x00, 0xA4, 0x04, 0x00, AID)
            val response = activeChannel?.transmit(selectCmd)

            if (response?.sw == 0x9000) {
                true
            } else {
                lastErrorMessage = "Không thể chọn Applet trên thẻ (SW=${response?.sw?.let { "%04X".format(it) } ?: "null"})"
                disconnect()
                false
            }
        } catch (e: javax.smartcardio.CardException) {
            val msg = e.message.orEmpty()
            lastErrorMessage = if (msg.contains("SHARING", ignoreCase = true) || msg.contains("busy", ignoreCase = true)) {
                "Đầu đọc đang bị ứng dụng Admin giữ kết nối — vui lòng bấm 'Ngắt kết nối thẻ' bên Admin!"
            } else {
                "Không thể kết nối đầu đọc (${e.message}) — vui lòng kiểm tra thẻ hoặc bấm 'Ngắt kết nối thẻ' bên Admin!"
            }
            disconnect()
            false
        } catch (e: Exception) {
            lastErrorMessage = "Lỗi kết nối thẻ: ${e.message}"
            disconnect()
            false
        }
    }

    fun disconnect() {
        try {
            activeCard?.disconnect(false)
        } catch (_: Exception) {
        }
        activeCard = null
        activeChannel = null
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

    /** Kiểm tra phôi thẻ trắng chưa khởi tạo dữ liệu (INS 0x27). */
    fun isCardEmpty(): Boolean {
        val ch = activeChannel ?: throw Exception("No card channel!")

        val cmd = CommandAPDU(0x00, 0x27, 0x00, 0x00)
        val resp = ch.transmit(cmd)

        if (resp.sw == 0x9000) {
            return resp.data[0] == 0x01.toByte()
        }
        return false
    }

    /** Kiosk dùng Slot 2 (System Secret, INS 0x0A) mở khóa Master Key để thẻ ký RSA cho các tác vụ không trừ tiền (xác thực thẻ, vào cổng vé tháng, ra cổng, báo khóa PIN 3 lần). */
    fun unlockMasterKeyWithSystemSecret(): Boolean {
        val ch = activeChannel ?: throw Exception("No card channel!")

        val secretBytes = SYSTEM_SECRET_STRING.toByteArray(Charsets.UTF_8)
        val encryptedSecret = encryptTransportBlock(secretBytes)

        val cmd = CommandAPDU(0x00, 0x0A, 0x00, 0x00, encryptedSecret)
        val resp = ch.transmit(cmd)

        return resp.sw == 0x9000
    }

    /**
     * Xác thực mã PIN người dùng trên chip (INS 0x00, mã hóa qua Transport Key) và mở khóa Master Key cho phiên giao dịch.
     * @return Pair<Boolean, Int?> - (success, triesRemaining)
     */
    fun verifyPIN(pin: String): Pair<Boolean, Int?> {
        val ch = activeChannel ?: throw Exception("No card channel!")

        val pinBytes = pin.toByteArray(Charsets.UTF_8)
        val encryptedPin = encryptTransportBlock(pinBytes)

        val cmd = CommandAPDU(0x00, 0x00, 0x00, 0x00, encryptedPin)
        val resp = ch.transmit(cmd)

        return when (resp.sw) {
            0x9000 -> Pair(true, null)
            0x6A80 -> {
                val triesRemaining = if (resp.data != null && resp.data.isNotEmpty()) {
                    resp.data[0].toInt() and 0xFF
                } else {
                    null
                }
                Pair(false, triesRemaining)
            }
            0x6983 -> Pair(false, 0)
            else -> throw Exception("Verify PIN failed. SW=${String.format("%04X", resp.sw)}")
        }
    }

    /** Đọc thông tin hồ sơ chủ thẻ từ chip (INS 0x05). */
    fun getCardInfo(): Map<String, String>? {
        val ch = activeChannel ?: return null

        try {
            val cmd = CommandAPDU(0x00, 0x05, 0x00, 0x00)
            val resp = ch.transmit(cmd)

            if (resp.sw != 0x9000 || resp.data.all { it == 0.toByte() }) {
                return null
            }

            val fields = mutableListOf<String>()
            var pos = 0
            while (pos < resp.data.size) {
                val len = resp.data[pos].toInt() and 0xFF
                if (len == 0 || pos + 1 + len > resp.data.size) break
                val value = resp.data.copyOfRange(pos + 1, pos + 1 + len)
                    .toString(Charsets.UTF_8)
                    .trim()
                fields.add(value)
                pos += 1 + len
            }

            val keys = listOf("idCard", "fullName", "dob", "address", "phone", "balance", "expired")
            return keys.zip(fields).toMap()
        } catch (e: Exception) {
            return null
        }
    }

    /** Đọc mã định danh thẻ (ID bản ghi CSDL) lưu trên chip (INS 0x18). */
    fun readCardIdFromChip(): String {
        val ch = activeChannel ?: throw Exception("No card channel!")
        val cmd = CommandAPDU(0x00, 0x18, 0x00, 0x00)
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Get database ID failed. SW=${String.format("%04X", resp.sw)}")
        }

        val rawString = String(resp.data, Charsets.UTF_8)
        return rawString.replace(Regex("[^a-zA-Z0-9]"), "")
    }

    /** Đọc số dư hiện tại lưu trên chip (INS 0x07). */
    fun getMoneyFromCard(): Long {
        val ch = activeChannel ?: throw Exception("No card channel!")
        val cmd = CommandAPDU(0x00, 0x07, 0x00, 0x00)
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Get money failed. SW=${String.format("%04X", resp.sw)}")
        }

        val moneyStr = String(resp.data, Charsets.UTF_8).trim()
        return moneyStr.toLongOrNull() ?: 0L
    }

    /** Ký thông điệp giao dịch bằng khóa riêng RSA-1024 của thẻ (INS 0x12) để Backend xác thực. */
    fun signChallengeWithCardRsa(challengeBytes: ByteArray): ByteArray {
        val ch = activeChannel ?: throw Exception("No card channel!")
        val cmd = CommandAPDU(0x00, 0x12, 0x00, 0x00, challengeBytes)
        val resp = ch.transmit(cmd)
        if (resp.sw != 0x9000) {
            throw Exception("Sign failed. SW=${String.format("%04X", resp.sw)}")
        }
        return resp.data
    }

    /** Mở khóa Master Key qua Slot 2 và ký bằng chứng pin_locked bằng RSA-1024 của thẻ khi sai PIN 3 lần. */
    fun buildSignedPinLockProof(cardId: Int): Pair<String, String> {
        unlockMasterKeyWithSystemSecret()
        val msgBytes = "pin_locked:$cardId:${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
        val sigBytes = signChallengeWithCardRsa(msgBytes)
        return Pair(
            Base64.getEncoder().encodeToString(msgBytes),
            Base64.getEncoder().encodeToString(sigBytes)
        )
    }

    /** Ghi số dư mới xuống chip kèm payload lệnh và chữ ký RSA-512 của Backend để chip xác thực (INS 0x06). */
    fun writeBackendSignedBalanceToCard(
        backendCmdBytes: ByteArray,
        backendSigBytes: ByteArray,
        newBalance: String
    ): Boolean {
        val ch = activeChannel ?: throw Exception("No card channel!")

        val balanceBytes = newBalance.toByteArray(Charsets.UTF_8)

        // Buffer: [cmdLen(2)][backendCmd][sigLen(2)][backendSig][newBalance]
        val buffer = ByteArray(2 + backendCmdBytes.size + 2 + backendSigBytes.size + balanceBytes.size)
        var pos = 0

        buffer[pos++] = (backendCmdBytes.size shr 8).toByte()
        buffer[pos++] = backendCmdBytes.size.toByte()
        backendCmdBytes.copyInto(buffer, pos)
        pos += backendCmdBytes.size

        buffer[pos++] = (backendSigBytes.size shr 8).toByte()
        buffer[pos++] = backendSigBytes.size.toByte()
        backendSigBytes.copyInto(buffer, pos)
        pos += backendSigBytes.size

        balanceBytes.copyInto(buffer, pos)

        val cmd = CommandAPDU(0x00, 0x06, 0x00, 0x00, buffer)
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Update money failed. SW=${String.format("%04X", resp.sw)}")
        }
        return true
    }

    /** Cập nhật số dư trên chip trong phiên đã mở khóa Master Key bằng mã PIN người dùng (INS 0x26). */
    fun writeBalanceInPinSession(newBalance: String): Boolean {
        val ch = activeChannel ?: throw Exception("No card channel!")

        val balanceBytes = newBalance.toByteArray(Charsets.UTF_8)
        val cmd = CommandAPDU(0x00, 0x26, 0x00, 0x00, balanceBytes)
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Update money failed. SW=${String.format("%04X", resp.sw)}")
        }
        return true
    }

    /** Đổi mã PIN người dùng trực tiếp trên chip trong phiên đã xác thực PIN hiện tại (INS 0x25). */
    fun changeUserPinInSession(newPin: String): Boolean {
        val ch = activeChannel ?: throw Exception("No card channel!")

        val pinBytes = newPin.toByteArray(Charsets.UTF_8)
        val encryptedPin = encryptTransportBlock(pinBytes)

        val cmd = CommandAPDU(0x00, 0x25, 0x00, 0x00, encryptedPin)
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            if (resp.sw == 0x6A80) {
                throw Exception("PIN mới không được trùng với PIN cũ!")
            }
            throw Exception("Đổi PIN thất bại (SW=${String.format("%04X", resp.sw)})")
        }
        return true
    }

    /** Ghi ngày hết hạn vé tháng (yyyy-MM-dd) xuống chip (INS 0x08). */
    fun writeMonthlyPassExpiryToCard(isoExpiryDate: String) {
        val ch = activeChannel ?: throw Exception("No card channel!")

        try {
            val expiryBytes = isoExpiryDate.toByteArray(Charsets.UTF_8)
            val apdu = CommandAPDU(0x00, 0x08, 0x00, 0x00, expiryBytes)
            val response = ch.transmit(apdu)

            if (response.sw != 0x9000) {
                throw Exception("Update expired failed with SW: ${String.format("%04X", response.sw)}")
            }
        } catch (e: Exception) {
            e.printStackTrace()
            throw e
        }
    }

    /** Đọc trạng thái đang ở trong công viên và thời điểm vào cổng lưu trên chip (INS 0x22). */
    fun getEntryState(): Pair<Boolean, Long> {
        val ch = activeChannel ?: throw Exception("No card channel!")

        val cmd = CommandAPDU(0x00, 0x22, 0x00, 0x00)
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Get entry state failed. SW=${String.format("%04X", resp.sw)}")
        }

        val isInside = resp.data[0] == 0x01.toByte()

        var entryTime = 0L
        for (i in 0 until 8) {
            entryTime = (entryTime shl 8) or (resp.data[i + 1].toLong() and 0xFF)
        }

        return Pair(isInside, entryTime)
    }

    /** Ghi nhận lượt vào cổng kèm mốc thời gian (epoch ms, 8 bytes big-endian) xuống chip (INS 0x20). */
    fun recordGateEntryOnCard(timestampMs: Long): Boolean {
        val ch = activeChannel ?: throw Exception("No card channel!")

        val timeBytes = ByteArray(8)
        for (i in 0 until 8) {
            timeBytes[7 - i] = ((timestampMs shr (i * 8)) and 0xFF).toByte()
        }

        val cmd = CommandAPDU(0x00, 0x20, 0x00, 0x00, timeBytes)
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Entry gate failed. SW=${String.format("%04X", resp.sw)}")
        }

        return resp.data[0] == 0x01.toByte()
    }

    /** Ghi nhận lượt ra cổng trên chip (INS 0x21). */
    fun recordGateExitOnCard(): Pair<Int, Long> {
        val ch = activeChannel ?: throw Exception("No card channel!")

        val cmd = CommandAPDU(0x00, 0x21, 0x00, 0x00)
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Exit gate failed. SW=${String.format("%04X", resp.sw)}")
        }

        val status = resp.data[0].toInt() and 0xFF

        if (status == 0x01) {
            var entryTimestamp = 0L
            for (i in 0 until 8) {
                entryTimestamp = (entryTimestamp shl 8) or (resp.data[i + 1].toLong() and 0xFF)
            }
            return Pair(status, entryTimestamp)
        } else {
            return Pair(status, 0L)
        }
    }

    /** Đọc số lần thử PIN còn lại trên chip (INS 0x24). */
    fun getPinTriesRemaining(): Int {
        val ch = activeChannel ?: throw Exception("No card channel!")

        val cmd = CommandAPDU(0x00, 0x24, 0x00, 0x00)
        val resp = ch.transmit(cmd)

        if (resp.sw != 0x9000) {
            throw Exception("Get PIN tries failed. SW=${String.format("%04X", resp.sw)}")
        }

        return resp.data[0].toInt() and 0xFF
    }

    fun isCardBlocked(): Boolean {
        return try {
            getPinTriesRemaining() == 0
        } catch (e: Exception) {
            println("Error checking card block status: ${e.message}")
            false
        }
    }

    /** Đọc ngày hết hạn vé tháng lưu trên chip (INS 0x30). */
    fun readMonthlyPassExpiryFromCard(): String? {
        val ch = activeChannel ?: return null

        try {
            val cmd = CommandAPDU(0x00, 0x30, 0x00, 0x00)
            val resp = ch.transmit(cmd)

            if (resp.sw != 0x9000) {
                return null
            }

            val expiryDate = String(resp.data, Charsets.UTF_8).trim()
            return expiryDate.replace("\u0000", "")
        } catch (e: Exception) {
            e.printStackTrace()
            return null
        }
    }
}
