package com.guanguanhua.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.guanguanhua.app.AppViewModel
import com.guanguanhua.app.cycle.CycleMath
import com.guanguanhua.app.data.CycleState
import com.guanguanhua.app.data.MemberDto
import com.guanguanhua.app.ui.theme.QTheme
import java.time.YearMonth

private enum class HealthSegment { Cycle, Headache }

/**
 * 「健康」页：经期和头疼放在一起，右上角头像胶囊切换看谁。
 * 两个人互相可见，只有本人能改；TA 的页面一律只读。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthScreen(
    viewModel: AppViewModel,
    jump: String?,
    onJumpConsumed: () -> Unit,
    onOpenMonths: (Long) -> Unit,
) {
    val session by viewModel.session.collectAsStateWithLifecycle()
    val members by viewModel.members.collectAsStateWithLifecycle()
    val features by viewModel.features.collectAsStateWithLifecycle()
    val cycles by viewModel.cycles.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()

    val selfId = session.memberId
    var segment by rememberSaveable { mutableStateOf(HealthSegment.Cycle.name) }
    var selectedId by rememberSaveable { mutableStateOf(0L) }
    var headacheMonthKey by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    val ordered = remember(members, selfId) { members.sortedBy { if (it.id == selfId) 0 else 1 } }
    LaunchedEffect(selfId, members) {
        if (selectedId == 0L || (selfId != 0L && members.none { it.id == selectedId })) {
            selectedId = selfId
        }
    }
    LaunchedEffect(jump) {
        if (jump == null) return@LaunchedEffect
        val parts = jump.split("|")
        val memberId = parts.getOrNull(0)?.toLongOrNull()
        val month = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        if (memberId != null && month != null) {
            selectedId = memberId
            segment = HealthSegment.Headache.name
            headacheMonthKey = month
        }
        onJumpConsumed()
    }
    LaunchedEffect(Unit) { viewModel.refresh() }

    val viewedId = if (selectedId == 0L) selfId else selectedId
    val viewed = ordered.firstOrNull { it.id == viewedId }
    val readOnly = viewedId != selfId
    val showSwitch = features.healthSharing && ordered.size > 1
    val subtitle = when {
        !session.joined -> "先在「我们」加入家庭，记录才会跟着你的身份走"
        readOnly -> "在看${viewed?.name ?: "TA"}的记录 · 只能看"
        features.healthSharing -> "经期和头疼，两个人都能看到"
        else -> "经期和头疼，先记自己的"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(QTheme.colors.screenGlow),
    ) {
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("健康", style = MaterialTheme.typography.headlineSmall, color = QTheme.colors.ink)
                Spacer(Modifier.height(4.dp))
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = QTheme.colors.secondary)
            }
            if (segment == HealthSegment.Cycle.name && !readOnly && session.joined) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(QTheme.colors.paper)
                        .border(1.dp, QTheme.colors.lineStrong, CircleShape)
                        .clickable { showSettings = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.Settings, contentDescription = "周期设置", tint = QTheme.colors.ink)
                }
                Spacer(Modifier.width(8.dp))
            }
            if (showSwitch) {
                MemberSwitchCapsule(
                    members = ordered,
                    selfId = selfId,
                    selectedId = viewedId,
                    onSelect = { selectedId = it },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ChoiceChip(
                "经期",
                selected = segment == HealthSegment.Cycle.name,
                onClick = { segment = HealthSegment.Cycle.name },
            )
            ChoiceChip(
                "头疼",
                selected = segment == HealthSegment.Headache.name,
                onClick = { segment = HealthSegment.Headache.name },
            )
        }
        Spacer(Modifier.height(4.dp))
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (segment == HealthSegment.Headache.name) {
                if (!features.headacheLog) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        EmptyHint("头疼记录还没准备好", "把后端更新到最新版，再回来试试")
                    }
                } else {
                    HeadacheSection(
                        viewModel = viewModel,
                        memberId = viewedId,
                        readOnly = readOnly,
                        ownerName = viewed?.name ?: "TA",
                        monthKey = headacheMonthKey,
                        onMonthChange = { headacheMonthKey = it },
                        onOpenMonths = { onOpenMonths(viewedId) },
                    )
                }
            } else {
                CycleSection(
                    viewModel = viewModel,
                    memberId = viewedId,
                    readOnly = readOnly,
                    ownerName = viewed?.name ?: "TA",
                )
            }
        }
    }

    if (showSettings) {
        val state = cycles[viewedId] ?: CycleState(memberId = viewedId)
        val prediction = CycleMath.predict(state.cycles, state.settings)
        ModalBottomSheet(
            onDismissRequest = { if (!isBusy) showSettings = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = QTheme.colors.paper,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            CycleSettingsSheet(
                cycles = state.cycles,
                settings = state.settings,
                prediction = prediction,
                busy = isBusy,
                joined = session.joined,
                onReference = viewModel::setCycleReference,
                onPeriod = viewModel::setCyclePeriodDays,
                onStatus = viewModel::postStatus,
                onClose = { showSettings = false },
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun MemberSwitchCapsule(
    members: List<MemberDto>,
    selfId: Long,
    selectedId: Long,
    onSelect: (Long) -> Unit,
) {
    val q = QTheme.colors
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(q.paper)
            .border(1.dp, q.lineStrong, RoundedCornerShape(999.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        members.forEach { member ->
            val selected = member.id == selectedId
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (selected) q.skySoft else Color.Transparent)
                    .border(
                        if (selected) 1.5.dp else 0.dp,
                        if (selected) q.sky else Color.Transparent,
                        CircleShape,
                    )
                    .clickable(onClickLabel = "查看${member.name}的记录") { onSelect(member.id) },
                contentAlignment = Alignment.Center,
            ) {
                MemberAvatar(
                    name = member.name,
                    presetId = member.avatarPreset,
                    photoUrl = member.avatarUrl,
                    size = 28.dp,
                    fallbackPreset = if (member.id == selfId) AvatarIds.CAT else AvatarIds.DOG,
                    modifier = Modifier.alpha(if (selected) 1f else 0.55f),
                )
            }
        }
    }
}
