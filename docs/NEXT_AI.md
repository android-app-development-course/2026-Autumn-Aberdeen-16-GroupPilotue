# GroupPilot 后续开发交接

更新于 2026-12-20，适用于本机工作区和同日导出的源码包。产品目标是让分工可追溯、贡献可核对。

## 可直接发给下一位 AI 的指令

> 请接手当前目录中的 GroupPilot。先读 docs/NEXT_AI.md、README.md、AGENTS.md、server/README.md 和 docs/CLIENT.md。保留当前工作区的改动和新增文件。AGENTS.md 中的旧版本描述和 docs/HANDOFF.md 的早期缺口已过时，请以现有实现为起点。
>
> 先核对 AI 文件和迁移是否齐全，跑后端测试与 Android 离线构建，说明哪些已通过、哪些受环境限制。延期影响与动态调整、多版本成果对比、AI 贡献分析、不可变报告快照及 Android 入口已完成，文档已同步；下一步优先做真机/多设备验收、失败重试、备份恢复和 HTTPS 部署验证。保留所有组员发起分析的权利，正式调整要经相关成员确认。完成后列出改动、测试结果和待办。
>
> 自动化使用虚构数据和模拟 AI。调用付费服务须先取得本次明确同意，不发送真实项目材料，不读取或输出本机密钥，不清理或覆盖工作区，不提交、推送或对外发布。

## 先确认拿到哪一版

- 原机目录为 `C:\Users\stev\AndroidStudioProjects\Mycoursepractice`。交接时本地 `main` 与本机记录的 `GroupPilotue/main` 均为 `d10d666`。后续 AI 改动包含已修改文件和 Git 未跟踪文件。单独克隆该提交、导出 `HEAD` 或只给 `git diff` 都会漏文件。
- 在原仓库先执行 `git status -sb -uall`。不要执行重置、清理或用远端覆盖工作区。如需网络 Git，原机按 AGENTS.md 使用代理。源码包不含 `.git`，请解压到独立目录，直接打开含 `settings.gradle.kts` 和 `server/` 的目录。
- 核对 `server/migrations/003_ai.sql`、`004_assessment.sql`、`005_insights.sql`、`server/src/ai/` 下的模块、`server/src/insights.js`、`server/src/risks.js`、`server/test/ai.test.js`、`assessment.test.js`、`insights.test.js`，以及 Android 的 `AiFragment.kt`、`AssessmentFragment.kt`、`RiskFragment.kt`、`CompareFragment.kt`、`ContributionFragment.kt`、`ReportDetailFragment.kt`。缺少这些文件时，应先找回完整工作区或源码包。
- `README.md` 定义产品和计分规则，当前接口见 `server/README.md`，运行及联调见 `docs/CLIENT.md`，页面说明见 `docs/UI功能与层级.md` 和 `docs/ui-map/`。AGENTS.md 的编码、构建、密钥和提交约定仍适用。早期 UI 版的进度说明及旧版功能总结不代表当前状态。

## 当前可用的功能

| 范围 | 已实现 | 关键边界 |
| --- | --- | --- |
| 协作 | 注册登录、课程与项目、成员和邀请、任务依赖、分摊、进度、提案投票、计划版本 | Android 已通过 REST 连接 Node.js 和 SQLite。常规页面按需拉取，尚未验收公网部署或实时推送 |
| 文件与贡献 | 文件版本、PDF 文本、PPTX、DOCX、TXT、截图 OCR、证据定位、人工标注、验收、异议修正、线下贡献、站内提醒、JSON 报告 | SQLite 和上传原件在原机保存。新副本启动后没有原机账号和项目 |
| 作业解读与分工 | 有出处的中英文要求、按成员技能和负载分工、基础分已用完时重新分工 | 未归档项目的任一在组成员可分析其他成员上传的本组最新材料。上传不会自动调用模型 |
| 语音与成果检查 | 最长 5 分钟的中英文录音分段转写、回放，按工作项标准与个人细则检查一份材料，列出引文、缺失项及进度建议 | 目前基于提取的文字、OCR、转写和人工证据。只能由本人确认自己的进度，检查不自动验收或计分 |
| 延期、对比与贡献报告 | 依赖图延期预测、风险路径与去重通知、AI 风险解释、动态分工草稿与提案、同系列多版本对比及引文定位、AI 贡献解读、不可变报告快照与 JSON 导出 | 规则预测与结算计算不依赖 AI。动态调整仍需受影响成员确认；贡献解读只发送代号和核算数字；快照带指纹用于核对完整性 |

### 必须保留的业务规则

- 有剩余基础分时，由组长或管理员提交新增工作项提案。分数已分完时，任一组员可选择未提交的任务发起重新分工，可跳过要求解读，仅用现有任务与成员信息。只调整负责人和分摊，保留分值、依赖与提交历史。归档项目只读。
- AI 只生成建议。正式调整复用已有计划版本校验和投票流程，发起人、组长及相关成员全部确认后生效。AI 不可用时仍能手动操作。
- 个人积分 = Σ（基础分 × 已验收比例 × 实际分摊比例）。占比按全组已确认积分计算，分母为零时不算占比。待验收和争议部分不计入已确认积分，重复上传和拆分不增加总分。

## 已完成的这一批

1. **延期影响与动态计划调整。** 服务端按依赖拓扑预测延期，列出关键路径、依据与当前可推进任务；相同风险去重通知。AI 只解释风险并在未提交任务中起草负责人、分摊和截止日期调整，提交后复用计划提案审批，不直接改计划。
2. **多版本成果对比。** 同一材料系列的新旧版本对比新增、已解决和仍缺失项，逐字引文绑定对应版本与位置，可回到原文核对。
3. **贡献解释与报告。** 服务端逐项复算并核对验收、争议和修正；AI 贡献解读仅使用代号和核算数字；报告快照生成后不可变，带指纹并支持完整 JSON 导出。
4. **Android 入口。** 看板进入「延期预测与风险预警」，材料与证据进入「版本成果对比」，结算单进入「AI 贡献分析与报告快照」和快照详情。UI 层级文档与图已重新生成。

## 推荐的下一批工作

以下均已完成并有自动化覆盖：`server/test/insights.test.js` 验证延期预测、风险预警去重、动态调整审批、多版本引文定位、贡献解读和报告完整性；各验证器会忽略模型回显的无害附加元数据，同时保留引文与业务约束的严格校验。真实 DeepSeek 冒烟检查已通过 `server/scripts/live-ai-check.js --yes` 完成（虚拟数据，5 次调用），后续如需复跑仍需确认当次费用和数据范围。下一步建议：

1. **真机与多设备验收。** 在两台设备上验证同一后端同步、会话恢复、页面刷新和新页面交互。
2. **交付验证。** 覆盖失败重试、备份恢复、HTTPS 反向代理、费用配额与访问控制；必要时补实时推送、离线队列、PostgreSQL 或对象存储。现阶段沿用 SQLite 单机部署。

### 验收关注点

用虚构项目创建 A 数据整理 → B 分析 → C 报告 → D 展示的依赖链，另设无关任务 E。应验证 A 延期后 B、C、D 出现风险且 E 不受影响，刷新不重复通知；调整草稿提交后经相关成员确认才生效；跨项目、归档、模型超时与无密钥场景均被正确处理。

## 从哪里看代码

- Android 代码根目录为 `app/src/main/java/com/example/mycoursepractice/`。网络和状态见 `data/Api.kt`、`data/UiRepository.kt`。AI 与进度入口见 `screens/` 下的 `AiFragment.kt`、`AssessmentFragment.kt`、`EvidenceFragment.kt`、`ProgressFragment.kt` 和 `PlanFragment.kt`；新增入口为 `RiskFragment.kt`、`CompareFragment.kt`、`ContributionFragment.kt`、`ReportDetailFragment.kt`。沿用 Kotlin、XML、`findViewById` 和现有导航。
- 后端入口为 `server/src/start.js` 和 `app.js`。`server/src/ai/` 中的 `routes.js` 管理请求与结果，`deepseek.js` 对接服务，`analysis.js` 处理解读和分工，`audio.js` 处理音频，`assessment.js` 检查成果。`risks.js` 负责延期预测、风险通知、AI 解释与调整草稿；`insights.js` 负责多版本对比、贡献解读和报告快照。
- 计划调整复用 `server/src/tasks.js` 的 `changePlan`、`proposals.js` 和 `notifications.js`。进度与结算见 `progress.js` 和 `settlement.js`。数据库已有 001 至 005 迁移。结构变化应新增迁移，保留历史数据。
- 测试见 `server/test/`、`server/scripts/android-check.js` 和 `app/src/androidTest/`。虚构作业见 `docs/sample-assignment.txt`。

## 在 Windows 验证

在项目根目录打开 PowerShell。后端需要 Node.js 24.14.0 或更高版本。源码包不含依赖、Android SDK、Gradle 缓存或 FFmpeg。新机器需先准备工具和缓存，本机有依赖时跳过安装。后端文件测试会读取随包提供的课程 PDF、PPTX 和 UI 图，保留相对路径。

```powershell
# 仅在新副本缺少依赖时执行
npm.cmd --prefix server ci --ignore-scripts

# 本地测试与 Android 构建
npm.cmd --prefix server test
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat --offline :app:assembleDebug
```

常规体验可运行 `npm.cmd --prefix server start`，先检查 `http://127.0.0.1:8080/health`，避免重复启动已有实例。模拟器 Debug 应用使用 `http://10.0.2.2:8080`。启动和安装步骤见 `docs/CLIENT.md`。新副本可注册两个虚构账号创建项目。

隔离联调需要已启动的 Android 模拟器、可用的 adb 和 FFmpeg。将下面的序列号换成 `adb devices` 列出的模拟器。脚本使用独立应用包、临时数据库、模拟 AI 和 18080 端口。

```powershell
$env:TEMP = (New-Item -ItemType Directory -Force .adbtmp).FullName
$env:TMP = $env:TEMP
adb devices
.\gradlew.bat --offline :app:assembleDebug :app:assembleDebugAndroidTest -PgroupPilotIntegration=true
node server/scripts/android-check.js emulator-5554
.\gradlew.bat --offline :app:assembleDebug
```

## 验证记录与授权范围

本轮开发通过 28 个后端测试（含模拟 AI 的延期预测、风险预警去重、动态调整审批、多版本对比、贡献解读和报告快照；模拟响应注入无害附加字段以覆盖真实模型波动），Android Debug 离线构建通过，UI 层级图生成校验 30 个 Fragment 无缺失。此前通过注册、协作、重启恢复和重新分工四段隔离联调；本轮未重新跑模拟器联调与 Release 构建。

用户在本轮允许调用付费 API 并在 `server/.env` 配置了 DeepSeek 密钥。使用虚构项目和临时数据库运行真实冒烟检查：`deepseek-flash` 完成作业解读、版本对比、风险解释、动态分工草稿及双人审批、贡献解读和报告快照，5 项调用全部通过服务端校验。首次真实对比曾因模型输出波动未过校验，单次诊断重放通过；随后验证器改为只保留已校验字段、忽略无害附加元数据，引文真实性与业务约束不变，最终 5 项全过。该检查只覆盖后端 API，真实 Android 界面与新页面仍需模拟器或真机验收。新环境请自行复测并记录结果。

后续开发默认使用模拟服务。确需真实调用时，先确认当次次数、费用和可发送数据，由用户自行在后端环境配置。不要索要、读取、打印或打包密钥。不要转发 `server/.env`、`server/data/`、`signing/`、`local.properties`、`.adbtmp/` 或用户上传材料。源码包保留仓库中的课程文档与团队信息，只交给有权访问项目的人或服务。
