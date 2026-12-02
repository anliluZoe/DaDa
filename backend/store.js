const fs = require("fs");
const path = require("path");
const crypto = require("crypto");
const { DatabaseSync } = require("node:sqlite");

class Store {
  constructor(root) {
    this.root = root;
    this.photos = path.join(root, "photos");
    fs.mkdirSync(this.photos, { recursive: true });
    this.db = new DatabaseSync(path.join(root, "save_money.db"));
    this.db.exec("PRAGMA foreign_keys = ON");
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS households (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        code TEXT UNIQUE NOT NULL
      );
      CREATE TABLE IF NOT EXISTS members (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        household_id INTEGER NOT NULL REFERENCES households(id),
        token TEXT UNIQUE NOT NULL,
        name TEXT NOT NULL
      );
    `);
    this.migrateAvatars();
    this.migrateWidget();
    this.migrateCycles();
    this.migrateHeadaches();
    this.migrateTrips();
    this.migrateTripShares();
  }

  /**
   * 旅程分享：一趟旅程最多一个链接，token 就是全部权限。
   * 撤销直接删行，重新分享会换一个新 token，旧链接当场失效。
   */
  migrateTripShares() {
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS trip_shares (
        trip_id INTEGER PRIMARY KEY REFERENCES trips(id) ON DELETE CASCADE,
        token TEXT UNIQUE NOT NULL,
        created_by INTEGER NOT NULL REFERENCES members(id),
        created_at INTEGER NOT NULL,
        show_amount INTEGER NOT NULL DEFAULT 0
      );
    `);
  }

  /** 旅行跟家庭走：两个人共用一段进行中的旅程。 */
  migrateTrips() {
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS trips (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        household_id INTEGER NOT NULL REFERENCES households(id),
        name TEXT NOT NULL,
        started_at INTEGER NOT NULL,
        ended_at INTEGER,
        planned_end TEXT,
        created_by INTEGER NOT NULL REFERENCES members(id),
        created_at INTEGER NOT NULL
      );
      CREATE TABLE IF NOT EXISTS trip_stops (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        trip_id INTEGER NOT NULL REFERENCES trips(id) ON DELETE CASCADE,
        name TEXT NOT NULL,
        kind TEXT NOT NULL,
        rating INTEGER,
        amount_cents INTEGER,
        note TEXT,
        lat REAL,
        lng REAL,
        visited_on TEXT NOT NULL,
        sort_order INTEGER NOT NULL,
        created_by INTEGER NOT NULL REFERENCES members(id),
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL
      );
      CREATE INDEX IF NOT EXISTS idx_trips_household_active ON trips(household_id, ended_at);
      CREATE TABLE IF NOT EXISTS trip_stop_photos (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        stop_id INTEGER NOT NULL REFERENCES trip_stops(id) ON DELETE CASCADE,
        filename TEXT NOT NULL,
        sort_order INTEGER NOT NULL,
        created_by INTEGER NOT NULL REFERENCES members(id),
        created_at INTEGER NOT NULL
      );
      CREATE INDEX IF NOT EXISTS idx_trip_stop_photos_stop ON trip_stop_photos(stop_id, sort_order);
    `);
    const stopColumns = this.db.prepare("PRAGMA table_info(trip_stops)").all().map((c) => c.name);
    if (!stopColumns.includes("amount_cents")) {
      this.db.exec("ALTER TABLE trip_stops ADD COLUMN amount_cents INTEGER");
    }
    if (!stopColumns.includes("note")) {
      this.db.exec("ALTER TABLE trip_stops ADD COLUMN note TEXT");
    }
  }

  tripById(householdId, tripId) {
    return this.db
      .prepare(
        `SELECT t.id, t.household_id, t.name, t.started_at, t.ended_at, t.planned_end,
                t.created_by, t.created_at, m.name AS created_by_name,
                (SELECT COUNT(*) FROM trip_stops s WHERE s.trip_id = t.id) AS stop_count,
                (SELECT COALESCE(SUM(s.amount_cents), 0) FROM trip_stops s WHERE s.trip_id = t.id) AS spent_cents
         FROM trips t
         JOIN members m ON m.id = t.created_by
         WHERE t.household_id = ? AND t.id = ?`
      )
      .get(householdId, tripId);
  }

  listTrips(householdId) {
    return this.db
      .prepare(
        `SELECT t.id, t.household_id, t.name, t.started_at, t.ended_at, t.planned_end,
                t.created_by, t.created_at, m.name AS created_by_name,
                (SELECT COUNT(*) FROM trip_stops s WHERE s.trip_id = t.id) AS stop_count,
                (SELECT COALESCE(SUM(s.amount_cents), 0) FROM trip_stops s WHERE s.trip_id = t.id) AS spent_cents
         FROM trips t
         JOIN members m ON m.id = t.created_by
         WHERE t.household_id = ?
         ORDER BY t.started_at DESC, t.id DESC`
      )
      .all(householdId);
  }

  activeTrip(householdId) {
    return this.db
      .prepare(
        `SELECT t.id, t.household_id, t.name, t.started_at, t.ended_at, t.planned_end,
                t.created_by, t.created_at, m.name AS created_by_name,
                (SELECT COUNT(*) FROM trip_stops s WHERE s.trip_id = t.id) AS stop_count,
                (SELECT COALESCE(SUM(s.amount_cents), 0) FROM trip_stops s WHERE s.trip_id = t.id) AS spent_cents
         FROM trips t
         JOIN members m ON m.id = t.created_by
         WHERE t.household_id = ? AND t.ended_at IS NULL
         ORDER BY t.id DESC`
      )
      .get(householdId);
  }

  startTrip(householdId, memberId, name, plannedEnd, now = Date.now()) {
    const trimmed = String(name || "").trim().slice(0, 40);
    if (!trimmed) return { error: "name" };
    if (this.activeTrip(householdId)) return { error: "already_active" };
    const id = Number(
      this.db
        .prepare(
          `INSERT INTO trips(household_id, name, started_at, ended_at, planned_end, created_by, created_at)
           VALUES (?,?,?,?,?,?,?)`
        )
        .run(householdId, trimmed, now, null, plannedEnd || null, memberId, now).lastInsertRowid
    );
    return this.tripById(householdId, id);
  }

  endTrip(householdId, tripId, now = Date.now()) {
    const trip = this.tripById(householdId, tripId);
    if (!trip) return null;
    if (trip.ended_at != null) return { error: "already_ended" };
    this.db.prepare("UPDATE trips SET ended_at = ? WHERE id = ? AND household_id = ?").run(now, tripId, householdId);
    return this.tripById(householdId, tripId);
  }

  renameTrip(householdId, tripId, name) {
    const trip = this.tripById(householdId, tripId);
    if (!trip) return null;
    const trimmed = String(name || "").trim().slice(0, 40);
    if (!trimmed) return { error: "name" };
    this.db.prepare("UPDATE trips SET name = ? WHERE id = ? AND household_id = ?").run(trimmed, tripId, householdId);
    return this.tripById(householdId, tripId);
  }

  /** 已有链接原样返回（重复点分享不会换链接）；没有才新建。 */
  createTripShare(householdId, tripId, memberId, now = Date.now()) {
    const trip = this.tripById(householdId, tripId);
    if (!trip) return null;
    const existing = this.tripShare(householdId, tripId);
    if (existing) return existing;
    this.db
      .prepare(
        `INSERT INTO trip_shares(trip_id, token, created_by, created_at, show_amount)
         VALUES (?,?,?,?,0)`
      )
      .run(tripId, newShareToken(), memberId, now);
    return this.tripShare(householdId, tripId);
  }

  tripShare(householdId, tripId) {
    const trip = this.tripById(householdId, tripId);
    if (!trip) return null;
    return this.db.prepare("SELECT * FROM trip_shares WHERE trip_id = ?").get(tripId) || null;
  }

  setTripShareAmount(householdId, tripId, showAmount) {
    const share = this.tripShare(householdId, tripId);
    if (!share) return null;
    this.db
      .prepare("UPDATE trip_shares SET show_amount = ? WHERE trip_id = ?")
      .run(showAmount ? 1 : 0, tripId);
    return this.tripShare(householdId, tripId);
  }

  removeTripShare(householdId, tripId) {
    const trip = this.tripById(householdId, tripId);
    if (!trip) return null;
    this.db.prepare("DELETE FROM trip_shares WHERE trip_id = ?").run(tripId);
    return true;
  }

  /**
   * 公开访问只认 token，不认家庭：不做 household 过滤，否则分享页就没法给外人看。
   * 返回带 share 字段的 trip 行，找不到 / token 形状不对都返回 null。
   */
  tripByShareToken(token) {
    const trimmed = String(token == null ? "" : token).trim();
    if (!SHARE_TOKEN.test(trimmed)) return null;
    return (
      this.db
        .prepare(
          `SELECT t.id, t.household_id, t.name, t.started_at, t.ended_at, t.planned_end,
                  t.created_by, t.created_at, m.name AS created_by_name,
                  sh.show_amount,
                  (SELECT COUNT(*) FROM trip_stops s WHERE s.trip_id = t.id) AS stop_count,
                  (SELECT COALESCE(SUM(s.amount_cents), 0) FROM trip_stops s WHERE s.trip_id = t.id) AS spent_cents
           FROM trip_shares sh
           JOIN trips t ON t.id = sh.trip_id
           JOIN members m ON m.id = t.created_by
           WHERE sh.token = ?`
        )
        .get(trimmed) || null
    );
  }

  listStops(tripId) {
    return this.db
      .prepare(
        `SELECT s.id, s.trip_id, s.name, s.kind, s.rating, s.amount_cents, s.note, s.lat, s.lng, s.visited_on,
                s.sort_order, s.created_by, s.created_at, s.updated_at, m.name AS created_by_name
         FROM trip_stops s
         JOIN members m ON m.id = s.created_by
         WHERE s.trip_id = ?
         ORDER BY s.visited_on ASC, s.sort_order ASC, s.id ASC`
      )
      .all(tripId);
  }

  getStop(householdId, tripId, stopId) {
    const trip = this.tripById(householdId, tripId);
    if (!trip) return null;
    return this.db
      .prepare(
        `SELECT s.id, s.trip_id, s.name, s.kind, s.rating, s.amount_cents, s.note, s.lat, s.lng, s.visited_on,
                s.sort_order, s.created_by, s.created_at, s.updated_at, m.name AS created_by_name
         FROM trip_stops s
         JOIN members m ON m.id = s.created_by
         WHERE s.trip_id = ? AND s.id = ?`
      )
      .get(tripId, stopId);
  }

  nextSortOrder(tripId, visitedOn) {
    const row = this.db
      .prepare("SELECT MAX(sort_order) AS n FROM trip_stops WHERE trip_id = ? AND visited_on = ?")
      .get(tripId, visitedOn);
    return (row?.n == null ? -1 : row.n) + 1;
  }

  addStop(householdId, memberId, tripId, fields, now = Date.now()) {
    const trip = this.tripById(householdId, tripId);
    if (!trip) return null;
    if (trip.ended_at != null) return { error: "ended" };
    const name = String(fields.name || "").trim().slice(0, 80);
    if (!name) return { error: "name" };
    if (!TRIP_KINDS.includes(fields.kind)) return { error: "kind" };
    const rating = fields.rating == null ? null : fields.rating;
    if (rating != null && (!Number.isInteger(rating) || rating < 1 || rating > 5)) return { error: "rating" };
    const amountCents = fields.amountCents == null ? null : fields.amountCents;
    if (amountCents != null && (!Number.isInteger(amountCents) || amountCents < 1)) return { error: "amount" };
    const note = fields.note == null || String(fields.note).trim() === "" ? null : String(fields.note).trim().slice(0, 400);
    const visitedOn = fields.visitedOn;
    const sortOrder = this.nextSortOrder(tripId, visitedOn);
    const id = Number(
      this.db
        .prepare(
          `INSERT INTO trip_stops(trip_id, name, kind, rating, amount_cents, note, lat, lng, visited_on, sort_order, created_by, created_at, updated_at)
           VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)`
        )
        .run(
          tripId,
          name,
          fields.kind,
          rating,
          amountCents,
          note,
          fields.lat ?? null,
          fields.lng ?? null,
          visitedOn,
          sortOrder,
          memberId,
          now,
          now
        ).lastInsertRowid
    );
    return this.getStop(householdId, tripId, id);
  }

  updateStop(householdId, tripId, stopId, fields, now = Date.now()) {
    const existing = this.getStop(householdId, tripId, stopId);
    if (!existing) return null;
    const name = fields.name != null ? String(fields.name).trim().slice(0, 80) : existing.name;
    if (!name) return { error: "name" };
    const kind = fields.kind != null ? fields.kind : existing.kind;
    if (!TRIP_KINDS.includes(kind)) return { error: "kind" };
    let rating = existing.rating;
    if (Object.prototype.hasOwnProperty.call(fields, "rating")) {
      rating = fields.rating == null ? null : fields.rating;
      if (rating != null && (!Number.isInteger(rating) || rating < 1 || rating > 5)) return { error: "rating" };
    }
    let amountCents = existing.amount_cents;
    if (Object.prototype.hasOwnProperty.call(fields, "amountCents")) {
      amountCents = fields.amountCents == null ? null : fields.amountCents;
      if (amountCents != null && (!Number.isInteger(amountCents) || amountCents < 1)) return { error: "amount" };
    }
    let note = existing.note;
    if (Object.prototype.hasOwnProperty.call(fields, "note")) {
      note = fields.note == null || String(fields.note).trim() === "" ? null : String(fields.note).trim().slice(0, 400);
    }
    const visitedOn = fields.visitedOn != null ? fields.visitedOn : existing.visited_on;
    let sortOrder = existing.sort_order;
    if (visitedOn !== existing.visited_on) {
      sortOrder = this.nextSortOrder(tripId, visitedOn);
    }
    this.db
      .prepare(
        `UPDATE trip_stops
         SET name = ?, kind = ?, rating = ?, amount_cents = ?, note = ?, lat = ?, lng = ?, visited_on = ?, sort_order = ?, updated_at = ?
         WHERE id = ? AND trip_id = ?`
      )
      .run(
        name,
        kind,
        rating,
        amountCents,
        note,
        fields.lat !== undefined ? fields.lat : existing.lat,
        fields.lng !== undefined ? fields.lng : existing.lng,
        visitedOn,
        sortOrder,
        now,
        stopId,
        tripId
      );
    return this.getStop(householdId, tripId, stopId);
  }

  deleteStop(householdId, tripId, stopId) {
    const existing = this.getStop(householdId, tripId, stopId);
    if (!existing) return null;
    const photos = this.listStopPhotos(stopId);
    this.db.prepare("DELETE FROM trip_stops WHERE id = ? AND trip_id = ?").run(stopId, tripId);
    for (const photo of photos) this.deletePhoto(photo.filename);
    return { ok: true };
  }

  listStopPhotos(stopId) {
    return this.db
      .prepare(
        `SELECT id, stop_id, filename, sort_order, created_by, created_at
         FROM trip_stop_photos WHERE stop_id = ? ORDER BY sort_order ASC, id ASC`
      )
      .all(stopId);
  }

  listStopPhotosForTrip(tripId) {
    return this.db
      .prepare(
        `SELECT p.id, p.stop_id, p.filename, p.sort_order, p.created_by, p.created_at
         FROM trip_stop_photos p
         JOIN trip_stops s ON s.id = p.stop_id
         WHERE s.trip_id = ?
         ORDER BY p.stop_id ASC, p.sort_order ASC, p.id ASC`
      )
      .all(tripId);
  }

  addStopPhoto(householdId, memberId, tripId, stopId, filename, now = Date.now()) {
    const trip = this.tripById(householdId, tripId);
    if (!trip) return null;
    const stop = this.getStop(householdId, tripId, stopId);
    if (!stop) return null;
    const existing = this.listStopPhotos(stopId);
    if (existing.length >= TRIP_STOP_PHOTO_MAX) return { error: "full" };
    const sortOrder = existing.length === 0 ? 0 : existing[existing.length - 1].sort_order + 1;
    this.db
      .prepare(
        `INSERT INTO trip_stop_photos(stop_id, filename, sort_order, created_by, created_at)
         VALUES (?,?,?,?,?)`
      )
      .run(stopId, filename, sortOrder, memberId, now);
    return this.getStop(householdId, tripId, stopId);
  }

  deleteStopPhoto(householdId, tripId, stopId, photoId) {
    const trip = this.tripById(householdId, tripId);
    if (!trip) return null;
    const stop = this.getStop(householdId, tripId, stopId);
    if (!stop) return null;
    const photo = this.db
      .prepare("SELECT id, filename FROM trip_stop_photos WHERE id = ? AND stop_id = ?")
      .get(photoId, stopId);
    if (!photo) return { error: "photo" };
    this.db.prepare("DELETE FROM trip_stop_photos WHERE id = ? AND stop_id = ?").run(photoId, stopId);
    this.deletePhoto(photo.filename);
    return this.getStop(householdId, tripId, stopId);
  }

  reorderStops(householdId, tripId, orderedIds) {
    const trip = this.tripById(householdId, tripId);
    if (!trip) return null;
    const ids = orderedIds.map(Number).filter((id) => Number.isSafeInteger(id) && id > 0);
    if (!ids.length) return { error: "order" };
    const existing = this.listStops(tripId);
    if (ids.length !== existing.length || ids.some((id) => !existing.some((stop) => Number(stop.id) === id))) {
      return { error: "order" };
    }
    this.withTransaction(() => {
      ids.forEach((id, index) => {
        this.db.prepare("UPDATE trip_stops SET sort_order = ? WHERE id = ? AND trip_id = ?").run(index, id, tripId);
      });
    });
    return this.listStops(tripId);
  }

  /** 经期记录和设置按成员隔离。已有库只补表，不动其他数据。 */
  migrateCycles() {
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS cycle_records (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        member_id INTEGER NOT NULL REFERENCES members(id) ON DELETE CASCADE,
        start_date TEXT NOT NULL,
        end_date TEXT,
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL,
        UNIQUE (member_id, start_date)
      );
      CREATE TABLE IF NOT EXISTS cycle_settings (
        member_id INTEGER PRIMARY KEY REFERENCES members(id) ON DELETE CASCADE,
        reference_cycle_days INTEGER,
        period_days INTEGER NOT NULL DEFAULT 5,
        remind_enabled INTEGER NOT NULL DEFAULT 1,
        remind_days INTEGER NOT NULL DEFAULT 2
      );
    `);
  }

  /** 头疼按天记：一天一条；头疼和止疼药颗数互不依赖，备注两个人可见。 */
  migrateHeadaches() {
    this.db.exec(`
      CREATE TABLE IF NOT EXISTS headache_days (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        member_id INTEGER NOT NULL REFERENCES members(id) ON DELETE CASCADE,
        date TEXT NOT NULL,
        headache INTEGER NOT NULL DEFAULT 0,
        painkillers INTEGER NOT NULL DEFAULT 0,
        note TEXT,
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL,
        UNIQUE (member_id, date)
      );
      CREATE INDEX IF NOT EXISTS idx_headache_days_member_date
        ON headache_days(member_id, date);
    `);
  }

  /** 家庭桌面组件：一张共享照片 + 一句说明 + 文案颜色，存在 photos 目录。 */
  migrateWidget() {
    const columns = this.db.prepare("PRAGMA table_info(households)").all().map((c) => c.name);
    if (!columns.includes("widget_image_file")) {
      this.db.exec("ALTER TABLE households ADD COLUMN widget_image_file TEXT");
      this.db.exec("ALTER TABLE households ADD COLUMN widget_caption TEXT");
      this.db.exec("ALTER TABLE households ADD COLUMN widget_updated_by INTEGER");
      this.db.exec("ALTER TABLE households ADD COLUMN widget_updated_at INTEGER");
    }
    if (!columns.includes("widget_caption_color")) {
      this.db.exec("ALTER TABLE households ADD COLUMN widget_caption_color TEXT");
    }
  }

  getWidget(householdId) {
    const row = this.db
      .prepare(
        `SELECT h.widget_image_file AS image_file, h.widget_caption AS caption,
                h.widget_caption_color AS caption_color,
                h.widget_updated_at AS updated_at, m.name AS updated_by
         FROM households h
         LEFT JOIN members m ON m.id = h.widget_updated_by
         WHERE h.id = ?`
      )
      .get(householdId);
    return {
      imageFile: row?.image_file || null,
      caption: row?.caption || "",
      captionColor: normalizeWidgetCaptionColor(row?.caption_color) || DEFAULT_WIDGET_CAPTION_COLOR,
      updatedBy: row?.updated_by || null,
      updatedAt: row?.updated_at || null,
    };
  }

  setWidget(householdId, memberId, fields = {}) {
    const row = this.db
      .prepare("SELECT widget_image_file, widget_caption, widget_caption_color FROM households WHERE id = ?")
      .get(householdId);
    const imageFile = fields.imageFile !== undefined ? fields.imageFile : row?.widget_image_file || null;
    const caption =
      fields.caption !== undefined
        ? String(fields.caption).trim().slice(0, MAX_WIDGET_CAPTION)
        : row?.widget_caption || "";
    const captionColor =
      fields.captionColor !== undefined
        ? normalizeWidgetCaptionColor(fields.captionColor) || DEFAULT_WIDGET_CAPTION_COLOR
        : normalizeWidgetCaptionColor(row?.widget_caption_color) || DEFAULT_WIDGET_CAPTION_COLOR;
    if (fields.imageFile !== undefined && row?.widget_image_file && row.widget_image_file !== fields.imageFile) {
      this.deletePhoto(row.widget_image_file);
    }
    this.db
      .prepare(
        `UPDATE households
         SET widget_image_file = ?, widget_caption = ?, widget_caption_color = ?,
             widget_updated_by = ?, widget_updated_at = ?
         WHERE id = ?`
      )
      .run(imageFile, caption, captionColor, memberId, Date.now(), householdId);
    return this.getWidget(householdId);
  }

  /** 成员头像：预设 id 和/或相册上传文件（复用 photos 目录）。 */
  migrateAvatars() {
    const columns = this.db.prepare("PRAGMA table_info(members)").all().map((c) => c.name);
    if (columns.includes("avatar_preset")) return;
    this.db.exec("ALTER TABLE members ADD COLUMN avatar_preset TEXT");
    this.db.exec("ALTER TABLE members ADD COLUMN avatar_file TEXT");
    const houses = this.db.prepare("SELECT DISTINCT household_id FROM members").all();
    for (const { household_id } of houses) {
      const members = this.db.prepare("SELECT id FROM members WHERE household_id = ? ORDER BY id").all(household_id);
      members.forEach((member, index) => {
        this.db
          .prepare("UPDATE members SET avatar_preset = ? WHERE id = ?")
          .run(index === 1 ? "mascot_dog" : "mascot_cat", member.id);
      });
    }
  }

  withTransaction(work) {
    this.db.exec("BEGIN");
    try {
      const result = work();
      this.db.exec("COMMIT");
      return result;
    } catch (error) {
      this.db.exec("ROLLBACK");
      throw error;
    }
  }

  createHousehold(name) {
    const token = crypto.randomBytes(16).toString("hex");
    this.withTransaction(() => {
      let householdId;
      for (let attempt = 0; attempt < 8; attempt++) {
        const code = String(crypto.randomInt(0, 1_000_000)).padStart(6, "0");
        try {
          householdId = this.db.prepare("INSERT INTO households(code) VALUES (?)").run(code).lastInsertRowid;
          break;
        } catch (error) {
          if (String(error.message).includes("UNIQUE") && attempt < 7) continue;
          throw error;
        }
      }
      this.insertMember(householdId, token, name, "mascot_cat");
    });
    return this.sessionPayload(token);
  }

  /**
   * 用家庭码加入。
   * 成功返回 session；找不到码返回 null。
   * 人满且没指定 memberId 时返回 { householdFull: true, members }，不新建第三人。
   * 指定 memberId 则进入该成员身份（沿用其 token）。memberId 不属于这个家庭时返回 { error: "bad_member" }。
   */
  joinHousehold(code, name, memberId = null) {
    const house = this.db.prepare("SELECT * FROM households WHERE code = ?").get(String(code).trim());
    if (!house) return null;
    if (memberId != null) {
      const member = this.db
        .prepare("SELECT token FROM members WHERE id = ? AND household_id = ?")
        .get(memberId, house.id);
      if (!member) return { error: "bad_member" };
      return this.sessionPayload(member.token);
    }
    return this.withTransaction(() => {
      const members = this.membersForHousehold(house.id);
      const trimmed = String(name || "").trim();
      const sameName = trimmed
        ? this.db.prepare("SELECT token FROM members WHERE household_id = ? AND name = ?").get(house.id, trimmed)
        : null;
      if (sameName) return this.sessionPayload(sameName.token);
      if (members.length >= MAX_HOUSEHOLD_MEMBERS) {
        return { householdFull: true, members };
      }
      const token = crypto.randomBytes(16).toString("hex");
      const preset = members.length === 1 ? "mascot_dog" : "mascot_cat";
      try {
        this.insertMember(house.id, token, name, preset);
      } catch (error) {
        if (error.code === "household_full") {
          return { householdFull: true, members: this.membersForHousehold(house.id) };
        }
        throw error;
      }
      return this.sessionPayload(token);
    });
  }

  insertMember(householdId, token, name, preset) {
    const existing = this.db.prepare("SELECT COUNT(*) AS n FROM members WHERE household_id = ?").get(householdId).n;
    if (existing >= MAX_HOUSEHOLD_MEMBERS) {
      const error = new Error("household_full");
      error.code = "household_full";
      throw error;
    }
    this.db
      .prepare("INSERT INTO members(household_id, token, name, avatar_preset) VALUES (?,?,?,?)")
      .run(householdId, token, name, preset);
  }

  /** 退出只让这台手机登出。成员、经期、头像都留在服务器，用家庭码还能回这个身份。 */
  leaveHousehold(_memberId) {}

  listCycles(memberId) {
    return this.db
      .prepare(
        `SELECT id, member_id, start_date, end_date, created_at, updated_at
         FROM cycle_records WHERE member_id = ? ORDER BY start_date DESC, id DESC`
      )
      .all(memberId);
  }

  getCycle(memberId, cycleId) {
    return this.db
      .prepare(
        `SELECT id, member_id, start_date, end_date, created_at, updated_at
         FROM cycle_records WHERE member_id = ? AND id = ?`
      )
      .get(memberId, cycleId);
  }

  /** 成功返回行；同一成员开始日重复返回 { error: "duplicate" }。 */
  createCycle(memberId, start, end, now = Date.now()) {
    try {
      const id = Number(
        this.db
          .prepare(
            `INSERT INTO cycle_records(member_id, start_date, end_date, created_at, updated_at)
             VALUES (?,?,?,?,?)`
          )
          .run(memberId, start, end, now, now).lastInsertRowid
      );
      return this.getCycle(memberId, id);
    } catch (error) {
      if (String(error.message).includes("UNIQUE")) return { error: "duplicate" };
      throw error;
    }
  }

  /** 找不到该成员的记录返回 null；开始日撞车返回 { error: "duplicate" }。 */
  updateCycle(memberId, cycleId, start, end, now = Date.now()) {
    const existing = this.getCycle(memberId, cycleId);
    if (!existing) return null;
    try {
      this.db
        .prepare(
          `UPDATE cycle_records SET start_date = ?, end_date = ?, updated_at = ? WHERE member_id = ? AND id = ?`
        )
        .run(start, end, now, memberId, cycleId);
      return this.getCycle(memberId, cycleId);
    } catch (error) {
      if (String(error.message).includes("UNIQUE")) return { error: "duplicate" };
      throw error;
    }
  }

  getCycleSettings(memberId) {
    const row = this.db
      .prepare(
        `SELECT reference_cycle_days, period_days, remind_enabled, remind_days
         FROM cycle_settings WHERE member_id = ?`
      )
      .get(memberId);
    return (
      row || {
        reference_cycle_days: null,
        period_days: 5,
        remind_enabled: 1,
        remind_days: 2,
      }
    );
  }

  patchCycleSettings(memberId, fields) {
    const current = this.getCycleSettings(memberId);
    const reference = Object.prototype.hasOwnProperty.call(fields, "reference_cycle_days")
      ? fields.reference_cycle_days
      : current.reference_cycle_days;
    const period = Object.prototype.hasOwnProperty.call(fields, "period_days") ? fields.period_days : current.period_days;
    const remindEnabled = Object.prototype.hasOwnProperty.call(fields, "remind_enabled")
      ? fields.remind_enabled
      : current.remind_enabled;
    const remindDays = Object.prototype.hasOwnProperty.call(fields, "remind_days") ? fields.remind_days : current.remind_days;
    this.db
      .prepare(
        `INSERT INTO cycle_settings(member_id, reference_cycle_days, period_days, remind_enabled, remind_days)
         VALUES (?,?,?,?,?)
         ON CONFLICT(member_id) DO UPDATE SET
           reference_cycle_days = excluded.reference_cycle_days,
           period_days = excluded.period_days,
           remind_enabled = excluded.remind_enabled,
           remind_days = excluded.remind_days`
      )
      .run(memberId, reference, period, remindEnabled ? 1 : 0, remindDays);
    return this.getCycleSettings(memberId);
  }

  listHeadacheDays(memberId) {
    return this.db
      .prepare(
        `SELECT id, member_id, date, headache, painkillers, note, created_at, updated_at
         FROM headache_days WHERE member_id = ? ORDER BY date DESC, id DESC`
      )
      .all(memberId);
  }

  getHeadacheDay(memberId, date) {
    return this.db
      .prepare(
        `SELECT id, member_id, date, headache, painkillers, note, created_at, updated_at
         FROM headache_days WHERE member_id = ? AND date = ?`
      )
      .get(memberId, date);
  }

  /**
   * 按日期 upsert。传进来的字段已经由 server 校验过。
   * 更新后既没头疼也没吃药就删掉这一行；备注跟着消失，避免留下没意义的空记录。
   */
  upsertHeadacheDay(memberId, date, fields = {}, now = Date.now()) {
    const existing = this.getHeadacheDay(memberId, date);
    const headache =
      fields.headache !== undefined ? (fields.headache ? 1 : 0) : existing?.headache ?? 0;
    const painkillers =
      fields.painkillers !== undefined ? fields.painkillers : existing?.painkillers ?? 0;
    const note = fields.note !== undefined ? fields.note : existing?.note ?? null;
    if (!headache && !painkillers) {
      if (existing) {
        this.db.prepare("DELETE FROM headache_days WHERE member_id = ? AND date = ?").run(memberId, date);
      }
      return null;
    }
    if (existing) {
      this.db
        .prepare(
          `UPDATE headache_days SET headache = ?, painkillers = ?, note = ?, updated_at = ?
           WHERE member_id = ? AND date = ?`
        )
        .run(headache, painkillers, note, now, memberId, date);
    } else {
      this.db
        .prepare(
          `INSERT INTO headache_days(member_id, date, headache, painkillers, note, created_at, updated_at)
           VALUES (?,?,?,?,?,?,?)`
        )
        .run(memberId, date, headache, painkillers, note, now, now);
    }
    return this.getHeadacheDay(memberId, date);
  }

  deleteHeadacheDay(memberId, date) {
    const result = this.db
      .prepare("DELETE FROM headache_days WHERE member_id = ? AND date = ?")
      .run(memberId, date);
    return result.changes > 0;
  }

  membersForHousehold(householdId) {
    return this.db
      .prepare("SELECT id, name, avatar_preset, avatar_file FROM members WHERE household_id = ? ORDER BY id")
      .all(householdId)
      .map((member) => ({
        id: member.id,
        name: member.name,
        avatarPreset: member.avatar_preset || null,
        avatarFile: member.avatar_file || null,
      }));
  }

  memberByToken(token) {
    return this.db
      .prepare(
        `SELECT m.*, h.code
         FROM members m JOIN households h ON h.id = m.household_id
         WHERE m.token = ?`
      )
      .get(token);
  }

  /** 同家庭的另一个成员；找不到（或不属于这个家庭）返回 undefined。 */
  memberInHousehold(householdId, memberId) {
    return this.db
      .prepare("SELECT * FROM members WHERE id = ? AND household_id = ?")
      .get(memberId, householdId);
  }

  sessionPayload(token) {
    const row = this.memberByToken(token);
    return {
      token,
      memberId: row.id,
      householdCode: row.code,
      name: row.name,
      members: this.membersForHousehold(row.household_id),
    };
  }

  updateName(memberId, name) {
    this.db.prepare("UPDATE members SET name = ? WHERE id = ?").run(name, memberId);
  }

  knownAvatarPreset(id) {
    return AVATAR_PRESETS.includes(id);
  }

  setAvatarPreset(memberId, preset) {
    const row = this.db.prepare("SELECT avatar_file FROM members WHERE id = ?").get(memberId);
    if (row?.avatar_file) this.deletePhoto(row.avatar_file);
    this.db.prepare("UPDATE members SET avatar_preset = ?, avatar_file = NULL WHERE id = ?").run(preset, memberId);
  }

  setAvatarFile(memberId, filename) {
    const row = this.db.prepare("SELECT avatar_file FROM members WHERE id = ?").get(memberId);
    if (row?.avatar_file && row.avatar_file !== filename) this.deletePhoto(row.avatar_file);
    this.db.prepare("UPDATE members SET avatar_preset = NULL, avatar_file = ? WHERE id = ?").run(filename, memberId);
  }

  deletePhoto(filename) {
    const filePath = this.photoPath(filename);
    if (filePath) fs.unlinkSync(filePath);
  }

  savePhoto(buffer, suffix = ".jpg") {
    const filename = crypto.randomBytes(16).toString("hex") + suffix;
    fs.writeFileSync(path.join(this.photos, filename), buffer);
    return filename;
  }

  photoPath(filename) {
    const photosRoot = path.resolve(this.photos);
    const resolved = path.resolve(this.photos, path.basename(filename));
    if (resolved !== photosRoot && !resolved.startsWith(photosRoot + path.sep)) return null;
    return fs.existsSync(resolved) ? resolved : null;
  }
}

/** 暂时只支持两个人。加人必须走 joinHousehold，满员时选已有身份，不能建第三人。 */
const MAX_HOUSEHOLD_MEMBERS = 2;

const AVATAR_PRESETS = [
  "mascot_cat",
  "mascot_dog",
  "kitten",
  "corgi",
  "bunny",
  "panda",
  "duckling",
  "redpanda",
  "penguin",
  "hedgehog",
  "pup",
];

const MAX_WIDGET_CAPTION = 40;
const DEFAULT_WIDGET_CAPTION_COLOR = "#FFFFFF";
const MAX_PAINKILLERS_PER_DAY = 20;
const MAX_HEADACHE_NOTE = 200;
const TRIP_KINDS = ["住宿", "美食", "风景", "博物馆", "杂物店"];
const TRIP_STOP_PHOTO_MAX = 6;

/** 12 字节随机数转 base64url 正好 16 个字符，96 bit，猜不出来。 */
const SHARE_TOKEN = /^[A-Za-z0-9_-]{16}$/;

function newShareToken() {
  return crypto.randomBytes(12).toString("base64url");
}

function normalizeWidgetCaptionColor(value) {
  if (value == null || String(value).trim() === "") return DEFAULT_WIDGET_CAPTION_COLOR;
  const hex = String(value).trim().replace(/^#/, "");
  if (/^[0-9a-fA-F]{3}$/.test(hex)) {
    return `#${hex
      .split("")
      .map((digit) => digit + digit)
      .join("")
      .toUpperCase()}`;
  }
  if (/^[0-9a-fA-F]{6}$/.test(hex)) return `#${hex.toUpperCase()}`;
  return null;
}

module.exports = {
  Store,
  AVATAR_PRESETS,
  MAX_HOUSEHOLD_MEMBERS,
  MAX_WIDGET_CAPTION,
  DEFAULT_WIDGET_CAPTION_COLOR,
  MAX_PAINKILLERS_PER_DAY,
  MAX_HEADACHE_NOTE,
  TRIP_KINDS,
  TRIP_STOP_PHOTO_MAX,
  normalizeWidgetCaptionColor,
};
