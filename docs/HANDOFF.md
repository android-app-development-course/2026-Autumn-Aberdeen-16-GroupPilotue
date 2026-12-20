# HANDOFF · GroupPilot 全栈接手说明

> **2026-12-20 交接请先看 [NEXT_AI.md](NEXT_AI.md)。** 下文记录早期 UI 演示版的情况。后端、Android 联调与多项 AI 功能已完成。第 3 节的缺口清单和第 8 节的指令已过时，接手时请先保留本地未提交的文件。

> 更新：2026-12-19。基线：本地 `main` = `d168aeb`（Android LED Ver0.3），远端 `067d9cf`（`mid`：Demo PPT/视频与 `docs/ui-map/`，不改代码）。
> 先读根目录 [AGENTS.md](../AGENTS.md)、[README.md](../README.md)，再读本文件；客户端操作细节见 [CLIENT.md](CLIENT.md)。

## 1. 任务目标（先纠正前提）

**这不是只做 UI 原型的项目，最终要交付能用的完整产品 + 后端。** Android 客户端现有页面只是起点；后端、AI、真实文件处理、数据持久化、多用户同步和贡献治理都要完成。

产品定义和功能清单以 [README.md](../README.md) 为准，核心包括：

- 真实账号体系：注册、登录、个人资料、密码安全、会话/权限；
- 小组协作：课程、项目、成员/角色、邀请加入、审批与移除；
- 任务与计划：工作项、基础分、分摊比例、依赖、截止日期、状态、计划版本与调整；
- 文件与证据：真实上传/版本/下载，PDF、PPTX、DOCX、截图、文字、短音频（≤5 分钟，中英文）；保留页码/段落/时间点等证据定位；
- 多模态理解与 AI：解释作业要求（中英文）、生成计划/分工建议、分析进度与成果、识别延期对关联任务的影响、给出调整建议；AI 只给建议，不直接改正式分工；
- 贡献与治理：个人积分/占比计算、待验收与争议分开、成果确认、线下贡献补充、异议/修正、审计记录、贡献报告导出；
- 通知与提醒：到期、验收、阻塞、分工变更、提醒频率；
- 可靠性：AI/解析失败时仍可手动分工和更新；数据持久化、多端一致、可测试、可部署。

计分规则（README 权威）：**个人积分 = Σ(基础分 × 已验收比例 × 实际分摊比例)**；**个人贡献占比 = 个人积分 ÷ 全组已确认积分 × 100%**；全组已确认积分为 0 时不计算占比；待验收/争议不计入已确认；重复上传不增加积分；拆分任务不增加基础分总额；正式分工调整需受影响成员确认。

## 2. 当前已完成

- Android 客户端 Ver0.3：约 21 个 Fragment，覆盖登录、项目库、工作项看板/详情、提交成果、确认完成、结算单、成员明细、收件箱、材料、要求对照、证据定位、修正申请、计划确认、创建/加入项目、项目设置、新建/编辑工作项、个人信息、设置、个人任务总览、小组总览等。
- 离线可构建：`.\gradlew.bat --offline :app:assembleDebug`；模拟器 `medium_phone` 可运行；主流程已手测过无崩溃。
- 设计规范、UI 截图、文档和演示材料已具备（`README.md`、`docs/UI设计说明.md`、`docs/UI功能与层级.md`、`docs/ui-map/`）。

**边界说明**：以上是 UI 演示层，不是最终产品。项目/任务/材料/邀请数据目前在内存 `data/Demo.kt`，重启重置；仅登录态、个人资料、字号用 SharedPreferences 落盘。仓库目前**没有后端代码、数据库、API、真实文件解析或 AI 服务**。

## 3. 当前缺口

### 3.1 后端与真实能力完全缺失（本次任务的核心）

需要新建并实现独立后端（建议 `server/`），至少覆盖：

- 账号与认证（注册/登录/资料/密码哈希/会话或 JWT/授权）；
- 课程、项目、成员、角色、邀请码/邀请审批、移除/退出；
- 工作项、分摊、阶段、截止日期、依赖、计划版本/调整提案、确认；
- 文件上传/版本/下载/存储、解析任务队列、证据定位（页码/段落/时间点）；
- 多模态解析与 AI 分析（要求解释、计划建议、进度/成果分析、影响和建议）；
- 贡献积分服务端计算、确认/验收、争议/修正、线下贡献、报告导出；
- 通知/提醒、任务状态与事件记录、权限校验、审计日志；
- 数据持久化与多客户端同步；重启后数据不丢。

### 3.2 客户端当前的演示占位（要由真实 API 替换）

| 位置 | 现状 | 证据 |
|---|---|---|
| 材料上传 | “添加材料”弹 Toast「演示环境：上传未接入」；“重试”仅延时改文案 | `screens/MaterialsFragment.kt:44`、`:91-97` |
| 提交成果文件 | 文件选择是硬编码 3 个假文件名 | `screens/SubmitFragment.kt:39` |
| 解析进度/结果 | 定时器每 550ms 推 10/35/65/85/100，按索引生成确定性假细则 | `data/UiRepository.kt:98-128`、`screens/SubmitFragment.kt:217` |
| 证据原文件 | “打开原链接”提示未接入原文件；底图是静态 `evidence_page.png` | `screens/EvidenceFragment.kt:59` |
| 邀请 | 仅保存在本机内存，未发送 | `screens/GroupOverviewFragment.kt:93` |
| 登录/注册 | 默认不校验密码（本机改过才校验）；注册只弹说明；密码明文 prefs | `screens/LoginFragment.kt`、`data/Profile.kt:76` |
| 计划确认/修正申请 | 只改本地界面状态，不写回数据，无审批回执 | `screens/PlanFragment.kt`、`screens/CorrectionFragment.kt` |
| 收件箱/通知 | 静态 Demo 列表，无推送/到期提醒 | `screens/InboxFragment.kt` |
| 权限与总览细则 | 内存 roles / TaskInsights seed，未与真实任务联动 | `data/UiRepository.kt`、`data/TaskInsights.kt`、`ui/InsightUi.kt:141` |

客户端的数据访问目前集中在 `data/UiRepository.kt`（`UiServices.repository`）。接入后端时优先实现远端 repository 并替换演示实现，保留现有 UI 交互和设计规范。

## 4. 目标架构与后端设计（Phase 0 定稿后写入 `server/README.md`）

### 4.1 总体

```
Android (Kotlin + XML View)
   │  HTTPS/JSON REST + 文件上传/下载；Bearer token
   ▼
Backend API（独立模块，建议目录 server/）
   ├─ 认证/权限（账号、会话、项目角色）
   ├─ 课程/项目/成员/邀请/任务/计划/确认/修正
   ├─ 文件服务（上传→哈希/版本→存储→解析任务）
   ├─ 贡献计算与报告导出
   ├─ 通知/提醒/审计
   └─ AI 适配层（OpenAI-compatible API；解析器/转写器可插拔）
        │
        ├─ 数据库（SQLite 开发 → PostgreSQL 生产）
        └─ 文件存储（本地 uploads/ 开发 → 对象存储）
```

### 4.2 技术选型建议（开工前向用户确认）

- 本机现状（2026-12-19）：**Node.js v24.14.0 可用**；Docker、`psql`、`sqlite3` CLI 未发现；`python` 是 WindowsApps 占位命令；Java 17 可用，Android 需要 JDK 25。
- **默认建议**：Node.js 后端 + SQLite（开发/单机，建议用 Node 内置 `node:sqlite` 或可安装的 SQLite 驱动）→ PostgreSQL（部署时）；文件存本地 `server/data/uploads/`；HTTP 框架可先用 Node 内置 `node:http`，npm 可用时再用 Fastify/Express；AI 用 OpenAI-compatible HTTP API（`AI_BASE_URL` / `AI_API_KEY` / `AI_MODEL` 环境变量），密钥不入库；解析器可插拔（PDF/DOCX/PPTX/图片 OCR/短音频转写），AI 或解析不可用时保留手动流程。
- 其他栈（如 Python FastAPI、Kotlin/Spring 等）只要满足功能、可部署、可测试并先征求用户同意即可；一旦确定写入 `server/README.md`，后续 AI 不要反复更换。
- 如果是多端/多用户演示，后端必须监听可被模拟器访问的地址（模拟器用 `10.0.2.2` 映射宿主机；真机用局域网地址）；端口、启动命令、迁移/种子命令写进 `server/README.md`。

### 4.3 建议的数据模型（可按实现调整，但需覆盖业务）

- `users`（用户名、显示名、密码哈希、头像、联系方式、时间）；
- `sessions`/token（撤销、过期）或 JWT 配置；
- `courses`、`projects`（课程、组号、名称、总分、邀请配置、创建者）、`project_members`（角色 owner/member、加入时间）；
- `invitations`（码、过期、使用次数、状态、审批）；
- `work_items`（编号、标题、说明、基础分、阶段、负责人、交付形式/位置/截止、验收标准、版本/更新时间）；
- `item_shares`（工作项 × 用户 × 分摊比例，合计 100%）；
- `plan_versions` / `plan_proposals`（计划版本、变更 diff、生效状态、确认人）；
- `submissions`（工作项、提交人、类型、文件/链接/文字、备注、状态、验收人、完成度 0/50/100、原因、确认时间）；
- `files`（存储键、原名、MIME、大小、SHA-256、版本、上传人、所属对象）、`parse_results`、`evidence_anchors`（源文件 + 页码/段落/时间码 + 原文 + 置信度）；
- `corrections` / `disputes`（对象、说明、依据、发起人、相关成员确认、状态、回执）；
- `contribution_claims`（线下贡献，关联确认）、`audit_logs`、`notifications`（类型、收件人、已读、去重/频率）、`reminder_settings`。

### 4.4 建议的 REST API（示例，Phase 0 可调整）

- `POST /api/auth/register`, `POST /api/auth/login`, `GET /api/me`, `PATCH /api/me`；
- `GET/POST /api/courses`、`GET/POST /api/projects`、`GET /api/projects/:id`、成员/角色/邀请接口；
- `POST /api/invitations/resolve`、`POST /api/projects/:id/join`；
- `GET/POST /api/projects/:id/items`、`GET/PATCH /api/items/:id`、分摊/负责人校验；
- `POST /api/items/:id/submissions`、`GET /api/items/:id/submissions`、`POST /api/submissions/:id/confirm`（非提交人、0/50/100，返回重算后的结算）；
- `POST /api/projects/:id/materials`（multipart 上传）、`GET /api/materials`、`POST /api/materials/:id/reparse`、`GET /api/materials/:id/evidence`、`GET /api/jobs/:id`（解析/AI 进度）；
- `GET/POST /api/projects/:id/plan-proposals`、`POST /api/plan-proposals/:id/confirm`、修正/争议接口；
- `GET /api/projects/:id/settlement`、成员明细、`GET /api/projects/:id/report`（导出）；
- `GET /api/notifications`、已读接口、提醒配置接口。

所有变更接口必须服务端校验身份、成员关系和角色，不能相信客户端传入的积分/完成度计算结果。错误统一结构化返回（code/message/details）。

### 4.5 文件、解析与 AI 管线

1. 上传 → 限制大小/类型 → 计算 SHA-256 → 存文件并建版本记录；
2. 建异步解析/AI 任务（数据库 job 表或简单 worker 即可先跑通），客户端轮询进度或 SSE；
3. 解析文本/结构：PDF 页码、DOCX/PPTX 段落/页、图片 OCR、短音频转写时间点；
4. AI 结果必须带来源锚点和置信度，保存原始引用；AI 失败可重试并保留手动流程；
5. 需求解释、计划建议、进度分析、影响检查、贡献证据整理都只能作为「建议」，生效需用户/受影响成员确认；服务端按规则计算贡献，不把 AI 输出当权威。

## 5. 分阶段路线（垂直切片，不要只做 UI）

**Phase 0 — 地基与决策（先做）**
- `git -c http.proxy=http://127.0.0.1:7892 fetch GroupPilotue` 并 fast-forward 到 `067d9cf`。
- 向用户确认：后端技术栈/部署方式、AI 服务商与 key 提供方式（先只用环境变量）、是否需要局域网真机测试。
- 建 `server/` 骨架：配置、DB 迁移、健康检查、种子数据、测试框架；Android 侧抽 API client/repository 接口，保留可离线构建。
- 产出：本地启动后端 + Android 能调用 `/health`/登录；`server/README.md` 写清命令。

**Phase 1 — 核心闭环（可演示真数据）**
- 账号认证、课程/项目/成员/邀请、工作项与分摊、文件提交、非提交人确认 0/50/100、服务端积分/结算、计划/修正状态、站内通知；
- 客户端用真实 API 替换 Demo：登录、项目库、板、详情、提交（真实文件）、确认、结算、成员明细、个人信息、项目设置；重启后数据仍在，两个账号能看到同一组数据。
- 验收：完成一次真实的「创建项目→邀请/加入→建任务→提交文件→确认→结算」全流程。

**Phase 2 — 文件解析与 AI**
- 上传/解析 PDF、PPTX、DOCX、截图、文字、短音频（中英文），保存页码/段落/时间点与原文证据；
- 作业要求解释、计划/分工建议、进度/成果分析、延期影响和建议调整；任务进度/失败/重试；AI 不可用时手动可用；
- 客户端接入证据定位、解析进度、AI 建议确认界面。

**Phase 3 — 贡献治理与通知**
- 贡献明细/占比服务端复算；待验收、争议、线下贡献补充与相关成员确认；修正/异议审批；审计记录；
- 到期/验收/阻塞/变更通知与提醒频率；贡献报告导出（PDF/CSV/JSON，至少一种）；
- 权限管理（创建者/成员/移除/退出/邀请审批）服务端强制校验。

**Phase 4 — 质量与交付**
- 自动化测试（认证、权限、积分公式、邀请、上传/解析、确认/争议、API）；
- 安全：密码哈希、token 过期/撤销、上传限制、输入校验、密钥不入库；
- 页面/文档更新、release APK 重新打包、README 当前状态更新、清理演示占位文案与假数据；
- 部署说明和备份/恢复步骤。

## 6. 验收标准（完成定义）

- 后端按 `server/README.md` 一条命令启动；健康检查通过；重启后用户、项目、任务、文件、确认记录仍在。
- 至少两个账号通过注册/登录进入同一项目，能看到同步的状态变化；未授权用户和错误角色被拒绝。
- 真实上传的 PDF/文档/图片/音频可保存并在证据页定位到源文件对应位置；解析/AI 失败时有明确状态、重试和手动路径。
- 服务端按 README 公式计算个人积分与占比；0 分占比、待验收、争议、重复上传、拆分不增总分等边界有测试。
- 计划调整、确认、修正/异议、邀请、角色变更、通知都写入后端并产生可追溯记录。
- Android 主路径不再依赖 `Demo.kt` 假数据；`.\gradlew.bat --offline :app:assembleDebug` 通过，release 可安装且无崩溃。
- 有覆盖核心业务的后端测试 + 至少一条客户端集成/手测记录；文档、验收记录同步更新。
- 不以“UI 页面都点得动”作为完成标准；没有真实后端持久化的功能不算完成。

## 7. 开发环境与注意

- 客户端构建/安装见 [AGENTS.md](../AGENTS.md) 与 [CLIENT.md](CLIENT.md)；离线构建必须带 `--offline`，JDK 25 路径和模拟器启动脚本已在 AGENTS 中。
- 网络：本机直连 GitHub 不通，git 必须带 `-c http.proxy=http://127.0.0.1:7892`；AI/包管理网络也先检查代理可用性。
- 本机没有 Docker、`psql`、可用 Python；Node v24.14.0 已装。需要其他运行环境先和用户确认安装方式。
- 改源码只用编辑工具；不要用 PowerShell `Get-Content/Set-Content` 改 UTF-8 源码（GBK 乱码）。密钥、API key、keystore 不入库。
- 未经用户明确要求不要 commit/push/force-push；不要删除旧备份分支。

## 8. 早期交接指令（仅供历史查阅，勿执行）

```
你接手 Android + 后端项目 GroupPilot，工作目录：C:\Users\stev\AndroidStudioProjects\Mycoursepractice。
这是一个要交付完整产品功能的项目，不是只做 UI 原型。先读 README.md（产品功能与计分规则）、AGENTS.md、docs/HANDOFF.md，再按需读 docs/CLIENT.md 和 UI 文档。
当前基线：本地 main = d168aeb（客户端 Ver0.3 UI 演示），远端 GroupPilotue/main 多 067d9cf（mid）；网络 git 用代理 http://127.0.0.1:7892。
当前 Android 客户端页面可运行，但数据在内存 Demo.kt，没有后端、真实账号、文件上传/解析、AI 或同步。你的任务是按 HANDOFF 第 4、5 节实现后端并把客户端接上，把占位替换成真实功能。
请先：1) fetch 并快进到远端最新；2) 离线构建客户端；3) 检查 data/UiRepository.kt 与 HANDOFF 第 3 节缺口；4) 提出 Phase 0 方案（后端栈、数据库/存储、AI 服务与密钥方式、部署/测试方式）和第一批端到端验收，等我确认后再开始实现。
未明确要求前不要 commit / push；密钥不要写进仓库。
```
