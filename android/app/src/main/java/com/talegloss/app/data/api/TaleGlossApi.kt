package com.talegloss.app.data.api

import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.Part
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

    @GET("api/notebook")
    suspend fun notebook(
        @Query("language") language: String? = null,
        @Query("kind") kind: String? = null,
        @Query("tag") tag: String? = null,
        @Query("q") q: String = "",
    ): List<EntrySummaryDto>

    @GET("api/notebook/tags")
    suspend fun notebookTags(@Query("language") language: String? = null): List<TagCountDto>

    @POST("api/notebook")
    suspend fun createEntry(@Body body: EntryInDto): EntryDto

    @GET("api/notebook/{id}")
    suspend fun entry(@Path("id") id: String): EntryDto

    @PUT("api/notebook/{id}")
    suspend fun updateEntry(@Path("id") id: String, @Body body: EntryUpdateDto): EntryDto

    @DELETE("api/notebook/{id}")
    suspend fun deleteEntry(@Path("id") id: String)

    @POST("api/notebook/{id}/check")
    suspend fun checkEntry(@Path("id") id: String): EntryDto

    @POST("api/notebook/{id}/study")
    suspend fun studySheet(@Path("id") id: String): EntryDto

    @GET("api/memory")
    suspend fun memories(@Query("language") language: String? = null): List<MemoryDto>

    @DELETE("api/memory/{id}")
    suspend fun forget(@Path("id") id: String)

    @DELETE("api/memory")
    suspend fun forgetAll(@Query("language") language: String? = null)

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

    @GET("api/books")
    suspend fun books(): List<BookDto>

    @GET("api/books/{id}")
    suspend fun book(@Path("id") id: String): BookDetailDto

    @GET("api/books/{id}/excerpt")
    suspend fun excerpt(@Path("id") id: String): ExcerptDto

    @DELETE("api/books/{id}")
    suspend fun deleteBook(@Path("id") id: String)

    @Multipart
    @POST("api/books/import")
    suspend fun importBook(
        @Part file: okhttp3.MultipartBody.Part,
        @Part("language") language: okhttp3.RequestBody?,
    ): ImportResponseDto

    @GET("api/books/{id}/chapters/{index}")
    suspend fun chapter(@Path("id") id: String, @Path("index") index: Int): ChapterDto

    @PUT("api/books/{id}/progress")
    suspend fun saveProgress(@Path("id") id: String, @Body body: ProgressInDto): ProgressDto

    @POST("api/books/{id}/bookmarks")
    suspend fun addBookmark(@Path("id") id: String, @Body body: BookmarkInDto): BookmarkDto

    @DELETE("api/books/{id}/bookmarks/{mark}")
    suspend fun deleteBookmark(@Path("id") id: String, @Path("mark") mark: String)

    @POST("api/translate/quick")
    suspend fun quickTranslate(@Body body: QuickRequestDto): QuickTranslationDto

    @GET("api/jobs/{id}")
    suspend fun job(@Path("id") id: String): JobDto

    @GET("api/discover")
    suspend fun discover(
        @Query("language") language: String?,
        @Query("q") q: String,
        @Query("offset") offset: Int = 0,
    ): CatalogPageDto

    @POST("api/discover/refresh")
    suspend fun refreshCatalog(): JobRefDto

    @POST("api/discover/{id}/add")
    suspend fun addFromCatalog(@Path("id") id: String): ImportResponseDto

    @POST("api/books/generate")
    suspend fun generate(@Body body: GenerateRequestDto): ImportResponseDto

    @POST("api/books/{id}/resume")
    suspend fun resume(@Path("id") id: String): JobRefDto

    @GET("api/narrators")
    suspend fun narrators(): List<NarratorDto>

    @POST("api/books/{id}/narrate")
    suspend fun narrate(@Path("id") id: String, @Body body: NarrateRequestDto)

    @GET("api/review")
    suspend fun reviewQueue(@Query("language") language: String? = null, @Query("limit") limit: Int = 30): ReviewQueueDto

    @POST("api/review/{id}")
    suspend fun rate(@Path("id") id: String, @Body body: RatingInDto): RatingOutDto

    @GET("api/course")
    suspend fun course(@Query("language") language: String? = null, @Query("level") level: String? = null): CourseDto

    @GET("api/lessons/{language}/{level}/{unit}/{index}")
    suspend fun lesson(
        @Path("language") language: String,
        @Path("level") level: String,
        @Path("unit") unit: Int,
        @Path("index") index: Int,
    ): LessonDto

    @POST("api/lessons/{id}/check")
    suspend fun checkAnswer(@Path("id") id: String, @Body body: CheckInDto): AnswerCheckDto

    @POST("api/lessons/{id}/complete")
    suspend fun completeLesson(@Path("id") id: String, @Body body: CompleteInDto): CompleteOutDto

    @GET("api/progress")
    suspend fun learningProgress(@Query("language") language: String? = null): LearningProgressDto

    @POST("api/activity")
    suspend fun recordActivity(@Body body: ActivityInDto)

    @Multipart
    @POST("api/speech/assess")
    suspend fun assess(
        @Part file: okhttp3.MultipartBody.Part,
        @Part("text") text: okhttp3.RequestBody,
        @Part("language") language: okhttp3.RequestBody?,
    ): AssessmentDto

    @GET("api/speech/assess/{id}")
    suspend fun assessment(@Path("id") id: String): AssessmentDto

    // Devices, password, invites and the household
    @GET("api/auth/sessions")
    suspend fun deviceSessions(): List<DeviceSessionDto>

    @DELETE("api/auth/sessions/{id}")
    suspend fun endDeviceSession(@Path("id") id: String)

    @POST("api/auth/sessions/revoke-others")
    suspend fun endOtherSessions()

    @POST("api/auth/password")
    suspend fun changePassword(@Body body: PasswordChangeDto): TokensDto

    @POST("api/auth/join")
    suspend fun join(@Body body: JoinRequestDto): TokensDto

    @GET("api/household")
    suspend fun household(): HouseholdDto

    @POST("api/household/invites")
    suspend fun invite(): InviteDto

    @PUT("api/household/members/{id}")
    suspend fun updateMember(@Path("id") id: String, @Body body: MemberBudgetDto)

    // Practising ahead, undoing a review, a new version of a lesson, translating a message
    @GET("api/review?ahead=true")
    suspend fun reviewAhead(@Query("language") language: String? = null, @Query("limit") limit: Int = 30): ReviewQueueDto

    @POST("api/review/undo")
    suspend fun undoReview(@Body body: UndoReviewDto): ReviewCardDto

    @POST("api/lessons/{id}/regenerate")
    suspend fun regenerateLesson(@Path("id") id: String): LessonDto

    @POST("api/tutor/conversations/{id}/messages/{message}/translate")
    suspend fun translateMessage(@Path("id") id: String, @Path("message") message: String): MessageTranslationDto

    // Stopping a book, and whether the PC is on
    @POST("api/books/{id}/cancel")
    suspend fun cancelBook(@Path("id") id: String)

    @GET("api/worker-status")
    suspend fun workerStatus(): WorkerStatusDto
}

/** Separate interface so the token authenticator can refresh without recursing through itself. */
interface RefreshApi {
    @POST("api/auth/refresh")
    fun refresh(@Body body: RefreshRequestDto): retrofit2.Call<TokensDto>
}
