package com.guanguanhua.app

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.Gson
import com.guanguanhua.app.cycle.CycleCache
import com.guanguanhua.app.cycle.CycleMath
import com.guanguanhua.app.data.ApiConfig
import com.guanguanhua.app.data.CycleRecord
import com.guanguanhua.app.data.CycleSettings
import com.guanguanhua.app.data.CycleState
import com.guanguanhua.app.data.HeadacheDay
import com.guanguanhua.app.data.HeadacheState
import com.guanguanhua.app.data.HouseholdFullException
import com.guanguanhua.app.data.MemberDto
import com.guanguanhua.app.data.SessionDto
import com.guanguanhua.app.data.SessionFeatures
import com.guanguanhua.app.data.TripDetail
import com.guanguanhua.app.data.TripShare
import com.guanguanhua.app.data.TripState
import com.guanguanhua.app.data.TripStopWrite
import com.guanguanhua.app.data.WidgetDto
import com.guanguanhua.app.headache.HeadacheCache
import com.guanguanhua.app.headache.HeadacheMath
import com.guanguanhua.app.notify.CycleReminder
import com.guanguanhua.app.notify.TripEndReminderWorker
import com.guanguanhua.app.notify.TripOngoing
import com.guanguanhua.app.trip.TripCache
import com.guanguanhua.app.trip.TripMath
import com.guanguanhua.app.ui.theme.Appearance
import com.guanguanhua.app.widget.WidgetCache
import com.guanguanhua.app.widget.WidgetCopy
import com.guanguanhua.app.widget.WidgetRefreshWorker
import com.guanguanhua.app.widget.WidgetState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 我叫什么、另一半叫什么。头像跟「我的头像」同步。 */
data class UserProfile(
    val name: String,
    val partnerName: String?,
    val avatarPreset: String? = null,
    val avatarUrl: String? = null,
    val partnerAvatarPreset: String? = null,
    val partnerAvatarUrl: String? = null,
)

data class HouseholdSession(
    val serverUrl: String,
    val token: String,
    val householdCode: String,
    val memberId: Long = 0L,
) {
    val joined: Boolean get() = token.isNotBlank()
}

data class JoinMemberPicker(
    val code: String,
    val members: List<MemberDto>,
)

class AppViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = (app as GuanGuanHuaApp).repository
    private val prefs = app.getSharedPreferences("session", Context.MODE_PRIVATE)
    private val gson = Gson()

    private val _session = MutableStateFlow(
        HouseholdSession(
            serverUrl = ApiConfig.resolvedServerUrl(prefs.getString("serverUrl", null)),
            token = prefs.getString("token", "")!!,
            householdCode = prefs.getString("householdCode", "")!!,
            memberId = prefs.getLong(PREF_MEMBER_ID, 0L),
        )
    )
    val session: StateFlow<HouseholdSession> = _session.asStateFlow()

    private val _members = MutableStateFlow<List<MemberDto>>(emptyList())
    /** 家庭里的成员；服务端最多两个人，界面用它做「我 / TA」切换。 */
    val members: StateFlow<List<MemberDto>> = _members.asStateFlow()

    private val _features = MutableStateFlow(SessionFeatures())
    /** 后端能力标记：老后端没有 features 时，互相查看和头疼记录都当不支持。 */
    val features: StateFlow<SessionFeatures> = _features.asStateFlow()

    private val _joinPicker = MutableStateFlow<JoinMemberPicker?>(null)
    val joinPicker: StateFlow<JoinMemberPicker?> = _joinPicker.asStateFlow()

    private val _profile = MutableStateFlow(
        UserProfile(
            name = prefs.getString("name", "")!!,
            partnerName = prefs.getString("partnerName", null),
            avatarPreset = prefs.getString("avatarPreset", null),
            avatarUrl = prefs.getString("avatarUrl", null),
            partnerAvatarPreset = prefs.getString("partnerAvatarPreset", null),
            partnerAvatarUrl = prefs.getString("partnerAvatarUrl", null),
        )
    )
    val profile: StateFlow<UserProfile> = _profile.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _busyCount = MutableStateFlow(0)
    /** 提交、建家等写操作进行中；界面用遮罩并禁用主按钮。 */
    val isBusy: StateFlow<Boolean> = _busyCount
        .map { it > 0 }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _refreshCount = MutableStateFlow(0)
    /** 拉资料和各个页面。首次居中转圈，之后由下拉刷新指示器表示；后台 30 秒轮询走 quiet。 */
    val isRefreshing: StateFlow<Boolean> = _refreshCount
        .map { it > 0 }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val _ready = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _ready.asStateFlow()

    private val _appearance = MutableStateFlow(Appearance.fromPref(prefs.getString(PREF_APPEARANCE, null)))
    val appearance: StateFlow<Appearance> = _appearance.asStateFlow()

    private val _widget = MutableStateFlow(WidgetCache.read(app))
    val widget: StateFlow<WidgetState> = _widget.asStateFlow()

    private val _cycles = MutableStateFlow<Map<Long, CycleState>>(emptyMap())
    /** 按成员 id 存经期；两个人互相可看，但只有本人能改。 */
    val cycles: StateFlow<Map<Long, CycleState>> = _cycles.asStateFlow()

    private val _headaches = MutableStateFlow<Map<Long, HeadacheState>>(emptyMap())
    /** 按成员 id 存头疼记录。 */
    val headaches: StateFlow<Map<Long, HeadacheState>> = _headaches.asStateFlow()

    private val _trips = MutableStateFlow(TripState())
    val trips: StateFlow<TripState> = _trips.asStateFlow()

    private val _openedTrip = MutableStateFlow<TripDetail?>(null)
    val openedTrip: StateFlow<TripDetail?> = _openedTrip.asStateFlow()

    private val _tripShare = MutableStateFlow(TripShare())
    /** 正在看的那趟旅程的分享状态；链接由后端拼好，App 只负责复制和发出去。 */
    val tripShare: StateFlow<TripShare> = _tripShare.asStateFlow()

    init {
        prefs.edit(commit = true) { putString("serverUrl", _session.value.serverUrl) }
        readCachedFeatures()
        readCachedMembers()
        if (_session.value.joined) {
            loadHealthCaches()
            refresh()
        } else {
            _ready.value = true
        }
    }

    fun refresh(quiet: Boolean = false) {
        if (!_session.value.joined) {
            _ready.value = true
            return
        }
        viewModelScope.launch {
            track(_refreshCount, enabled = !quiet) {
                runCatching {
                    applyRemoteSession(repo.session())
                }.onFailure { _statusMessage.value = it.message ?: "同步失败" }
                runCatching { syncWidget() }
                syncHealth()
                runCatching { syncTrips() }.onFailure { error ->
                    if (!quiet && !_trips.value.loaded) {
                        _statusMessage.value = error.message ?: "旅程同步失败"
                    }
                }
                _ready.value = true
            }
        }
    }

    fun createHome(name: String) {
        viewModelScope.launch {
            track(_busyCount) { connect(_session.value.serverUrl) { repo.createHousehold(name.trim()) } }
        }
    }

    fun joinHome(code: String, name: String, memberId: Long? = null) {
        viewModelScope.launch {
            track(_busyCount) {
                connect(_session.value.serverUrl, householdCode = code.trim()) {
                    repo.joinHousehold(code, name.trim(), memberId)
                }
            }
        }
    }

    fun enterAsExistingMember(memberId: Long) {
        val picker = _joinPicker.value ?: return
        joinHome(picker.code, _profile.value.name, memberId)
    }

    fun dismissJoinPicker() {
        _joinPicker.value = null
    }

    fun setServerUrl(url: String) {
        val resolved = ApiConfig.resolvedServerUrl(url)
        prefs.edit(commit = true) { putString("serverUrl", resolved) }
        _session.update { it.copy(serverUrl = resolved) }
    }

    fun leaveHome(onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            track(_busyCount) {
                WidgetRefreshWorker.cancel(getApplication())
                CycleReminder.cancel(getApplication())
                TripEndReminderWorker.cancel(getApplication())
                TripOngoing.refresh(getApplication(), null)
                TripCache.clear(getApplication())
                WidgetCache.clear(getApplication())
                CycleCache.clear(getApplication())
                HeadacheCache.clear(getApplication())
                _widget.value = WidgetState()
                _cycles.value = emptyMap()
                _headaches.value = emptyMap()
                _members.value = emptyList()
                _trips.value = TripState()
                _tripShare.value = TripShare()
                prefs.edit {
                    remove("token")
                    remove("householdCode")
                    remove(PREF_MEMBERS)
                }
                _session.update { it.copy(token = "", householdCode = "", memberId = 0L) }
                _joinPicker.value = null
                _ready.value = true
                WidgetCache.publish(getApplication())
                onSuccess()
            }
        }
    }

    fun updateName(name: String, onSuccess: () -> Unit = {}) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            _statusMessage.value = "名字不能为空"
            return
        }
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { applyRemoteSession(repo.updateName(trimmed)) }
                    .onSuccess { onSuccess() }
                    .onFailure { _statusMessage.value = it.message ?: "保存失败" }
            }
        }
    }

    fun updateAvatarPreset(presetId: String) {
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { applyRemoteSession(repo.updateAvatarPreset(_profile.value.name, presetId)) }
                    .onFailure { _statusMessage.value = it.message ?: "头像保存失败" }
            }
        }
    }

    fun updateAvatarPhoto(uri: Uri) {
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { applyRemoteSession(repo.uploadAvatar(uri)) }
                    .onFailure { _statusMessage.value = it.message ?: "头像上传失败" }
            }
        }
    }

    fun postStatus(message: String) {
        val text = message.trim()
        if (text.isNotEmpty()) _statusMessage.value = text
    }

    fun consumeStatus() {
        _statusMessage.value = null
    }

    fun refreshWidget() {
        if (!_session.value.joined) return
        viewModelScope.launch {
            track(_refreshCount) {
                runCatching { syncWidget() }
                    .onFailure { _statusMessage.value = it.message ?: "组件同步失败" }
            }
        }
    }

    fun saveWidgetCaption(caption: String, captionColor: String) {
        viewModelScope.launch {
            track(_busyCount) {
                runCatching {
                    applyWidget(
                        repo.updateWidgetCaption(
                            WidgetCopy.clampCaption(caption),
                            WidgetCopy.normalizeCaptionColor(captionColor),
                        ),
                    )
                }.onFailure { _statusMessage.value = it.message ?: "说明保存失败" }
            }
        }
    }

    fun uploadWidgetPhoto(uri: Uri) {
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { applyWidget(repo.uploadWidgetImage(uri)) }
                    .onFailure { _statusMessage.value = it.message ?: "照片上传失败" }
            }
        }
    }

    fun clearWidgetPhoto() {
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { applyWidget(repo.clearWidgetImage()) }
                    .onFailure { _statusMessage.value = it.message ?: "照片清空失败" }
            }
        }
    }

    fun recordCycleStart(iso: String) {
        if (!_session.value.joined) {
            _statusMessage.value = "先加入家庭再记"
            return
        }
        val current = cycleState()
        if (current.cycles.any { it.start == iso }) {
            _statusMessage.value = "这一天已经是开始日啦"
            return
        }
        val start = CycleMath.parse(iso) ?: return
        val period = CycleMath.periodDays(current.settings)
        val end = CycleMath.prefillEnd(start, period)
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.createCycle(start.toString(), end.toString()) }
                    .onSuccess {
                        runCatching { syncHealth() }
                        _statusMessage.value = "已记开始 · 按经期 $period 天填到 ${CycleMath.formatCn(end)}（可再改）"
                    }
                    .onFailure { _statusMessage.value = it.message ?: "没记上" }
            }
        }
    }

    fun recordCycleEnd(iso: String) {
        val cycles = cycleState().cycles
        val open = cycles.filter { it.end.isNullOrBlank() }.maxByOrNull { it.start } ?: cycles.maxByOrNull { it.start }
        if (open == null) {
            _statusMessage.value = "先记一个开始日吧"
            return
        }
        if (iso < open.start) {
            _statusMessage.value = "结束日不能早于开始日哦"
            return
        }
        saveCycle(open.id, open.start, iso, "已记结束日 · ${CycleMath.formatCn(LocalDate.parse(iso))}")
    }

    fun saveCycle(id: Long, start: String, end: String?, success: String = "改好啦") {
        if (start.isBlank()) {
            _statusMessage.value = "开始日要填一下"
            return
        }
        if (!end.isNullOrBlank() && end < start) {
            _statusMessage.value = "结束日不能早于开始日哦"
            return
        }
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.updateCycle(id, start, end?.takeIf { it.isNotBlank() }) }
                    .onSuccess {
                        runCatching { syncHealth() }
                        _statusMessage.value = success
                    }
                    .onFailure { _statusMessage.value = it.message ?: "没改成" }
            }
        }
    }

    fun setCycleReference(days: Int?) {
        val next = days?.coerceIn(CycleMath.REF_MIN, CycleMath.REF_MAX)
        patchCycleSettings(cycleState().settings.copy(referenceCycleDays = next))
    }

    fun setCyclePeriodDays(days: Int) {
        patchCycleSettings(
            cycleState().settings.copy(periodDays = days.coerceIn(CycleMath.PERIOD_MIN, CycleMath.PERIOD_MAX)),
        )
    }

    fun setCycleRemind(enabled: Boolean) {
        patchCycleSettings(cycleState().settings.copy(remindEnabled = enabled))
    }

    /** 今天还没记头疼时，一键记成「今天头疼了」，保留当天已有的颗数和备注。 */
    fun markTodayHeadache() {
        if (!_session.value.joined) {
            _statusMessage.value = "先加入家庭再记"
            return
        }
        val today = LocalDate.now().toString()
        val existing = headacheState().days.firstOrNull { it.date == today }
        if (existing?.headache == true) {
            _statusMessage.value = "今天已经记过啦"
            return
        }
        viewModelScope.launch {
            track(_busyCount) {
                runCatching {
                    repo.saveHeadacheDay(today, headache = true, painkillers = existing?.painkillers ?: 0, note = existing?.note)
                }.onSuccess {
                    runCatching { syncHealth() }
                    _statusMessage.value = "记好啦"
                }.onFailure { _statusMessage.value = it.message ?: "没记上" }
            }
        }
    }

    fun saveHeadacheDay(date: String, headache: Boolean, painkillers: Int, note: String?) {
        if (!_session.value.joined) {
            _statusMessage.value = "先加入家庭再记"
            return
        }
        val trimmed = note?.trim()?.takeIf { it.isNotBlank() }?.take(HeadacheMath.MAX_NOTE)
        viewModelScope.launch {
            track(_busyCount) {
                runCatching {
                    repo.saveHeadacheDay(date, headache, HeadacheMath.clampPills(painkillers), trimmed)
                }.onSuccess {
                    runCatching { syncHealth() }
                    _statusMessage.value = "记好啦"
                }.onFailure { _statusMessage.value = it.message ?: "没记上" }
            }
        }
    }

    fun clearHeadacheDay(date: String) {
        if (!_session.value.joined) {
            _statusMessage.value = "先加入家庭再记"
            return
        }
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.clearHeadacheDay(date) }
                    .onSuccess {
                        runCatching { syncHealth() }
                        _statusMessage.value = "清空啦"
                    }
                    .onFailure { _statusMessage.value = it.message ?: "没清掉" }
            }
        }
    }

    fun openTrip(id: Long) {
        val active = _trips.value.active
        if (active?.id == id) {
            _openedTrip.value = active
            return
        }
        viewModelScope.launch {
            runCatching { repo.getTrip(id) }
                .onSuccess { _openedTrip.value = it }
                .onFailure { _statusMessage.value = it.message ?: "打不开这次路线" }
        }
    }

    fun startTrip(name: String, plannedEnd: String?, onSuccess: () -> Unit = {}) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            _statusMessage.value = "先给这段旅程起个名字"
            return
        }
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.startTrip(trimmed, plannedEnd) }
                    .onSuccess {
                        runCatching { syncTrips() }
                        _statusMessage.value = "开始了 · $trimmed"
                        onSuccess()
                    }
                    .onFailure { _statusMessage.value = it.message ?: "没开始成" }
            }
        }
    }

    fun renameTrip(id: Long, name: String, onSuccess: () -> Unit = {}) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) {
            _statusMessage.value = "先给这段旅程起个名字"
            return
        }
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.renameTrip(id, trimmed) }
                    .onSuccess {
                        runCatching { syncTrips() }
                        _statusMessage.value = "已改成 · $trimmed"
                        onSuccess()
                    }
                    .onFailure { _statusMessage.value = it.message ?: "没改成" }
            }
        }
    }

    fun endTrip(onSuccess: () -> Unit = {}) {
        val id = _trips.value.active?.id ?: return
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.endTrip(id) }
                    .onSuccess {
                        TripCache.setLastReminded(getApplication(), null)
                        runCatching { syncTrips() }
                        _statusMessage.value = "这段旅程结束了"
                        onSuccess()
                    }
                    .onFailure { _statusMessage.value = it.message ?: "没结束成" }
            }
        }
    }

    fun addTripStop(
        name: String,
        kind: String,
        rating: Int?,
        lat: Double?,
        lng: Double?,
        visitedOn: String,
        amountCents: Long? = null,
        note: String? = null,
        photoUris: List<Uri> = emptyList(),
        onSuccess: () -> Unit = {},
    ) {
        val tripId = _trips.value.active?.id
        if (tripId == null) {
            _statusMessage.value = "这段旅程已经结束了"
            return
        }
        viewModelScope.launch {
            track(_busyCount) {
                runCatching {
                    val created = repo.addTripStop(
                        tripId,
                        TripStopWrite(
                            name.trim(),
                            kind,
                            rating,
                            lat,
                            lng,
                            visitedOn,
                            amountCents,
                            TripMath.noteOrNull(note),
                        ),
                    )
                    photoUris.take(TripMath.MAX_PHOTOS).forEach { uri ->
                        repo.uploadTripStopPhoto(tripId, created.id, uri)
                    }
                }.onSuccess {
                    runCatching { syncTrips() }
                    _statusMessage.value = "已记下 · ${name.trim()}"
                    onSuccess()
                }.onFailure {
                    runCatching { syncTrips() }
                    _statusMessage.value = it.message ?: "没记下"
                }
            }
        }
    }

    fun updateTripStop(
        tripId: Long,
        stopId: Long,
        name: String,
        kind: String,
        rating: Int?,
        visitedOn: String,
        amountCents: Long? = null,
        note: String? = null,
    ) {
        viewModelScope.launch {
            track(_busyCount) {
                runCatching {
                    repo.updateTripStop(
                        tripId,
                        stopId,
                        TripStopWrite(
                            name.trim(),
                            kind,
                            rating,
                            visitedOn = visitedOn,
                            amountCents = amountCents,
                            note = TripMath.noteOrNull(note),
                        ),
                    )
                }.onSuccess { runCatching { syncTrips() } }
                    .onFailure { _statusMessage.value = it.message ?: "没改成" }
            }
        }
    }

    fun uploadTripStopPhotos(tripId: Long, stopId: Long, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            track(_busyCount) {
                runCatching {
                    uris.take(TripMath.MAX_PHOTOS).forEach { uri ->
                        repo.uploadTripStopPhoto(tripId, stopId, uri)
                    }
                }.onSuccess { runCatching { syncTrips() } }
                    .onFailure {
                        runCatching { syncTrips() }
                        _statusMessage.value = it.message ?: "照片没传上"
                    }
            }
        }
    }

    fun deleteTripStopPhoto(tripId: Long, stopId: Long, photoId: Long) {
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.deleteTripStopPhoto(tripId, stopId, photoId) }
                    .onSuccess { runCatching { syncTrips() } }
                    .onFailure { _statusMessage.value = it.message ?: "照片没删掉" }
            }
        }
    }

    fun deleteTripStop(tripId: Long, stopId: Long) {
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.deleteTripStop(tripId, stopId) }
                    .onSuccess { runCatching { syncTrips() } }
                    .onFailure { _statusMessage.value = it.message ?: "没删掉" }
            }
        }
    }

    fun moveTripStop(stopId: Long, direction: Int) {
        val opened = _openedTrip.value
        val trip = if (opened != null && opened.stops.any { it.id == stopId }) opened else _trips.value.active ?: return
        val list = trip.stops.toMutableList()
        val index = list.indexOfFirst { it.id == stopId }
        val target = index + direction
        if (index < 0 || target !in list.indices) return
        if (list[index].visitedOn != list[target].visitedOn) return
        val swapped = list[index]
        list[index] = list[target]
        list[target] = swapped
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.reorderTripStops(trip.id, list.map { it.id }) }
                    .onSuccess { runCatching { syncTrips() } }
                    .onFailure { _statusMessage.value = it.message ?: "顺序没改成" }
            }
        }
    }

    /** 打开分享弹窗时先问一次后端：这趟旅程现在有没有链接。失败就当没有，不弹提示。 */
    fun loadTripShare(tripId: Long) {
        if (!_features.value.tripShare) return
        viewModelScope.launch {
            runCatching { repo.tripShare(tripId) }
                .onSuccess { _tripShare.value = it.copy(tripId = tripId) }
                .onFailure { _tripShare.value = TripShare(tripId = tripId) }
        }
    }

    fun createTripShare(tripId: Long) {
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.createTripShare(tripId) }
                    .onSuccess {
                        _tripShare.value = it.copy(tripId = tripId)
                        _statusMessage.value = "链接好了，发出去吧"
                    }
                    .onFailure { _statusMessage.value = it.message ?: "链接没生成" }
            }
        }
    }

    fun setTripShareAmount(tripId: Long, showAmount: Boolean) {
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.setTripShareAmount(tripId, showAmount) }
                    .onSuccess { _tripShare.value = it.copy(tripId = tripId) }
                    .onFailure { _statusMessage.value = it.message ?: "没改成" }
            }
        }
    }

    fun revokeTripShare(tripId: Long) {
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.deleteTripShare(tripId) }
                    .onSuccess {
                        _tripShare.value = TripShare(tripId = tripId)
                        _statusMessage.value = "分享关掉了，旧链接已经打不开"
                    }
                    .onFailure { _statusMessage.value = it.message ?: "没关掉" }
            }
        }
    }

    fun setAppearance(value: Appearance) {
        prefs.edit { putString(PREF_APPEARANCE, value.prefValue) }
        _appearance.value = value
    }

    private suspend fun connect(serverUrl: String, householdCode: String? = null, action: suspend () -> SessionDto) {
        val url = ApiConfig.resolvedServerUrl(serverUrl)
        prefs.edit(commit = true) { putString("serverUrl", url) }
        _session.update { it.copy(serverUrl = url) }
        runCatching {
            val remote = action()
            prefs.edit(commit = true) { putString("token", remote.token) }
            applyRemoteSession(remote)
            _session.update { it.copy(token = remote.token, householdCode = remote.householdCode, memberId = remote.memberId) }
            _joinPicker.value = null
            runCatching { syncWidget() }
            syncHealth()
            runCatching { syncTrips() }
            WidgetRefreshWorker.schedule(getApplication())
            WidgetRefreshWorker.enqueueSoon(getApplication())
        }.onFailure { error ->
            if (error is HouseholdFullException && error.members.isNotEmpty()) {
                _joinPicker.value = JoinMemberPicker(
                    code = householdCode.orEmpty(),
                    members = error.members,
                )
            } else {
                _statusMessage.value = error.message ?: "连接失败，请检查服务器地址"
            }
        }
        _ready.value = _session.value.joined
    }

    private suspend fun syncWidget() {
        val app = getApplication<Application>()
        val previous = WidgetCache.read(app)
        val next = WidgetCache.applyRemote(app, repo.getWidget())
        _widget.value = next
        if (next != previous) WidgetCache.publish(app)
    }

    private suspend fun applyWidget(remote: WidgetDto) {
        val app = getApplication<Application>()
        _widget.value = WidgetCache.applyRemote(app, remote)
        WidgetCache.publish(app)
    }

    /** 拉两个人的经期、设置和头疼；单个人失败不影响另一个人。 */
    private suspend fun syncHealth() {
        if (!_session.value.joined) return
        val selfId = _session.value.memberId
        val family = _members.value.ifEmpty {
            if (selfId > 0) listOf(MemberDto(id = selfId, name = _profile.value.name)) else emptyList()
        }
        if (family.isEmpty()) return
        val canShare = _features.value.healthSharing
        val canHeadache = _features.value.headacheLog
        family.forEach { member ->
            if (member.id <= 0) return@forEach
            if (member.id != selfId && !canShare) return@forEach
            val queryId = member.id.takeIf { it != selfId }
            runCatching {
                val cycles = repo.listCycles(queryId)
                val settings = repo.getCycleSettings(queryId)
                publishCycles(member.id, cycles, settings)
            }
            if (canHeadache) {
                runCatching {
                    val days = repo.listHeadacheDays(queryId)
                    publishHeadaches(member.id, days)
                }
            }
        }
    }

    private fun publishCycles(memberId: Long, cycles: List<CycleRecord>, settings: CycleSettings) {
        val state = CycleState(memberId = memberId, cycles = cycles, settings = settings, loaded = true)
        _cycles.update { it + (memberId to state) }
        CycleCache.write(getApplication(), state)
        if (memberId == _session.value.memberId) {
            CycleReminder.schedule(getApplication(), state)
        }
    }

    private fun publishHeadaches(memberId: Long, days: List<HeadacheDay>) {
        val state = HeadacheState(memberId = memberId, days = days, loaded = true)
        _headaches.update { it + (memberId to state) }
        HeadacheCache.write(getApplication(), state)
    }

    private fun applyRemoteSession(remote: SessionDto) {
        val others = remote.members.filter { it.id != remote.memberId }
        val me = remote.members.firstOrNull { it.id == remote.memberId }
        val partner = others.firstOrNull()
        val partnerName = others.joinToString("、") { it.name }.ifBlank { null }
        _profile.value = UserProfile(
            name = remote.name,
            partnerName = partnerName,
            avatarPreset = me?.avatarPreset,
            avatarUrl = me?.avatarUrl,
            partnerAvatarPreset = partner?.avatarPreset,
            partnerAvatarUrl = partner?.avatarUrl,
        )
        _members.value = remote.members
        prefs.edit {
            putString("name", remote.name)
            putString("partnerName", partnerName)
            putString("householdCode", remote.householdCode)
            putString("avatarPreset", me?.avatarPreset)
            putString("avatarUrl", me?.avatarUrl)
            putString("partnerAvatarPreset", partner?.avatarPreset)
            putString("partnerAvatarUrl", partner?.avatarUrl)
            putString(PREF_MEMBERS, gson.toJson(remote.members))
        }
        applyFeatures(remote.features)
        _session.update { it.copy(householdCode = remote.householdCode, memberId = remote.memberId) }
        val previousId = prefs.getLong(PREF_MEMBER_ID, 0L)
        if (previousId != 0L && previousId != remote.memberId) {
            clearHealthState()
        }
        prefs.edit { putLong(PREF_MEMBER_ID, remote.memberId) }
        if (previousId == 0L) {
            loadHealthCaches()
        }
    }

    private suspend fun syncTrips() {
        if (!_session.value.joined) return
        val list = repo.listTrips()
        val active = repo.activeTrip()
        val state = TripState(trips = list, active = active, loaded = true)
        _trips.value = state
        TripCache.write(getApplication(), state)
        TripOngoing.refresh(getApplication(), active)
        if (active != null) TripEndReminderWorker.schedule(getApplication()) else {
            TripEndReminderWorker.cancel(getApplication())
            TripCache.setLastReminded(getApplication(), null)
        }
        val opened = _openedTrip.value
        if (opened != null) {
            _openedTrip.value = if (active?.id == opened.id) active else list.firstOrNull { it.id == opened.id }?.let {
                runCatching { repo.getTrip(it.id) }.getOrNull() ?: opened
            }
        }
    }

    private fun patchCycleSettings(next: CycleSettings) {
        if (!_session.value.joined) {
            _statusMessage.value = "先加入家庭再改"
            return
        }
        viewModelScope.launch {
            track(_busyCount) {
                runCatching { repo.updateCycleSettings(next) }
                    .onSuccess { runCatching { syncHealth() } }
                    .onFailure { _statusMessage.value = it.message ?: "设置没保存上" }
            }
        }
    }

    private fun cycleState(memberId: Long = _session.value.memberId): CycleState =
        _cycles.value[memberId] ?: CycleState(memberId = memberId)

    private fun headacheState(memberId: Long = _session.value.memberId): HeadacheState =
        _headaches.value[memberId] ?: HeadacheState(memberId = memberId)

    private fun clearHealthState() {
        val app = getApplication<Application>()
        CycleCache.clear(app)
        HeadacheCache.clear(app)
        CycleReminder.cancel(app)
        _cycles.value = emptyMap()
        _headaches.value = emptyMap()
    }

    private fun loadHealthCaches() {
        val app = getApplication<Application>()
        val selfId = prefs.getLong(PREF_MEMBER_ID, 0L)
        val ids = (_members.value.map { it.id } + selfId).filter { it > 0 }.distinct()
        if (ids.isEmpty()) return
        val cycles = _cycles.value.toMutableMap()
        val headaches = _headaches.value.toMutableMap()
        ids.forEach { id ->
            CycleCache.read(app, id)?.let { cycles[id] = it }
            HeadacheCache.read(app, id)?.let { headaches[id] = it }
        }
        _cycles.value = cycles
        _headaches.value = headaches
    }

    private fun readCachedMembers() {
        val raw = prefs.getString(PREF_MEMBERS, null) ?: return
        val list = runCatching {
            gson.fromJson(raw, Array<MemberDto>::class.java)?.toList()
        }.getOrNull() ?: return
        if (list.isNotEmpty()) _members.value = list
    }

    private fun readCachedFeatures() {
        _features.value = SessionFeatures(
            healthSharing = prefs.getBoolean(PREF_FEATURE_SHARING, false),
            headacheLog = prefs.getBoolean(PREF_FEATURE_HEADACHE, false),
            tripShare = prefs.getBoolean(PREF_FEATURE_TRIP_SHARE, false),
        )
    }

    private fun applyFeatures(remote: SessionFeatures?) {
        val next = remote ?: SessionFeatures()
        _features.value = next
        prefs.edit {
            putBoolean(PREF_FEATURE_SHARING, next.healthSharing)
            putBoolean(PREF_FEATURE_HEADACHE, next.headacheLog)
            putBoolean(PREF_FEATURE_TRIP_SHARE, next.tripShare)
        }
    }

    private suspend fun track(count: MutableStateFlow<Int>, enabled: Boolean = true, block: suspend () -> Unit) {
        if (!enabled) {
            block()
            return
        }
        count.update { it + 1 }
        try {
            block()
        } finally {
            count.update { it - 1 }
        }
    }

    companion object {
        private const val PREF_APPEARANCE = "appearance"
        private const val PREF_MEMBERS = "members"
        private const val PREF_FEATURE_SHARING = "featureHealthSharing"
        private const val PREF_FEATURE_HEADACHE = "featureHeadacheLog"
        private const val PREF_FEATURE_TRIP_SHARE = "featureTripShare"
        const val PREF_MEMBER_ID = "memberId"
    }
}
