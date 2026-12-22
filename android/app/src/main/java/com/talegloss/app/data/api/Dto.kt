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
    @SerialName("is_owner") val isOwner: Boolean = false,
    /** Points to earn a day; null when the server is too old to let it be changed. */
    @SerialName("daily_goal") val dailyGoal: Int? = null,
    @SerialName("can_set_budget") val canSetBudget: Boolean = false,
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
    @SerialName("daily_goal") val dailyGoal: Int? = null,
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

// Devices, password, invites and the household
@Serializable
data class DeviceSessionDto(
    val id: String,
    @SerialName("device_name") val deviceName: String = "",
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("last_used_at") val lastUsedAt: String? = null,
    val current: Boolean = false,
)

@Serializable
data class PasswordChangeDto(
    @SerialName("current_password") val currentPassword: String,
    @SerialName("new_password") val newPassword: String,
)

@Serializable
data class JoinRequestDto(
    @SerialName("invite_code") val inviteCode: String,
    val username: String,
    val password: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("device_name") val deviceName: String,
    val languages: List<String>,
    val levels: Map<String, String> = emptyMap(),
)

@Serializable
data class MemberDto(
    val id: String,
    val username: String,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("is_owner") val isOwner: Boolean = false,
    @SerialName("monthly_budget_usd") val monthlyBudgetUsd: String = "0",
    @SerialName("month_cost_usd") val monthCostUsd: String = "0",
)

@Serializable
data class HouseholdDto(
    val members: List<MemberDto> = emptyList(),
    /** The most the whole server may spend in a month, if the owner set one there. */
    @SerialName("server_budget_usd") val serverBudgetUsd: String? = null,
    @SerialName("server_month_cost_usd") val serverMonthCostUsd: String = "0",
)

@Serializable
data class InviteDto(val code: String, @SerialName("expires_at") val expiresAt: String = "")

@Serializable
data class MemberBudgetDto(@SerialName("monthly_budget_usd") val monthlyBudgetUsd: String)
