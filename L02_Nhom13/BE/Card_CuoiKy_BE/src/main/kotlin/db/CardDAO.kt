package com.example.db

import com.example.model.*

import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction

object CardDAO {

    private fun ResultRow.toCardModel() = CardModel(
        id = this[CardTable.id].value,
        publicKey = this[CardTable.publicKey],
        fullName = this[CardTable.fullName],
        phoneNumber = this[CardTable.phoneNumber],
        balance = this[CardTable.balance],
        expiredDate = this[CardTable.expiredDate],
        isInside = this[CardTable.isInside],
        status = this[CardTable.status],
        lockReason = this[CardTable.lockReason],
        mustChangePin = this[CardTable.mustChangePin]
    )

    fun createDraftCard(): Int = transaction {
        CardTable.insertAndGetId {
            it[publicKey] = null
            it[status] = "ACTIVE"
            it[mustChangePin] = true
            it[createdAt] = java.time.LocalDateTime.now()
        }.value
    }

    fun bindInitialPublicKey(id: Int, publicKey: String): Boolean = transaction {
        CardTable.update({ (CardTable.id eq id) and CardTable.publicKey.isNull() }) {
            it[CardTable.publicKey] = publicKey
        } > 0
    }

    fun findById(id: Int): CardModel? = transaction {
        CardTable.select { CardTable.id eq id }
            .map { it.toCardModel() }
            .singleOrNull()
    }

    fun findAll(search: String? = null, statusFilter: String? = null): List<CardModel> = transaction {
        var query = CardTable.select { CardTable.publicKey.isNotNull() }
        if (!statusFilter.isNullOrBlank() && statusFilter != "ALL") {
            query = query.andWhere { CardTable.status eq statusFilter }
        }
        val rows = query.orderBy(CardTable.id, SortOrder.DESC).map { it.toCardModel() }
        if (search.isNullOrBlank()) {
            rows
        } else {
            val kw = search.trim().lowercase()
            val idKw = kw.removePrefix("#")
            rows.filter { c ->
                c.id.toString().contains(idKw) ||
                    "#${c.id}".contains(kw) ||
                    (c.fullName?.lowercase()?.contains(kw) == true) ||
                    (c.phoneNumber?.lowercase()?.contains(kw) == true)
            }
        }
    }

    fun updateProfile(
        id: Int,
        fullName: String?,
        phoneNumber: String?,
        expiredDate: String?,
        mustChangePin: Boolean?,
        adminId: String? = null
    ): Boolean = transaction {
        if (fullName == null && phoneNumber == null && expiredDate == null && mustChangePin == null) {
            return@transaction false
        }
        val existingRow = CardTable.select { CardTable.id eq id }.singleOrNull() ?: return@transaction false
        val oldExpired = existingRow[CardTable.expiredDate]
        val bal = existingRow[CardTable.balance]

        val updated = CardTable.update({ CardTable.id eq id }) {
            if (fullName != null) it[CardTable.fullName] = fullName
            if (phoneNumber != null) it[CardTable.phoneNumber] = phoneNumber
            if (expiredDate != null) it[CardTable.expiredDate] = expiredDate
            if (mustChangePin != null) it[CardTable.mustChangePin] = mustChangePin
        } > 0
        if (updated && !expiredDate.isNullOrBlank() && expiredDate != "-" && expiredDate != oldExpired) {
            insertCardLog(id, "MONTHLY_PASS", "Admin gia hạn vé tháng đến $expiredDate", 0L, bal, adminId = adminId)
        }
        updated
    }

    fun deleteDraftCard(id: Int): Boolean = transaction {
        val card = findById(id) ?: return@transaction false
        if (card.publicKey != null) return@transaction false
        CardTable.deleteWhere { CardTable.id eq id } > 0
    }

    fun updateStatus(id: Int, status: String, lockReason: String?, adminId: String? = null): Boolean = transaction {
        val existing = CardTable.select { CardTable.id eq id }.singleOrNull() ?: return@transaction false
        val updated = CardTable.update({ CardTable.id eq id }) {
            it[CardTable.status] = status
            it[CardTable.lockReason] = if (status == "ACTIVE") null else lockReason
        } > 0
        if (updated && existing[CardTable.status] != status) {
            val action = if (status == "LOCKED") "CARD_LOCK" else "CARD_UNLOCK"
            val detail = if (status == "LOCKED") {
                "Khóa thẻ: ${lockReason?.takeIf { it.isNotBlank() } ?: "Quản trị viên khóa"}"
            } else {
                "Mở khóa thẻ"
            }
            insertCardLog(id, action, detail, 0L, existing[CardTable.balance], adminId = adminId)
        }
        updated
    }

    fun unlockCardAndRequirePinChange(id: Int, adminId: String? = null): Boolean = transaction {
        val existing = CardTable.select { CardTable.id eq id }.singleOrNull() ?: return@transaction false
        val updated = CardTable.update({ CardTable.id eq id }) {
            it[status] = "ACTIVE"
            it[lockReason] = null
            it[mustChangePin] = true
        } > 0
        if (updated) {
            insertCardLog(id, "CARD_UNLOCK", "Admin mở khóa & đặt lại PIN mặc định", 0L, existing[CardTable.balance], adminId = adminId)
        }
        updated
    }

    fun updateAvatar(id: Int, avatarBase64: String?): Boolean = transaction {
        CardTable.update({ CardTable.id eq id }) {
            it[avatar] = avatarBase64
        } > 0
    }

    fun getAvatar(id: Int): String? = transaction {
        CardTable.slice(CardTable.avatar).select { CardTable.id eq id }
            .map { it[CardTable.avatar] }
            .singleOrNull()
    }

    fun clearMustChangePin(id: Int): Boolean = transaction {
        val existing = CardTable.select { CardTable.id eq id }.singleOrNull() ?: return@transaction false
        val updated = CardTable.update({ CardTable.id eq id }) {
            it[mustChangePin] = false
        } > 0
        if (updated) {
            insertCardLog(id, "PIN_CHANGE", "Khách hàng đổi mã PIN", 0L, existing[CardTable.balance])
        }
        updated
    }
}
