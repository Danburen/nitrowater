# VeloChatX 插件 ↔ NitroWater 对接方案（中文 / 插件侧落地版）

> **现状更新（2026-12）**：VeloChatX 侧已把 remote 缩减为「NitroWater 平台入口 + 最小只读 `status`」，
> 周期状态上报、viewers/5s status、`onlinePlayers`、`broadcast`、`reload` 与审计日志已移除。
> NitroWater 侧同步移除了 `/api/public/instance/status`、`/api/ui/stream`、命令终端、通用命令接口、实例运营统计与 API Key scope；个人中心 `/account` 以左侧栏承载账号设置、API Key 管理列表（`/account/keys`）与实例管理（`/account/instances`），实例卡片仅展示只读 `status` 的四个字段。
> 下文为原始设计记录，实际契约以 `docs/velochatx-remote-integration.md` 顶部现状说明和代码为准。

> 本文是给 VeloChatX 插件开发的**实施说明**。契约源文档是 `docs/velochatx-remote-integration.md`；
> N 侧（NitroWater）全链路已实现并通过 `:nitrowater-server:test`、`:nitrowater-bff:test`。
> 插件侧代码暂未实现，按本文第 3 节落地即可联通。

---

## 1. 分工与身份模型

| 角色 | 职责 |
|---|---|
| N（本仓库） | 签发 api-key、认证、实例注册/配额、命令下发、结果扇出给浏览器 |
| V（插件） | 保存 key、自生成并持久化 UUID、心跳/状态上报、长连 SSE 收命令、回传结果 |

**三条铁律：**

1. **key 只定用户，不绑机器**：`nw_` + 32 字节 base64url（43 字符）。N 只存 SHA-256 hash，明文只在签发时出现一次。
2. **实例身份 = `(key_id, instanceId)`**：`instanceId` 是 V 自己生成的 UUID，持久存在本地 H2；同一把 key 最多挂 **3 台** V。
3. **V 不做认证**：只做被动持有者——出站原样带 `Authorization: Bearer <key>`，不解析 scope、不查用户角色、不签发/轮换 key。

浏览器与插件走**两条不同的 SSE**：

| SSE | 消费方 | 认证 |
|---|---|---|
| `GET /api/public/instance/commands/stream?instanceId=<UUID>` | V 插件 | api-key（裸请求，无 Cookie / CSRF / JWT） |
| `GET /api/ui/stream?instanceId=<UUID>` | 浏览器页面 | OIDC 会话 + JWT |

---

## 2. N 侧已交付（V 侧无需重复实现）

- **专用安全链**：`/api/public/instance/**` 走 api-key filter；其余 `/api/**` 仍走会话链；`/api/public/instance/**` 豁免 CSRF。
- **BFF 专用代理**：JSON 代理逐字透传 `Authorization`，**409/403 原样透传**（V 靠 `.code` 分支）；SSE 代理逐块 flush，并原样转发查询串与 `Last-Event-ID`。
- **自助端点**（普通用户自己管理自己的 key/实例，owner 从会话取，请求体不接受 `ownerUid`）：

  | 方法 | 路径 |
  |---|---|
  | GET | `/api/ui/instance-credentials` |
  | POST | `/api/ui/instance-credentials` |
  | POST | `/api/ui/instance-credentials/{id}/revoke` |
  | GET | `/api/ui/instance-credentials/{id}/instances` |
  | POST | `/api/ui/instance-credentials/{id}/instances/{instanceId}/rename` |
  | POST | `/api/ui/instance-credentials/{id}/instances/{instanceId}/remove` |

- **管理端点**：`/api/admin/instance-credentials/**`，运维可代任意用户签发、查看全部。
- **命令权限**：普通用户只能对自己实例下发命令（`requireOwned`），管理员可对所有实例下发（`requireAnyLive`）；判定在 controller，不能靠放宽 chain 实现。
- **前端**：`/my-instances`（自助页，顶栏“我的实例” + 用户菜单入口）与 `/admin/instances`（管理页）共用同一套 API 层 `src/api/instance.ts`。

---

## 3. V 插件侧实施步骤（按顺序做）

### 步骤 1：存储层 — 持久化 key 与实例 UUID

新增 H2 迁移（建议 V003），在现有远程配置表上补齐：

| 字段 | 类型 | 说明 |
|---|---|---|
| `key_cipher` | VARBINARY | `vcx remote set` 写入的**加密后** key，禁止明文落盘 |
| `key_last4` | VARCHAR(4) | 仅用于脱敏展示 |
| `instance_id` | VARCHAR(36) | 首次启动 `UUID.randomUUID()` 生成，**之后不再变**（轮换 key 也不变） |
| `display_name` | VARCHAR(64) | 缓存 N 首绑回显的名字，页面改名后随心跳更新 |
| `last_display_name` | VARCHAR(64) | 可选：检测改名以刷新 UI |

**不要**新增/读写 `identity.json`，也不要提供 `remote.instance-id` 配置项——UUID 归插件自己管理。

### 步骤 2：CLI — `vcx remote set <key>`

1. 校验前缀 `nw_` + 43 字符 base64url；格式不符直接报错，不发网络请求。
2. 用插件本地keystore 的密钥做 AES-GCM 加密后写入 `key_cipher`；日志/异常只输出 `nw_****<last4>`。
3. `vcx remote set` 只改 key，**不清空 `instance_id`**——这是“轮换 key 后身份不漂移”的关键。
4. 建议补 `vcx remote status`：展示脱敏 key、instanceId、displayName、最近一次连接状态。

### 步骤 3：传输层 — `JdkRemoteTransport`

所有出站统一走一个封装（用 `HttpURLConnection`，**不能用浏览器 `EventSource`**，它不能设自定义 Header）：

```java
HttpURLConnection conn = (HttpURLConnection) new URL(BASE + path).openConnection();
conn.setRequestMethod("POST");
conn.setRequestProperty("Authorization", "Bearer " + key);        // 每次都带
conn.setRequestProperty("Content-Type", "application/json");
conn.setDoOutput(true);
// 写紧凑 JSON 后读取响应：先解 ApiResponse<T> 外壳，success=false 时按 .code 分支
```

- `BASE` 统一为 `https://<n-host>/api/public/instance`（经 BFF 的 8080）。
- 请求体用 Jackson 直接序列化 record，字段严格按第 4 节。
- **不要**带 Cookie / CSRF token / `X-Device-Fp`：专用链不需要，带上反而可能被会话链误判。

### 步骤 4：心跳循环 — 首绑注册 + 动态间隔

每 30s 发一次，启动后立即发一次：

```json
POST /api/public/instance/heartbeat
{
  "v": 1,
  "instanceId": "<本地 UUID>",
  "bootId": "<本次进程 UUID>",
  "seq": 1234,
  "startTime": 1763900000000,
  "pluginVersion": "2.1.0",
  "proxyVersion": "3.4.0"
}
```

读取 `data`：`displayName`、`viewers`、`reportIntervalMs`（无观众 30000 / 有观众 5000）、`instanceState`、`serverTime`。

- `displayName` 变化时更新本地缓存（用户在 N 页面改名后靠这里同步）。
- **保留心跳与 SSE 常驻**，只有 5s status 受 `viewers` 门控。
- 限频：心跳最快 5s 一次；status 最快 1s 一次（`instance_rate_limited` 会拒绝更频繁的调用）。

### 步骤 5：状态上报 — 只在有人看时开

当最近一次心跳的 `viewers > 0`，按 `reportIntervalMs`（通常 5s）上报：

```json
POST /api/public/instance/status
{ "v": 1, "instanceId": "<UUID>", "seq": 1235,
  "timestamp": 1763900030000, "data": { "online": 12, "tps": 34.5 } }
```

`data` 必须是 JSON 对象且 **UTF-8 ≤ 2KB**；N 不落库，只做内存快照并扇出给浏览器。响应 `data.accepted=true` 即可。

### 步骤 6：命令 SSE — 常驻 + 重连 + 409 自愈

建立连接：

```http
GET /api/public/instance/commands/stream?instanceId=<UUID>
Accept: text/event-stream
Authorization: Bearer nw_<43>
Last-Event-ID: <上一次收到的 id>     # 重连时带
```

`instanceId` **必填**（一把 key 可挂 3 台，服务端靠它区分）。服务端每 20s 发 `: ping`；**150s 主动断开**，客户端必须立即重连并带上最后收到的 `id`（N 会重放之后的缓存命令，最多 100 条）。

解析循环（伪代码）：

```java
String id = lastEventId;             // 持久化在内存即可，重连用
try (BufferedReader r = new BufferedReader(new InputStreamReader(conn.getInputStream(), UTF_8))) {
  for (String line; (line = r.readLine()) != null; ) {
    if (line.startsWith("id:"))   id = line.substring(3).trim();
    else if (line.startsWith("event:")) event = line.substring(6).trim();
    else if (line.startsWith("data:") && "command".equals(event)) {
      CommandFrame f = mapper.readValue(line.substring(5), CommandFrame.class);
      dispatch(f.commandId(), f.method(), f.params());   // 异步执行，别阻塞读循环
    }
  }
}
// EOF / 异常 → 立即重连，Last-Event-ID = id（无需 sleep 等待 150s）
```

`command` 帧的 `data` 形状：

```json
{ "eventId": 7, "commandId": "<32 位 id>", "method": "broadcast",
  "params": { "message": "hello" }, "issuedAt": 1763900030000 }
```

**409 `instance_conflict` 处理（关键自愈）**：说明同 key 同 UUID 已有活连接（克隆机器）。插件应：

1. 生成**新 UUID**并写回 H2 `instance_id`；
2. 用新 UUID 重新心跳注册、重新建 SSE；
3. 告警一次（说明检测到克隆），不要无限在原 UUID 上重试。
   > 注意：轮换 key（`vcx remote set`）时 UUID 保持不变，不走这条分支。

### 步骤 7：RPC 白名单与结果回传

V 侧自己维护白名单，未知 method 直接回 `ERROR`，不要反射执行任意方法：

| method | 参数 | 说明 |
|---|---|---|
| `status` | 无 | 返回当前运行状态摘要 |
| `onlinePlayers` | 无 | 返回在线玩家数/列表摘要 |
| `broadcast` | `{"message":"..."}` | 广播消息 |
| `reload` | 无 | 重载插件 |

执行完（成功/失败/超时都要回）：

```json
POST /api/public/instance/commands/{commandId}/result
{ "commandId": "<帧里的 commandId>", "result": "OK", "data": { ... }, "error": null }
```

`result` 只允许 `OK` / `ERROR` / `TIMEOUT`；`error` ≤512 字符。响应 `data = {"accepted":true,"commandId":"..."}`。

**结果用 H2 outbox 落地后再发**：网络失败按退避重试，避免插件重启丢结果。N 的浏览器 SSE 收到后把结果推给前端“命令记录”；结果本身不写 MySQL。

---

## 4. 端点与载荷速查

| 方法 | 路径（相对 `/api/public/instance`） | 频率 / 条件 | 返回 `data` |
|---|---|---|---|
| POST | `/heartbeat` | 30s 常驻，首绑注册 | `v, instanceId, displayName, serverTime, viewers, reportIntervalMs, instanceState` |
| POST | `/status` | `viewers>0` 时按 5s，≤2KB | `accepted, serverTime` |
| GET | `/commands/stream?instanceId=<UUID>` | SSE 常驻，150s 重连 | `text/event-stream` |
| POST | `/commands/{commandId}/result` | 每条命令一次 | `accepted, commandId` |

所有 JSON 业务响应统一外壳：`{"success":true,"code":"...","message":"...","data":{...}}`；**SSE 帧是裸 JSON，不包外壳**。

---

## 5. 错误码与处置动作

插件**按 `.code` 分支，不要只看 HTTP 状态**：

| code | HTTP | 含义 | V 侧动作 |
|---|---|---|---|
| `instance_unauthorized` | 401 | key 无效 / 已吊销 / 格式错 | 停止全部出站并告警；**不要**自动清 key 或重新生成 |
| `instance_forbidden` | 403 | key 缺所需 scope | 告警，提示在 N 重新签发带 `rpc:execute` 的 key；不重试 |
| `instance_limit_exceeded` | 403 | 该 key 已有 3 台未移除实例 | 停止自动纠正，提示用户在「我的实例」里移除一台；不重试 |
| `instance_conflict` | 409 | 同 `(key_id, instanceId)` 已有活 SSE | **换新 UUID 写回 H2 并重连**（见步骤 6） |
| `instance_rate_limited` | 429 | 上报过快 | 退避；心跳 ≥5s、status ≥1s |
| `instance_bad_protocol` | 400 | UUID 格式错 / 缺字段 / status >2KB | 修正载荷，告警一次 |
| `instance_offline` | 503 | 目标实例无活 SSE（下发侧错误） | 插件通常收不到；记录即可 |
| `instance_integration_disabled` | 503 | N 侧部署关闭了实例集成（`INSTANCE_INTEGRATION_ENABLED=false`，默认） | **停止全部出站并长退避（≥10 分钟）**；不要执行 409 的“换 UUID”恢复，也不要清 key |
| `not_found` | 404 | 实例未注册 / 凭据不存在 | 重新心跳注册；持续出现则告警 |

> 管理端「实例运营」页只展示开关状态与基于现有表的统计（窗口内活跃实例/用户、命令计数），不在运行时改开关。

---

## 6. 安全要求

- 明文 key 只在 `vcx remote set` 的输入参数中出现；落盘加密、日志脱敏、异常栈不外泄。
- 不把 key 写进配置文件、`identity.json`、崩溃报告或遥测数据。
- key 格式/权限校验完全交给 N；V 只负责“带上”和“收到 401 就停”。
- 一把 key 可给最多 3 台机器共用；新增机器只需在 N 自助页签发后 `vcx remote set <同一把 key>`。

---

## 7. 联调验收清单

- [ ] `vcx remote set` 后再执行，H2 里 `instance_id` 不变；换 key 后 `display_name` 不变。
- [ ] 首次心跳后 N 自助页出现 `instance-xxxxxx` 实例；N 改名后下一次心跳回显新名字。
- [ ] 浏览器全关 → 心跳响应 `viewers=0`、`reportIntervalMs=30000`，5s status 停止但心跳/SSE 不断。
- [ ] 浏览器打开 → `viewers>0`，5s status 到达，浏览器实时看到状态。
- [ ] 普通用户下发 `broadcast` → 插件收到 `command` SSE → 执行 → POST result → 页面显示 OK。
- [ ] 管理员下发命令到任意实例同样成功；普通用户下发他人实例被拒（404 `not_found`，不暴露他人实例是否存在）。
- [ ] 两台插件配同 key 且克隆 UUID → 后到者 409 → 自动换 UUID 重连 → 两台独立在线。
- [ ] SSE 跑满 150s 断开后带 `Last-Event-ID` 重连，断开期间的命令被重放且不重复执行（按 `commandId` 幂等）。
- [ ] 第 4 台机器首绑返回 `instance_limit_exceeded`；移除一台后可重新绑定。
- [ ] 吊销 key 后下一次请求 401 `instance_unauthorized`，插件停连告警。
- [ ] 抓包确认请求无 Cookie / CSRF / `X-Device-Fp`，只有 `Authorization` 与业务 JSON。

---

## 8. N 侧验证记录

- 后端：`.\\gradlew.bat :nitrowater-server:test :nitrowater-bff:test --no-daemon` → `BUILD SUCCESSFUL`
- 前端：`npx eslint`（新增/改动文件 0 error）、`npx vite build` 通过。
- 已知存量问题（与本次改动无关）：`nitrowater-web/src/features/admin/AdminPlugins.vue` 的 `npm run build` 类型错误仍存在，本次未触碰该文件。
