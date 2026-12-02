package com.guanguanhua.app.data

/** 一天的头疼记录。日期是 YYYY-MM-DD，跟服务器一致；头疼和止疼药互不依赖。 */
data class HeadacheDay(
    val date: String = "",
    val headache: Boolean = false,
    val painkillers: Int = 0,
    val note: String? = null,
)

data class HeadacheState(
    val memberId: Long = 0,
    val days: List<HeadacheDay> = emptyList(),
    val loaded: Boolean = false,
)
