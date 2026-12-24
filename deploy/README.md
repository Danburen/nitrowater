# NitroWater 部署

> 单机 Linux + Docker，部署根 `DEPLOY_ROOT`（默认 `/opt/nitrowater`）。
> 首次部署见 [`docs/bootstrap.md`](docs/bootstrap.md)；本页是日常发版与运维。

## 拓扑

```
公网 nginx（TLS）
  ├── <WEB_DOMAIN>  → 127.0.0.1:8080  bff     SPA + /api/**
  └── <AUTH_DOMAIN> → 127.0.0.1:8090  account 登录 / OIDC / 管理端
容器内不发布：server 8081 · resource 8093 · mysql · redis · piston · qdrant

离线工具箱与插件文档均不在本单元部署：工具箱是独立静态镜像（nitrowater-tools），
插件文档链接由插件记录的 docsUrl 直接指向外部站点。
```

| 单元 | compose | 内容 | 谁部署 |
|---|---|---|---|
| infra | `deploy/docker/docker-compose.infra.yml` | mysql / redis（`edge` profile 带 nginx + 自动证书） | **人工** |
| account | `deploy/docker/docker-compose.account.yml` | SSO / OIDC，可独立发布 | `deploy.yml` |
| app | `deploy/docker/docker-compose.app.yml` | qdrant / piston / resource / server / bff | `deploy.yml` |

三份共享 `nitrowater-net`，启动顺序 `infra → account → app`。

## SSE / 长连接

门户的实时面（实例状态与命令回执、AI 回答）全部是 SSE，公网 nginx 是它们的必经一跳：

- `deploy/docker/nginx-proxy-client-body.conf` 在 **http 上下文**关掉 `proxy_buffering`，并把
  `proxy_read_timeout` 提到 3600s。nginx 默认"先收完再发"，不关这一层，应用侧刷得再勤也会被攒住。
- 上传**不开** `proxy_request_buffering off`：让边缘先把请求体收完再转给 BFF，慢客户端不会占住 BFF 线程。
- 应用侧心跳 20s（`SseKeepAlive`），emitter 150–180s 关闭；代理侧超时必须大于心跳间隔。
- 改完配置重建边缘：`docker compose --env-file deploy/docker/.env -f deploy/docker/docker-compose.infra.yml --profile edge up -d --force-recreate nginx-proxy`。
- 若以后在前面再加 CDN，同样要"不缓冲、不压缩、不缓存"三件事，否则会退回批量到达。

验证"逐帧到达"（只看 200 不够，要看时间轴）：

```bash
curl -N -H "Authorization: Bearer <api-key>" -H "Accept: text/event-stream" \
  "https://<WEB_DOMAIN>/api/public/instance/commands/stream?instanceId=<uuid>"
# 期望：先 ":connected"，之后每 20s 一条 ":ping"，状态帧随上报节奏陆续出现
```

## 发版

```bash
gh workflow run release.yml -f tag=v1.2.3   # 构建 + 上线
gh workflow run deploy.yml                  # 只上线：最新构建的镜像
gh workflow run deploy.yml -f tag=v1.2.3    # 只上线：指定 tag 的镜像
gh workflow run deploy.yml -f ref=<sha>     # 回滚：该 commit 的镜像
```

手工操作：

```bash
# 只重发身份服务或业务面
docker compose --env-file deploy/docker/.env -f deploy/docker/docker-compose.account.yml up -d --no-build
docker compose --env-file deploy/docker/.env -f deploy/docker/docker-compose.app.yml     up -d --no-build

# 换镜像 tag
ACCOUNT_IMAGE_TAG=<sha> APP_IMAGE_TAG=<sha> docker compose --env-file deploy/docker/.env \
  -f deploy/docker/docker-compose.app.yml up -d --no-build

# 发版前手工备份 / 探活
bash deploy/bin/backup_mysql.sh
curl -fsS http://127.0.0.1:8080/api/public/ping
```

`.env` 和 `.env.prod.secrets` 两个都带上（`--env-file` 可重复）。

infra 改动后手动拉起：

```bash
docker compose --env-file deploy/docker/.env -f deploy/docker/docker-compose.infra.yml up -d
docker compose --env-file deploy/docker/.env -f deploy/docker/docker-compose.infra.yml --profile edge up -d
```

## 回滚

| 场景 | 动作 |
|---|---|
| 应用异常，数据没问题 | `deploy.yml` 填 `ref=<上一个 sha>`，`tag` 留空 |
| 只回身份服务 | `ACCOUNT_IMAGE_TAG=<sha> … up -d --no-build` |
| 迁移把数据改坏 | 停 app/account → 恢复发版前的 dump → 回上一个 sha |
| 关公网入口 | `docker compose -f deploy/docker/docker-compose.infra.yml --profile edge stop nginx-proxy acme-companion` |

回滚不要用 `release`（会重建镜像）。

## 备份与恢复

```bash
bash deploy/bin/backup_mysql.sh      # 三库全量 → deploy/backups/nitrowater_all_<时间>.sql.gz
bash deploy/bin/backup_resource.sh   # 资源快照 → deploy/backups/resource/<时间>/
```

`deploy.yml` 每次发版前自动备份 MySQL。另建议加入 crontab：

```bash
0  3 * * * /opt/nitrowater/deploy/bin/backup_mysql.sh    >/dev/null 2>&1
30 3 * * * /opt/nitrowater/deploy/bin/backup_resource.sh >/dev/null 2>&1
```

恢复（先停应用）：

```bash
docker stop nitrowater-bff nitrowater-server nitrowater-resource nitrowater-account
gzip -dc deploy/backups/nitrowater_all_<时间>.sql.gz | docker exec -i nitrowater-mysql mysql -uroot -p
rsync -a --delete deploy/backups/resource/<时间>/ "$RESOURCE_DATA_DIR"/
```

`RESOURCE_DATA_DIR` 必须一起恢复。Qdrant 索引可重建；需要冷备时：

```bash
docker run --rm -v nitrowater-qdrant:/qdrant/storage -v "$PWD":/backup alpine \
  tar czf /backup/qdrant-$(date +%F).tgz -C /qdrant/storage .
```

## 运维脚本

| 用途 | 脚本 |
|---|---|
| 环境自检 / 部署门禁 | `check-env.sh` |
| 生成 JWT 密钥 | `gen-keys.sh` |
| 按模板同步 `.env`（补新键、删废弃键、刷新注释） | `sync-env.sh` |
| 备份 MySQL（三库全量） | `backup_mysql.sh` |
| 备份资源字节 | `backup_resource.sh` |
| 给 Piston 装 / 升级语言包 | `install-piston-runtimes.sh` |
| 手工建「用户名 + 密码」账号 / 重置其密码 | `create-account.sh` |
| 运维 UI 隧道 | `ops-tunnel.sh` |

全部是 `.sh`：Windows 用 Git Bash 或 WSL。

## 离线工具箱 / 插件文档

- 离线工具箱在仓库内 `nitrowater-tools/` 独立构建。CI 会随发版推送
  `ghcr.io/<owner>/<repo>/tools:<tag>`；外部服务自行拉取该镜像部署，本站 compose 不启动它。
  手工构建：`docker build -f nitrowater-tools/Dockerfile -t nitrowater-tools:local .`（无任何构建参数）。
  工具站不回连门户；反向入口在门户侧，用 `VITE_OFFLINE_TOOLS_URL`（GitHub 仓库变量，默认
  `https://tools.example.com`）以 `_blank` 打开，跳转后两边完全独立。
- 插件文档不再由本站托管。管理端在插件表单里手工填写 `docsUrl`（完整外部 URL），
  插件详情页直接跳转；BFF 不再有 `/plugin/**` 代理或 `/docs/velochatx/**` 重定向。

## Piston 加语言

```bash
bash deploy/bin/install-piston-runtimes.sh rust            # 索引里最新版
bash deploy/bin/install-piston-runtimes.sh rust:1.72.0     # 指定版本
bash deploy/bin/install-piston-runtimes.sh --list          # 可装的包 / 版本
bash deploy/bin/install-piston-runtimes.sh --upgrade       # 有新版才装
```

已装的会 `skip`，装完自动重启 piston；包在 `/piston` 卷里。不要用 `POST /api/v2/packages`。

## 运维入口

`bash deploy/bin/ops-tunnel.sh --host <host>`；不要改 `OPS_BIND`。

## 监控（Uptime Kuma）

`deploy.yml` 每次发版会自动 `up -d` 该单元（也可手工单独起停 / 升级，数据卷保留）；复用 infra 的 edge（nginx-proxy + acme-companion）自动签发 HTTPS。

```bash
# DNS：status.nitrowater.site → 本机公网 IP（首次签发建议 DNS-only，不套 CDN 代理）
docker compose --env-file deploy/docker/.env -f deploy/docker/docker-compose.monitor.yml up -d
docker logs --tail 100 nitrowater-uptime-kuma
```

- 入口：`https://status.nitrowater.site`（管理端），公开状态页在 `/status/<slug>`。
- 容器只绑 `127.0.0.1:3001`，只连 `nitrowater-net`，不挂 docker.sock，不加入 `runner-net`。
- 数据卷：`nitrowater-uptime-kuma`（`/app/data`）。升级改镜像 tag 后重新 `up -d` 即可。
- 单机监控是同生共死：整机掉线时 Kuma 与状态页一起不可达，也无法发告警；
  公网可用性需再配一个站外探针（另一台机器 / 外部免费监控）盯 `status.nitrowater.site`
  与 `https://<WEB_DOMAIN>/api/public/ping`。

## 手工建账号

```bash
bash deploy/bin/create-account.sh -u opsbot              # 交互输入密码，角色 USER
bash deploy/bin/create-account.sh -u opsbot -r ADMIN     # 建（或补）管理员角色
bash deploy/bin/create-account.sh -u opsbot --force      # 只重置密码
printf '%s' "$PASS" | bash deploy/bin/create-account.sh -u opsbot   # 无人值守
```

用户名 4–20 位 `[A-Za-z0-9_]`，密码 8–20 位且含大小写和数字；账号不带手机 / 邮箱，只能用户名密码登录。

## 三条规则

1. `deploy/` 是发布产物，不要手改。
2. 宿主机只保留状态：`.env`、`.env.prod.secrets`、`keys/`、`content/`、`backups/`、`RESOURCE_DATA_DIR` 与数据卷。
3. 换机器 = 搬上面这些状态加数据卷。

容器均为 `restart: unless-stopped`，服务器重启后自动拉起；登录会话保存在 `nitrowater-redis` 卷里。

## 安全红线

- `CORS_ALLOWED_ORIGIN_PATTERNS` 禁止 `*`。
- `PUBLISH_BIND` / `OPS_BIND` 保持 `127.0.0.1`。
- 上传只允许 `ROLE_ADMIN` / `ROLE_SUPER_ADMIN`；`RESOURCE_UPLOAD_ENABLED=false` 可整面关闭。
- `piston` 只连 `runner-net`，不要接回 `nitrowater-net`。
- `/actuator/**`、`/internal/**` 不对公网开放。

## 先验三条

```bash
curl -fsS http://127.0.0.1:8080/api/public/ping                                  # pong
curl -s -o /dev/null -w '%{http_code}\n' https://<WEB_DOMAIN>/actuator/health      # 404/401，不能 200
curl -sI https://<WEB_DOMAIN>/api/ai/status | head -1                             # 401
```
