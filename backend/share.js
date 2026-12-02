"use strict";

/**
 * 旅程分享页：一条 token 就是一个对外网址，不需要登录、不需要装 App。
 *
 * 地图不引 Leaflet，用的是和 App 里 trip/TripMath.kt 同一套球面墨卡托投影：
 * 自己算 zoom 和左上角，然后贴高德瓦片、在 SVG 上画虚线、用绝对定位放编号点。
 * 好处是零前端依赖（没有 CDN、没有 150KB 的库），国内加载也稳。
 */

const KIND_COLORS = {
  住宿: "#6BA3C4",
  美食: "#F07A5C",
  风景: "#4DB6A0",
  博物馆: "#A78BC4",
  杂物店: "#D4A84B",
};

const DAY_MS = 86_400_000;
const TILE_SIZE = 256;
const MAP_MIN_ZOOM = 4;
const MAP_MAX_ZOOM = 18;
/** 分享页一屏最多展示每站几张缩略图；其余留在灯箱里。 */
const THUMB_PER_STOP = 3;

// ---------------------------------------------------------------- 数据

/** 分享页只用得到这些字段；member id、家庭码之类一概不外露。 */
function sharePayload(req, store, token, fileUrl) {
  const row = store.tripByShareToken(token);
  if (!row) return null;

  const photosByStop = new Map();
  for (const photo of store.listStopPhotosForTrip(row.id)) {
    const stopId = Number(photo.stop_id);
    if (!photosByStop.has(stopId)) photosByStop.set(stopId, []);
    photosByStop.get(stopId).push(photo);
  }

  const showAmount = Boolean(row.show_amount);
  const stops = store.listStops(row.id).map((stop) => {
    const payload = {
      id: Number(stop.id),
      name: String(stop.name),
      kind: String(stop.kind),
      rating: stop.rating == null ? null : Number(stop.rating),
      note: stop.note ? String(stop.note) : null,
      lat: stop.lat == null ? null : Number(stop.lat),
      lng: stop.lng == null ? null : Number(stop.lng),
      visitedOn: String(stop.visited_on),
      photos: (photosByStop.get(Number(stop.id)) || []).map((photo) => fileUrl(req, photo.filename)),
    };
    if (showAmount) payload.amountCents = stop.amount_cents == null ? null : Number(stop.amount_cents);
    return payload;
  });

  return {
    trip: {
      name: String(row.name),
      startedAt: Number(row.started_at),
      endedAt: row.ended_at == null ? null : Number(row.ended_at),
      plannedEnd: row.planned_end ?? null,
      active: row.ended_at == null,
      stopCount: stops.length,
      createdByName: row.created_by_name == null ? null : String(row.created_by_name),
    },
    stops,
    showAmount,
  };
}

// ---------------------------------------------------------------- 小工具

function escapeHtml(value) {
  return String(value == null ? "" : value).replace(/[&<>"']/g, (ch) => {
    switch (ch) {
      case "&":
        return "&amp;";
      case "<":
        return "&lt;";
      case ">":
        return "&gt;";
      case '"':
        return "&quot;";
      default:
        return "&#39;";
    }
  });
}

/** 跟 TripMath.formatRange 一致：按东八区算日期，服务器在哪个时区都不影响结果。 */
function chinaDate(ms) {
  const date = new Date(ms + 8 * 3_600_000);
  return {
    year: date.getUTCFullYear(),
    month: date.getUTCMonth() + 1,
    day: date.getUTCDate(),
    epochDay: Date.UTC(date.getUTCFullYear(), date.getUTCMonth(), date.getUTCDate()) / DAY_MS,
  };
}

function formatRange(startedAt, endedAt) {
  const start = chinaDate(startedAt);
  const head = `${start.month}月${start.day}日`;
  if (endedAt == null) return `${head}至今`;
  const end = chinaDate(endedAt);
  return `${head}–${end.month}月${end.day}日`;
}

/** visitedOn 是本地日期字符串，直接当「第几天」的锚点，不做时区换算。 */
function dayNumber(startedAt, visitedOn) {
  const parts = String(visitedOn).split("-").map(Number);
  if (parts.length !== 3 || parts.some((n) => !Number.isFinite(n))) return null;
  const day = Date.UTC(parts[0], parts[1] - 1, parts[2]) / DAY_MS;
  return Math.round(day - chinaDate(startedAt).epochDay) + 1;
}

function dayTitle(startedAt, visitedOn) {
  const parts = String(visitedOn).split("-").map(Number);
  const label = parts.length === 3 && parts.every(Number.isFinite) ? `${parts[1]}月${parts[2]}日` : visitedOn;
  const n = dayNumber(startedAt, visitedOn);
  return n != null && n > 0 ? `第${n}天 · ${label}` : label;
}

function formatYuan(cents) {
  const yuan = cents / 100;
  const text = Number.isInteger(yuan) ? String(yuan) : yuan.toFixed(2).replace(/0$/, "");
  return `¥${text}`;
}

function stars(rating) {
  if (!rating) return "";
  return "★".repeat(rating) + "☆".repeat(Math.max(0, 5 - rating));
}

// ---------------------------------------------------------------- 页面

function groupByDay(stops) {
  const days = [];
  for (const stop of stops) {
    const last = days[days.length - 1];
    if (last && last.visitedOn === stop.visitedOn) last.stops.push(stop);
    else days.push({ visitedOn: stop.visitedOn, stops: [stop] });
  }
  return days;
}

function stopHtml(stop, index, showAmount) {
  const color = KIND_COLORS[stop.kind] || "#6BA3C4";
  const shots = stop.photos.slice(0, THUMB_PER_STOP);
  const extra = stop.photos.length - shots.length;
  const meta = [];
  if (stop.rating) meta.push(`<span class="stars">${stars(stop.rating)}</span>`);
  else meta.push(`<span class="stars muted">未评分</span>`);
  if (showAmount && stop.amountCents) meta.push(`<span class="price">${formatYuan(stop.amountCents)}</span>`);

  return `<article class="stop" id="stop-${stop.id}">
  <div class="num" style="background:${color}">${index + 1}</div>
  <div class="body">
    <div class="head">
      <h3>${escapeHtml(stop.name)}</h3>
      <span class="kind" style="--c:${color}">${escapeHtml(stop.kind)}</span>
    </div>
    <div class="meta">${meta.join("")}</div>
    ${stop.note ? `<p class="note">${escapeHtml(stop.note)}</p>` : ""}
    ${
      shots.length
        ? `<div class="shots">${shots
            .map(
              (url) =>
                `<button class="shot" type="button" data-src="${escapeHtml(url)}"><img src="${escapeHtml(
                  url
                )}" alt="" loading="lazy" decoding="async"></button>`
            )
            .join("")}${extra > 0 ? `<span class="more">+${extra}</span>` : ""}</div>`
        : ""
    }
  </div>
</article>`;
}

function renderSharePage(payload, options) {
  const { trip, stops, showAmount } = payload;
  const canonicalUrl = options.canonicalUrl;
  const range = formatRange(trip.startedAt, trip.endedAt);
  const countText = trip.stopCount > 0 ? `${trip.stopCount} 站` : "还没有记下具体的站";
  const heroPhoto = stops.find((stop) => stop.photos.length)?.photos[0] || null;
  const located = stops.filter((stop) => stop.lat != null && stop.lng != null);
  const days = groupByDay(stops);
  const author = (trip.createdByName || "").trim();

  const title = trip.active ? `${trip.name} · 还在路上` : trip.name;
  const description = [range, `${trip.stopCount} 站`].join(" · ");

  const mapStops = located.map((stop) => ({
    id: stop.id,
    lat: stop.lat,
    lng: stop.lng,
    kind: stop.kind,
    name: stop.name,
    order: stops.indexOf(stop) + 1,
  }));

  const json = JSON.stringify({ stops: mapStops }).replace(/</g, "\\u003c");

  let cursor = 0;
  const timeline = days
    .map((day) => {
      const head = `<div class="day"><span class="dot"></span><h2>${escapeHtml(
        dayTitle(trip.startedAt, day.visitedOn)
      )}</h2></div>`;
      const items = day.stops
        .map((stop) => {
          const html = stopHtml(stop, cursor, showAmount);
          cursor += 1;
          return html;
        })
        .join("\n");
      return head + items;
    })
    .join("\n");

  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="robots" content="noindex,nofollow">
<meta name="theme-color" content="#F7F8FB">
<title>${escapeHtml(title)} · 哒哒</title>
<meta name="description" content="${escapeHtml(description)}">
<meta property="og:type" content="website">
<meta property="og:site_name" content="哒哒">
<meta property="og:title" content="${escapeHtml(title)}">
<meta property="og:description" content="${escapeHtml(description)}">
<meta property="og:url" content="${escapeHtml(canonicalUrl)}">
${heroPhoto ? `<meta property="og:image" content="${escapeHtml(heroPhoto)}">` : ""}
<style>
:root{
  --sky:#6BA3C4;--sky-soft:#D7EAF3;--mint:#4DB6A0;--mint-soft:#D6F1EA;
  --coral:#F07A5C;--ink:#2A3340;--muted:#8A93A0;--line:#E4E9F0;
  --paper:#fff;--canvas:#F7F8FB;
}
*{box-sizing:border-box}
html,body{margin:0;padding:0}
body{
  background:var(--canvas);color:var(--ink);line-height:1.5;
  font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Hiragino Sans GB","Microsoft YaHei",system-ui,sans-serif;
  -webkit-font-smoothing:antialiased;-webkit-text-size-adjust:100%;
}
.wrap{max-width:600px;margin:0 auto;padding:0 16px 44px}

.hero{
  position:relative;margin:0 -16px 18px;padding:30px 20px 24px;
  border-radius:0 0 26px 26px;overflow:hidden;color:#fff;
  background:linear-gradient(135deg,#6BA3C4,#4DB6A0);
}
.hero.photo{background-size:cover;background-position:center}
.hero.photo::after{content:"";position:absolute;inset:0;
  background:linear-gradient(180deg,rgba(9,28,42,.18),rgba(9,28,42,.78))}
.hero>*{position:relative;z-index:1}
.kicker{font-size:12px;letter-spacing:.1em;opacity:.85;margin:0 0 8px}
.hero h1{margin:0;font-size:27px;line-height:1.28;font-weight:700;letter-spacing:-.01em;
  text-shadow:0 1px 12px rgba(0,0,0,.18)}
.hero .sub{margin:10px 0 0;font-size:13.5px;opacity:.92}
.pill{display:inline-block;margin-top:12px;padding:3px 11px;border-radius:999px;
  background:rgba(255,255,255,.22);border:1px solid rgba(255,255,255,.45);
  font-size:12px;font-weight:500}

.map{position:relative;height:250px;overflow:hidden;border-radius:18px;
  border:1px solid var(--line);background:var(--mint-soft)}
.map .tile{position:absolute;width:256px;height:256px;user-select:none;-webkit-user-drag:none}
.map svg{position:absolute;inset:0;width:100%;height:100%;pointer-events:none}
.pin{position:absolute;width:23px;height:23px;margin:-11.5px 0 0 -11.5px;border-radius:999px;
  display:flex;align-items:center;justify-content:center;color:#fff;
  font-size:10px;font-weight:600;line-height:1;letter-spacing:-.02em;
  font-variant-numeric:tabular-nums;cursor:pointer;
  box-shadow:0 1px 4px rgba(10,30,45,.35);border:1.5px solid rgba(255,255,255,.85);
  -webkit-tap-highlight-color:transparent}
.map-note{margin:8px 2px 0;font-size:12px;color:var(--muted)}

.day{display:flex;align-items:center;gap:9px;margin:26px 0 10px}
.day .dot{width:9px;height:9px;border-radius:999px;border:2px solid var(--sky);background:var(--paper);flex:none}
.day h2{margin:0;font-size:13.5px;font-weight:600;color:var(--sky);letter-spacing:.02em}

.stop{display:flex;gap:12px;padding:13px 0}
.stop+.stop{border-top:1px solid var(--line)}
.num{flex:none;margin-top:1px;width:23px;height:23px;border-radius:999px;color:#fff;
  display:flex;align-items:center;justify-content:center;
  font-size:10px;font-weight:600;line-height:1;font-variant-numeric:tabular-nums}
.body{flex:1;min-width:0}
.head{display:flex;align-items:baseline;gap:8px;flex-wrap:wrap}
.head h3{margin:0;font-size:16px;font-weight:600;line-height:1.35}
.kind{font-size:11px;color:var(--c);border:1px solid var(--c);border-radius:999px;
  padding:1px 7px;line-height:1.5;white-space:nowrap;opacity:.95}
.meta{margin-top:5px;display:flex;align-items:center;gap:10px;font-size:12.5px}
.stars{color:#D4A84B;letter-spacing:.06em}
.stars.muted{color:var(--muted);letter-spacing:normal}
.price{color:var(--coral);font-weight:600;font-variant-numeric:tabular-nums}
.note{margin:7px 0 0;font-size:13.5px;color:#5C6673;white-space:pre-wrap;word-break:break-word}
.shots{margin-top:9px;display:flex;gap:7px;flex-wrap:wrap;align-items:center}
.shot{padding:0;border:0;background:none;cursor:pointer;border-radius:10px;overflow:hidden;
  width:74px;height:74px;-webkit-tap-highlight-color:transparent}
.shot img{width:100%;height:100%;object-fit:cover;display:block;background:var(--line)}
.more{font-size:12px;color:var(--muted)}

.empty{margin:34px 0;padding:26px 18px;text-align:center;border:1px dashed var(--line);
  border-radius:18px;color:var(--muted);font-size:13.5px;background:var(--paper)}

footer{margin-top:38px;padding-top:18px;border-top:1px solid var(--line);
  text-align:center;font-size:12px;color:var(--muted);line-height:1.9}
footer b{color:var(--sky);font-weight:600}

#lightbox{position:fixed;inset:0;z-index:50;display:none;align-items:center;justify-content:center;
  background:rgba(12,20,28,.94);padding:18px}
#lightbox.on{display:flex}
#lightbox img{max-width:100%;max-height:88vh;border-radius:10px;display:block}
.lb-close{position:absolute;top:12px;right:14px;width:40px;height:40px;border:0;border-radius:999px;
  background:rgba(255,255,255,.16);color:#fff;font-size:20px;line-height:1;cursor:pointer}

@media (prefers-color-scheme:dark){
  :root{--paper:#1B2027;--canvas:#12161B;--ink:#E8ECF1;--line:#2A323C;--muted:#8B96A5}
  body{background:var(--canvas);color:var(--ink)}
  .note{color:#AEB8C6}
  .num{color:#fff}
  .map{background:#1A2028}
  .empty{background:var(--paper)}
}
</style>
</head>
<body>
<main class="wrap">
  <header class="hero${heroPhoto ? " photo" : ""}"${heroPhoto ? ` style="background-image:url('${escapeHtml(heroPhoto)}')"` : ""}>
    <p class="kicker">${escapeHtml(trip.active ? "一起走过的足迹" : "一段旅程")}</p>
    <h1>${escapeHtml(trip.name)}</h1>
    <p class="sub">${escapeHtml(range)} · ${escapeHtml(countText)}</p>
    ${trip.active ? `<span class="pill">还在路上</span>` : ""}
  </header>

  ${
    located.length
      ? `<section class="map" id="map" aria-label="路线地图"></section>
         ${
           located.length < stops.length
             ? `<p class="map-note">另有 ${stops.length - located.length} 站没有位置，只在下面按天列出。</p>`
             : ""
         }`
      : ""
  }

  ${stops.length ? timeline : `<div class="empty">这段旅程还没有记下具体的站。</div>`}

  <footer>
    <b>哒哒</b> · 两个人的小空间<br>
    ${author ? `由 ${escapeHtml(author)} 分享` : "来自哒哒"} · 链接不外传就只有你们看得到
  </footer>
</main>

<div id="lightbox" role="dialog" aria-modal="true" aria-label="看大图">
  <button class="lb-close" type="button" aria-label="关闭">×</button>
  <img alt="">
</div>

<script type="application/json" id="share-data">${json}</script>
<script>
(function () {
  var box = document.getElementById("lightbox");
  var big = box ? box.querySelector("img") : null;

  function closeLightbox() {
    if (box) box.classList.remove("on");
    if (big) big.removeAttribute("src");
  }

  document.addEventListener("click", function (event) {
    var shot = event.target.closest(".shot");
    if (shot && box && big) {
      big.src = shot.getAttribute("data-src");
      box.classList.add("on");
      return;
    }
    if (event.target === box || event.target.closest(".lb-close")) closeLightbox();
  });

  document.addEventListener("keydown", function (event) {
    if (event.key === "Escape") closeLightbox();
  });

  var mapEl = document.getElementById("map");
  if (!mapEl) return;

  var data = JSON.parse(document.getElementById("share-data").textContent);
  var located = data.stops || [];
  if (!located.length) { mapEl.style.display = "none"; return; }

  function lonX(lng, zoom) { return (lng + 180) / 360 * Math.pow(2, zoom); }
  function latY(lat, zoom) {
    var clamped = Math.max(-85.05112878, Math.min(85.05112878, lat));
    var sin = Math.sin(clamped * Math.PI / 180);
    return (1 - Math.log((1 + sin) / (1 - sin)) / (2 * Math.PI)) / 2 * Math.pow(2, zoom);
  }

  function fit(points, width, height) {
    var minLat = Infinity, maxLat = -Infinity, minLng = Infinity, maxLng = -Infinity;
    points.forEach(function (p) {
      if (p.lat < minLat) minLat = p.lat;
      if (p.lat > maxLat) maxLat = p.lat;
      if (p.lng < minLng) minLng = p.lng;
      if (p.lng > maxLng) maxLng = p.lng;
    });
    // 只有一个点、或几个点挨得极近时，给一个最小跨度，不然会一路放大到 18 级。
    if (maxLat - minLat < 0.08) { var midLat = (minLat + maxLat) / 2; minLat = midLat - 0.04; maxLat = midLat + 0.04; }
    if (maxLng - minLng < 0.08) { var midLng = (minLng + maxLng) / 2; minLng = midLng - 0.04; maxLng = midLng + 0.04; }
    var latPad = (maxLat - minLat) * 0.22, lngPad = (maxLng - minLng) * 0.22;
    minLat -= latPad; maxLat += latPad; minLng -= lngPad; maxLng += lngPad;

    var zoom = 18;
    while (zoom > 4) {
      var spanX = (lonX(maxLng, zoom) - lonX(minLng, zoom)) * 256;
      var spanY = (latY(minLat, zoom) - latY(maxLat, zoom)) * 256;
      if (spanX <= width && spanY <= height) break;
      zoom--;
    }
    var left = lonX(minLng, zoom) - (width / 256 - (lonX(maxLng, zoom) - lonX(minLng, zoom))) / 2;
    var top = latY(maxLat, zoom) - (height / 256 - (latY(minLat, zoom) - latY(maxLat, zoom))) / 2;
    return { zoom: zoom, left: left, top: top, width: width, height: height };
  }

  function pixel(stop, frame) {
    return {
      x: (lonX(stop.lng, frame.zoom) - frame.left) * 256,
      y: (latY(stop.lat, frame.zoom) - frame.top) * 256
    };
  }

  function draw() {
    var width = mapEl.clientWidth, height = mapEl.clientHeight;
    if (!width || !height) return;
    mapEl.textContent = "";

    var frame = fit(located, width, height);
    var maxIndex = Math.pow(2, frame.zoom) - 1;
    var x0 = Math.floor(frame.left), y0 = Math.floor(frame.top);
    var x1 = Math.floor(frame.left + width / 256), y1 = Math.floor(frame.top + height / 256);
    var frag = document.createDocumentFragment();

    for (var x = x0; x <= x1; x++) {
      for (var y = y0; y <= y1; y++) {
        var tx = Math.max(0, Math.min(maxIndex, x));
        var ty = Math.max(0, Math.min(maxIndex, y));
        var img = document.createElement("img");
        img.className = "tile";
        img.alt = "";
        // 和 App 一样用高德瓦片，编号 1–4 轮着分给四个域名。
        img.src = "https://wprd0" + (1 + ((tx + ty) & 3)) + ".is.autonavi.com/appmaptile" +
          "?lang=zh_cn&size=1&scl=1&style=7&x=" + tx + "&y=" + ty + "&z=" + frame.zoom;
        img.style.left = Math.round((x - frame.left) * 256) + "px";
        img.style.top = Math.round((y - frame.top) * 256) + "px";
        frag.appendChild(img);
      }
    }

    var svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    if (located.length > 1) {
      var line = document.createElementNS("http://www.w3.org/2000/svg", "polyline");
      line.setAttribute("points", located.map(function (stop) {
        var p = pixel(stop, frame);
        return p.x.toFixed(1) + "," + p.y.toFixed(1);
      }).join(" "));
      line.setAttribute("fill", "none");
      line.setAttribute("stroke", "#3F7FA6");
      line.setAttribute("stroke-width", "3");
      line.setAttribute("stroke-linecap", "round");
      line.setAttribute("stroke-dasharray", "9 7");
      line.setAttribute("opacity", "0.9");
      svg.appendChild(line);
    }
    frag.appendChild(svg);

    var colors = { "住宿": "#6BA3C4", "美食": "#F07A5C", "风景": "#4DB6A0", "博物馆": "#A78BC4", "杂物店": "#D4A84B" };
    located.forEach(function (stop) {
      var p = pixel(stop, frame);
      var pin = document.createElement("button");
      pin.type = "button";
      pin.className = "pin";
      pin.textContent = stop.order;
      pin.style.left = p.x + "px";
      pin.style.top = p.y + "px";
      pin.style.background = colors[stop.kind] || "#6BA3C4";
      pin.setAttribute("aria-label", "第" + stop.order + "站 " + stop.name);
      pin.addEventListener("click", function () {
        var card = document.getElementById("stop-" + stop.id);
        if (card) card.scrollIntoView({ behavior: "smooth", block: "center" });
      });
      frag.appendChild(pin);
    });

    mapEl.appendChild(frag);
  }

  draw();

  var timer = 0;
  window.addEventListener("resize", function () {
    clearTimeout(timer);
    timer = setTimeout(draw, 160);
  });
})();
</script>
</body>
</html>`;
}

function renderNotFoundPage() {
  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="robots" content="noindex,nofollow">
<title>链接看不了了 · 哒哒</title>
<style>
*{box-sizing:border-box}
html,body{height:100%;margin:0}
body{display:flex;align-items:center;justify-content:center;padding:24px;
  background:#F7F8FB;color:#2A3340;text-align:center;
  font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Hiragino Sans GB","Microsoft YaHei",system-ui,sans-serif}
.box{max-width:340px}
h1{margin:0 0 10px;font-size:19px;font-weight:600}
p{margin:0;font-size:13.5px;line-height:1.8;color:#8A93A0}
</style>
</head>
<body>
<div class="box">
  <h1>这个链接看不了了</h1>
  <p>分享被关掉了，或者链接抄得不完整。<br>让 TA 再发一次吧。</p>
</div>
</body>
</html>`;
}

function shareUrl(req, token) {
  return `${req.protocol}://${req.get("host")}/s/${encodeURIComponent(token)}`;
}

/** 公开路由：不需要登录，也不需要家庭。 */
function attachShareRoutes(app, { store, fileUrl }) {
  app.get("/s/:token", (req, res) => {
    const payload = sharePayload(req, store, req.params.token, fileUrl);
    res.setHeader("Cache-Control", "no-store");
    if (!payload) return res.status(404).type("html").send(renderNotFoundPage());
    res.type("html").send(renderSharePage(payload, { canonicalUrl: shareUrl(req, req.params.token) }));
  });

  app.get("/api/shared/:token", (req, res) => {
    const payload = sharePayload(req, store, req.params.token, fileUrl);
    res.setHeader("Cache-Control", "no-store");
    if (!payload) return res.status(404).json({ detail: "这个链接看不了了" });
    res.json({ ...payload, url: shareUrl(req, req.params.token) });
  });
}

module.exports = { attachShareRoutes, shareUrl, renderSharePage, sharePayload };
