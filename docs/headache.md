# 头疼记录

按天记录「头疼没头疼、吃了几颗止疼药」，可以写一句备注。经期和头疼都是**两个人都能看到，只有本人能改**。

## 数据

- 一天最多一条，日期是 `YYYY-MM-DD`（手机本地日期）。
- `headache`：0/1；`painkillers`：0–20 颗；`note`：≤200 字，两个人可见。
- 头疼关掉、颗数归零后保存 = 删掉这一天（备注一起删）。
- 只吃药、不记头疼也会留一条记录。

## 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/api/headache-days` | 自己的全部记录 |
| `GET` | `/api/headache-days?memberId=` | 同家庭另一个人的记录（只能看） |
| `PUT` | `/api/headache-days/:date` | 本人写；字段可选，按日期 upsert |
| `DELETE` | `/api/headache-days/:date` | 本人清空这一天，幂等 |

`PUT` 的 body：

```json
{ "headache": true, "painkillers": 2, "note": "下午有点闷" }
```

返回这一天的完整对象；清空时返回 `headache:false, painkillers:0, note:null`。

## 能力标记

`GET /api/session`（以及创建/加入家庭）返回：

```json
"features": { "healthSharing": true, "headacheLog": true }
```

老后端没有这个字段，新 App 会隐藏「TA」切换、把头疼段显示成「服务器还没更新」；老 App 会忽略多出来的字段。
