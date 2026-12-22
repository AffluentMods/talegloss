package com.talegloss.app.data.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SetupStatusDto(@SerialName("setup_required") val setupRequired: Boolean)

@Serializable
data class SetupRequestDto(
    val username: String,
    val password: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("device_name") val deviceName: String,
    val languages: List<String> = listOf("es-MX"),
    /** The starting level for each language, by its code. */
    val levels: Map<String, String> = emptyMap(),
    @SerialName("setup_code") val setupCode: String = "",
)

@Serializable
data class LoginRequestDto(
    val username: String,
    val password: String,
    @SerialName("device_name") val deviceName: String,
)

@Serializable
data class RefreshRequestDto(@SerialName("refresh_token") val refreshToken: String)

@Serializable
data class TokensDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Int,
)

@Serializable
data class LanguageInfoDto(
    val code: String,
    val name: String,
    @SerialName("native_name") val nativeName: String,
    val levels: List<String>,
    val script: String = "latin",
    @SerialName("has_narration") val hasNarration: Boolean = false,
    val reading: String = "",
)

@Serializable
data class ProfileDto(
    val language: String,
    @SerialName("cefr_level") val cefrLevel: String,
    val active: Boolean,
    /** Books ready to read, and saved words waiting for review. */
    val books: Int = 0,
    val due: Int = 0,
)

@Serializable
data class MeDto(
    val username: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("native_language") val nativeLanguage: String,
    @SerialName("current_language") val currentLanguage: String?,
    @SerialName("monthly_budget_usd") val monthlyBudgetUsd: String,
    val languages: List<ProfileDto>,
    val remember: Boolean = true,
    @SerialName("auto_cards") val autoCards: Boolean = true,
)

/** The language the app works in: the chosen one, else the first being learned, else Mexican Spanish. */
val MeDto.language: String
    get() = currentLanguage ?: languages.firstOrNull { it.active }?.language ?: "es-MX"

@Serializable
data class ProfileUpdateDto(
    @SerialName("cefr_level") val cefrLevel: String? = null,
    val active: Boolean? = null,
)

@Serializable
data class PreferencesUpdateDto(
    @SerialName("current_language") val currentLanguage: String? = null,
    @SerialName("monthly_budget_usd") val monthlyBudgetUsd: String? = null,
    val remember: Boolean? = null,
    @SerialName("auto_cards") val autoCards: Boolean? = null,
)

@Serializable
data class UsagePurposeDto(val purpose: String, val requests: Int, @SerialName("cost_usd") val costUsd: String)

@Serializable
data class UsageDto(
    val month: String,
    @SerialName("cost_usd") val costUsd: String,
    @SerialName("budget_usd") val budgetUsd: String,
    val requests: Int,
    @SerialName("by_purpose") val byPurpose: List<UsagePurposeDto>,
)

@Serializable
data class HealthDto(
    val status: String,
    val version: String,
    val database: Boolean,
    @SerialName("claude_configured") val claudeConfigured: Boolean,
)

@Serializable
data class ErrorDto(val detail: kotlinx.serialization.json.JsonElement? = null)
