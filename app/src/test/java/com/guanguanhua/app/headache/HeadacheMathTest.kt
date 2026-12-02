package com.guanguanhua.app.headache

import com.guanguanhua.app.data.HeadacheDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class HeadacheMathTest {

    private fun day(date: String, headache: Boolean = true, pills: Int = 0) =
        HeadacheDay(date = date, headache = headache, painkillers = pills)

    @Test
    fun monthSummaryCountsHeadacheDaysAndPills() {
        val days = listOf(
            day("2026-12-01", pills = 1),
            day("2026-12-03", pills = 2),
            day("2026-12-05", headache = false, pills = 2),
            day("2026-11-30", pills = 4),
        )
        val summary = HeadacheMath.monthSummary(days, YearMonth.of(2026, 12))
        assertEquals(2, summary.headacheDays)
        assertEquals(5, summary.painkillers)
        assertEquals(listOf(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3)), summary.dates)
    }

    @Test
    fun emptyMonthIsAllZero() {
        val summary = HeadacheMath.monthSummary(emptyList(), YearMonth.of(2026, 12))
        assertEquals(0, summary.headacheDays)
        assertEquals(0, summary.painkillers)
        assertEquals(emptyList<LocalDate>(), summary.dates)
    }

    @Test
    fun monthHistoryRunsFromFirstRecordAndKeepsZeroMonths() {
        val days = listOf(
            day("2026-10-05", pills = 1),
            day("2026-12-02", pills = 2),
            day("2026-12-08", pills = 3),
        )
        val history = HeadacheMath.monthHistory(days, YearMonth.of(2026, 12))
        assertEquals(
            listOf(YearMonth.of(2026, 12), YearMonth.of(2026, 11), YearMonth.of(2026, 10)),
            history.map { it.month },
        )
        assertEquals(2, history[0].headacheDays)
        assertEquals(5, history[0].painkillers)
        assertEquals(0, history[1].headacheDays)
        assertEquals(0, history[1].painkillers)
        assertEquals(1, history[2].headacheDays)
    }

    @Test
    fun monthHistoryEmptyWithoutRecordsOrFuture() {
        assertEquals(
            emptyList<HeadacheMath.MonthSummary>(),
            HeadacheMath.monthHistory(emptyList(), YearMonth.of(2026, 12)),
        )
        val future = listOf(day("2027-01-01"))
        assertEquals(
            emptyList<HeadacheMath.MonthSummary>(),
            HeadacheMath.monthHistory(future, YearMonth.of(2026, 12)),
        )
    }

    @Test
    fun compareTextCoversMoreLessSameAndNoPrevious() {
        val month = YearMonth.of(2026, 12)
        fun summary(days: Int) = HeadacheMath.MonthSummary(month, days, 0, emptyList())
        assertEquals("比上月多 2 天", HeadacheMath.compareText(summary(5), summary(3)))
        assertEquals("比上月少 2 天", HeadacheMath.compareText(summary(1), summary(3)))
        assertEquals("和上月一样", HeadacheMath.compareText(summary(3), summary(3)))
        assertNull(HeadacheMath.compareText(summary(0), summary(0)))
        assertEquals("上月没记头疼", HeadacheMath.compareText(summary(2), summary(0)))
    }

    @Test
    fun datesTextJoinsDaysAndTruncatesLongLists() {
        assertEquals("", HeadacheMath.datesText(emptyList()))
        assertEquals(
            "3、9、18 日",
            HeadacheMath.datesText(
                listOf(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 18)),
            ),
        )
        val tenDays = (1..10).map { LocalDate.of(2026, 12, it) }
        assertEquals("1、2、3、4、5、6、7、8 等", HeadacheMath.datesText(tenDays))
    }

    @Test
    fun parserAcceptsOnlyRealIsoDates() {
        assertEquals(LocalDate.of(2026, 12, 2), HeadacheMath.parse("2026-12-02"))
        assertNull(HeadacheMath.parse("2026-02-31"))
        assertNull(HeadacheMath.parse(""))
        assertNull(HeadacheMath.parse(null))
    }

    @Test
    fun totalsCoverAllRecordedDays() {
        val days = listOf(
            day("2026-12-01", pills = 1),
            day("2026-12-02", headache = false, pills = 2),
            day("2026-12-03", pills = 4),
        )
        assertEquals(2, HeadacheMath.totalHeadacheDays(days))
        assertEquals(7, HeadacheMath.totalPainkillers(days))
    }
}
