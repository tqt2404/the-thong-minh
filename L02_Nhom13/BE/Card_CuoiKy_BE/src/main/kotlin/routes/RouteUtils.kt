package com.example.routes

import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*

fun ApplicationCall.hasAdminJwt(): Boolean =
    principal<JWTPrincipal>()?.payload?.getClaim("role")?.asString() == "admin"

fun ApplicationCall.intIdParam(name: String = "id"): Int? =
    parameters[name]?.toIntOrNull()
