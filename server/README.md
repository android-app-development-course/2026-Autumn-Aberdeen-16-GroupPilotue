# GroupPilot 独立后端

本机单实例服务，使用 Node.js 24.14+、`node:http`、`node:sqlite` 和本地文件目录。Android 客户端通过 REST API 使用本服务。DeepSeek 作业解读、分工、延期解释、成果对比与贡献解读均为可选功能，未配置密钥时仍可使用手动流程和规则核算。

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

## DeepSeek

在后端进程设置 `DEEPSEEK_API_KEY`（也可用 `AI_API_KEY`），或将下列两行放入 Git 忽略的 `server/.env`，只在本机填入密钥。环境变量优先，修改后重启后端。Android 无需设置密钥，禁止将密钥填入客户端服务地址、命令参数、截图或提交记录。

```dotenv
DEEPSEEK_API_KEY=
AI_MODEL=deepseek-flash
```

启动入口读取配置，按照 [DeepSeek 官方协议](https://api-docs.deepseek.com/zh-cn/)向固定的 HTTPS 地址发送非流式请求，默认模型为 `deepseek-flash`，可改为 `deepseek-v4-pro`。使用 [JSON Output](https://api-docs.deepseek.com/zh-cn/guides/json_mode/)，不跟随重定向。请勿把带付费密钥的本机服务直接暴露在公网，公开注册的用户可以自行创建项目。部署前应增加账户授权和费用配额。

### 数据、费用与边界

- 每次由发起人确认授权。解读发送当前版本提取的原文和手动标注，最多 600 段、32000 个字符。分工发送勾选的要求和引文、成员代号、技能、空闲时间、项目内工作量与剩余分数。重新分工另发送所选任务的标题、分值、分摊和负责人代号。成果检查发送工作项标题、说明、验收标准、本人的细则与当前材料文字。原文及自由文本可能包含个人信息，发送前应人工检查。
- 新增的版本对比发送前后两版解析文字与可选验收标准；风险解释发送风险等级、逾期天数、依据和可开始任务标题；动态调整发送成员技能与空闲时间、未提交任务标题、分值、分摊和截止日期；贡献解读只发送成员代号、任务代号及核算数字，不发送姓名或任务标题原文。各请求均需发起人显式同意，并保存来源指纹，资料变化后旧结果标记为陈旧。
- 每次文字分析最多请求一次。转写将完整录音分为 1 至 3 段逐段发送，每段一次。上传、刷新、投票和重启不触发新调用。每小时全服务上限为 20 次（包含原有分析与新增分析），按计划发送段数预留，单次超时 90 秒。超时也可能计费，重试需手动确认。未配置时请求返回 `AI_DISABLED`，历史结果仍可读。
- `003_ai.sql` 将任务、校验后的建议、证据引用、置信度及提案关联存入 `ai_jobs`。中断时标记失败，重新生成失败不覆盖已有成功结果。系统只校验引文确实在指定原文里，翻译含义、分工适合程度及置信度仍需核对。

### API

下表省略统一的 `/api` 前缀。所有在组成员均可对最新材料发起分析，包括其他成员的材料。非成员无法读写，归档后只读，所有分析请求需要 `consent:true`。分析不会直接修改计划或进度。

| 方法和路径 | 使用方法 |
|---|---|
| GET `/materials/:id/ai` | 读取配置状态、可用预算、证据版本 `stamp`、计划依据版本 `planStamp`、最新任务 `job`、最近的成功解读 `analysis` 及其分工 `plan`。任务状态依次为 queued、running、completed 或 failed |
| POST `/materials/:id/ai` | 解读传 `{"kind":"requirements","consent":true,"stamp":"从 GET 取得的 stamp"}`。分工传 `{"kind":"plan","consent":true,"stamp":"从 GET 取得的 planStamp","analysisId":"解读 id","selected":[1,2]}`。序号从 1 开始。返回任务 ID，轮询同一路径的 GET |
| POST `/ai/:planId/propose` | 新增任务由组长或管理员提交 `tasks` 数组，逐项保留或编辑 title、description、criteria、ownerId、shares、points、dueAt 和 after。after 引用草稿中更小的编号。重新分工时任何成员都能提交，每项仅含 itemId、ownerId 和 shares |
| POST `/materials/:id/ai` | 转写传 `kind=transcribe` 和 `stamp`。成果检查传 `kind=assessment`、`itemId` 和下方获取的 `assessment.stamp` 作为 stamp |
| GET `/materials/:id/ai?itemId=工作项ID` | 获取本人该材料与任务的最新检查、证据引用、个人细则和直接依赖此任务的后续任务。job 的 step 与 segments 表示转写的当前段和总段数 |
| POST `/ai/:id/apply-progress` | 本人核对后传 note 及 updates 数组（每条含 checkpointId、achieved）。没有个人细则时传 note 与 percent，确认创建「成果自评」。只可确认一次 |

智能分工一次最多 10 项、40 位成员。新增任务使用剩余基础分，建议日期按北京时间当日 23 时 59 分换算。预算为零时从 GET 的 adjustable 中选取未提交任务，生成分工请求另传 taskIds。只用任务和成员信息时指定 `taskOnly:true`，省略 selected 与 analysisId，不发送材料或引文。此时仅允许提交原草稿中选定任务的负责人、分摊变更，过滤未改变的项目。系统在 SQLite 保存点预演，再复用计划审批。全部投票通过时复查版本、成员与证据。模型无权验收或修改积分。

### 录音与个人进度

语音转写需在启动后端的环境提供 `ffmpeg`，或设置进程环境变量 `FFMPEG_PATH` 指向其可执行文件。使用 [DeepSeek 语音识别](https://api-docs.deepseek.com/zh-cn/guides/asr/) 时，本机将 WAV、OGG、MP3、M4A、FLAC 转为单声道 16 kHz PCM WAV，按时长在静音附近分段。一次发送一段，时间标注对应片段范围，不能逐词定位。全部成功后才更新活动证据，失败时保留旧转写和手动标注。

`004_assessment.sql` 保留旧解读与审批关联，并增加音频段数、成果检查和确认时间。确认时校验任务、材料、用户与进度版本。只有检查发起人且具备分摊或负责该任务才能更新个人进度。已提交、已完成或争议中的任务不可写。分析基于文字层、截图 OCR、音频转写和人工标注，不直接判断图片布局或视频。

`npm.cmd test` 与 `scripts/android-check.js` 使用注入的本地模型响应，不会读取本机密钥或产生 API 费用。

真实 API 冒烟检查需先配置密钥，确认本次费用和可发送数据后，在 `server` 目录运行：

```powershell
node scripts\live-ai-check.js --yes
```

脚本使用临时数据库与虚构作业，调用 5 次真实模型：作业要求解读、多版本成果对比、AI 风险解释、动态分工草稿（提交后由两名虚构成员确认），以及贡献解读与报告快照完整性校验。结束后清理临时数据，只打印模型名和结果摘要，不输出密钥。模型可能回显无害的附加元数据，各验证器只保留已校验的业务字段，引文真实性、编号、分摊和篇幅限制仍严格检查。该脚本只验证后端与真实提供商，不替代 Android 界面联调。

模拟器演示前，可用空数据目录启动一个不调用模型的虚构项目：

```powershell
$env:DATA_DIR = Join-Path $env:TEMP 'grouppilot-demo'
$env:PORT = '8080'
node src\start.js
# 另开终端，仅对上述空演示库运行
node scripts\demo-seed.js http://127.0.0.1:8080
```

`demo-seed.js` 创建 `alicedemo`、`bobdemo`（演示口令由脚本打印）、一个课程与项目、两版成果报告和四项任务（两项已验收、一项已延期、一项受前置阻塞），不发起真实 AI 请求；若中途重启，请复用同一个 `DATA_DIR`。脚本拒绝在已有同名账号的库上重复运行。

### 延期预测、风险预警与动态调整

`GET /projects/:pid/risks` 返回当前计划版本、生成时间、`stamp`、按规则计算的 `risks` 与 `ready`。预测按依赖拓扑顺序计算：已完成任务不计风险；未完成任务按阶段（待开始 8h、进行中 24h、待确认 48h）乘以剩余比例估算，并结合前置任务预计完成时间、当前进度、验收结果与截止时间判断延期；结果包含预计完成时间、逾期天数、余量小时、影响路径和中文依据。上游延期会沿依赖传递。规则预测不调用模型。

| 方法及路径 | 使用方法 |
|---|---|
| POST `/projects/:pid/risks/explain` | 传 `consent:true` 和 `stamp`。为全部延期风险生成中文解释与建议，任务与风险逐条对应。结果验证后才保存；模型不改日期、负责人、分摊或积分 |
| POST `/projects/:pid/adjustment-drafts` | 传 `consent:true` 和 `stamp`。AI 在未提交、未验收且没有提交记录的任务中提出负责人、分摊或截止日期调整草稿，最多 12 项。返回任务 ID，轮询 `GET /projects/:pid/risks` 的 `adjustmentJob` 与 `adjustment` |
| POST `/adjustment-drafts/:id/propose` | 仅草稿发起人可提交 `reason` 与 `changes`（每条含 `itemId`、`patch`）。`patch` 仅可包含 `ownerId`、`shares`、`dueAt`。草稿来源或计划版本变化时返回 409。此接口把选中调整提交为普通计划提案 |

动态分工草稿不会直接修改任务。提交后仍复用计划提案的版本检查、权限和受影响成员逐一确认；一人拒绝即关闭，全部同意后在同一事务内应用。归档项目只读，关闭 AI 时仍可查看规则预警并手动提交计划提案。

### 多版本对比、贡献解读与报告快照

| 方法及路径 | 使用方法 |
|---|---|
| GET `/materials/:id/compare?previousId=…&itemId=…` | 比较同一材料系列的当前版本与更早版本（省略 `previousId` 时取上一版本）。返回 `canCompare`、`reason`、可用版本、来源指纹 `stamp`、可选工作项标准、最近结果 `result` 与任务 `job`。未解析、跨系列、非更早版本或超长时返回不可比原因 |
| POST `/materials/:id/compare` | 传 `previousId`、`consent:true`、`stamp`。模型列出新增、已解决、仍缺失项，每条引文必须逐字来自对应版本的指定来源，验证后保存。返回任务 ID，轮询 GET |
| GET `/projects/:pid/contribution` | 返回规则核算的完整 `report`（成员得分、占比、逐项公式、待验收/争议与复算结果）、是否可发起 AI 解读、`stamp` 与最近解读。全组已确认积分为零时成员 `percent` 为 `null` |
| POST `/projects/:pid/contribution/explain` | 传 `consent:true` 和 `stamp`。只发送成员与任务代号、积分、验收比例、分摊比例及状态。结果逐条对应成员与任务，仅作核对参考，不改变结算或验收 |
| GET / POST `/projects/:pid/reports` | GET 列出项目报告快照；POST 传 `includeExplanation` 生成新快照。请求人须能读取项目。快照冻结计划版本、核算结果、任务明细、证据依据、复算结果和可选 AI 解读，生成后不可修改 |
| GET `/reports/:id` | 读取单份快照，返回 `digest` 与 `integrity`。`integrity` 表示当前保存内容与生成时的数据指纹一致 |

报告快照使用规范化 JSON 的 SHA-256 指纹，不是电子签名；用于发现意外改写与核对导出内容。可随时重新生成新快照，历史快照保留并继续可读。所有 AI 结果都绑定生成时的来源 `stamp`；计划、成员、证据或贡献记录变化后，界面标记为陈旧并允许手动重试。`005_insights.sql` 保存对比、风险解释、调整草稿、贡献解读与报告快照及其来源、状态和提案关联。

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

`npm.cmd test` 通过真实回环端口访问 API。测试覆盖账号与会话、成员审批、跨项目权限、文件版本与失败重试、并发确认、重启恢复、贡献争议、计划拆分、站内提醒，以及延期预测、风险预警去重、AI 解释、动态调整审批、多版本对比引文定位、AI 贡献解读、报告快照完整性及未配置 AI 时的手工流程。文件用例读取仓库中的中文 PDF、第一阶段 PPTX 和 UI 层级图，另动态生成 DOCX 测试样本及 WAV 音频。请保留仓库相对路径。

部署时使用单进程和持久磁盘，保持数据目录私有。外网访问前配置 HTTPS 反向代理、请求大小与访问控制，按实际使用量安排备份和磁盘监控。SQLite 版本不支持多个服务实例共用数据目录。PostgreSQL 和对象存储尚未接入。

1. 备份前停止实例，复制完整 `DATA_DIR` 到独立受限目录，包括 SQLite 相关文件及 `uploads/`，两者须取同一时刻的副本。
2. 恢复时将备份复制到新目录，设置 `DATA_DIR` 指向该目录，保留原目录用于回滚。使用相同代码和锁文件执行 `npm.cmd ci --ignore-scripts` 和 `npm.cmd run migrate`。
3. 启动后检查健康接口、登录、历史结算与原件下载。确认数据一致后切换流量。
