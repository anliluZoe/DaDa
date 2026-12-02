package com.guanguanhua.app.headache

import com.guanguanhua.app.data.HeadacheDay
import java.time.LocalDate
import java.time.YearMonth

/** 头疼的月汇总和文案。纯 JVM 逻辑，方便单测。 */
object HeadacheMath {
    const val MAX_PAINKILLERS = 20
    const val MAX_NOTE = 200

    data class MonthSummary(
        val month: YearMonth,
        val headacheDays: Int,
        val painkillers: Int,
        val dates: List<LocalDate>,
    )

    fun parse(iso: String?): LocalDate? =
        iso?.takeIf { it.isNotBlank() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun dayOf(days: List<HeadacheDay>, date: LocalDate): HeadacheDay? =
        days.firstOrNull { it.date == date.toString() }

    fun monthSummary(days: List<HeadacheDay>, month: YearMonth): MonthSummary {
        val entries = days.mapNotNull { day ->
            val date = parse(day.date) ?: return@mapNotNull null
            if (YearMonth.from(date) != month) null else date to day
        }
        return MonthSummary(
            month = month,
            headacheDays = entries.count { it.second.headache },
            painkillers = entries.sumOf { it.second.painkillers },
            dates = entries.filter { it.second.headache }.map { it.first }.sorted(),
        )
    }

    /** 从第一条记录所在月份到本月，倒序；没记录的月份也会出现（0 天 / 0 颗）。 */
    fun monthHistory(days: List<HeadacheDay>, today: YearMonth = YearMonth.now()): List<MonthSummary> {
        val earliestDate = days.mapNotNull { parse(it.date) }.minOrNull() ?: return emptyList()
        val earliest = YearMonth.from(earliestDate)
        if (earliest.isAfter(today)) return emptyList()
        val result = mutableListOf<MonthSummary>()
        var cursor = today
        while (!cursor.isBefore(earliest)) {
            result += monthSummary(days, cursor)
            cursor = cursor.minusMonths(1)
        }
        return result
    }

    fun totalHeadacheDays(days: List<HeadacheDay>): Int = days.count { it.headache }

    fun totalPainkillers(days: List<HeadacheDay>): Int = days.sumOf { it.painkillers }

    fun compareText(current: MonthSummary, previous: MonthSummary): String? {
        if (current.headacheDays == 0 && previous.headacheDays == 0) return null
        if (previous.headacheDays == 0) return "上月没记头疼"
        val diff = current.headacheDays - previous.headacheDays
        return when {
            diff > 0 -> "比上月多 $diff 天"
            diff < 0 -> "比上月少 ${-diff} 天"
            else -> "和上月一样"
        }
    }

    fun formatCn(date: LocalDate): String = "${date.monthValue}月${date.dayOfMonth}日"

    fun monthLabel(month: YearMonth): String = "${month.year}年${month.monthValue}月"

    /** 「3、9、18 日」；太多时只列前 8 天。 */
    fun datesText(dates: List<LocalDate>, limit: Int = 8): String {
        if (dates.isEmpty()) return ""
        val shown = dates.take(limit).joinToString("、") { it.dayOfMonth.toString() }
        return if (dates.size > limit) "$shown 等" else "$shown 日"
    }

    fun clampPills(value: Int): Int = value.coerceIn(0, MAX_PAINKILLERS)
}
