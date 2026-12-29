package com.example.db

import com.example.model.*

import org.jetbrains.exposed.dao.id.IntIdTable
import org.jetbrains.exposed.sql.javatime.CurrentDateTime
import org.jetbrains.exposed.sql.javatime.datetime

object CardTable : IntIdTable("cards") {
    val publicKey = text("public_key").nullable()
    val fullName = varchar("full_name", 100).nullable()
    val phoneNumber = varchar("phone_number", 20).nullable()
    val balance = long("balance").default(0L)
    val expiredDate = varchar("expired_date", 20).nullable()
    val isInside = bool("is_inside").default(false)
    val status = varchar("status", 20).default("ACTIVE")
    val lockReason = varchar("lock_reason", 255).nullable()
    val mustChangePin = bool("must_change_pin").default(true)
    val avatar = mediumText("avatar").nullable()
    val createdAt = datetime("created_at").defaultExpression(CurrentDateTime)
}
