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
        seedDefaultGamesIfEmpty()
    }
    configureHTTP()
    configureSerialization()
    configureJwtAuth()
    configureSecurity()
    configureMonitoring()
    configureRouting()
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
