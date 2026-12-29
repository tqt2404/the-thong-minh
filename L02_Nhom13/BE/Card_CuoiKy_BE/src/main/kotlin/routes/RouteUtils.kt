package com.example.routes

import com.example.db.AdminDAO
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*

fun ApplicationCall.hasAdminJwt(): Boolean =
    principal<JWTPrincipal>()?.payload?.getClaim("role")?.asString() == "admin"

fun ApplicationCall.adminJwtId(): String? {
    val payload = principal<JWTPrincipal>()?.payload ?: return null
    val directId = payload.getClaim("adminId")?.asString()
    if (!directId.isNullOrBlank()) return directId
    val username = payload.getClaim("username")?.asString() ?: return null
    return AdminDAO.findByUsername(username)?.id
}

fun ApplicationCall.intIdParam(name: String = "id"): Int? =
    parameters[name]?.toIntOrNull()
