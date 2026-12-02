package com.guanguanhua.app.data

import android.app.Application
import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import com.google.gson.GsonBuilder
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.PATCH
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MemberDto(
    val id: Long,
    val name: String,
    val avatarPreset: String? = null,
    val avatarUrl: String? = null,
)

/** 后端能力标记。老后端没有这个字段，解析出来就是 null。 */
data class SessionFeatures(
    val healthSharing: Boolean = false,
    val headacheLog: Boolean = false,
    val tripShare: Boolean = false,
)

data class SessionDto(
    val token: String,
    val memberId: Long,
    val householdCode: String,
    val name: String,
    val members: List<MemberDto>,
    val features: SessionFeatures? = null,
)

data class JoinBody(
    val name: String,
    val code: String? = null,
    val memberId: Long? = null,
)

data class ProfileBody(val name: String? = null, val avatarPreset: String? = null)

data class WidgetDto(
    val widgetImageUrl: String? = null,
    val widgetCaption: String? = null,
    val widgetCaptionColor: String? = null,
    val widgetUpdatedBy: String? = null,
    val widgetUpdatedAt: Long? = null,
)

data class WidgetCaptionBody(
    val widgetCaption: String,
    val widgetCaptionColor: String,
)

interface GuanGuanHuaApi {
    @POST("api/households")
    suspend fun createHousehold(@Body body: JoinBody): SessionDto

    @POST("api/households/join")
    suspend fun joinHousehold(@Body body: JoinBody): Response<SessionDto>

    @GET("api/session")
    suspend fun session(@Header("Authorization") authorization: String): SessionDto

    @DELETE("api/session")
    suspend fun leaveSession(@Header("Authorization") authorization: String): Response<ResponseBody>

    @PUT("api/session")
    suspend fun updateSession(@Header("Authorization") authorization: String, @Body body: ProfileBody): SessionDto

    @Multipart
    @POST("api/session/avatar")
    suspend fun uploadAvatar(
        @Header("Authorization") authorization: String,
        @Part avatar: MultipartBody.Part,
    ): SessionDto

    @GET("api/widget")
    suspend fun getWidget(@Header("Authorization") authorization: String): WidgetDto

    @PATCH("api/widget")
    suspend fun updateWidget(
        @Header("Authorization") authorization: String,
        @Body body: WidgetCaptionBody,
    ): WidgetDto

    @Multipart
    @POST("api/widget/image")
    suspend fun uploadWidgetImage(
        @Header("Authorization") authorization: String,
        @Part image: MultipartBody.Part,
    ): WidgetDto

    @DELETE("api/widget/image")
    suspend fun deleteWidgetImage(@Header("Authorization") authorization: String): WidgetDto

    @GET("api/cycles")
    suspend fun listCycles(
        @Header("Authorization") authorization: String,
        @Query("memberId") memberId: Long? = null,
    ): List<CycleRecord>

    @POST("api/cycles")
    suspend fun createCycle(
        @Header("Authorization") authorization: String,
        @Body body: okhttp3.RequestBody,
    ): Response<CycleRecord>

    @PATCH("api/cycles/{id}")
    suspend fun updateCycle(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
        @Body body: okhttp3.RequestBody,
    ): Response<CycleRecord>

    @GET("api/cycle-settings")
    suspend fun getCycleSettings(
        @Header("Authorization") authorization: String,
        @Query("memberId") memberId: Long? = null,
    ): CycleSettings

    @PATCH("api/cycle-settings")
    suspend fun patchCycleSettings(
        @Header("Authorization") authorization: String,
        @Body body: okhttp3.RequestBody,
    ): Response<CycleSettings>

    @GET("api/headache-days")
    suspend fun listHeadacheDays(
        @Header("Authorization") authorization: String,
        @Query("memberId") memberId: Long? = null,
    ): List<HeadacheDay>

    @PUT("api/headache-days/{date}")
    suspend fun putHeadacheDay(
        @Header("Authorization") authorization: String,
        @Path("date") date: String,
        @Body body: okhttp3.RequestBody,
    ): Response<HeadacheDay>

    @DELETE("api/headache-days/{date}")
    suspend fun deleteHeadacheDay(
        @Header("Authorization") authorization: String,
        @Path("date") date: String,
    ): Response<ResponseBody>

    @GET("api/trips")
    suspend fun listTrips(@Header("Authorization") authorization: String): List<TripSummary>

    @GET("api/trips/active")
    suspend fun activeTrip(@Header("Authorization") authorization: String): Response<TripDetail>

    @GET("api/trips/{id}")
    suspend fun getTrip(@Header("Authorization") authorization: String, @Path("id") id: Long): TripDetail

    @POST("api/trips")
    suspend fun startTrip(
        @Header("Authorization") authorization: String,
        @Body body: okhttp3.RequestBody,
    ): Response<TripDetail>

    @POST("api/trips/{id}/end")
    suspend fun endTrip(@Header("Authorization") authorization: String, @Path("id") id: Long): Response<TripDetail>

    @PATCH("api/trips/{id}")
    suspend fun renameTrip(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
        @Body body: okhttp3.RequestBody,
    ): Response<TripDetail>

    @POST("api/trips/{id}/stops")
    suspend fun addTripStop(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
        @Body body: okhttp3.RequestBody,
    ): Response<TripStop>

    @PATCH("api/trips/{id}/stops/{stopId}")
    suspend fun updateTripStop(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
        @Path("stopId") stopId: Long,
        @Body body: okhttp3.RequestBody,
    ): Response<TripStop>

    @DELETE("api/trips/{id}/stops/{stopId}")
    suspend fun deleteTripStop(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
        @Path("stopId") stopId: Long,
    ): Response<ResponseBody>

    @Multipart
    @POST("api/trips/{id}/stops/{stopId}/photos")
    suspend fun uploadTripStopPhoto(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
        @Path("stopId") stopId: Long,
        @Part image: MultipartBody.Part,
    ): Response<TripStop>

    @DELETE("api/trips/{id}/stops/{stopId}/photos/{photoId}")
    suspend fun deleteTripStopPhoto(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
        @Path("stopId") stopId: Long,
        @Path("photoId") photoId: Long,
    ): Response<TripStop>

    @PATCH("api/trips/{id}/stops/reorder")
    suspend fun reorderTripStops(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
        @Body body: okhttp3.RequestBody,
    ): Response<List<TripStop>>

    @GET("api/trips/{id}/share")
    suspend fun tripShare(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
    ): Response<TripShare>

    @POST("api/trips/{id}/share")
    suspend fun createTripShare(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
    ): Response<TripShare>

    @PATCH("api/trips/{id}/share")
    suspend fun setTripShareAmount(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
        @Body body: TripShareAmountBody,
    ): Response<TripShare>

    @DELETE("api/trips/{id}/share")
    suspend fun deleteTripShare(
        @Header("Authorization") authorization: String,
        @Path("id") id: Long,
    ): Response<TripShare>
}

data class TripShareAmountBody(val showAmount: Boolean)

private data class CycleWriteBody(val start: String, val end: String?)
private data class HeadacheWriteBody(val headache: Boolean, val painkillers: Int, val note: String?)

class HouseholdRepository(private val app: Application) {
    private val prefs = app.getSharedPreferences("session", Context.MODE_PRIVATE)

    private fun api(): GuanGuanHuaApi {
        val base = ApiConfig.resolvedServerUrl(prefs.getString("serverUrl", null)) + "/"
        val client = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        return Retrofit.Builder()
            .baseUrl(base)
            .client(client)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(GuanGuanHuaApi::class.java)
    }

    private fun bearer(): String = "Bearer ${prefs.getString("token", "")}"

    suspend fun createHousehold(name: String): SessionDto =
        api().createHousehold(JoinBody(name = name))

    suspend fun joinHousehold(code: String, name: String, memberId: Long? = null): SessionDto {
        val response = api().joinHousehold(
            JoinBody(name = name, code = code.trim(), memberId = memberId),
        )
        if (response.isSuccessful) {
            return response.body() ?: error("服务器没有返回登录信息")
        }
        throw apiFailure(response.code(), response.errorBody()?.string().orEmpty(), "加入失败")
    }

    suspend fun leaveHousehold() {
        val response = api().leaveSession(bearer())
        if (response.isSuccessful || response.code() == 401) return
        throw apiFailure(response.code(), response.errorBody()?.string().orEmpty(), "退出失败")
    }

    suspend fun session(): SessionDto = api().session(bearer())

    suspend fun updateName(name: String): SessionDto =
        api().updateSession(bearer(), ProfileBody(name = name))

    suspend fun updateAvatarPreset(name: String, preset: String): SessionDto =
        api().updateSession(bearer(), ProfileBody(name = name, avatarPreset = preset))

    suspend fun uploadAvatar(imageUri: Uri): SessionDto =
        api().uploadAvatar(
            bearer(),
            jpegPart(imageUri, field = "avatar", filename = "avatar.jpg", maxEdge = ImageCompress.AVATAR_MAX_EDGE),
        )

    suspend fun getWidget(): WidgetDto = api().getWidget(bearer())

    suspend fun updateWidgetCaption(caption: String, captionColor: String): WidgetDto =
        api().updateWidget(
            bearer(),
            WidgetCaptionBody(
                widgetCaption = caption,
                widgetCaptionColor = captionColor,
            ),
        )

    suspend fun uploadWidgetImage(imageUri: Uri): WidgetDto =
        api().uploadWidgetImage(
            bearer(),
            jpegPart(imageUri, field = "image", filename = "widget.jpg", maxEdge = ImageCompress.PHOTO_MAX_EDGE),
        )

    suspend fun clearWidgetImage(): WidgetDto = api().deleteWidgetImage(bearer())

    suspend fun listCycles(memberId: Long? = null): List<CycleRecord> = api().listCycles(bearer(), memberId)

    suspend fun createCycle(start: String, end: String?): CycleRecord =
        unwrap(api().createCycle(bearer(), jsonBody(CycleWriteBody(start, end))), "没记上")

    suspend fun updateCycle(id: Long, start: String, end: String?): CycleRecord =
        unwrap(api().updateCycle(bearer(), id, jsonBody(CycleWriteBody(start, end))), "没改成")

    suspend fun getCycleSettings(memberId: Long? = null): CycleSettings = api().getCycleSettings(bearer(), memberId)

    suspend fun updateCycleSettings(settings: CycleSettings): CycleSettings =
        unwrap(api().patchCycleSettings(bearer(), jsonBody(settings)), "设置没保存上")

    suspend fun listHeadacheDays(memberId: Long? = null): List<HeadacheDay> =
        api().listHeadacheDays(bearer(), memberId)

    suspend fun saveHeadacheDay(
        date: String,
        headache: Boolean,
        painkillers: Int,
        note: String?,
    ): HeadacheDay =
        unwrap(
            api().putHeadacheDay(bearer(), date, jsonBody(HeadacheWriteBody(headache, painkillers, note))),
            "没记上",
        )

    suspend fun clearHeadacheDay(date: String) {
        val response = api().deleteHeadacheDay(bearer(), date)
        if (!response.isSuccessful) {
            throw apiFailure(response.code(), response.errorBody()?.string().orEmpty(), "没清掉")
        }
    }

    suspend fun listTrips(): List<TripSummary> = api().listTrips(bearer())

    suspend fun activeTrip(): TripDetail? {
        val response = api().activeTrip(bearer())
        if (!response.isSuccessful) {
            throw apiFailure(response.code(), response.errorBody()?.string().orEmpty(), "旅程同步失败")
        }
        return response.body()
    }

    suspend fun getTrip(id: Long): TripDetail = api().getTrip(bearer(), id)

    suspend fun startTrip(name: String, plannedEnd: String?): TripDetail =
        unwrap(api().startTrip(bearer(), jsonBody(TripStartBody(name, plannedEnd))), "没开始成")

    suspend fun endTrip(id: Long): TripDetail =
        unwrap(api().endTrip(bearer(), id), "没结束成")

    suspend fun renameTrip(id: Long, name: String): TripDetail =
        unwrap(api().renameTrip(bearer(), id, jsonBody(TripRenameBody(name))), "没改成")

    suspend fun addTripStop(tripId: Long, body: TripStopWrite): TripStop =
        unwrap(api().addTripStop(bearer(), tripId, jsonBody(body)), "没记下")

    suspend fun updateTripStop(tripId: Long, stopId: Long, body: TripStopWrite): TripStop =
        unwrap(
            api().updateTripStop(
                bearer(),
                tripId,
                stopId,
                jsonBody(
                    mapOf(
                        "name" to body.name,
                        "kind" to body.kind,
                        "rating" to body.rating,
                        "visitedOn" to body.visitedOn,
                        "amountCents" to body.amountCents,
                        "note" to body.note,
                    ),
                ),
            ),
            "没改成",
        )

    suspend fun deleteTripStop(tripId: Long, stopId: Long) {
        val response = api().deleteTripStop(bearer(), tripId, stopId)
        if (!response.isSuccessful) throw apiFailure(response.code(), response.errorBody()?.string().orEmpty(), "没删掉")
    }

    suspend fun uploadTripStopPhoto(tripId: Long, stopId: Long, imageUri: Uri): TripStop =
        unwrap(
            api().uploadTripStopPhoto(
                bearer(),
                tripId,
                stopId,
                jpegPart(imageUri, field = "image", filename = "stop.jpg", maxEdge = ImageCompress.PHOTO_MAX_EDGE),
            ),
            "照片没传上",
        )

    suspend fun deleteTripStopPhoto(tripId: Long, stopId: Long, photoId: Long): TripStop =
        unwrap(api().deleteTripStopPhoto(bearer(), tripId, stopId, photoId), "照片没删掉")

    suspend fun reorderTripStops(tripId: Long, orderedIds: List<Long>): List<TripStop> =
        unwrap(api().reorderTripStops(bearer(), tripId, jsonBody(TripReorderBody(orderedIds))), "顺序没改成")

    suspend fun tripShare(tripId: Long): TripShare =
        unwrap(api().tripShare(bearer(), tripId), "分享状态没拿到")

    suspend fun createTripShare(tripId: Long): TripShare =
        unwrap(api().createTripShare(bearer(), tripId), "链接没生成")

    suspend fun setTripShareAmount(tripId: Long, showAmount: Boolean): TripShare =
        unwrap(api().setTripShareAmount(bearer(), tripId, TripShareAmountBody(showAmount)), "没改成")

    suspend fun deleteTripShare(tripId: Long): TripShare =
        unwrap(api().deleteTripShare(bearer(), tripId), "分享没关掉")

    private data class TripStartBody(val name: String, val plannedEnd: String?)
    private data class TripRenameBody(val name: String)
    private data class TripReorderBody(val orderedIds: List<Long>)

    private val cycleJson = GsonBuilder().serializeNulls().create()

    private fun jsonBody(value: Any): okhttp3.RequestBody =
        cycleJson.toJson(value).toRequestBody("application/json".toMediaType())

    private fun <T> unwrap(response: Response<T>, fallback: String): T {
        if (response.isSuccessful) return response.body() ?: throw IOException(fallback)
        throw apiFailure(response.code(), response.errorBody()?.string().orEmpty(), fallback)
    }

    private suspend fun jpegPart(uri: Uri, field: String, filename: String, maxEdge: Int): MultipartBody.Part =
        withContext(Dispatchers.IO) {
            val jpeg = ImageCompress.compress(app, uri, maxEdge, filename)
            val body = jpeg.bytes.toRequestBody(jpeg.mimeType.toMediaType())
            MultipartBody.Part.createFormData(field, jpeg.filename, body)
        }
}

class HouseholdFullException(
    val members: List<MemberDto>,
    override val message: String,
) : IOException(message)

internal data class ApiErrorBody(
    val detail: String? = null,
    val code: String? = null,
    val members: List<MemberDto>? = null,
)

internal fun apiFailure(httpCode: Int, body: String, fallback: String): Exception {
    val parsed = runCatching { Gson().fromJson(body, ApiErrorBody::class.java) }.getOrNull()
    val detail = parsed?.detail?.trim()?.takeIf { it.isNotEmpty() }
    if (httpCode == 409 && parsed?.code == "household_full") {
        return HouseholdFullException(
            members = parsed.members.orEmpty(),
            message = detail ?: "这个家庭已经有两个人了，请选择其中一个身份进入",
        )
    }
    return IOException(detail ?: fallback)
}
