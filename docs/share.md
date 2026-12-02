# 分享一段旅程

每趟旅程可以生成一个网址，发给别人（微信、短信、任何地方），对方**不用装哒哒、不用登录**，点开就能在浏览器里看。

链接就是全部权限：知道网址的人都能看。所以 token 是 96 bit 随机的，猜不出来；随时可以「关闭分享」，旧链接当场失效。

## 在 App 里怎么用

1. 「足迹」→ 点开某趟旅程（进行中的和已经结束的都可以）。
2. 右上角 **分享** → **生成链接**。
3. 链接出来以后可以 **复制链接** 或 **发给朋友**（走系统分享面板，微信就在里面）。
4. 同一个弹窗里还有：
   - **显示花费金额** 开关。默认关，别人看不到每站花了多少。
   - **关闭分享**。二次确认后链接立刻打不开；想再用就重新生成一个（会换新 token）。

分享按钮只在后端 `features.tripShare` 为 true 时出现，所以连老后端不会冒出个按不动的按钮。

## 分享页长什么样

服务端直接返回 HTML（`backend/share.js`），移动端优先，单栏：

- 头图：整趟旅程的第一张照片，压暗后白字写旅程名、日期范围、站数；进行中的旅程标 **还在路上**。
- 地图：有坐标的站才画。虚线路线 + 按类型着色的编号点，点编号会滚到对应卡片。**没有坐标的旅程不显示地图**，只按天列站点。
- 时间线：按天分组（「第 2 天 · 10月3日」），每站有名字、类型、星级、笔记和照片缩略图，点开看大图。
- 页脚：谁分享的。

地图没有引 Leaflet，用的是和 App 里 `trip/TripMath.kt` 同一套球面墨卡托投影自己算的：算 zoom 和左上角 → 贴高德瓦片（`wprd01`–`wprd04`，和 App 同一个源）→ SVG 画虚线 → 绝对定位放编号点。好处是**分享页零前端依赖**，没有 CDN、没有 150KB 的库，国内加载也稳。

## 对外接口

### 需要登录（`Authorization: Bearer <token>`）

作用域是令牌所在的家庭；不是这个家庭的旅程一律 404。

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/api/trips/:id/share` | 查现在有没有链接 |
| `POST` | `/api/trips/:id/share` | 生成链接。**幂等**：已经有就原样返回，不会换 |
| `PATCH` | `/api/trips/:id/share` | `{"showAmount": true}` 控制要不要露花费，必须是 boolean |
| `DELETE` | `/api/trips/:id/share` | 关闭分享，删掉 token |

返回同一个结构：

```json
{
  "shared": true,
  "token": "hQ3nD8xKp2Vt7RmZ",
  "url": "http://host/s/hQ3nD8xKp2Vt7RmZ",
  "showAmount": false,
  "createdAt": 1710000000000
}
```

关闭之后是 `{"shared": false}`。

### 公开（不需要登录）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| `GET` | `/s/:token` | 分享页 HTML。失效 token 返回 404 页面 |
| `GET` | `/api/shared/:token` | 同一份内容的 JSON |

`GET /api/shared/:token` 返回：

```json
{
  "trip": {
    "name": "桂林阳朔",
    "startedAt": 1759363200000,
    "endedAt": 1759852800000,
    "plannedEnd": "2026-10-07",
    "active": false,
    "stopCount": 7,
    "createdByName": "阿离"
  },
  "stops": [
    {
      "id": 12,
      "name": "某某粉店",
      "kind": "美食",
      "rating": 5,
      "note": "汤很烫，先吹一吹",
      "lat": 25.2735,
      "lng": 110.2901,
      "visitedOn": "2026-10-02",
      "photos": ["http://host/api/files/<file>.jpg"]
    }
  ],
  "showAmount": false,
  "url": "http://host/s/hQ3nD8xKp2Vt7RmZ"
}
```

**不会出现**的东西：家庭码、成员 id、登录令牌、`createdBy`。`amountCents` 只在 `showAmount` 为 true 时才带。

## 两个已知的取舍

**链接地址现在是 IP + 8080 端口。** 代码用 `req.protocol` 和 `req.get("host")` 拼绝对地址，所以挂上域名以后不用改代码——但反代后面要加 `app.set("trust proxy", 1)`，否则 `req.protocol` 拿到的还是 `http`。另外微信里打开 http 的 IP 链接会提示「非官方网页」，抓 og 卡片也经常失败，这只有换域名 + HTTPS 才能解决。

**照片是原图。** 服务端没有做缩略图，分享页带 `loading="lazy"`，每站先露 3 张，其余在灯箱里。照片多、单张又大的旅程，第一次打开会吃流量。真要压到很小，得在服务端加图片缩放（比如 sharp），那是另一次改动。

## 测试

```bash
cd backend && node share.test.js
```

覆盖：公开可读、默认不露花费、PATCH 打开后露、撤销后 404、重新分享换新 token、跨家庭 404、HTML 转义、无坐标不出地图、进行中的旅程、坏 token。
