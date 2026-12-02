const { test } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("fs");
const http = require("node:http");
const os = require("os");
const path = require("path");

const dataRoot = fs.mkdtempSync(path.join(os.tmpdir(), "save-money-sharing-api-"));
process.env.SAVE_MONEY_DATA = dataRoot;
const { app } = require("./server");

test("household members can read each other's health data but only write their own", async () => {
  await withServer(async ({ base }) => {
    const alice = await json(base, "POST", "/api/households", { name: "Alice" });
    const bob = await json(base, "POST", "/api/households/join", {
      name: "Bob",
      code: alice.householdCode,
    });
    const carol = await json(base, "POST", "/api/households", { name: "Carol" });
    const dave = await json(base, "POST", "/api/households/join", {
      name: "Dave",
      code: carol.householdCode,
    });

    // 新 App 用 features 判断后端能力；老 App 会忽略这个字段。
    assert.deepEqual(alice.features, { healthSharing: true, headacheLog: true, tripShare: true });
    assert.deepEqual(bob.features, { healthSharing: true, headacheLog: true, tripShare: true });
    const session = await json(base, "GET", "/api/session", null, alice.token);
    assert.deepEqual(session.features, { healthSharing: true, headacheLog: true, tripShare: true });

    const cycle = await json(
      base,
      "POST",
      "/api/cycles",
      { start: "2026-09-18", end: "2026-09-22" },
      alice.token
    );
    await json(
      base,
      "PATCH",
      "/api/cycle-settings",
      { referenceCycleDays: 30, periodDays: 6 },
      alice.token
    );

    // 同一个家庭的成员可以读对方的经期和设置。
    const bobReadsCycles = await json(
      base,
      "GET",
      `/api/cycles?memberId=${alice.memberId}`,
      null,
      bob.token
    );
    assert.equal(bobReadsCycles.length, 1);
    assert.equal(bobReadsCycles[0].start, "2026-09-18");
    const bobReadsSettings = await json(
      base,
      "GET",
      `/api/cycle-settings?memberId=${alice.memberId}`,
      null,
      bob.token
    );
    assert.equal(bobReadsSettings.referenceCycleDays, 30);
    assert.equal(bobReadsSettings.periodDays, 6);

    // 别的家庭、或不是数字的成员 id，都当找不到处理。
    for (const [token, memberId] of [
      [carol.token, alice.memberId],
      [dave.token, alice.memberId],
      [bob.token, carol.memberId],
    ]) {
      for (const pathname of [
        `/api/cycles?memberId=${memberId}`,
        `/api/cycle-settings?memberId=${memberId}`,
        `/api/headache-days?memberId=${memberId}`,
      ]) {
        const res = await fetch(`${base}${pathname}`, {
          headers: { Authorization: `Bearer ${token}` },
        });
        assert.equal(res.status, 404, pathname);
      }
    }
    const badId = await fetch(`${base}/api/cycles?memberId=abc`, {
      headers: { Authorization: `Bearer ${bob.token}` },
    });
    assert.equal(badId.status, 404);

    // 写仍然只作用于本人：Bob 改 Alice 的经期记录会 404。
    const stolen = await fetch(`${base}/api/cycles/${cycle.id}`, {
      method: "PATCH",
      headers: { Authorization: `Bearer ${bob.token}`, "Content-Type": "application/json" },
      body: JSON.stringify({ start: "2026-09-01", end: "2026-09-02" }),
    });
    assert.equal(stolen.status, 404);
    const aliceCycles = await json(base, "GET", "/api/cycles", null, alice.token);
    assert.equal(aliceCycles[0].start, "2026-09-18");

    // 头疼：Alice 记的 Bob 能看；Bob 写只落到 Bob 自己身上。
    await json(
      base,
      "PUT",
      "/api/headache-days/2026-12-02",
      { headache: true, painkillers: 2, note: "Alice 的记录" },
      alice.token
    );
    const bobSees = await json(
      base,
      "GET",
      `/api/headache-days?memberId=${alice.memberId}`,
      null,
      bob.token
    );
    assert.equal(bobSees.length, 1);
    assert.equal(bobSees[0].note, "Alice 的记录");

    await json(
      base,
      "PUT",
      "/api/headache-days/2026-12-02",
      { headache: true, painkillers: 1, note: "Bob 自己的" },
      bob.token
    );
    const aliceAfterBob = await json(base, "GET", "/api/headache-days", null, alice.token);
    assert.equal(aliceAfterBob.length, 1);
    assert.equal(aliceAfterBob[0].painkillers, 2);
    assert.equal(aliceAfterBob[0].note, "Alice 的记录");
    const bobOwn = await json(base, "GET", "/api/headache-days", null, bob.token);
    assert.equal(bobOwn.length, 1);
    assert.equal(bobOwn[0].note, "Bob 自己的");

    // Bob 删同一天只删自己的，Alice 的还在。
    await json(base, "DELETE", "/api/headache-days/2026-12-02", null, bob.token);
    assert.equal((await json(base, "GET", "/api/headache-days", null, bob.token)).length, 0);
    assert.equal((await json(base, "GET", "/api/headache-days", null, alice.token)).length, 1);

    // 老客户端不传 memberId 时行为不变，只看到自己。
    const bobOwnCycles = await json(base, "GET", "/api/cycles", null, bob.token);
    assert.deepEqual(bobOwnCycles, []);
    const bobOwnHeadaches = await json(base, "GET", "/api/headache-days", null, bob.token);
    assert.deepEqual(bobOwnHeadaches, []);
  });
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
