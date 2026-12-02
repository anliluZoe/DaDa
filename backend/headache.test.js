const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("fs");
const http = require("node:http");
const os = require("os");
const path = require("path");
const { DatabaseSync } = require("node:sqlite");

const dataRoot = fs.mkdtempSync(path.join(os.tmpdir(), "save-money-headache-api-"));
process.env.SAVE_MONEY_DATA = dataRoot;
const { app } = require("./server");
const { Store } = require("./store");

test("headache days are per member, upsert, clear and validate", async () => {
  await withServer(async ({ base }) => {
    const anon = await fetch(`${base}/api/headache-days`);
    assert.equal(anon.status, 401);

    const alice = await json(base, "POST", "/api/households", { name: "Alice" });
    const bob = await json(base, "POST", "/api/households/join", {
      name: "Bob",
      code: alice.householdCode,
    });

    const created = await json(
      base,
      "PUT",
      "/api/headache-days/2026-12-02",
      { headache: true, painkillers: 1, note: "下午有点闷" },
      alice.token
    );
    assert.deepEqual(created, {
      date: "2026-12-02",
      headache: true,
      painkillers: 1,
      note: "下午有点闷",
    });

    const aliceList = await json(base, "GET", "/api/headache-days", null, alice.token);
    assert.equal(aliceList.length, 1);
    assert.equal(aliceList[0].date, "2026-12-02");

    const bobList = await json(base, "GET", "/api/headache-days", null, bob.token);
    assert.deepEqual(bobList, []);

    // Bob 记同一天不会改到 Alice 的记录。
    const bobSameDay = await json(
      base,
      "PUT",
      "/api/headache-days/2026-12-02",
      { headache: true, painkillers: 2 },
      bob.token
    );
    assert.equal(bobSameDay.painkillers, 2);
    const aliceStill = await json(base, "GET", "/api/headache-days", null, alice.token);
    assert.equal(aliceStill[0].note, "下午有点闷");

    // 只改颗数时，头疼和备注保留。
    const partial = await json(
      base,
      "PUT",
      "/api/headache-days/2026-12-02",
      { painkillers: 3 },
      alice.token
    );
    assert.equal(partial.headache, true);
    assert.equal(partial.painkillers, 3);
    assert.equal(partial.note, "下午有点闷");

    // 关掉头疼并把药归零 = 清空这一行。
    const cleared = await json(
      base,
      "PUT",
      "/api/headache-days/2026-12-02",
      { headache: false, painkillers: 0 },
      alice.token
    );
    assert.deepEqual(cleared, {
      date: "2026-12-02",
      headache: false,
      painkillers: 0,
      note: null,
    });
    assert.deepEqual(await json(base, "GET", "/api/headache-days", null, alice.token), []);

    // 只有备注、没有头疼也没有药，不落库。
    const noteOnly = await json(
      base,
      "PUT",
      "/api/headache-days/2026-12-03",
      { note: "今天状态不错" },
      alice.token
    );
    assert.deepEqual(noteOnly, {
      date: "2026-12-03",
      headache: false,
      painkillers: 0,
      note: null,
    });
    assert.deepEqual(await json(base, "GET", "/api/headache-days", null, alice.token), []);

    // 只吃药、不记头疼也能留一行。
    const pillsOnly = await json(
      base,
      "PUT",
      "/api/headache-days/2026-12-04",
      { headache: false, painkillers: 2 },
      alice.token
    );
    assert.equal(pillsOnly.headache, false);
    assert.equal(pillsOnly.painkillers, 2);

    // DELETE 幂等。
    for (let i = 0; i < 2; i++) {
      const removed = await json(base, "DELETE", "/api/headache-days/2026-12-04", null, alice.token);
      assert.deepEqual(removed, { ok: true });
    }
    assert.deepEqual(await json(base, "GET", "/api/headache-days", null, alice.token), []);

    const badRequests = [
      ["PUT", "/api/headache-days/2026-02-31", { headache: true }],
      ["PUT", "/api/headache-days/2026-12-02", { headache: "yes" }],
      ["PUT", "/api/headache-days/2026-12-02", { painkillers: -1 }],
      ["PUT", "/api/headache-days/2026-12-02", { painkillers: 21 }],
      ["PUT", "/api/headache-days/2026-12-02", { note: "x".repeat(201) }],
      ["PUT", "/api/headache-days/2026-12-02", {}],
      ["DELETE", "/api/headache-days/2026-13-01", null],
    ];
    for (const [method, pathname, body] of badRequests) {
      const res = await fetch(`${base}${pathname}`, {
        method,
        headers: { Authorization: `Bearer ${alice.token}`, "Content-Type": "application/json" },
        body: body == null ? undefined : JSON.stringify(body),
      });
      assert.equal(res.status, 400, `${method} ${pathname}`);
    }

    // 换行、前后空格会去掉，null 备注表示清空。
    const spaced = await json(
      base,
      "PUT",
      "/api/headache-days/2026-12-05",
      { headache: true, painkillers: 0, note: "  加班  " },
      alice.token
    );
    assert.equal(spaced.note, "加班");
    const blankNote = await json(
      base,
      "PUT",
      "/api/headache-days/2026-12-05",
      { note: "   " },
      alice.token
    );
    assert.equal(blankNote.note, null);
  });
});

test("opening an older database adds the headache table", () => {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), "headache-migrate-"));
  const db = new DatabaseSync(path.join(root, "save_money.db"));
  db.exec(`
    CREATE TABLE households (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      code TEXT UNIQUE NOT NULL
    );
    CREATE TABLE members (
      id INTEGER PRIMARY KEY AUTOINCREMENT,
      household_id INTEGER NOT NULL,
      token TEXT UNIQUE NOT NULL,
      name TEXT NOT NULL
    );
    INSERT INTO households(code) VALUES ('654321');
    INSERT INTO members(household_id, token, name) VALUES (1, 'tok-ada', 'Ada');
  `);
  db.close();

  const store = new Store(root);
  try {
    const tables = store.db
      .prepare("SELECT name FROM sqlite_master WHERE type = 'table'")
      .all()
      .map((row) => row.name);
    assert.ok(tables.includes("headache_days"));

    const ada = store.memberByToken("tok-ada");
    const day = store.upsertHeadacheDay(ada.id, "2026-12-02", {
      headache: true,
      painkillers: 2,
      note: "旧库",
    });
    assert.equal(day.date, "2026-12-02");
    assert.equal(store.listHeadacheDays(ada.id).length, 1);
    assert.equal(store.deleteHeadacheDay(ada.id, "2026-12-02"), true);
    assert.equal(store.listHeadacheDays(ada.id).length, 0);
  } finally {
    store.db.close();
    fs.rmSync(root, { recursive: true, force: true });
  }
});

test.after(() => {
  fs.rmSync(dataRoot, { recursive: true, force: true });
});

async function json(base, method, pathname, body, token) {
  const headers = { "Content-Type": "application/json" };
  if (token) headers.Authorization = `Bearer ${token}`;
  const res = await fetch(`${base}${pathname}`, {
    method,
    headers,
    body: body == null ? undefined : JSON.stringify(body),
  });
  const payload = await res.json();
  assert.equal(res.status, 200, JSON.stringify(payload));
  return payload;
}

function withServer(work) {
  const server = http.createServer(app);
  return new Promise((resolve, reject) => {
    server.listen(0, "127.0.0.1", async () => {
      const { port } = server.address();
      try {
        await work({ base: `http://127.0.0.1:${port}` });
        resolve();
      } catch (error) {
        reject(error);
      } finally {
        server.close();
      }
    });
  });
}
