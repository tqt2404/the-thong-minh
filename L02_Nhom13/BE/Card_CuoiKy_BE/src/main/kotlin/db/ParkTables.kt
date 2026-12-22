package com.example.db

import com.example.model.*

import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.dao.id.IntIdTable
import org.jetbrains.exposed.sql.Table
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.javatime.datetime
import java.time.LocalDateTime

object GamesTable : IntIdTable("games") {
    val name = varchar("name", 100)
    val pricePerTurn = long("price_per_turn")
    val status = varchar("status", 20).default("ACTIVE")
}

object CardLogsTable : IntIdTable("card_logs") {
    val cardId = integer("card_id").references(CardTable.id)
    val actionType = varchar("action_type", 20)
    val detail = varchar("detail", 255)
    val amount = long("amount")
    val balanceAfter = long("balance_after")
    val createdAt = datetime("created_at")
}

object PaymentOrdersTable : Table("payment_orders") {
    val orderId = varchar("order_id", 64)
    val cardId = integer("card_id").references(CardTable.id)
    val amount = long("amount")
    val status = varchar("status", 20).default("PENDING") // PENDING | PAID | COMPLETED | FAILED
    val payUrl = text("pay_url").nullable()
    val gatewayTransId = varchar("gateway_trans_id", 64).nullable()
    val createdAt = datetime("created_at")
    override val primaryKey = PrimaryKey(orderId)
}

@Serializable
data class GameDTO(
    val id: Int,
    val name: String,
    val pricePerTurn: Long,
    val status: String
)

@Serializable
data class CardLogDTO(
    val id: Int,
    val cardId: Int,
    val actionType: String,
    val detail: String,
    val amount: Long,
    val balanceAfter: Long,
    val createdAt: String
)

fun insertCardLog(
    cardId: Int,
    actionType: String,
    detail: String,
    amount: Long,
    balanceAfter: Long
) {
    CardLogsTable.insert {
        it[CardLogsTable.cardId] = cardId
        it[CardLogsTable.actionType] = actionType
        it[CardLogsTable.detail] = detail
        it[CardLogsTable.amount] = amount
        it[CardLogsTable.balanceAfter] = balanceAfter
        it[CardLogsTable.createdAt] = LocalDateTime.now()
    }
}

fun ApplicationCall.hasAdminJwt(): Boolean =
    principal<JWTPrincipal>()?.payload?.getClaim("role")?.asString() == "admin"

fun ApplicationCall.intIdParam(name: String = "id"): Int? =
    parameters[name]?.toIntOrNull()
