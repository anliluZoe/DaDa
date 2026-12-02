const path = require("path");
const express = require("express");
const cors = require("cors");
const multer = require("multer");
const { Store, normalizeWidgetCaptionColor, TRIP_KINDS, TRIP_STOP_PHOTO_MAX, MAX_PAINKILLERS_PER_DAY, MAX_HEADACHE_NOTE } = require("./store");
const { UpdateStore } = require("./updates");
const { attachShareRoutes, shareUrl } = require("./share");

const DATA_ROOT = process.env.SAVE_MONEY_DATA || path.join(__dirname, "data");
const store = new Store(DATA_ROOT);
const updates = new UpdateStore(DATA_ROOT);
const upload = multer({ storage: multer.memoryStorage(), limits: { fileSize: 8 * 1024 * 1024 } });
const app = express();
app.use(cors());
app.use(express.json());

/** 新 App 靠这个标记判断后端是否支持互相查看、头疼记录和分享旅程；老后端没有该字段。 */
const FEATURES = { healthSharing: true, headacheLog: true, tripShare: true };

function requireMember(req, res, next) {
  const header = req.get("authorization") || "";
  if (!header.toLowerCase().startsWith("bearer ")) {
    return res.status(401).json({ detail: "需要登录" });
  }
  const member = store.memberByToken(header.slice(7).trim());
  if (!member) return res.status(401).json({ detail: "令牌无效" });
  req.member = member;
  next();
}

app.get("/api/health", (_req, res) => res.json({ ok: true }));
updates.attach(app);

function fileUrl(req, filename) {
  if (!filename) return null;
  return `${req.protocol}://${req.get("host")}/api/files/${encodeURIComponent(filename)}`;
}

/** 分享页和 /api/shared/:token 是公开的，只认 token。 */
attachShareRoutes(app, { store, fileUrl });

function memberJson(req, member) {
  return {
    id: member.id,
    name: member.name,
    avatarPreset: member.avatarPreset,
    avatarUrl: fileUrl(req, member.avatarFile),
  };
}

function sessionJson(req, token) {
  const payload = store.sessionPayload(token);
  return {
    ...payload,
    features: FEATURES,
    members: payload.members.map((member) => memberJson(req, member)),
  };
}

app.post("/api/households", (req, res) => {
  const name = String(req.body?.name || "").trim();
  if (!name) return res.status(400).json({ detail: "先填一下名字" });
  const created = store.createHousehold(name);
  res.json(sessionJson(req, created.token));
});

app.post("/api/households/join", (req, res) => {
  const name = String(req.body?.name || "").trim();
  const code = String(req.body?.code || "").trim();
  const rawMemberId = req.body?.memberId;
  let memberId = null;
  if (rawMemberId != null && rawMemberId !== "") {
    memberId = Number(rawMemberId);
    if (!Number.isSafeInteger(memberId) || memberId < 1) {
      return res.status(400).json({ detail: "选的人不在这个家庭里" });
    }
  }
  if (!code) return res.status(400).json({ detail: "名字和家庭码都要填" });
  if (memberId == null && !name) return res.status(400).json({ detail: "名字和家庭码都要填" });
  const session = store.joinHousehold(code, name, memberId);
  if (!session) return res.status(404).json({ detail: "找不到这个家庭码" });
  if (session.error === "bad_member") {
    return res.status(400).json({ detail: "选的人不在这个家庭里" });
  }
  if (session.householdFull) {
    return res.status(409).json({
      detail: "这个家庭已经有两个人了，请选择其中一个身份进入",
      code: "household_full",
      members: session.members.map((member) => memberJson(req, member)),
    });
  }
  res.json(sessionJson(req, session.token));
});

app.get("/api/session", requireMember, (req, res) => {
  res.json(sessionJson(req, req.member.token));
});

app.delete("/api/session", requireMember, (req, res) => {
  store.leaveHousehold(req.member.id);
  res.json({ ok: true });
});

app.put("/api/session", requireMember, (req, res) => {
  const name = String(req.body?.name || "").trim();
  const hasPreset = typeof req.body?.avatarPreset === "string";
  if (!name && !hasPreset) return res.status(400).json({ detail: "名字不能为空" });
  if (name) store.updateName(req.member.id, name);
  if (hasPreset) {
    const preset = String(req.body.avatarPreset).trim();
    if (!store.knownAvatarPreset(preset)) return res.status(400).json({ detail: "头像预设不对" });
    store.setAvatarPreset(req.member.id, preset);
  }
  res.json(sessionJson(req, req.member.token));
});

app.post("/api/session/avatar", requireMember, upload.single("avatar"), (req, res) => {
  if (!req.file || !req.file.buffer.length) return res.status(400).json({ detail: "先选一张照片" });
  const suffix = path.extname(req.file.originalname || "") || ".jpg";
  store.setAvatarFile(req.member.id, store.savePhoto(req.file.buffer, suffix));
  res.json(sessionJson(req, req.member.token));
});

function widgetJson(req, householdId) {
  const row = store.getWidget(householdId);
  return {
    widgetImageUrl: fileUrl(req, row.imageFile),
    widgetCaption: row.caption,
    widgetCaptionColor: row.captionColor,
    widgetUpdatedBy: row.updatedBy,
    widgetUpdatedAt: row.updatedAt,
  };
}

app.get("/api/widget", requireMember, (req, res) => {
  res.json(widgetJson(req, req.member.household_id));
});

app.patch("/api/widget", requireMember, (req, res) => {
  const body = req.body || {};
  const hasCaption = Object.prototype.hasOwnProperty.call(body, "widgetCaption");
  const hasColor = Object.prototype.hasOwnProperty.call(body, "widgetCaptionColor");
  if (!hasCaption && !hasColor) {
    return res.status(400).json({ detail: "请填写说明或颜色" });
  }
  const fields = {};
  if (hasCaption) fields.caption = body.widgetCaption;
  if (hasColor) {
    const captionColor = normalizeWidgetCaptionColor(body.widgetCaptionColor);
    if (!captionColor) return res.status(400).json({ detail: "颜色格式不对，请用 #RRGGBB" });
    fields.captionColor = captionColor;
  }
  store.setWidget(req.member.household_id, req.member.id, fields);
  res.json(widgetJson(req, req.member.household_id));
});

app.post("/api/widget/image", requireMember, upload.single("image"), (req, res) => {
  if (!req.file || !req.file.buffer.length) return res.status(400).json({ detail: "先选一张照片" });
  const suffix = path.extname(req.file.originalname || "") || ".jpg";
  store.setWidget(req.member.household_id, req.member.id, {
    imageFile: store.savePhoto(req.file.buffer, suffix),
  });
  res.json(widgetJson(req, req.member.household_id));
});

app.delete("/api/widget/image", requireMember, (req, res) => {
  store.setWidget(req.member.household_id, req.member.id, { imageFile: null });
  res.json(widgetJson(req, req.member.household_id));
});

function parseIsoDate(value) {
  if (typeof value !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(value)) return null;
  const [year, month, day] = value.split("-").map(Number);
  const dt = new Date(Date.UTC(year, month - 1, day));
  if (dt.getUTCFullYear() !== year || dt.getUTCMonth() !== month - 1 || dt.getUTCDate() !== day) return null;
  return value;
}

function readInt(value) {
  if (typeof value === "number" && Number.isInteger(value)) return value;
  if (typeof value === "string" && /^-?\d+$/.test(value.trim())) return Number(value.trim());
  return null;
}

/** 读接口默认看自己；带 memberId 时只能看同家庭的成员，找不到按 404 处理。 */
function requestedMember(req) {
  const raw = req.query.memberId;
  if (raw == null || raw === "") return req.member;
  const id = readInt(raw);
  if (id == null || id < 1) return null;
  return store.memberInHousehold(req.member.household_id, id);
}

function cycleJson(row) {
  return { id: Number(row.id), start: row.start_date, end: row.end_date ?? null };
}

function settingsJson(row) {
  return {
    referenceCycleDays: row.reference_cycle_days ?? null,
    periodDays: row.period_days,
    remindEnabled: Boolean(row.remind_enabled),
    remindDays: row.remind_days,
  };
}

function readCycleSpan(body, fallback) {
  const start = body?.start != null ? parseIsoDate(String(body.start).trim()) : fallback?.start || null;
  if (!start) return { error: "开始日要填成 YYYY-MM-DD" };
  const hasEnd = body != null && Object.prototype.hasOwnProperty.call(body, "end");
  let end = fallback ? fallback.end : null;
  if (hasEnd) {
    if (body.end == null || String(body.end).trim() === "") end = null;
    else {
      end = parseIsoDate(String(body.end).trim());
      if (!end) return { error: "结束日要填成 YYYY-MM-DD" };
    }
  }
  if (end && end < start) return { error: "结束日不能早于开始日哦" };
  return { start, end };
}

app.get("/api/cycles", requireMember, (req, res) => {
  const target = requestedMember(req);
  if (!target) return res.status(404).json({ detail: "找不到这个人" });
  res.json(store.listCycles(target.id).map(cycleJson));
});

app.post("/api/cycles", requireMember, (req, res) => {
  const span = readCycleSpan(req.body || {}, null);
  if (span.error) return res.status(400).json({ detail: span.error });
  const created = store.createCycle(req.member.id, span.start, span.end);
  if (created?.error === "duplicate") return res.status(409).json({ detail: "这一天已经是开始日啦" });
  res.json(cycleJson(created));
});

app.patch("/api/cycles/:id", requireMember, (req, res) => {
  const id = Number(req.params.id);
  if (!Number.isSafeInteger(id) || id < 1) return res.status(404).json({ detail: "记录不存在" });
  const existing = store.getCycle(req.member.id, id);
  if (!existing) return res.status(404).json({ detail: "记录不存在" });
  const span = readCycleSpan(req.body || {}, { start: existing.start_date, end: existing.end_date });
  if (span.error) return res.status(400).json({ detail: span.error });
  const updated = store.updateCycle(req.member.id, id, span.start, span.end);
  if (!updated) return res.status(404).json({ detail: "记录不存在" });
  if (updated.error === "duplicate") return res.status(409).json({ detail: "这一天已经是开始日啦" });
  res.json(cycleJson(updated));
});

app.get("/api/cycle-settings", requireMember, (req, res) => {
  const target = requestedMember(req);
  if (!target) return res.status(404).json({ detail: "找不到这个人" });
  res.json(settingsJson(store.getCycleSettings(target.id)));
});

app.patch("/api/cycle-settings", requireMember, (req, res) => {
  const body = req.body || {};
  const patch = {};
  if (Object.prototype.hasOwnProperty.call(body, "referenceCycleDays")) {
    if (body.referenceCycleDays == null || body.referenceCycleDays === "") {
      patch.reference_cycle_days = null;
    } else {
      const n = readInt(body.referenceCycleDays);
      if (n == null || n < 18 || n > 45) return res.status(400).json({ detail: "参考天数请填 18–45" });
      patch.reference_cycle_days = n;
    }
  }
  if (Object.prototype.hasOwnProperty.call(body, "periodDays")) {
    const n = readInt(body.periodDays);
    if (n == null || n < 1 || n > 14) return res.status(400).json({ detail: "经期天数请填 1–14" });
    patch.period_days = n;
  }
  if (Object.prototype.hasOwnProperty.call(body, "remindEnabled")) {
    if (typeof body.remindEnabled !== "boolean") return res.status(400).json({ detail: "提醒开关不对" });
    patch.remind_enabled = body.remindEnabled;
  }
  if (Object.prototype.hasOwnProperty.call(body, "remindDays")) {
    const n = readInt(body.remindDays);
    if (n == null || n < 1 || n > 7) return res.status(400).json({ detail: "提醒天数请填 1–7" });
    patch.remind_days = n;
  }
  if (!Object.keys(patch).length) return res.status(400).json({ detail: "没有要改的设置" });
  res.json(settingsJson(store.patchCycleSettings(req.member.id, patch)));
});

function headacheDayJson(row) {
  return {
    date: row.date,
    headache: Boolean(row.headache),
    painkillers: Number(row.painkillers),
    note: row.note ?? null,
  };
}

function emptyHeadacheDay(date) {
  return { date, headache: false, painkillers: 0, note: null };
}

app.get("/api/headache-days", requireMember, (req, res) => {
  const target = requestedMember(req);
  if (!target) return res.status(404).json({ detail: "找不到这个人" });
  res.json(store.listHeadacheDays(target.id).map(headacheDayJson));
});

app.put("/api/headache-days/:date", requireMember, (req, res) => {
  const date = parseIsoDate(req.params.date);
  if (!date) return res.status(400).json({ detail: "日期要填成 YYYY-MM-DD" });
  const body = req.body || {};
  const fields = {};
  if (Object.prototype.hasOwnProperty.call(body, "headache")) {
    if (typeof body.headache !== "boolean") return res.status(400).json({ detail: "头疼开关不对" });
    fields.headache = body.headache;
  }
  if (Object.prototype.hasOwnProperty.call(body, "painkillers")) {
    const n = readInt(body.painkillers);
    if (n == null || n < 0 || n > MAX_PAINKILLERS_PER_DAY) {
      return res.status(400).json({ detail: `止疼药颗数请填 0–${MAX_PAINKILLERS_PER_DAY}` });
    }
    fields.painkillers = n;
  }
  if (Object.prototype.hasOwnProperty.call(body, "note")) {
    if (body.note == null || String(body.note).trim() === "") {
      fields.note = null;
    } else {
      const note = String(body.note).trim();
      if (note.length > MAX_HEADACHE_NOTE) {
        return res.status(400).json({ detail: `备注最多 ${MAX_HEADACHE_NOTE} 字` });
      }
      fields.note = note;
    }
  }
  if (!Object.keys(fields).length) return res.status(400).json({ detail: "没有要记的" });
  const saved = store.upsertHeadacheDay(req.member.id, date, fields);
  res.json(saved ? headacheDayJson(saved) : emptyHeadacheDay(date));
});

app.delete("/api/headache-days/:date", requireMember, (req, res) => {
  const date = parseIsoDate(req.params.date);
  if (!date) return res.status(400).json({ detail: "日期要填成 YYYY-MM-DD" });
  store.deleteHeadacheDay(req.member.id, date);
  res.json({ ok: true });
});

function tripJson(row, req, withStops) {
  const payload = {
    id: Number(row.id),
    name: row.name,
    startedAt: Number(row.started_at),
    endedAt: row.ended_at == null ? null : Number(row.ended_at),
    plannedEnd: row.planned_end ?? null,
    createdBy: Number(row.created_by),
    createdByName: row.created_by_name,
    stopCount: Number(row.stop_count || 0),
    spentCents: Number(row.spent_cents || 0),
  };
  if (withStops) payload.stops = stopsJson(req, row.id);
  return payload;
}

function stopsJson(req, tripId) {
  const grouped = new Map();
  for (const photo of store.listStopPhotosForTrip(tripId)) {
    const stopId = Number(photo.stop_id);
    if (!grouped.has(stopId)) grouped.set(stopId, []);
    grouped.get(stopId).push(photo);
  }
  return store.listStops(tripId).map((row) => stopJson(row, req, grouped.get(Number(row.id)) || []));
}

function oneStopJson(req, row) {
  return stopJson(row, req, store.listStopPhotos(row.id));
}

function stopJson(row, req, photos = []) {
  return {
    id: Number(row.id),
    name: row.name,
    kind: row.kind,
    rating: row.rating == null ? null : Number(row.rating),
    amountCents: row.amount_cents == null ? null : Number(row.amount_cents),
    note: row.note ? String(row.note) : null,
    lat: row.lat == null ? null : Number(row.lat),
    lng: row.lng == null ? null : Number(row.lng),
    visitedOn: row.visited_on,
    sortOrder: Number(row.sort_order),
    createdBy: Number(row.created_by),
    createdByName: row.created_by_name,
    photos: photos.map((photo) => ({
      id: Number(photo.id),
      url: fileUrl(req, photo.filename),
    })),
  };
}

function readTripName(body) {
  const name = String(body?.name || "").trim();
  if (!name) return { error: "先给这段旅程起个名字" };
  return { name: name.slice(0, 40) };
}

function readPlannedEnd(body, required) {
  if (!Object.prototype.hasOwnProperty.call(body || {}, "plannedEnd")) {
    return required ? { error: "没有要改的" } : { plannedEnd: undefined };
  }
  if (body.plannedEnd == null || String(body.plannedEnd).trim() === "") return { plannedEnd: null };
  const plannedEnd = parseIsoDate(String(body.plannedEnd).trim());
  if (!plannedEnd) return { error: "预计结束日要填成 YYYY-MM-DD" };
  return { plannedEnd };
}

function readStopBody(body, fallback) {
  const name = body?.name != null ? String(body.name).trim() : fallback?.name;
  if (!name) return { error: "先写店名或景点名" };
  const kind = body?.kind != null ? String(body.kind).trim() : fallback?.kind;
  if (!TRIP_KINDS.includes(kind)) return { error: "类型选住宿、美食、风景、博物馆或杂物店" };
  let rating = fallback ? fallback.rating : null;
  if (body != null && Object.prototype.hasOwnProperty.call(body, "rating")) {
    if (body.rating == null || body.rating === "") rating = null;
    else {
      const n = readInt(body.rating);
      if (n == null || n < 1 || n > 5) return { error: "评分请选 1–5 星" };
      rating = n;
    }
  }
  let amountCents = fallback ? fallback.amountCents : null;
  if (body != null && Object.prototype.hasOwnProperty.call(body, "amountCents")) {
    if (body.amountCents == null || body.amountCents === "") amountCents = null;
    else {
      const n = readInt(body.amountCents);
      if (n == null || n < 1) return { error: "金额请填正数，单位是分" };
      amountCents = n;
    }
  }
  let note = fallback ? fallback.note ?? null : null;
  if (body != null && Object.prototype.hasOwnProperty.call(body, "note")) {
    if (body.note == null || String(body.note).trim() === "") note = null;
    else note = String(body.note).trim().slice(0, 400);
  }
  const visitedOn = body?.visitedOn != null ? parseIsoDate(String(body.visitedOn).trim()) : fallback?.visitedOn;
  if (!visitedOn) return { error: "日期要填成 YYYY-MM-DD" };
  const lat = body?.lat == null || body.lat === "" ? fallback?.lat ?? null : Number(body.lat);
  const lng = body?.lng == null || body.lng === "" ? fallback?.lng ?? null : Number(body.lng);
  if ((lat != null && !Number.isFinite(lat)) || (lng != null && !Number.isFinite(lng))) {
    return { error: "位置不对" };
  }
  return { name: name.slice(0, 80), kind, rating, amountCents, note, visitedOn, lat, lng };
}

function tripWriteError(result, res) {
  if (!result) return res.status(404).json({ detail: "找不到这段旅程" });
  if (result.error === "already_active") return res.status(409).json({ detail: "已经有一段进行中的旅程" });
  if (result.error === "already_ended") return res.status(409).json({ detail: "这段旅程已经结束了" });
  if (result.error === "ended") return res.status(409).json({ detail: "这段旅程已经结束了" });
  if (result.error === "name") return res.status(400).json({ detail: "先给这段旅程起个名字" });
  if (result.error === "kind") return res.status(400).json({ detail: "类型选住宿、美食、风景、博物馆或杂物店" });
  if (result.error === "rating") return res.status(400).json({ detail: "评分请选 1–5 星" });
  if (result.error === "amount") return res.status(400).json({ detail: "金额请填正数，单位是分" });
  if (result.error === "full") return res.status(400).json({ detail: `这一站最多 ${TRIP_STOP_PHOTO_MAX} 张照片` });
  if (result.error === "photo") return res.status(404).json({ detail: "找不到这张照片" });
  if (result.error === "order") return res.status(400).json({ detail: "顺序不对" });
  return null;
}

app.get("/api/trips", requireMember, (req, res) => {
  res.json(store.listTrips(req.member.household_id).map((row) => tripJson(row)));
});

app.get("/api/trips/active", requireMember, (req, res) => {
  const row = store.activeTrip(req.member.household_id);
  if (!row) return res.json(null);
  res.json(tripJson(row, req, true));
});

app.get("/api/trips/:id", requireMember, (req, res) => {
  const id = Number(req.params.id);
  if (!Number.isSafeInteger(id) || id < 1) return res.status(404).json({ detail: "找不到这段旅程" });
  const row = store.tripById(req.member.household_id, id);
  if (!row) return res.status(404).json({ detail: "找不到这段旅程" });
  res.json(tripJson(row, req, true));
});

app.post("/api/trips", requireMember, (req, res) => {
  const named = readTripName(req.body || {});
  if (named.error) return res.status(400).json({ detail: named.error });
  const planned = readPlannedEnd(req.body || {});
  if (planned.error) return res.status(400).json({ detail: planned.error });
  const created = store.startTrip(
    req.member.household_id,
    req.member.id,
    named.name,
    planned.plannedEnd === undefined ? null : planned.plannedEnd
  );
  if (tripWriteError(created, res)) return;
  res.json(tripJson(created, req));
});

app.patch("/api/trips/:id", requireMember, (req, res) => {
  const id = Number(req.params.id);
  if (!Number.isSafeInteger(id) || id < 1) return res.status(404).json({ detail: "找不到这段旅程" });
  const named = readTripName(req.body || {});
  if (named.error) return res.status(400).json({ detail: named.error });
  const renamed = store.renameTrip(req.member.household_id, id, named.name);
  if (tripWriteError(renamed, res)) return;
  res.json(tripJson(renamed, req, true));
});

app.post("/api/trips/:id/end", requireMember, (req, res) => {
  const id = Number(req.params.id);
  if (!Number.isSafeInteger(id) || id < 1) return res.status(404).json({ detail: "找不到这段旅程" });
  const ended = store.endTrip(req.member.household_id, id);
  if (tripWriteError(ended, res)) return;
  res.json(tripJson(ended, req, true));
});

app.post("/api/trips/:id/stops", requireMember, (req, res) => {
  const id = Number(req.params.id);
  if (!Number.isSafeInteger(id) || id < 1) return res.status(404).json({ detail: "找不到这段旅程" });
  const fields = readStopBody(req.body || {}, null);
  if (fields.error) return res.status(400).json({ detail: fields.error });
  const created = store.addStop(req.member.household_id, req.member.id, id, fields);
  if (tripWriteError(created, res)) return;
  res.json(oneStopJson(req, created));
});

app.patch("/api/trips/:id/stops/reorder", requireMember, (req, res) => {
  const id = Number(req.params.id);
  if (!Number.isSafeInteger(id) || id < 1) return res.status(404).json({ detail: "找不到这段旅程" });
  const ids = Array.isArray(req.body?.orderedIds) ? req.body.orderedIds : null;
  if (!ids) return res.status(400).json({ detail: "顺序不对" });
  const reordered = store.reorderStops(req.member.household_id, id, ids);
  if (tripWriteError(reordered, res)) return;
  res.json(stopsJson(req, id));
});

app.patch("/api/trips/:id/stops/:stopId", requireMember, (req, res) => {
  const id = Number(req.params.id);
  const stopId = Number(req.params.stopId);
  if (!Number.isSafeInteger(id) || id < 1 || !Number.isSafeInteger(stopId) || stopId < 1) {
    return res.status(404).json({ detail: "找不到这一站" });
  }
  const existing = store.getStop(req.member.household_id, id, stopId);
  if (!existing) return res.status(404).json({ detail: "找不到这一站" });
  const fields = readStopBody(req.body || {}, {
    name: existing.name,
    kind: existing.kind,
    rating: existing.rating,
    amountCents: existing.amount_cents,
    note: existing.note,
    visitedOn: existing.visited_on,
    lat: existing.lat,
    lng: existing.lng,
  });
  if (fields.error) return res.status(400).json({ detail: fields.error });
  const updated = store.updateStop(req.member.household_id, id, stopId, fields);
  if (tripWriteError(updated, res)) return;
  res.json(oneStopJson(req, updated));
});

app.delete("/api/trips/:id/stops/:stopId", requireMember, (req, res) => {
  const id = Number(req.params.id);
  const stopId = Number(req.params.stopId);
  if (!Number.isSafeInteger(id) || id < 1 || !Number.isSafeInteger(stopId) || stopId < 1) {
    return res.status(404).json({ detail: "找不到这一站" });
  }
  const removed = store.deleteStop(req.member.household_id, id, stopId);
  if (tripWriteError(removed, res)) return;
  res.json({ ok: true });
});

app.post("/api/trips/:id/stops/:stopId/photos", requireMember, upload.single("image"), (req, res) => {
  const id = Number(req.params.id);
  const stopId = Number(req.params.stopId);
  if (!Number.isSafeInteger(id) || id < 1 || !Number.isSafeInteger(stopId) || stopId < 1) {
    return res.status(404).json({ detail: "找不到这一站" });
  }
  if (!req.file || !req.file.buffer.length) return res.status(400).json({ detail: "先选一张照片" });
  const suffix = path.extname(req.file.originalname || "") || ".jpg";
  const filename = store.savePhoto(req.file.buffer, suffix);
  const saved = store.addStopPhoto(req.member.household_id, req.member.id, id, stopId, filename);
  if (!saved || saved.error) store.deletePhoto(filename);
  if (tripWriteError(saved, res)) return;
  res.json(oneStopJson(req, saved));
});

app.delete("/api/trips/:id/stops/:stopId/photos/:photoId", requireMember, (req, res) => {
  const id = Number(req.params.id);
  const stopId = Number(req.params.stopId);
  const photoId = Number(req.params.photoId);
  if (
    !Number.isSafeInteger(id) || id < 1 ||
    !Number.isSafeInteger(stopId) || stopId < 1 ||
    !Number.isSafeInteger(photoId) || photoId < 1
  ) {
    return res.status(404).json({ detail: "找不到这张照片" });
  }
  const removed = store.deleteStopPhoto(req.member.household_id, id, stopId, photoId);
  if (tripWriteError(removed, res)) return;
  res.json(oneStopJson(req, removed));
});

app.get("/api/files/:filename", (req, res) => {
  const filePath = store.photoPath(req.params.filename);
  if (!filePath) return res.status(404).json({ detail: "没有这张图" });
  res.sendFile(filePath);
});

function shareJson(req, share) {
  if (!share) return { shared: false };
  return {
    shared: true,
    token: share.token,
    url: shareUrl(req, share.token),
    showAmount: Boolean(share.show_amount),
    createdAt: Number(share.created_at),
  };
}

/** 只有本家庭、且这段旅程确实存在时才能动分享；别的家庭一律 404。 */
function ownTripOr404(req, res) {
  const id = Number(req.params.id);
  if (!Number.isSafeInteger(id) || id < 1) {
    res.status(404).json({ detail: "找不到这段旅程" });
    return null;
  }
  const row = store.tripById(req.member.household_id, id);
  if (!row) {
    res.status(404).json({ detail: "找不到这段旅程" });
    return null;
  }
  return row;
}

app.get("/api/trips/:id/share", requireMember, (req, res) => {
  if (!ownTripOr404(req, res)) return;
  res.json(shareJson(req, store.tripShare(req.member.household_id, Number(req.params.id))));
});

app.post("/api/trips/:id/share", requireMember, (req, res) => {
  if (!ownTripOr404(req, res)) return;
  const share = store.createTripShare(req.member.household_id, Number(req.params.id), req.member.id);
  res.json(shareJson(req, share));
});

app.patch("/api/trips/:id/share", requireMember, (req, res) => {
  if (!ownTripOr404(req, res)) return;
  const showAmount = req.body?.showAmount;
  if (typeof showAmount !== "boolean") {
    return res.status(400).json({ detail: "这里只能改「要不要显示花费」" });
  }
  const share = store.setTripShareAmount(req.member.household_id, Number(req.params.id), showAmount);
  if (!share) return res.status(404).json({ detail: "这段旅程还没有分享链接" });
  res.json(shareJson(req, share));
});

app.delete("/api/trips/:id/share", requireMember, (req, res) => {
  if (!ownTripOr404(req, res)) return;
  store.removeTripShare(req.member.household_id, Number(req.params.id));
  res.json({ shared: false });
});

const port = Number(process.env.PORT || 8080);
if (require.main === module) {
  app.listen(port, "0.0.0.0", () => {
    console.log(`哒哒 API  http://0.0.0.0:${port}`);
  });
}

module.exports = { app };
