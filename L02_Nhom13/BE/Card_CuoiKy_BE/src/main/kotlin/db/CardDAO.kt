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

    fun createCard(): Int = transaction {
        CardTable.insertAndGetId {
            it[publicKey] = null
            it[status] = "ACTIVE"
            it[mustChangePin] = true
        }.value
    }

    fun updatePublicKey(id: Int, publicKey: String): Boolean = transaction {
        CardTable.update({ CardTable.id eq id }) {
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
            rows.filter { c ->
                c.id.toString().contains(kw) ||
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
        mustChangePin: Boolean?
    ): Boolean = transaction {
        val updated = CardTable.update({ CardTable.id eq id }) {
            if (fullName != null) it[CardTable.fullName] = fullName
            if (phoneNumber != null) it[CardTable.phoneNumber] = phoneNumber
            if (expiredDate != null) it[CardTable.expiredDate] = expiredDate
            if (mustChangePin != null) it[CardTable.mustChangePin] = mustChangePin
        } > 0
        if (updated && !expiredDate.isNullOrBlank() && expiredDate != "-") {
            val bal = CardTable.select { CardTable.id eq id }.singleOrNull()?.get(CardTable.balance) ?: 0L
            CardLogsTable.insert {
                it[cardId] = id
                it[actionType] = "MONTHLY_PASS"
                it[detail] = "Admin gia hạn vé tháng đến $expiredDate"
                it[amount] = 0L
                it[balanceAfter] = bal
                it[createdAt] = java.time.LocalDateTime.now()
            }
        }
        updated
    }

    fun deleteDraftCard(id: Int): Boolean = transaction {
        val card = findById(id) ?: return@transaction false
        if (card.publicKey != null) return@transaction false
        CardTable.deleteWhere { CardTable.id eq id } > 0
    }

    fun updateStatus(id: Int, status: String, lockReason: String?): Boolean = transaction {
        CardTable.update({ CardTable.id eq id }) {
            it[CardTable.status] = status
            it[CardTable.lockReason] = if (status == "ACTIVE") null else lockReason
        } > 0
    }

    fun unlockPin(id: Int): Boolean = transaction {
        CardTable.update({ CardTable.id eq id }) {
            it[status] = "ACTIVE"
            it[lockReason] = null
            it[mustChangePin] = true
        } > 0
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

    fun markPinChanged(id: Int): Boolean = transaction {
        CardTable.update({ CardTable.id eq id }) {
            it[mustChangePin] = false
        } > 0
    }
}
