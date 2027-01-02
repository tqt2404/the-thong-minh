package com.example.db

import com.example.model.Admin
import kotlinx.serialization.json.Json
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.transactions.transaction

object AdminDAO {
    fun findByUsername(username: String): Admin? = transaction {
        AdminTable.select { AdminTable.username eq username }.singleOrNull()?.let {
            Admin(
                id = it[AdminTable.id],
                username = it[AdminTable.username],
                passwordHash = it[AdminTable.passwordHash],
                role = it[AdminTable.role],
                permissions = Json.decodeFromString(it[AdminTable.permissions]),
                createdAt = it[AdminTable.createdAt].toString()
            )
        }
    }
}