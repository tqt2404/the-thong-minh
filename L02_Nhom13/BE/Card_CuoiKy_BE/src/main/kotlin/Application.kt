package com.example

import com.example.db.*
import com.example.model.*
import com.example.security.*
import com.example.routes.*

import io.ktor.server.application.*
import org.jetbrains.exposed.sql.SchemaUtils
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDateTime
import java.util.UUID

fun main(args: Array<String>) {
    io.ktor.server.netty.EngineMain.main(args)
}

fun Application.module() {
    KeyUtil.generateKeyPairIfNotExists()
    DatabaseFactory.init(environment.config)
    transaction {
        SchemaUtils.createMissingTablesAndColumns(
            AdminTable,
            CardTable,
            GamesTable,
            CardLogsTable,
            PaymentOrdersTable
        )
        seedDefaultAdminIfEmpty()
        seedDefaultGamesIfEmpty()
    }
    configureHTTP()
    configureSerialization()
    configureJwtAuth()
    configureMonitoring()
    configureRouting()
}

private fun seedDefaultAdminIfEmpty() {
    if (!AdminTable.selectAll().empty()) return
    val defaultUser = System.getenv("DEFAULT_ADMIN_USERNAME")?.takeIf { it.isNotBlank() } ?: "admin"
    val defaultPass = System.getenv("DEFAULT_ADMIN_PASSWORD")?.takeIf { it.isNotBlank() } ?: "admin"
    AdminTable.insert {
        it[id] = UUID.randomUUID().toString()
        it[username] = defaultUser
        it[passwordHash] = PasswordUtil.hash(defaultPass)
        it[role] = "admin"
        it[permissions] = "[]"
        it[createdAt] = LocalDateTime.now()
    }
    println("[SEED] Created default admin account: '$defaultUser' (please change password after first login)")
}

private fun seedDefaultGamesIfEmpty() {
    if (!GamesTable.selectAll().empty()) return
    val samples = listOf(
        "Tàu lượn siêu tốc" to 50_000L,
        "Đu quay khổng lồ" to 30_000L,
        "Nhà ma 4D" to 40_000L,
        "Xe điện đụng" to 25_000L,
        "Công viên nước" to 60_000L
    )
    samples.forEach { (gameName, price) ->
        GamesTable.insert {
            it[name] = gameName
            it[pricePerTurn] = price
            it[status] = "ACTIVE"
        }
    }
}
