# AGENTS.md — GroupPilot（Mycoursepractice）

**GroupPilot 是一个要交付完整产品功能的 AI 小组协作平台**：Android 客户端 + 模块化后端 + AI 分析 + 真实文件处理与数据持久化。核心目标是「分工可追溯、贡献可核对」。产品功能、计分规则、开发里程碑以 [README.md](README.md) 为准。

## 当前基线（2026-12-19）

- Android 客户端 Ver0.3 可构建、可运行（约 21 个 Fragment），但目前仍是 **UI 演示层**：项目、任务、材料、邀请保存在内存 `data/Demo.kt`，重启即重置；仅登录态、个人资料、字号写入 SharedPreferences。**没有后端、真实账号体系、真实文件上传/解析、AI 分析或多端同步**——这些正是接下来必须完成的工作，不是范围外事项。
- 本地 `main` = `d168aeb`；课程远端 `GroupPilotue/main` 多 `067d9cf`（`mid`：Demo PPT/视频 + `docs/ui-map/`，不改代码）。动手前先 fetch + fast-forward。
- 本地未入库资产：`shots/`、`ppt/`、`tools/`、`signing/`、`local.properties`、`dist/*.apk`（`.gitignore` 忽略）。

## 按需先读

- **产品定义与功能范围** → [README.md](README.md)
- **接手工作的权威清单：现状缺口 / 后端方案 / 分阶段计划 / 验收** → [docs/HANDOFF.md](docs/HANDOFF.md)
- 客户端构建、安装、签名、演示路径 → [docs/CLIENT.md](docs/CLIENT.md)
- 设计语言、配色字体、页面 rationale、动效 → [docs/UI设计说明.md](docs/UI设计说明.md)
- 页面入口与状态锁 → [docs/UI功能与层级.md](docs/UI功能与层级.md)（部分内容偏旧）与 [docs/ui-map/](docs/ui-map/)
- 模拟器卡死排查 → [docs/模拟器卡死排查.md](docs/模拟器卡死排查.md)

## 客户端怎么跑（Windows，当前离线环境）

```powershell
# 1. 构建 debug（必须带 --offline，依赖只用本机 Gradle 缓存）
.\gradlew.bat --offline :app:assembleDebug

# 2. 装到模拟器（adb 的 TEMP 需指到可写目录，否则 adb 起不来）
$env:TEMP = Join-Path (Get-Location) ".adbtmp"; $env:TMP = $env:TEMP
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.example.mycoursepractice/.MainActivity
```

- JDK 25：`C:\Program Files\Android\Android Studio\jbr`（已在 `%USERPROFILE%\.gradle\gradle.properties` 配 `org.gradle.java.installations.paths`）
- 模拟器：`powershell -NoProfile -ExecutionPolicy Bypass -File tools\start-emulator.ps1`（AVD `medium_phone`，1080×2400 / 420dpi）
- release 签名与打包见 `docs/CLIENT.md`（keystore 在本地 `signing/`，不入库）

## 客户端技术约束

- Kotlin + XML View，**不用 Compose**（当前离线缓存没有）；**不用 viewBinding**（缺运行时 artifact），统一 `findViewById`
- 单 Activity `MainActivity`，`Mode { LOGIN, LIBRARY, PROJECT }`，Fragment 容器 `R.id.container`
- 代码：`screens/` 21 个 Fragment · `data/` Demo/Model/TaskInsights/UiRepository 等 · `ui/` 导航/动效/控件 · 布局在 `res/layout/`
- 导航与返回栈：`ui/Nav.kt`；新增入口先改这里和 `MainActivity`
- 当前是离线 Gradle：不要盲目加依赖。接后端需要网络库/JSON 库时，先确认 Gradle 缓存或联网可用，选择最小改动（平台 `HttpURLConnection` 或已缓存库），并保证 `--offline` 构建不被破坏
- 不要打开 AGP 的 `optimization/packageScope`（实测启动崩溃）；`lint { checkReleaseBuilds = false }` 是离线环境必需的
- 包名 `com.example.mycoursepractice`；minSdk 24，target/compile 37

## 后端必须实现

- 在仓库新建独立后端模块（建议 `server/` 或 `backend/`），**不要把后端逻辑塞进 Android `screens/`**；客户端通过 REST API 访问。
- Phase 0 先确认技术栈和服务方案再动工。本机现状：Node.js v24.14.0 可用；Docker、`psql`、`sqlite3` CLI 未发现；`python` 是 WindowsApps 占位。**建议默认**：Node.js（可用零依赖 `node:http` + `node:sqlite` 做最小可运行版本；npm 可用时可用 Fastify/Express）+ SQLite（开发/单机）→ PostgreSQL（部署）+ 本地 `uploads/` 文件存储 + 兼容 OpenAI 的 AI HTTP API（`AI_BASE_URL`/`AI_API_KEY`/`AI_MODEL` 环境变量）。若用户指定其他栈，以用户决定为准。
- 核心范围见 README：真实账号/注册登录；课程/项目/成员/角色/邀请；工作项、分摊、依赖、状态、计划版本；文件上传/版本/解析/证据定位（PDF、PPTX、DOCX、截图、短音频、文字，中英文）；AI 要求解释、计划与动态调整、进度/成果分析；通知与提醒频率；贡献计算、线下贡献补充、确认、异议/修正与报告导出；AI 不可用时手动流程可用。
- 业务规则（README 为权威）：个人积分 = Σ(基础分 × 已验收比例 × 实际分摊比例)；贡献占比 = 个人积分 ÷ 全组已确认积分 × 100%；全组已确认积分为 0 时不计算占比；待验收/争议不计入已确认；重复上传不增加积分；拆分任务不增加基础分总额；AI 只给建议，正式分工调整需受影响成员确认。
- 每个新功能都要有真实的 API、数据库持久化和可复现验收；**不要把功能继续做成 `Demo.kt` 假数据或 Toast 占位**。`Demo.kt` 只保留给尚未接 API 的 UI 开发阶段，接完即替换。
- 密钥、token、keystore、AI API key 不入库；本地用环境变量或未入库配置文件。

## 约定

- 改源码只用编辑工具；**不要用 PowerShell 的 `Get-Content/Set-Content` 改 UTF-8 源码**（会按 GBK 解码成乱码）
- UI 设计语言「账簿 / 校样」：24dp 边距、1dp 细线、indigo-porcelain 配色（`res/values/colors.xml`）；Ver0.3 已将可交互按钮/卡片圆角化；新页面沿用现有组件与字体
- 文档同步：改 UI 页面/入口/接口时同步更新 `docs/UI功能与层级.md`、`docs/ui-map/`（适用时）和 README；后端方案与命令写进 `server/README.md`（建立后）
- 不要自行 `git commit/push/force-push`；先问用户

## Git 与远端

- 课程远端 `GroupPilotue`：`https://github.com/android-app-development-course/2026-Autumn-Aberdeen-16-GroupPilotue.git`
- 本机直连 GitHub 会挂，网络 git 命令必须带代理：`git -c http.proxy=http://127.0.0.1:7892 ...`
- 基线：本地 `main` = `d168aeb`（Ver0.3），远端 `067d9cf`（`mid`）。先 fetch + fast-forward 再动手。
- `tag v2` 指向 `041f244`（纯 UI v2，不含 Ver0.3）；本地有旧备份分支 `backup-before-reset`、`backup-before-revert`（不要删除，除非用户确认）

## 当前状态与下一步

一句话：**客户端 UI 已能演示，但产品还缺后端和全部真实能力**。按 [docs/HANDOFF.md](docs/HANDOFF.md) 的 Phase 0 → 4 做端到端切片，先打通「账号 + 项目 + 任务 + 文件上传 + 确认 + 结算持久化」，再逐步接入文件解析与 AI、贡献治理、通知和报告导出。完成前不要用「UI 演示版」作为停止条件。
