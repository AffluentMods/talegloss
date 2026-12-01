package com.talegloss.app.data.api

import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Query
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

    @POST("api/translate")
    suspend fun translate(@Body body: TranslateRequestDto): TranslateResponseDto

    @GET("api/translations")
    suspend fun history(@Query("limit") limit: Int = 50): List<HistoryItemDto>

    @GET("api/translations/{id}")
    suspend fun historyItem(@Path("id") id: String): TranslateResponseDto

    @DELETE("api/translations/{id}")
    suspend fun hideHistoryItem(@Path("id") id: String)

    @DELETE("api/translations")
    suspend fun clearHistory()

    @POST("api/tutor/explain")
    suspend fun explain(@Body body: ExplainRequestDto): ExplainResponseDto

    @GET("api/tutor/conversations")
    suspend fun conversations(): List<ConversationDto>

    @POST("api/tutor/conversations")
    suspend fun newConversation(@Body body: NewConversationDto): ConversationDto

    @GET("api/tutor/conversations/{id}")
    suspend fun conversation(@Path("id") id: String): ConversationDetailDto

    @DELETE("api/tutor/conversations/{id}")
    suspend fun deleteConversation(@Path("id") id: String)

    @POST("api/tutor/conversations/{id}/messages")
    suspend fun send(@Path("id") id: String, @Body body: SendMessageDto): MessageDto

    @GET("api/vocabulary")
    suspend fun vocabulary(@Query("language") language: String? = null): List<VocabOutDto>

    @POST("api/vocabulary")
    suspend fun saveVocabulary(@Body body: VocabInDto): VocabOutDto

    @DELETE("api/vocabulary/{id}")
    suspend fun deleteVocabulary(@Path("id") id: String)
}

/** Separate interface so the token authenticator can refresh without recursing through itself. */
interface RefreshApi {
    @POST("api/auth/refresh")
    fun refresh(@Body body: RefreshRequestDto): retrofit2.Call<TokensDto>
}
