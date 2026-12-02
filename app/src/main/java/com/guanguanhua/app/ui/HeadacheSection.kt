package com.guanguanhua.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.guanguanhua.app.AppViewModel
import com.guanguanhua.app.data.HeadacheDay
import com.guanguanhua.app.data.HeadacheState
import com.guanguanhua.app.headache.HeadacheMath
import com.guanguanhua.app.ui.theme.QTheme
import java.time.LocalDate
import java.time.YearMonth

/**
 * 「健康」页的头疼分段。按 memberId 取数据；readOnly 时点某天只能看，不能改。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HeadacheSection(
    viewModel: AppViewModel,
    memberId: Long,
    readOnly: Boolean,
    ownerName: String,
    monthKey: String,
    onMonthChange: (String) -> Unit,
    onOpenMonths: () -> Unit,
) {
    val headaches by viewModel.headaches.collectAsStateWithLifecycle()
    val state = headaches[memberId] ?: HeadacheState(memberId = memberId)
    val isRefreshing by viewModel.isRefreshing.collectAsStateWithLifecycle()
    val isReady by viewModel.isReady.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val session by viewModel.session.collectAsStateWithLifecycle()
    val month = YearMonth.parse(monthKey)
    val today = LocalDate.now()
    val currentMonth = YearMonth.from(today)
    val summary = HeadacheMath.monthSummary(state.days, month)
    val previous = HeadacheMath.monthSummary(state.days, month.minusMonths(1))
    val compare = HeadacheMath.compareText(summary, previous)
    val todayDay = state.days.firstOrNull { it.date == today.toString() }
    val editable = !readOnly && session.joined
    var sheetDate by rememberSaveable(memberId) { mutableStateOf<String?>(null) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
        PullRefreshBox(
            isRefreshing = isRefreshing && isReady,
            onRefresh = { viewModel.refresh() },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    SummaryCard(
                        month = month,
                        summary = summary,
                        compare = compare,
                        ownerName = ownerName,
                        readOnly = readOnly,
                        editable = editable,
                        busy = isBusy,
                        todayRecorded = todayDay?.headache == true,
                        isCurrentMonth = month == currentMonth,
                        onRecordToday = { viewModel.markTodayHeadache() },
                        onEditToday = { sheetDate = today.toString() },
                        onBackToCurrent = { onMonthChange(currentMonth.toString()) },
                        onOpenMonths = onOpenMonths,
                    )
                }
                item {
                    HeadacheCalendar(
                        month = month,
                        today = today,
                        days = state.days,
                        interactive = session.joined,
                        readOnly = readOnly,
                        onPrev = { onMonthChange(month.minusMonths(1).toString()) },
                        onNext = { onMonthChange(month.plusMonths(1).toString()) },
                        onDay = { date ->
                            when {
                                date.isAfter(today) -> viewModel.postStatus("还没到这一天")
                                readOnly && state.days.none { it.date == date.toString() } ->
                                    viewModel.postStatus("这天没有记录")
                                else -> sheetDate = date.toString()
                            }
                        },
                    )
                }
            }
        }
    }

    val sheetIso = sheetDate
    if (sheetIso != null) {
        val date = HeadacheMath.parse(sheetIso)
        if (date != null) {
            ModalBottomSheet(
                onDismissRequest = { if (!isBusy) sheetDate = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = QTheme.colors.paper,
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            ) {
                HeadacheDaySheet(
                    date = date,
                    day = state.days.firstOrNull { it.date == sheetIso },
                    readOnly = readOnly || !session.joined,
                    busy = isBusy,
                    onSave = { headache, pills, note ->
                        viewModel.saveHeadacheDay(sheetIso, headache, pills, note)
                        sheetDate = null
                    },
                    onDelete = {
                        viewModel.clearHeadacheDay(sheetIso)
                        sheetDate = null
                    },
                    onClose = { sheetDate = null },
                )
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun SummaryCard(
    month: YearMonth,
    summary: HeadacheMath.MonthSummary,
    compare: String?,
    ownerName: String,
    readOnly: Boolean,
    editable: Boolean,
    busy: Boolean,
    todayRecorded: Boolean,
    isCurrentMonth: Boolean,
    onRecordToday: () -> Unit,
    onEditToday: () -> Unit,
    onBackToCurrent: () -> Unit,
    onOpenMonths: () -> Unit,
) {
    val q = QTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(q.paper)
            .border(1.dp, q.line, RoundedCornerShape(22.dp)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenMonths)
                .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(HeadacheMath.monthLabel(month), style = MaterialTheme.typography.titleMedium, color = q.ink)
            Spacer(Modifier.weight(1f))
            Text("每月记录 ›", color = q.sky, style = MaterialTheme.typography.labelMedium)
        }
        Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatBlock(
                    modifier = Modifier.weight(1f),
                    label = "头疼",
                    value = "${summary.headacheDays} 天",
                    color = q.coral,
                    soft = q.coralSoft,
                )
                StatBlock(
                    modifier = Modifier.weight(1f),
                    label = "止疼药",
                    value = "${summary.painkillers} 颗",
                    color = q.denim,
                    soft = q.denimSoft,
                )
            }
            if (compare != null) {
                Spacer(Modifier.height(8.dp))
                Text(compare, color = q.muted, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(12.dp))
            when {
                readOnly -> Text("$ownerName 的记录只能看", color = q.muted, style = MaterialTheme.typography.bodySmall)
                !editable -> Text("先加入家庭再记", color = q.muted, style = MaterialTheme.typography.bodySmall)
                !isCurrentMonth -> TextButton(onClick = onBackToCurrent) {
                    Text("回到本月", color = q.sky)
                }
                todayRecorded -> PillButton("已记 · 改一下", onClick = onEditToday, enabled = !busy)
                else -> PillButton("头疼", onClick = onRecordToday, enabled = !busy)
            }
        }
    }
}

@Composable
private fun StatBlock(
    modifier: Modifier = Modifier,
    label: String,
    value: String,
    color: Color,
    soft: Color,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(soft)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label, color = QTheme.colors.muted, fontSize = 11.sp)
        Spacer(Modifier.height(2.dp))
        Text(value, color = color, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeadacheCalendar(
    month: YearMonth,
    today: LocalDate,
    days: List<HeadacheDay>,
    interactive: Boolean,
    readOnly: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onDay: (LocalDate) -> Unit,
) {
    val q = QTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(q.paper)
            .border(1.dp, q.line, RoundedCornerShape(22.dp))
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onPrev) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "上一月", tint = q.ink)
            }
            Text(
                HeadacheMath.monthLabel(month),
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.titleMedium,
            )
            IconButton(onClick = onNext) {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "下一月", tint = q.ink)
            }
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf("日", "一", "二", "三", "四", "五", "六").forEach { label ->
                Text(
                    label,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    color = q.muted2,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        val pad = month.atDay(1).dayOfWeek.value % 7
        val cells = List(pad) { null as LocalDate? } + (1..month.lengthOfMonth()).map { month.atDay(it) }
        val padded = cells + List((7 - cells.size % 7) % 7) { null }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val cell = maxWidth / 7
            Column(modifier = Modifier.fillMaxWidth()) {
                padded.chunked(7).forEach { week ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        week.forEach { date ->
                            if (date == null) {
                                Spacer(Modifier.size(cell))
                            } else {
                                val day = days.firstOrNull { it.date == date.toString() }
                                val isHeadache = day?.headache == true
                                val pills = day?.painkillers ?: 0
                                val isToday = date == today
                                Box(
                                    modifier = Modifier
                                        .size(cell)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (isHeadache) q.coralSoft else Color.Transparent)
                                        .border(
                                            if (isToday) 1.5.dp else 0.dp,
                                            if (isToday) q.sky else Color.Transparent,
                                            RoundedCornerShape(14.dp),
                                        )
                                        .clickable(enabled = interactive) { onDay(date) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        date.dayOfMonth.toString(),
                                        color = if (isHeadache) q.coral else q.ink,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                    )
                                    if (pills > 0) {
                                        Text(
                                            "×$pills",
                                            modifier = Modifier
                                                .align(Alignment.BottomEnd)
                                                .padding(end = 3.dp, bottom = 3.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(q.denimSoft)
                                                .padding(horizontal = 3.dp, vertical = 1.dp),
                                            color = q.denim,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            HeadacheLegendDot(q.coral, "头疼")
            HeadacheLegendDot(q.denim, "止疼药")
            HeadacheLegendDot(q.sky, "今天", ring = true)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            if (readOnly) "点某一天看记录；只能看，不能改。" else "点某一天记头疼和止疼药。未来日期不能记。",
            color = q.muted,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        )
    }
}

@Composable
private fun HeadacheLegendDot(color: Color, label: String, ring: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (ring) Color.Transparent else color)
                .border(if (ring) 1.5.dp else 0.dp, if (ring) color else Color.Transparent, CircleShape),
        )
        Spacer(Modifier.width(4.dp))
        Text(label, color = QTheme.colors.muted, fontSize = 11.sp)
    }
}

@Composable
private fun HeadacheDaySheet(
    date: LocalDate,
    day: HeadacheDay?,
    readOnly: Boolean,
    busy: Boolean,
    onSave: (Boolean, Int, String?) -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    val q = QTheme.colors
    var headache by rememberSaveable(date.toString()) { mutableStateOf(day?.headache == true) }
    var pills by rememberSaveable(date.toString()) { mutableStateOf(day?.painkillers ?: 0) }
    var note by rememberSaveable(date.toString()) { mutableStateOf(day?.note.orEmpty()) }

    Column(
        modifier = Modifier.padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            if (readOnly) HeadacheMath.formatCn(date) else "记录 ${HeadacheMath.formatCn(date)}",
            style = MaterialTheme.typography.titleLarge,
        )
        if (readOnly) {
            Text(
                "头疼：${if (day?.headache == true) "是" else "没记"}",
                color = q.ink,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                "止疼药：${day?.painkillers ?: 0} 颗",
                color = q.ink,
                style = MaterialTheme.typography.bodyLarge,
            )
            Text(
                "备注：${day?.note?.takeIf { it.isNotBlank() } ?: "没写"}",
                color = q.muted,
                style = MaterialTheme.typography.bodyMedium,
            )
            PillButton("关掉", filled = false, onClick = onClose)
        } else {
            Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("头疼", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Switch(
                checked = headache,
                onCheckedChange = { headache = it },
                enabled = !busy,
                colors = SwitchDefaults.colors(
                    checkedTrackColor = q.coral,
                    checkedThumbColor = Color.White,
                    uncheckedThumbColor = Color.White,
                    uncheckedBorderColor = q.lineStrong,
                ),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("止疼药", modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            StepperButton("−", enabled = !busy && pills > 0) { pills = (pills - 1).coerceAtLeast(0) }
            Text(
                "$pills 颗",
                modifier = Modifier.width(64.dp),
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.Bold,
            )
            StepperButton("+", enabled = !busy && pills < HeadacheMath.MAX_PAINKILLERS) {
                pills = (pills + 1).coerceAtMost(HeadacheMath.MAX_PAINKILLERS)
            }
        }
        SoftField(
            value = note,
            onValueChange = { if (it.length <= HeadacheMath.MAX_NOTE) note = it },
            label = "备注（两个人可见）",
            singleLine = false,
            minLines = 2,
        )
        Text(
            "${note.length}/${HeadacheMath.MAX_NOTE}",
            color = q.muted,
            fontSize = 11.sp,
            modifier = Modifier.align(Alignment.End),
        )
        val canSave = headache || pills > 0 || day != null
        PillButton(
            "保存",
            enabled = canSave && !busy,
            onClick = { onSave(headache, pills, note.ifBlank { null }) },
        )
        if (day != null) {
            TextButton(onClick = onDelete, enabled = !busy) {
                Text("清空这一天", color = q.coral)
            }
        }
        PillButton("取消", filled = false, enabled = !busy, onClick = onClose)
        }
    }
}

@Composable
private fun StepperButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    val q = QTheme.colors
    Text(
        text,
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (q.isDark) q.paper else q.sandDeep)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(top = 4.dp),
        textAlign = TextAlign.Center,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        color = if (enabled) q.ink else q.disabledInk,
    )
}
