package com.guanguanhua.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.guanguanhua.app.data.TripShare
import com.guanguanhua.app.data.TripStopPhoto
import com.guanguanhua.app.trip.TripMath
import com.guanguanhua.app.ui.theme.QTheme

@Composable
fun TripBanner(name: String, onRecord: () -> Unit, onOpen: () -> Unit) {
    val q = QTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(q.mintSoft)
            .clickable(onClick = onOpen)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("旅行中 · $name", modifier = Modifier.weight(1f), color = q.ink, style = MaterialTheme.typography.titleSmall)
        Text(
            "记一站",
            color = q.mint,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier
                .clickable(onClick = onRecord)
                .padding(start = 8.dp),
        )
    }
}

fun tripStopsLine(stopCount: Int, spentCents: Long): String =
    listOfNotNull("$stopCount 站", spentCents.takeIf { it > 0 }?.toYuan()).joinToString(" · ")

@Composable
fun TripNoteField(value: String, onValueChange: (String) -> Unit) {
    SoftField(
        value = value,
        onValueChange = { onValueChange(it.take(TripMath.MAX_NOTE)) },
        label = "笔记（可选）",
        singleLine = false,
        minLines = 3,
        supportingText = if (value.isBlank()) "写给自己看的，比如味道、心情" else "${value.length}/${TripMath.MAX_NOTE}",
    )
}

@Composable
fun TripAmountField(value: String, onValueChange: (String) -> Unit) {
    val invalid = value.isNotBlank() && value.yuanToCentsOrNull() == null
    SoftField(
        value = value,
        onValueChange = onValueChange,
        label = "这一站花了多少（可选）",
        prefix = "¥",
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        isError = invalid,
        supportingText = if (invalid) "最多两位小数" else "只记在这一站上",
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TripKindChips(selected: String?, onSelect: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TripMath.KINDS.forEach { kind ->
            ChoiceChip(kind, selected == kind, onClick = { onSelect(kind) })
        }
    }
}

@Composable
fun TripStars(rating: Int?, onChange: (Int?) -> Unit) {
    val q = QTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        (1..5).forEach { star ->
            val on = rating != null && star <= rating
            Text(
                "★",
                color = if (on) q.gold else q.lineStrong,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier
                    .clickable { onChange(if (rating == star) null else star) }
                    .padding(end = 4.dp),
            )
        }
        if (rating == null) {
            Spacer(Modifier.width(6.dp))
            Text("未评分", color = q.muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun RenameTripDialog(
    name: String,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draft by rememberSaveable(name) { mutableStateOf(name) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("改个名字") },
        text = {
            SoftField(
                value = draft,
                onValueChange = { draft = it.take(40) },
                label = "旅程名字",
                supportingText = "比如 桂林阳朔",
            )
        },
        confirmButton = {
            TextButton(
                enabled = !busy && draft.trim().isNotBlank(),
                onClick = { onSave(draft.trim()) },
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onDismiss) { Text("先不了") }
        },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
    )
}

@Composable
fun TripKindLabel(kind: String) {
    val q = QTheme.colors
    Text(
        kind,
        color = q.ink,
        style = MaterialTheme.typography.labelMedium,
        modifier = Modifier
            .border(1.dp, q.line, RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
fun TripPhotoStrip(
    photos: List<TripStopPhoto>,
    localUris: List<String> = emptyList(),
    canEdit: Boolean,
    onAdd: () -> Unit,
    onRemovePhoto: (TripStopPhoto) -> Unit = {},
    onRemoveLocal: (String) -> Unit = {},
) {
    val total = photos.size + localUris.size
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        photos.forEach { photo ->
            PhotoSlot(
                model = photo.url,
                modifier = Modifier.size(88.dp),
                showEmpty = false,
                onClear = if (canEdit) ({ onRemovePhoto(photo) }) else null,
            )
        }
        localUris.forEach { uri ->
            PhotoSlot(
                model = uri,
                modifier = Modifier.size(88.dp),
                showEmpty = false,
                onClear = { onRemoveLocal(uri) },
            )
        }
        if (canEdit && total < TripMath.MAX_PHOTOS) {
            PhotoSlot(
                model = null,
                modifier = Modifier.size(88.dp),
                emptyLabel = "加照片",
                onClick = onAdd,
            )
        }
    }
}

/**
 * 分享这趟旅程。没分享过就生成链接；有了链接就能复制、发出去、改「要不要露花费」、或者关掉。
 * 链接是服务端拼好的绝对地址，App 不参与拼接。
 */
@Composable
fun TripShareDialog(
    share: TripShare,
    busy: Boolean,
    onDismiss: () -> Unit,
    onCreate: () -> Unit,
    onToggleAmount: (Boolean) -> Unit,
    onRevoke: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val q = QTheme.colors
    val context = LocalContext.current
    val url = share.url.orEmpty()
    val usable = share.shared && url.isNotBlank()

    fun copyLink() {
        val manager = context.getSystemService(ClipboardManager::class.java)
        if (manager == null) {
            onMessage("这台手机不支持复制")
            return
        }
        manager.setPrimaryClip(ClipData.newPlainText("旅程链接", url))
        onMessage("链接复制好了")
    }

    fun sendLink() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "我在哒哒记了一段旅程，点开看看：$url")
        }
        context.startActivity(Intent.createChooser(intent, "发给谁"))
    }

    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text(if (usable) "分享链接" else "分享这趟旅程") },
        text = {
            if (!usable) {
                Text(
                    "拿到链接的人都能看到路线、照片和笔记，不用装哒哒。花费默认不显示，可以随时关掉分享。",
                    color = q.secondary,
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SelectionContainer {
                        Text(
                            url,
                            color = q.ink,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(q.sandDeep)
                                .border(1.dp, q.line, RoundedCornerShape(14.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ChoiceChip("复制链接", false, onClick = { copyLink() })
                        ChoiceChip("发给朋友", false, onClick = { sendLink() })
                    }
                    Spacer(Modifier.height(2.dp).fillMaxWidth().background(q.line))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("显示花费金额", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "关掉的话，别人看不到每站花了多少",
                                color = q.muted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Switch(
                            checked = share.showAmount,
                            onCheckedChange = onToggleAmount,
                            enabled = !busy,
                            colors = SwitchDefaults.colors(
                                checkedTrackColor = q.mint,
                                checkedThumbColor = Color.White,
                                uncheckedThumbColor = Color.White,
                                uncheckedBorderColor = q.lineStrong,
                            ),
                        )
                    }
                    TextButton(enabled = !busy, onClick = onRevoke) {
                        Text("关闭分享", color = q.coral)
                    }
                }
            }
        },
        confirmButton = {
            if (usable) {
                TextButton(enabled = !busy, onClick = onDismiss) { Text("好") }
            } else {
                TextButton(enabled = !busy, onClick = onCreate) { Text("生成链接") }
            }
        },
        dismissButton = {
            if (!usable) {
                TextButton(enabled = !busy, onClick = onDismiss) { Text("先不了") }
            }
        },
        containerColor = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.large,
    )
}
