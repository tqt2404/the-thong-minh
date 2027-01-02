package com.example.routes

import com.example.db.AdminDAO
import com.example.model.AdminLoginRequest
import com.example.model.AdminLoginResponse
import com.example.security.JwtUtil
import com.example.security.PasswordUtil
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

fun Application.configureRouting() {
    routing {
        post("/login") {
            val req = call.receive<AdminLoginRequest>()
            val admin = AdminDAO.findByUsername(req.username)
            if (admin != null && PasswordUtil.verify(req.password, admin.passwordHash)) {
                val token = JwtUtil.generateToken(admin)
                call.respond(AdminLoginResponse(token, admin.username, admin.role, admin.permissions))
            } else {
                call.respond(HttpStatusCode.Unauthorized, "Sai tài khoản/mật khẩu")
            }
        }

        cardRoutes()
        pinVerifyRoutes()
        cardAuthRoutes()
        parkRoutes()
        zaloPayRoutes(this@configureRouting.environment.config)
    }
}