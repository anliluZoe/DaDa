package com.guanguanhua.app.data

data class TripSummary(
    val id: Long = 0,
    val name: String = "",
    val startedAt: Long = 0,
    val endedAt: Long? = null,
    val plannedEnd: String? = null,
    val createdBy: Long = 0,
    val createdByName: String? = null,
    val stopCount: Int = 0,
    val spentCents: Long = 0,
) {
    val active: Boolean get() = endedAt == null
}

data class TripStop(
    val id: Long = 0,
    val name: String = "",
    val kind: String = "",
    val rating: Int? = null,
    val amountCents: Long? = null,
    val note: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    val visitedOn: String = "",
    val sortOrder: Int = 0,
    val createdBy: Long = 0,
    val createdByName: String? = null,
    val photos: List<TripStopPhoto> = emptyList(),
)

data class TripStopPhoto(
    val id: Long = 0,
    val url: String = "",
)

data class TripDetail(
    val id: Long = 0,
    val name: String = "",
    val startedAt: Long = 0,
    val endedAt: Long? = null,
    val plannedEnd: String? = null,
    val createdBy: Long = 0,
    val createdByName: String? = null,
    val stopCount: Int = 0,
    val spentCents: Long = 0,
    val stops: List<TripStop> = emptyList(),
) {
    val active: Boolean get() = endedAt == null
    fun asSummary(): TripSummary = TripSummary(
        id, name, startedAt, endedAt, plannedEnd, createdBy, createdByName,
        stopCount.takeIf { it > 0 } ?: stops.size,
        spentCents.takeIf { it > 0 } ?: stops.mapNotNull { it.amountCents }.sum(),
    )
}

data class TripState(
    val trips: List<TripSummary> = emptyList(),
    val active: TripDetail? = null,
    val loaded: Boolean = false,
)

data class TripStopWrite(
    val name: String,
    val kind: String,
    val rating: Int? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    val visitedOn: String,
    val amountCents: Long? = null,
    val note: String? = null,
)

data class NearbyPlace(
    val name: String,
    val kind: String?,
    val lat: Double,
    val lng: Double,
    val meters: Int,
)

/**
 * 一趟旅程的分享链接。`shared` 为 false 时表示还没分享过。
 * `tripId` 不是后端字段，是本地记下来「这个链接属于哪一趟」，免得切了旅程还显示旧链接。
 */
data class TripShare(
    val tripId: Long = 0,
    val shared: Boolean = false,
    val url: String? = null,
    val showAmount: Boolean = false,
)
