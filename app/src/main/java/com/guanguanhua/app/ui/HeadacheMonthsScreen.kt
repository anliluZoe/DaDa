package com.guanguanhua.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.guanguanhua.app.AppViewModel
import com.guanguanhua.app.data.HeadacheState
import com.guanguanhua.app.headache.HeadacheMath
import com.guanguanhua.app.ui.theme.QTheme
import java.time.YearMonth

/** 「每月记录」二级页：从第一条记录到本月，按倒序列出每月头疼天数和止疼药。 */
@Composable
fun HeadacheMonthsScreen(
    viewModel: AppViewModel,
    memberId: Long,
    onBack: () -> Unit,
    onPickMonth: (YearMonth) -> Unit,
) {
    val headaches by viewModel.headaches.collectAsStateWithLifecycle()
    val members by viewModel.members.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()
    val state = headaches[memberId] ?: HeadacheState(memberId = memberId)
    val ownerName = members.firstOrNull { it.id == memberId }?.name ?: "TA"
    val readOnly = memberId != session.memberId
    val months = HeadacheMath.monthHistory(state.days)
    val current = YearMonth.now()
    val totalDays = HeadacheMath.totalHeadacheDays(state.days)
    val totalPills = HeadacheMath.totalPainkillers(state.days)

    SubpageScaffold(title = "每月记录", onBack = onBack) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Text(
                    if (readOnly) "$ownerName 的记录 · 只能看" else "我的记录 · 头疼和止疼药",
                    color = QTheme.colors.muted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (months.isEmpty()) {
                item {
                    EmptyHint("还没有记录", "回日历点某一天开始记")
                }
            } else {
                item {
                    Summary(
                        months = months.size,
                        headacheDays = totalDays,
                        painkillers = totalPills,
                    )
                }
                items(months, key = { it.month.toString() }) { month ->
                    MonthRow(
                        summary = month,
                        isCurrent = month.month == current,
                        onClick = { onPickMonth(month.month) },
                    )
                }
            }
        }
    }
}

@Composable
private fun Summary(months: Int, headacheDays: Int, painkillers: Int) {
    val q = QTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(q.paper)
            .border(1.dp, q.line, RoundedCornerShape(22.dp))
            .padding(16.dp),
    ) {
        Text("共 $months 个月", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "头疼 $headacheDays 天 · 止疼药 $painkillers 颗",
            color = q.secondary,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun MonthRow(
    summary: HeadacheMath.MonthSummary,
    isCurrent: Boolean,
    onClick: () -> Unit,
) {
    val q = QTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(q.paper)
            .border(1.dp, q.line, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(HeadacheMath.monthLabel(summary.month), style = MaterialTheme.typography.titleMedium, color = q.ink)
                if (isCurrent) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "本月",
                        color = q.sky,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(q.skySoft)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "头疼 ${summary.headacheDays} 天 · 止疼药 ${summary.painkillers} 颗",
                color = q.secondary,
                style = MaterialTheme.typography.bodyMedium,
            )
            val dates = HeadacheMath.datesText(summary.dates)
            if (dates.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(dates, color = q.muted, style = MaterialTheme.typography.labelMedium)
            }
        }
        Text("›", color = q.sky, fontSize = 20.sp)
    }
}
