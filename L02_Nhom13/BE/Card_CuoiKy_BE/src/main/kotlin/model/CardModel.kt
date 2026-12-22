package com.example.model

import kotlinx.serialization.Serializable

data class CardModel(
    val id: Int,
    val publicKey: String?,
    val fullName: String? = null,
    val phoneNumber: String? = null,
    val balance: Long = 0L,
    val expiredDate: String? = null,
    val isInside: Boolean = false,
    val status: String = "ACTIVE",
    val lockReason: String? = null,
    val mustChangePin: Boolean = true
)

@Serializable
data class CardSummaryDTO(
    val id: Int,
    val fullName: String? = null,
    val phoneNumber: String? = null,
    val balance: Long = 0L,
    val expiredDate: String? = null,
    val isInside: Boolean = false,
    val status: String = "ACTIVE",
    val lockReason: String? = null,
    val mustChangePin: Boolean = true
)

fun CardModel.toSummaryDTO() = CardSummaryDTO(
    id = id,
    fullName = fullName,
    phoneNumber = phoneNumber,
    balance = balance,
    expiredDate = expiredDate,
    isInside = isInside,
    status = status,
    lockReason = lockReason,
    mustChangePin = mustChangePin
)
