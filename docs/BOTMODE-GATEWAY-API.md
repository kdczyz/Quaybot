# BOT 模式网关接口契约（群聊头像 / 名字 / 状态）

本文是 QuayBot 客户端（`BotModeClient` / `BotRoomTranscriptView` / `BotAvatarModule`）与网关侧
`dsh-quay-bot` 插件之间的**实际依赖契约**，用于对接自建的远程网关项目。
只要满足这里的字段约定（或本文列出的别名），群聊里每条 BOT 回复都会显示**头像 + 名字**，
顶部 BOT 形象下方气泡会显示**「XXbot 正在干嘛」**。

---

## 1. 传输与鉴权

| 项 | 约定 |
|---|---|
| 挂载点 | DSH 网关同源路径 `/botmode/api/*`（插件把路由注册到 DSH webServer） |
| 鉴权 | 复用 DSH web 会话 Cookie（客户端 `cookieProvider` 提供 `dsh-auth=...`） |
| LAN 桥 | 客户端可能经 `/rpc` 转发：`{targetPort,path,method,cookie,headers,bodyB64}`，`Authorization: Bearer <token>` |
| 请求头 | `Accept: application/json`；写接口 `Content-Type: application/json; charset=utf-8` |
| 响应 | JSON；成功至少含 `"ok": true`；失败 `{"ok": false, "error": "..."}`（也识别 `detail`） |
| 未安装插件 | `GET /botmode/api/state` 返回 **404** → 客户端显示「未安装 dsh-quay-bot」安装卡 |
| 超时 | state 15s / command 30s / preview 更长；错误码直接透传 |

---

## 2. 端点清单

### 2.1 状态（群聊头像/名字的核心）

```
GET /botmode/api/state
→ { "ok": true, "state": { ...BotModeSnapshot... } }
```

`state` 关键结构：

| 字段 | 类型 | 说明 |
|---|---|---|
| `version` | int | 快照版本号（可选） |
| `bots` | array | BOT 列表，见 3.1（也接受对象映射 `{botId: bot}`） |
| `rooms` | array | 群聊列表，见 3.2（也接受对象映射 `{roomId: room}`） |
| `sections` | array | `{id,name,nameZh,order}`（可选） |
| `approvals` / `questions` / `screenHelps` | array | 审批 / 提问 / 人工接管（可选） |
| `screens` | object | `{botId: BotScreenStatus}`（可选） |
| `artifacts` | array | 产物索引（可选） |

### 2.2 BOT 形象（独立接口兜底）

```
GET  /botmode/api/avatar                 → { "ok": true, "avatars": { "<botId>": <avatar> } }
GET  /botmode/api/avatar?botId=<id>      → { "ok": true, "botId": "...", "avatar": <avatar> }
PUT  /botmode/api/avatar                 → { "ok": true, "botId": "...", "avatar": <avatar>, "bot": {...}, "state": {...} }
       body: { "botId": "...", "avatar": {<12 字段>} }   或   { "botId": "...", "random": true }
GET  /botmode/api/avatar/catalog         → { "ok": true, "catalog": { "items": [...], "palettes": [...] } }
```

客户端行为：

- 进入 BOT 模式时拉一次 `/botmode/api/avatar`，之后轮询 `state` 时**每 60s**兜底同步一次；
- 拉到的 `avatars[botId]` 会合并进 `bots[].avatar` 与 `rooms[].members[].avatar`，群聊头像因此补齐；
- `PUT /avatar` 返回 404/405 时自动回落命令 `bot.avatar.save` / `bot.avatar.randomize`（见 2.3）。

### 2.3 命令通道

```
POST /botmode/api/command
body: { "type": "<命令>", ...payload }
→ { "ok": true, "state": {...}, "result": {...} }
```

群聊相关命令：

| type | payload | 说明 |
|---|---|---|
| `room.save` | `{roomId?, draft:{name,memberIds,mode,leadBotId,purpose,color}}` | 新建/编辑群聊 |
| `room.delete` | `{roomId}` | 删除 |
| `room.send` | `{roomId,text}` | 发群消息 |
| `room.control` | `{roomId, action: "stop"\|"continue"}` | 停止 / 继续讨论 |
| `bot.dispatch` | `{botId,text,images?}` | 单聊派发 |
| `bot.save` | `{botId?, draft:{name,role,instructions,color,sectionId,approvalPolicy,model,avatar?}}` | 新建/编辑 BOT |
| `bot.avatar.save` | `{botId, avatar}` | 形象兜底写 |
| `bot.avatar.randomize` | `{botId}` | 随机形象 |

### 2.4 其它

```
GET  /botmode/api/models?force=1          → { "ok": true, "catalog": { "default": {...}, "groups": [...] } }
GET  /botmode/api/system?disk_path=<p>    → 宿主机 CPU / 内存 / 磁盘 / 开机时长
POST /botmode/api/image                   → body 为图片字节，头 `x-botmode-image-name`，返回 {attachment:{attachmentId,mediaType}}
GET  /botmode/api/artifacts?...           → 产物列表（download / bundle / delete 见客户端 BotModeClient）
```

---

## 3. 数据结构

### 3.1 `bots[]`（BOT 档案）

| 字段（主） | 类型 | 别名（客户端也认） | 用途 |
|---|---|---|---|
| `id` | string | `botId` `bot_id` `agentId` | 一致的身份键 |
| `name` | string | `botName` `bot_name` `nickname` `displayName` | **群聊名字** |
| `role` | string | `title` `description` | 名称旁角色徽标 |
| `color` | `#rrggbb` | `botColor` `bot_color` | 头像底盘 / 强调色 |
| `avatar` | object | `avatarConfig` `avatar_config` `profile` | 12 字段形象，见 4 |
| `sectionId` | string | `section_id` `section` | 侧栏分组 |
| `sessionId` | string | `session_id` `sid` | 单聊会话 |
| `running` | bool | `isRunning` `active` | BOT 状态 |
| `queued` | int | `queue` `pending` | 排队数 |
| `model` | object | `modelBinding` | `{provider,model,reasoningEffort}` |
| `instructions` | string | `systemPrompt` | 角色指令 |

### 3.2 `rooms[]`（群聊）

| 字段（主） | 类型 | 别名 | 用途 |
|---|---|---|---|
| `id` | string | `roomId` `room_id` | 群聊主键（必须与客户端点击的 id 一致） |
| `name` | string | `title` `roomName` | 群名 |
| `color` | string | `roomColor` | 群色 |
| `purpose` | string | `goal` `topic` `description` | 群目标 |
| `memberIds` | string[] | `member_ids` `member_list` | 成员 id 列表 |
| `members` | object[] | `participants` `roster` | 成员快照，见 3.3 |
| `mode` | string | `discussionMode` | `auto` 等 |
| `leadBotId` | string | `lead` `leaderId` | 主理 BOT |
| `status` | string | `phase` | `idle/running/paused/stalled/capped` |
| `running` | bool | `isRunning` `active` | 是否正在讨论 |
| `needsYou` | bool | `needs_you` `needsHuman` `waitingForUser` | 需要人工介入 |
| `currentSpeakerId` | string | `currentSpeaker` `speakerId` `speaker` | **顶部形象 + 气泡名字来源** |
| `speakingBotIds` | string[] | `speakingIds` `speaking` | 正在发言的 BOT |
| `transcript` | object[] | `messages` `history` `items` `log` `events` | **群聊消息流** |
| `updatedAt` | string | `updated_at` | 更新时间 |

### 3.3 `members[]`（成员快照）

```json
{ "id": "bot_a", "name": "小白bot", "role": "研究员", "color": "#4d6bfe", "avatar": { "..." } }
```

- `id` 别名：`botId` `bot_id` `memberId`；
- `name` 别名：`botName` `nickname` `displayName`；
- `members` 也接受对象映射 `{ "<botId>": {...} }`；
- `avatar` 可省略：客户端会用 **全局 `bots[]` → 本地按 botId 缓存 → `botId` 确定性兜底** 补齐；
- **只给 `memberIds` 也能工作**：客户端会按 id 从 `bots[]` 合成成员（名字/角色/形象）。

### 3.4 `transcript[]`（群聊消息，决定头像 + 名字）

```json
{
  "id": "m2",
  "kind": "bot",
  "botId": "bot_a",
  "botName": "小白bot",
  "color": "#4d6bfe",
  "text": "收到，开始联调",
  "at": "2026-11-28T10:00:00Z",
  "seq": 2,
  "avatar": { "avatarId": "droid", "color": "#4d6bfe" }
}
```

| 字段（主） | 别名 | 说明 |
|---|---|---|
| `id` | `messageId` `message_id` `msgId` `key` | 缺省时客户端用对象 hash 兜底 |
| `kind` | `type` `role` `senderType` | 归一化：`assistant/agent/ai/bot` → `bot`；`human/me/operator` → `user`；`system/notice/tool` → `system` |
| `botId` | `bot_id` `senderId` `authorId` `fromId` `memberId` `speakerId`；或 `author/sender/from` 字符串；或 `author/sender/from` 对象的 `id` | **头像/名字的身份键** |
| `botName` | `bot_name` `senderName` `authorName` `nickname` `name`；或 `author/sender` 对象的 `name` | 直接显示的名字 |
| `color` | `botColor` `senderColor` | 兜底头像色 |
| `text` | `message` `body` `reply`；或 `content`（字符串 / `[{type:"text",text:"..."}]` 块数组） | 正文 |
| `at` / `seq` | `createdAt` `ts` `time` / `index` `n` | 排序展示 |
| `avatar` | `botAvatar` | **消息级形象，优先级最高** |

**作者信息三种写法都支持：**

```jsonc
// A. 平铺
{ "kind": "bot", "botId": "b1", "botName": "小白", "text": "hi" }

// B. 嵌套对象
{ "role": "assistant", "sender": { "id": "b1", "name": "小白", "avatar": { "avatarId": "neko" } }, "content": "hi" }

// C. 只给 id（名字由 bots[] 回查）
{ "type": "assistant", "author": "b1", "content": [{ "type": "text", "text": "hi" }] }
```

---

## 4. 形象 12 字段契约（`avatar`）

```json
{
  "avatarId": "mochi",
  "customJson": "",
  "color": "#ff8a1f",
  "eyeColor": "#1b1b1b",
  "material": "flat",
  "clay": true,
  "yaw": 0.0,
  "pitch": 0.0,
  "orbit": false,
  "badge": false,
  "depth": 6.0,
  "followPointer": true
}
```

客户端归一化（`BotModeClient.normalizeAvatar`）：

- `avatarId` ∈ 19 个内置 id：`droid ghost grok-pod guardian mecha mochi neko orbiter relay spark`
  以及 `shape-blob capsule circle cloud droplet hexagon sphere squircle star`；`blob` 等简写自动补 `shape-`；
  未知值回落 `mochi`；
- `color` / `eyeColor` 支持 `#rgb` / `#rrggbb`，非法回落 `#ff8a1f` / 自动对比色；
- `yaw` ±0.9、`pitch` ±0.6、`depth` 0–14（超界裁剪）；
- `customJson` ≤ 32KB（超限丢弃）；`material` 仅 `flat|fluffy`。

没给 `avatar` 时客户端按 `botId` 确定性生成**互不相同**的形象，因此群聊头像不会退化成字母圆点。

---

## 5. 渲染规则（客户端实际实现）

`resolveRoomMessageAuthor(msg, room, bots)` 的优先级：

```
msg.avatar → room.members[botId].avatar → bots[botId].avatar → 按 botId 确定性生成
名字：member.name → bot.name → msg.botName → botId → "BOT"
```

- 每条 BOT 回复渲染：`30dp` 圆形头像底盘（`color` 16% 铺底）+ `26dp` 形象 + 名字 + 角色徽标，
  正文左缩进 `38dp` 与名字对齐；
- 群聊「正在干嘛」：`activeRoom.running` → 顶部形象下方气泡显示「`<当前发言 BOT 名>` 正在思考…」，
  `needsYou` → 「等待你确认…」，`paused/stalled/capped` → 「讨论已暂停…」；
  顶部形象同步切换为 `currentSpeakerId` 对应的 BOT 形象。

对应源码：

- 解析：[BotModeClient.kt](../app/src/main/java/com/dsh/remote/gateway/BotModeClient.kt)
  （`parseState` / `parseBot` / `parseRoom` / `parseRoomMessage` / `normalizeRoomMessageKind`）
- 成员补全：[BotAvatarModel.kt](../app/src/main/java/com/dsh/remote/ui/screens/chat/BotAvatarModel.kt)（`enrichMembers`）
- 群聊渲染：[RemoteMessageList.kt](../app/src/main/java/com/dsh/remote/ui/screens/chat/RemoteMessageList.kt)（`BotRoomTranscriptView`）
- 顶部气泡：[BotAvatarModule.kt](../app/src/main/java/com/dsh/remote/ui/screens/chat/BotAvatarModule.kt)（`activityText`）
- 快照应用 / 形象兜底同步：[GatewayViewModel.kt](../app/src/main/java/com/dsh/remote/ui/GatewayViewModel.kt)
  （`applyBotModeSnapshot` / `mergeBotAvatars`）

---

## 6. 自检（对接时按顺序排）

```bash
# 1. 状态能否取到，群聊/成员/消息字段实际长什么样
curl -s http://HOST:PORT/botmode/api/state -H 'Cookie: dsh-auth=...' \
  | jq '.state | {bots: (.bots|length), rooms: (.rooms|length)}'

curl -s http://HOST:PORT/botmode/api/state -H 'Cookie: dsh-auth=...' \
  | jq '.state.rooms[0] | {id, name, memberIds, members, currentSpeakerId, running, transcript: (.transcript // .messages)}'

# 2. 形象独立接口（可选，但建议实现）
curl -s http://HOST:PORT/botmode/api/avatar -H 'Cookie: dsh-auth=...' | jq '.avatars | keys'

# 3. 群消息命令回执
curl -s -X POST http://HOST:PORT/botmode/api/command -H 'Cookie: dsh-auth=...' \
  -H 'Content-Type: application/json' \
  -d '{"type":"room.send","roomId":"<id>","text":"ping"}' | jq '.ok, .state.rooms[0].transcript[-1]'
```

自检表：

1. `state.rooms[].id` 与客户端点击的群 id 完全一致（`roomId` 也能识别，但**不要两边各用一套**）；
2. 群消息在 `transcript` / `messages` / `history` / `items` / `log` 之一，且 `kind|type|role` 有值；
3. 每条 BOT 消息至少给 `botId`（或 `author/sender` 字符串/对象）；`botName` 可由 `bots[].name` 回查；
4. 成员：`members` 或 `memberIds` 二选一即可；
5. 形象：`state` 内联、`members[].avatar`、消息级 `avatar`、或 `GET /botmode/api/avatar` 任一来源；
6. `currentSpeakerId` 建议在 `running=true` 时给出，顶部气泡才会带名字。

## 7. 最小可用形态（跑通群聊头像+名字）

```json
{
  "ok": true,
  "state": {
    "version": 1,
    "bots": [
      { "id": "b1", "name": "小白bot", "role": "研究员", "color": "#4d6bfe",
        "avatar": { "avatarId": "neko", "color": "#4d6bfe" } },
      { "id": "b2", "name": "阿蓝bot", "color": "#2f9e6e",
        "avatar": { "avatarId": "droid", "color": "#2f9e6e" } }
    ],
    "rooms": [
      {
        "id": "room-1",
        "name": "联调群",
        "memberIds": ["b1", "b2"],
        "currentSpeakerId": "b1",
        "running": true,
        "transcript": [
          { "id": "m1", "kind": "user", "text": "开始联调" },
          { "id": "m2", "kind": "bot", "botId": "b1", "text": "收到，先看接口" }
        ]
      }
    ]
  }
}
```

只给这一份 payload，群聊里就会出现：`m2` 左侧小白bot 的头像 + 「小白bot」名字，
顶部形象下方气泡显示「小白bot 正在思考…」。