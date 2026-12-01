package com.talegloss.app.data.api

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path

interface TaleGlossApi {
    @GET("api/health")
    suspend fun health(): HealthDto

    @GET("api/auth/status")
    suspend fun setupStatus(): SetupStatusDto

    @POST("api/auth/setup")
    suspend fun setup(@Body body: SetupRequestDto): TokensDto

    @POST("api/auth/login")
    suspend fun login(@Body body: LoginRequestDto): TokensDto

    @POST("api/auth/logout")
    suspend fun logout(@Body body: RefreshRequestDto)

    @GET("api/languages")
    suspend fun languages(): List<LanguageInfoDto>

    @GET("api/me")
    suspend fun me(): MeDto

    @PUT("api/me/languages/{code}")
    suspend fun updateLanguage(@Path("code") code: String, @Body body: ProfileUpdateDto): MeDto

    @PUT("api/me/preferences")
    suspend fun updatePreferences(@Body body: PreferencesUpdateDto): MeDto

    @GET("api/usage")
    suspend fun usage(): UsageDto
}

/** Separate interface so the token authenticator can refresh without recursing through itself. */
interface RefreshApi {
    @POST("api/auth/refresh")
    fun refresh(@Body body: RefreshRequestDto): retrofit2.Call<TokensDto>
}
