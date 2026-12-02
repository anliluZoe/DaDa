const { test, after } = require("node:test");
const assert = require("node:assert/strict");
const fs = require("fs");
const http = require("node:http");
const os = require("os");
const path = require("path");

const dataRoot = fs.mkdtempSync(path.join(os.tmpdir(), "save-money-share-api-"));
process.env.SAVE_MONEY_DATA = dataRoot;
const { app } = require("./server");

test("a shared trip is readable by anyone with the link, and only by them", async () => {
  await withServer(async ({ base }) => {
    const ali = await json(base, "POST", "/api/households", { name: "阿离" });
    const trip = await json(base, "POST", "/api/trips", { name: "桂林阳朔" }, ali.token);

    const stop = await json(
      base,
      "POST",
      `/api/trips/${trip.id}/stops`,
      {
        name: "某某粉店",
        kind: "美食",
        rating: 5,
        amountCents: 3800,
        note: "汤很烫，先吹一吹",
        visitedOn: "2026-10-02",
        lat: 25.2735,
        lng: 110.2901,
      },
      ali.token
    );
    await uploadStopPhoto(base, ali.token, trip.id, stop.id, "fake-jpeg");
    await json(base, "POST", `/api/trips/${trip.id}/end`, {}, ali.token);

    // 还没有分享时，公开地址什么都不给。
    const before = await fetch(`${base}/api/shared/aaaaaaaaaaaaaaaa`);
    assert.equal(before.status, 404);

    const shared = await json(base, "POST", `/api/trips/${trip.id}/share`, {}, ali.token);
    assert.equal(shared.shared, true);
    assert.match(shared.token, /^[A-Za-z0-9_-]{16}$/);
    assert.equal(shared.url, `${base}/s/${shared.token}`);
    assert.equal(shared.showAmount, false);

    // 重复点分享不会换链接。
    const again = await json(base, "POST", `/api/trips/${trip.id}/share`, {}, ali.token);
    assert.equal(again.token, shared.token);

    // 状态查询能看到同一个链接。
    const status = await json(base, "GET", `/api/trips/${trip.id}/share`, null, ali.token);
    assert.equal(status.token, shared.token);

    const page = await fetch(`${base}/s/${shared.token}`);
    assert.equal(page.status, 200);
    assert.match(page.headers.get("content-type"), /text\/html/);
    assert.equal(page.headers.get("cache-control"), "no-store");
    const html = await page.text();
    assert.match(html, /桂林阳朔/);
    assert.match(html, /某某粉店/);
    assert.match(html, /汤很烫/);
    assert.match(html, /\/api\/files\/.+\.jpg/);
    // 默认不露花费，也不露登录令牌。
    assert.doesNotMatch(html, /¥/);
    assert.equal(html.includes(ali.token), false);

    // 数据接口给的是同一份内容。
    const payload = await json(base, "GET", `/api/shared/${shared.token}`);
    assert.equal(payload.trip.name, "桂林阳朔");
    assert.equal(payload.trip.active, false);
    assert.equal(payload.trip.householdId, undefined);
    assert.equal(payload.trip.createdBy, undefined);
    assert.equal(payload.stops.length, 1);
    assert.equal(payload.stops[0].name, "某某粉店");
    assert.equal(payload.stops[0].rating, 5);
    assert.equal(payload.stops[0].lat, 25.2735);
    assert.equal(payload.stops[0].photos.length, 1);
    assert.equal(payload.stops[0].amountCents, undefined);
    assert.equal(payload.stops[0].createdBy, undefined);
    assert.equal(payload.url, `${base}/s/${shared.token}`);

    // 打开「显示花费」之后，页面和接口才带上金额。
    const withAmount = await json(
      base,
      "PATCH",
      `/api/trips/${trip.id}/share`,
      { showAmount: true },
      ali.token
    );
    assert.equal(withAmount.showAmount, true);
    const htmlWithAmount = await (await fetch(`${base}/s/${shared.token}`)).text();
    assert.match(htmlWithAmount, /¥38/);
    const payloadWithAmount = await json(base, "GET", `/api/shared/${shared.token}`);
    assert.equal(payloadWithAmount.stops[0].amountCents, 3800);
    const badPatch = await fetch(`${base}/api/trips/${trip.id}/share`, {
      method: "PATCH",
      headers: { Authorization: `Bearer ${ali.token}`, "Content-Type": "application/json" },
      body: JSON.stringify({ showAmount: "yes" }),
    });
    assert.equal(badPatch.status, 400);

    // 关掉分享，旧链接立刻失效。
    const revoked = await json(base, "DELETE", `/api/trips/${trip.id}/share`, null, ali.token);
    assert.equal(revoked.shared, false);
    assert.equal((await fetch(`${base}/s/${shared.token}`)).status, 404);
    assert.equal((await fetch(`${base}/api/shared/${shared.token}`)).status, 404);

    // 再分享一次会换新 token，旧的那条不会自己活过来。
    const fresh = await json(base, "POST", `/api/trips/${trip.id}/share`, {}, ali.token);
    assert.notEqual(fresh.token, shared.token);
    assert.equal((await fetch(`${base}/s/${fresh.token}`)).status, 200);
    assert.equal((await fetch(`${base}/s/${shared.token}`)).status, 404);
  });
});

test("sharing a trip is scoped to the household", async () => {
  await withServer(async ({ base }) => {
    const me = await json(base, "POST", "/api/households", { name: "我" });
    const partner = await json(base, "POST", "/api/households/join", {
      name: "TA",
      code: me.householdCode,
    });
    const stranger = await json(base, "POST", "/api/households", { name: "别人" });
    const trip = await json(base, "POST", "/api/trips", { name: "青海湖" }, me.token);

    // 陌生人不能创建、查看、修改或关闭这条分享。
    for (const method of ["GET", "POST", "DELETE"]) {
      const res = await fetch(`${base}/api/trips/${trip.id}/share`, {
        method,
        headers: { Authorization: `Bearer ${stranger.token}`, "Content-Type": "application/json" },
        body: method === "GET" || method === "DELETE" ? undefined : "{}",
      });
      assert.equal(res.status, 404, method);
    }

    // 同一个人家里的另一个人可以分享（旅程是整个家庭的）。
    const shared = await json(base, "POST", `/api/trips/${trip.id}/share`, {}, partner.token);
    assert.equal(shared.shared, true);
    const seen = await json(base, "GET", `/api/trips/${trip.id}/share`, null, me.token);
    assert.equal(seen.token, shared.token);

    // 不存在、或被删掉的旅程都按 404 处理。
    const missing = await fetch(`${base}/api/trips/9999/share`, {
      method: "POST",
      headers: { Authorization: `Bearer ${me.token}`, "Content-Type": "application/json" },
      body: "{}",
    });
    assert.equal(missing.status, 404);
    const wrongShape = await fetch(`${base}/api/trips/abc/share`, {
      method: "POST",
      headers: { Authorization: `Bearer ${me.token}`, "Content-Type": "application/json" },
      body: "{}",
    });
    assert.equal(wrongShape.status, 404);

    // 没登录不能动分享接口，但公开页照旧不需要登录。
    assert.equal((await fetch(`${base}/api/trips/${trip.id}/share`)).status, 401);
    assert.equal((await fetch(`${base}/s/${shared.token}`)).status, 200);
  });
});

test("share page escapes stop text and survives bad tokens", async () => {
  await withServer(async ({ base }) => {
    const owner = await json(base, "POST", "/api/households", { name: "小满" });
    const trip = await json(base, "POST", "/api/trips", { name: "<b>标题</b>" }, owner.token);
    await json(
      base,
      "POST",
      `/api/trips/${trip.id}/stops`,
      {
        name: '<img src=x onerror="alert(1)">',
        kind: "风景",
        note: "5 < 6 & 7 > 3",
        visitedOn: "2026-10-02",
      },
      owner.token
    );

    const shared = await json(base, "POST", `/api/trips/${trip.id}/share`, {}, owner.token);
    const html = await (await fetch(`${base}/s/${shared.token}`)).text();

    assert.match(html, /&lt;b&gt;标题&lt;\/b&gt;/);
    assert.doesNotMatch(html, /<b>标题<\/b>/);
    assert.match(html, /&lt;img src=x/);
    assert.doesNotMatch(html, /<img src=x/);
    assert.match(html, /5 &lt; 6 &amp; 7 &gt; 3/);

    // 没有坐标的旅程不出地图，但页面照常打开。
    assert.doesNotMatch(html, /id="map"/);

    for (const token of ["aaaaaaaaaaaaaaaa", "short", "!!!!", "a".repeat(64)]) {
      assert.equal((await fetch(`${base}/s/${token}`)).status, 404, token);
      assert.equal((await fetch(`${base}/api/shared/${token}`)).status, 404, token);
    }

    // 公开页在没有站的时候也能打开。
    await json(base, "POST", `/api/trips/${trip.id}/end`, {}, owner.token);
    const empty = await json(base, "POST", "/api/trips", { name: "空旅程" }, owner.token);
    const emptyShare = await json(base, "POST", `/api/trips/${empty.id}/share`, {}, owner.token);
    const emptyHtml = await (await fetch(`${base}/s/${emptyShare.token}`)).text();
    assert.match(emptyHtml, /还没有记下具体的站/);
  });
});

test("a trip can be shared while it is still going on", async () => {
  await withServer(async ({ base }) => {
    const owner = await json(base, "POST", "/api/households", { name: "在途" });
    const trip = await json(base, "POST", "/api/trips", { name: "还在路上的一段" }, owner.token);
    await json(
      base,
      "POST",
      `/api/trips/${trip.id}/stops`,
      { name: "刚到的店", kind: "美食", visitedOn: "2026-10-02", lat: 30.6, lng: 104.06 },
      owner.token
    );

    const shared = await json(base, "POST", `/api/trips/${trip.id}/share`, {}, owner.token);
    const payload = await json(base, "GET", `/api/shared/${shared.token}`);
    assert.equal(payload.trip.active, true);
    assert.equal(payload.trip.endedAt, null);

    const html = await (await fetch(`${base}/s/${shared.token}`)).text();
    assert.match(html, /还在路上/);
    assert.match(html, /id="map"/);

    // 旅程结束后，同一个链接看到的就变成结束状态了。
    await json(base, "POST", `/api/trips/${trip.id}/end`, {}, owner.token);
    const afterEnd = await json(base, "GET", `/api/shared/${shared.token}`);
    assert.equal(afterEnd.trip.active, false);
    assert.ok(afterEnd.trip.endedAt > 0);
  });
});

after(() => {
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

async function uploadStopPhoto(base, token, tripId, stopId, bytes) {
  const form = new FormData();
  form.append("image", new Blob([bytes]), "stop.jpg");
  const res = await fetch(`${base}/api/trips/${tripId}/stops/${stopId}/photos`, {
    method: "POST",
    headers: { Authorization: `Bearer ${token}` },
    body: form,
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
