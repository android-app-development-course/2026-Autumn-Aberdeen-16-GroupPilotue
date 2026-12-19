# GroupPilot 独立后端

本机单实例服务，使用 Node.js 24.14+、`node:http`、`node:sqlite` 和本地文件目录。Android 客户端通过 REST API 使用本服务。本服务不需要 AI 配置，不调用外部模型，不实现自动转写或 AI 规划。

## 运行

在仓库根目录的 PowerShell 中执行。首次准备依赖时需要 npm 仓库或本机缓存。已有完整 `server/node_modules` 时可直接启动。

```powershell
cd server
npm.cmd ci --ignore-scripts
npm.cmd start
```

默认监听 `127.0.0.1:8080`。另开终端检查。

```powershell
curl.exe -i http://127.0.0.1:8080/health
curl.exe -i http://127.0.0.1:8080/api/me
```

预期第一个请求返回 HTTP 200 和 `{"status":"ok","database":true}`，第二个返回 HTTP 401。前台运行时用 Ctrl+C 停止。Node 24.14 的 SQLite 实验性提示是运行时警告。

| 命令或环境变量 | 用途 |
|---|---|
| `npm.cmd run migrate` | 应用尚未执行的 SQL 迁移，启动时也会自动执行 |
| `npm.cmd run seed` | 可选。读取 `SEED_ACCOUNT` 和 `SEED_PASSWORD`，仅为新建的本地测试账号创建一门课程。重复执行跳过已有账号 |
| `npm.cmd test` | 运行真实 HTTP、数据库、文件、解析和多用户集成测试。使用临时目录与随机端口，不需要先启动服务 |
| `HOST`、`PORT` | 覆盖监听地址及端口。模拟器通过 `http://10.0.2.2:8080` 访问宿主机 |
| `DATA_DIR` | 默认 `server/data`。内含 `group.sqlite`、`uploads/` 和首次 OCR 后生成的 `ocr/` |

无需种子数据即可注册。不要把口令、会话令牌、用户文件或生产配置放进仓库。应用数据、日志和依赖已加入忽略列表。修改 `DATA_DIR` 时应使用仓库外的私有绝对路径。Android Release 和远程部署使用 HTTPS，调试 HTTP 仅用于可信本机。

## HTTP 约定

除 `GET /health` 外，以下路径均省略前缀 `/api`。注册、登录公开，其余接口需要 `Authorization: Bearer <token>`。除文件上传外，写入使用 `application/json`。所有时间为 Unix 毫秒，ID 为服务端生成的字符串。成功返回 200 和对象、数组或文件。错误返回 `{code,message,details}`，常见状态有 400 参数错误、401 会话无效、403 越权、404 不存在、409 状态冲突、413 过大、415 格式错误、429 限流。遇到 409 请先刷新服务端状态。

### 从注册到第一笔结算

下面的 PowerShell 示例可在服务运行时执行，生成两名独立用户。用户名随机，密码和令牌只保存在当前进程变量中。示例会向当前实例写入数据。仅在本地验收环境运行。

```powershell
$api = 'http://127.0.0.1:8080/api'
function Invoke-GroupPilotPost($path, $payload, $headers = @{}) {
    $body = [Text.Encoding]::UTF8.GetBytes(($payload | ConvertTo-Json -Depth 10 -Compress))
    Invoke-RestMethod -Method Post -Uri "$api$path" -Headers $headers -ContentType 'application/json' -Body $body
}
$tag = [Guid]::NewGuid().ToString('N').Substring(0,8)
$a = Invoke-GroupPilotPost '/auth/register' @{account="a$tag";password=[Guid]::NewGuid().ToString('N')}
$b = Invoke-GroupPilotPost '/auth/register' @{account="b$tag";password=[Guid]::NewGuid().ToString('N')}
$ha = @{Authorization="Bearer $($a.token)"}
$hb = @{Authorization="Bearer $($b.token)"}
$course = Invoke-GroupPilotPost '/courses' @{code='HCI';name='人机交互';term='2026 秋'} $ha
$project = Invoke-GroupPilotPost '/projects' @{courseId=$course.id;name='交互设计大作业'} $ha
$path = "/projects/$($project.id)"
$inv = Invoke-GroupPilotPost "$path/invitations" @{account=$b.user.account} $ha
$joined = Invoke-GroupPilotPost "$path/join" @{code=$inv.code} $hb
$shares = @{}
$shares[$a.user.id] = 75
$shares[$b.user.id] = 25
$item = Invoke-GroupPilotPost "$path/items" @{title='汇报稿';ownerId=$b.user.id;points=10;criteria='提交完整讲稿';shares=$shares} $ha
$submission = Invoke-GroupPilotPost "/items/$($item.id)/submissions" @{text='讲稿第一版'} $hb
$result = Invoke-GroupPilotPost "/submissions/$($submission.id)/confirm" @{accepted=100} $ha
$result.members | Select-Object displayName,score,percent
```

预期 A 得 7.5 分、B 得 2.5 分。用文件提交时先通过 multipart 上传，将返回的 `id` 放在提交请求的 `fileId` 字段。可执行的文件流程见 [flow.test.js](test/flow.test.js)。

### 账号、角色和邀请

| 方法及路径 | 请求与规则 |
|---|---|
| POST `/auth/register`、`/auth/login` | `account,password`，注册可选 `displayName`。账号 2–64 字，密码 8–128 字。返回 `user,token,expiresAt` |
| POST `/auth/logout`、`/me/password` | 退出撤销当前会话。改密提交 `oldPassword,newPassword`，全部旧会话失效，返回新会话 |
| GET / PATCH `/me` | `displayName,phone,email,avatar,skills,availability`。头像为小型 JPEG/PNG Data URL 或 null |
| GET / POST `/courses` | 新建需要 `code,name,term`。可见本人课程和已加入项目的课程 |
| GET / POST `/projects` | 新建需要本人 `courseId,name`，可选 `groupName,totalPoints,requireApproval`，默认总分 100 |
| GET / PATCH `/projects/:pid` | 管理员或组长可改名称、组名、审批设置。仅组长可改 `archived`，归档锁定项目写操作 |
| GET `/projects/:pid/members` | 在组成员、角色、技能和时间 |
| PATCH / DELETE `/projects/:pid/members/:user` | 组长可设 `role` 为 `admin` 或 `member`。管理员仅可移除普通成员 |
| POST `/projects/:pid/leave` | 组长不可离组。有未完成任务、分摊或未决投票时先交接或处理提案。保留历史记录 |
| GET / POST `/projects/:pid/invitations` | 管理者创建或列出邀请。指定 `account` 定向邀请，否则创建邀请码。可选 `hours`、`maxUses`，默认 72 小时、1 次 |
| GET `/invitations`、DELETE `/invitations/:id` | 查看本人收到的有效邀请。管理者可撤回，受邀人可拒绝 |
| POST `/invitations/resolve`、`/projects/:pid/join` | 均传 `code`。参与审批的申请在批准前没有项目访问权 |
| GET `/me/joins`、`/projects/:pid/joins` | 本人的申请、管理者查看项目申请。含项目名，待审批的邀请被撤销、用尽或超时会显示 expired |
| POST `/joins/:id/decision` | 管理者提交 `approve` 布尔值。批准时再次校验有效期与次数 |

密码使用带独立随机盐的 scrypt。会话令牌有效期 7 天，仅将摘要写入数据库。服务端从会话确定用户，不接受代填的操作人身份或积分。

### 工作项、进度与计划

- `GET /tasks` 返回本人活跃项目的相关工作项。`GET /projects/:pid/items` 返回项目任务。`GET /items/:id` 返回单项、分摊、依赖、阻塞项和手动细则。
- 管理者通过 `POST /projects/:pid/items` 新建任务。必填 `title,ownerId,points,criteria,shares`。基础分为正整数，分摊为用户 ID 到百分数的对象，最多两位小数，合计 100。可选 `description,dueAt,delivery,location,dependencies`，依赖为同项目工作项 ID 数组。不能形成环路或超出项目预算。
- `PATCH /items/:id` 传当前 `version` 和 `stage`，手动切换 `todo`、`doing`。提交后由服务端切换 `pending`，100% 验收后为 `done`。前置任务未全部验收或在争议中时，后续任务可记录进度，但不能提交或验收。
- `POST /items/:id/checkpoints` 传 `title,target,unit`，为自己创建量化细则。`POST /items/:id/progress` 传 `checkpointId,version,achieved`，可附 `note,fileId`。也可只写进度说明和佐证文件。`GET /items/:id/progress` 查看记录。自报进度不参与计分。
- `GET /projects/:pid/plans` 返回版本快照。正式修改用 `POST /projects/:pid/plan-proposals`，提交 `reason,baseVersion,changes`。每条变更指定 `itemId`，另选 `patch`、`remove:true` 或 `split`。例如 `{"itemId":"…","patch":{"dueAt":1800000000000}}`。拆分传完整子任务数组，基础分合计须等于原任务，下游依赖自动改指子任务。部分验收后可交接负责人，变更已计分的分摊需用修正流程。
- 服务器先在保存点中预演并回滚变更，确认后重新校验版本、依赖和预算。版本过期时由发起人撤回并重新提交。

### 文件与证据

| 方法及路径 | 用途 |
|---|---|
| POST `/projects/:pid/materials` | multipart/form-data 中传一个 `file`。续版传最新 `previousId`。返回文件 ID、SHA-256、版本和 `jobId` |
| GET `/projects/:pid/materials` | 项目文件、版本与当前解析状态 |
| GET `/materials/:id/versions`、`/materials/:id/download` | 列出版本，或校验摘要后下载该版本原件 |
| GET `/jobs/:id`、POST `/materials/:id/reparse` | 轮询 queued、running、completed、failed 以及进度、错误、元数据。重试生成新任务 |
| GET / POST `/materials/:id/evidence` | 读取最近成功提取的原文及人工证据，或补充 `text` 和定位字段。重试保留人工记录 |

单文件最高 20 MiB。支持 PDF 文字层（`page`）、PPTX（`slide`）、DOCX 和 UTF-8 TXT（`paragraph`，TXT 最大 2 MiB，按行定位）、PNG/JPEG（本地中英文 OCR，整图 `page:1`）。页码及段落从 1 开始。扫描 PDF 无文字时可手动补证或上传截图。Office 文档不执行宏，不解析外链。语音支持 WAV、MP3、M4A、OGG、FLAC，读取时长并限制为 5 分钟。人工记录 `startMs,endMs,text`，时间段必须在音频内。

解析任务写入 SQLite，独立 Node 子进程串行执行，超时 90 秒。重启时重新排队未完成任务。解析失败不影响原件下载和人工验收。OCR 有识别误差，原件为核对依据。

### 验收、争议、贡献和通知

| 方法及路径 | 规则 |
|---|---|
| GET / POST `/items/:id/submissions` | 列出提交历史，或由负责人、分摊成员选择 `fileId`、`link`、`text` 之一提交，另可带 `note,version` |
| POST `/submissions/:id/confirm` | 非提交人的项目成员传 `accepted` 取 0、50、100，可填 `reason`。返回新结算。重复验收返回 409 |
| POST `/projects/:pid/corrections`、`/projects/:pid/disputes` | `itemId,reason,changes` 和可选 `fileId`。允许修正 `accepted`（0–100 整数）、`shares`、`criteria`。异议未决冻结该项，普通修正待批准时保留旧值 |
| POST `/projects/:pid/contribution-claims` | 在既有工作项下补充线下贡献，传 `itemId,reason,changes.shares`，可附 `fileId`。重新分配原有分值 |
| GET `/projects/:pid/proposals`、`/proposals/:id` | 查看原值、提案、投票人与回执 |
| POST `/:type/:id/confirm` | type 取 plan-proposals、corrections、disputes、contribution-claims。投票传 `approve` 布尔值，发起人撤回传 `cancel:true` |
| GET `/projects/:pid/settlement`、`/projects/:pid/settlement/:user` | 全组或个人的计分明细，保留离组成员历史 |
| GET `/projects/:pid/report` | 下载 JSON，包含版本、计算依据、成员得分、提交 ID 和修正记录 |
| GET `/projects/:pid/audit?after=0` | 按递增 sequence 拉取审计事件，每批最多 500 条 |
| GET `/notifications`、POST `/notifications/:id/read` | 最近 500 条个人站内通知、标记已读 |
| GET / PATCH `/me/reminders` | `reminderHours` 为 0–168，默认 24。0 关闭周期提醒，不关闭验收、邀请和变更等事件通知 |

发起人、组长与受影响的在组成员均须明确投票。修正还需原提交人与验收人参与，不能自己单独批准。一人拒绝即关闭，全员同意后在同一事务中应用。到期前 24 小时、逾期及阻塞任务每分钟扫描一次，按用户和任务去重。当前采用 HTTP 拉取，无系统推送。

积分按基础分 × 已验收比例 × 实际分摊比例复算，计算使用整数百万分之一分。待验收及争议不计入。全组计分总额为零时 `percent` 返回 null。重新提交期间暂停计入该工作项，复验后按最新结果计一次。同一工作项重复内容返回原提交，同一项目内重复文件不能在其他任务重复计分。

## Android 联调

常规 Debug 包通过模拟器的 `10.0.2.2:8080` 访问本机，登录页会检查 `GET /health`。客户端在登录和刷新时读取账号、课程、项目、成员、任务、结算、邀请与入组申请。通知、材料、提案、版本和审计按页面拉取。Release 需要独立部署且具有效证书的 HTTPS 根地址。

[模拟器集成测试](../docs/CLIENT.md#模拟器集成测试)从仓库根目录运行。脚本 `server/scripts/android-check.js` 使用独立测试包和 18080 端口，创建临时数据目录，验证服务与应用重启后的状态，在结束时关闭测试实例并清理临时目录。

## 验收与运维

`npm.cmd test` 通过真实回环端口访问 API。测试覆盖账号与会话、成员审批、跨项目权限、文件版本与失败重试、并发确认、重启恢复、贡献争议、计划拆分和站内提醒。文件用例读取仓库中的中文 PDF、第一阶段 PPTX 和 UI 层级图，另动态生成 DOCX 测试样本及 WAV 音频。请保留仓库相对路径。

部署时使用单进程和持久磁盘，保持数据目录私有。外网访问前配置 HTTPS 反向代理、请求大小与访问控制，按实际使用量安排备份和磁盘监控。SQLite 版本不支持多个服务实例共用数据目录。PostgreSQL 和对象存储尚未接入。

1. 备份前停止实例，复制完整 `DATA_DIR` 到独立受限目录，包括 SQLite 相关文件及 `uploads/`，两者须取同一时刻的副本。
2. 恢复时将备份复制到新目录，设置 `DATA_DIR` 指向该目录，保留原目录用于回滚。使用相同代码和锁文件执行 `npm.cmd ci --ignore-scripts` 和 `npm.cmd run migrate`。
3. 启动后检查健康接口、登录、历史结算与原件下载。确认数据一致后切换流量。
