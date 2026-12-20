# Mycoursepractice · GroupPilot Android 客户端

Android 客户端通过 REST API 使用 [GroupPilot 后端](../server/README.md)。账号、项目、任务、分摊、文件、通知和结算由服务端保存。早期演示数据不会自动转入账号。产品目标见 [README](../README.md)。

设计说明（配色、字体、页面清单、动效规范、演示脚本、截图索引）见 [UI设计说明.md](UI设计说明.md)。

## 跑起来

在一个 PowerShell 窗口运行后端，首次使用时在 `server` 中执行 `npm.cmd ci --ignore-scripts` 安装依赖。本机已装依赖时可直接执行以下命令。

```powershell
npm.cmd --prefix server start
```

启动下方的 `medium_phone` 模拟器，保持服务运行。在仓库根目录另开窗口，检查健康状态并安装 Debug 包。已启动的服务无需重复启动。

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
$env:ANDROID_SDK_ROOT = "$env:LOCALAPPDATA\Android\Sdk"
$env:Path = "$env:ANDROID_SDK_ROOT\platform-tools;$env:Path"
$env:TEMP = (New-Item -ItemType Directory -Force .adbtmp).FullName
$env:TMP = $env:TEMP
adb devices
curl.exe -sS http://127.0.0.1:8080/health
.\gradlew.bat --offline :app:assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.example.mycoursepractice/.MainActivity
```

- 需要 JDK 25（本机用 Android Studio 自带的 JBR：`C:\Program Files\Android\Android Studio\jbr`），已在 `%USERPROFILE%\.gradle\gradle.properties` 里配好 `org.gradle.java.installations.paths`。
- 全离线构建：依赖都来自本机 Gradle 缓存，不要去掉 `--offline`。
- 设备按 1080×2400 / 420dpi 调过版。

Debug 默认访问 `http://10.0.2.2:8080`。这是模拟器访问宿主机的地址。端口 8080 只需在电脑回环接口上监听。应用检查 `/health`，业务请求自动加 `/api`。无法连接时可在登录页底部重试。离线构建不需要联网，日常协作需要后端在线。

## 打包成安装包（release）

Release 使用 HTTPS。可在登录页填写已部署的服务器根地址并连接，或用 Gradle 属性 `-PgroupPilotApiUrl=https://group.example.org` 在构建时固定地址。替换示例域名，勿追加 `/api`、路径、口令或查询参数。真机应使用它能访问的服务地址。本机模拟器调试用上面的 Debug 包。

```powershell
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat --offline --no-configuration-cache :app:assembleRelease
# 产物：app\build\outputs\apk\release\app-release.apk
```

- 签名配置从本地 `signing/signing.properties` 读取。签名文件和口令不得提交。未配置时生成未签名产物。
- **同一包名只能用同一签名升级**：keystore 丢了就只能卸载重装。
- `release` 里刻意关掉了 AGP 9 的 `optimization { packageScope = … }`——它会对 `androidx/kotlin` 重打包，实测导致启动崩溃（`IllegalAccessError: Class kotlin.collections.h extended by class s6 is inaccessible`）。
- `lint { checkReleaseBuilds = false }`：离线环境下 `lint-gradle:32.5.1` 不在缓存里，不关会直接构建失败。
- `dist/GroupPilot-1.0.apk` 是早期演示包，与当前构建产物分开。


## 模拟器（已装到标准位置）

```powershell
# 标准位置（已从 MyApplication2 的工程内 SDK 复制过来）
C:\Users\stev\AppData\Local\Android\Sdk\emulator\emulator.exe

# 直接启动（自带冷启动参数，避开 quickboot 快照）
powershell -NoProfile -ExecutionPolicy Bypass -File tools\start-emulator.ps1
```

- AVD 名：`medium_phone`（Android 16 / android-36 / x86_64），数据仍在 `MyApplication2\.android_user\avd\medium_phone.avd`，靠 `C:\Users\stev\.android\avd\medium_phone.ini` 注册。
- 系统镜像：`C:\Users\stev\AppData\Local\Android\Sdk\system-images\android-36\google_apis_playstore\x86_64`。
- 卡死排查与 `start-emulator` 的来龙去脉见 [模拟器卡死排查.md](模拟器卡死排查.md)。

## 首次使用与手动验收

1. 输入 2 到 64 个字符的账号与 8 到 128 位密码，点「注册账号」。头像入口可改个人资料、协作信息、提醒周期和密码，也可退出。账号名不可修改。两位成员可以使用两台设备，也可在同一设备切换账号。
2. 用账号 A 建课和项目，开启入组审批。点看板上方小组名，生成邀请码或邀请已注册的 B。B 在项目库预览并申请，A 刷新小组总览后批准。B 刷新项目库即可进入。
3. A 新建 10 分任务，分给 A 75%、B 25%，写明验收标准。B 从详情进入「提交成果」，用系统文件选择器选一份 UTF-8 文本。材料页可查看原文、解析进度和版本。
4. B 不能自行验收。A 点看板的「计划版本 · 刷新」，从待确认进入，选 100%。核对结算总分 10 分，A 为 7.5 分、B 为 2.5 分。在结算页打开「AI 贡献分析与报告快照」，查看成员算式并生成快照，在快照详情导出完整 JSON。总分为零时占比显示「—」。
5. 关闭应用、重启后端，使用同一个 `DATA_DIR` 重新打开。有效会话自动恢复，项目、结算与文件仍在。日常 8080 实例默认将数据库及文件保存到 `server/data`。

## 作业解读与分工

1. 按[后端说明](../server/README.md#deepseek)配置 DeepSeek 并重启。新建一个有剩余基础分的项目，邀请另一名成员，在个人资料中填写技能与空闲时间。已分配全部基础分的项目仍可解读材料。
2. 将[测试作业](sample-assignment.txt)放入设备下载目录，在项目「材料」上传。解析完成后进入「材料与证据 → AI 解读与分工」。任何在组成员均可点击「分析作业要求」，核对发送范围并确认。下列生成动作均需单独确认。
3. 切换中文、英文和双语，点击「核对原文」返回来源段落，勾选确定的要求。点击「生成分工草稿」，再次确认后可编辑负责人、分摊、步骤、截止时间、验收标准、分值和前置编号。
4. 组长或管理员提交新增任务的提案。若项目已分完基础分，任何成员都可选中 1 至 10 项未提交的任务生成重新分工草稿，编辑负责人和分摊并发起提案。不勾选作业要求时，系统只发送选中的任务与成员分工信息，未提取到要求也能使用。组长、发起人和相关成员在「计划与审批」同意后变更生效。拒绝、撤回或过期均不修改原计划。

## 语音和成果检查

1. 在后端准备 FFmpeg。上传最长 5 分钟的单人中英文音频，在「语音转写与时间段」查看分段数，确认授权及费用后转写。可以查看、播放片段或手工补充证据。
2. 从「材料与证据 → AI 成果检查」选择工作项，或从「任务细则与进度」选择材料。每次检查一份材料，支持文档原文、截图 OCR、音频转写与人工标注。
3. 点击「检查成果」并确认。核对建议进度、引文、缺失内容和改进建议。负责人或分摊成员可修改个人数量后确认。没有个人细则时，确认将建立百分比自评。检查不会自动验收、计分或更新他人进度。

## 延期、版本对比与贡献报告

1. 在「板 → 延期预测与风险预警」查看规则预测。设置一个临近截止且依赖上游任务的工作项即可看到影响路径和余量。确认授权后可生成 AI 解释；动态分工草稿只能调整未提交任务的负责人、分摊与截止日期，提交后进入「计划与审批」，由受影响成员确认。
2. 同一材料上传第二个版本并等待解析完成，在「材料与证据 → 版本成果对比」选更早版本并确认发送，查看新增、已解决、仍缺失项，点证据进入对应版本的原文定位。
3. 在「结算 → AI 贡献分析与报告快照」确认发送后生成贡献解读，点「生成报告快照」创建不可变快照。快照详情显示完整性校验、成员公式、任务明细和冻结的 AI 解读，并可导出 JSON。未配置 DeepSeek 时仍可生成不含 AI 解读的报告快照。

## 模拟器集成测试

先执行上文的环境设置。保证模拟器已授权、18080 空闲。在仓库根目录运行，设备编号按 `adb devices` 输出替换。

```powershell
.\gradlew.bat --offline :app:assembleDebug :app:assembleDebugAndroidTest -PgroupPilotIntegration=true
node server/scripts/android-check.js emulator-5554
.\gradlew.bat --offline :app:assembleDebug
```

脚本限定模拟器和 `.integration` 包名。它创建临时 SQLite 数据目录，在 18080 启动真实服务，安装独立应用与测试 APK。完整测试需本机 FFmpeg。脚本依次运行四个阶段，每段成功后输出 `GROUPPILOT_PASS`。

1. `registration` 在登录页验证空值、账号与密码长度、非法字符、注册后自动登录、重复账号、错误密码和原密码重新登录。服务端核对 SQLite 中仅有两条有效账号记录，退出后无活跃会话。
2. `collaboration` 覆盖注册、资料修改、建课建项目、入组审批、工作项分摊、文件提交、验收、证据、原件下载、报告、收件箱和材料。新增双语解读、跳转原文、选择要求、生成与编辑分工、提交提案及撤回。使用本地模拟响应，数据库、文件、REST 和 UI 流程真实执行。
3. `restore` 在服务与应用重启后核对会话和计分，再检查任务总览、计划版本、退出、换号与令牌撤销。
4. `reassignment` 用普通成员分析组长上传的材料，在分数已用完时调整现有任务，并验证音频转写、成果检查和个人进度确认。

第二名成员通过客户端 API 注册。测试在应用内切换到该成员，输入邀请码、核对预览和有效期、申请加入，再切回组长批准。测试在同一模拟器切换账号，用 Android 10 及以上的 MediaStore 创建临时文档，在提交页通过真实内容 URI 读取和上传。自动化提供系统选择器的返回结果，操作系统文件选择器本身可按上面的步骤手测。

测试包与常规 Debug 包共享本地 APK 输出路径。最后一条构建命令恢复常规包，安装前确认 `app/build/outputs/apk/debug/output-metadata.json` 的 `applicationId` 为 `com.example.mycoursepractice`。测试不会读写 8080 的正式数据。

## 2026-12-20 作业解读与分工验收

- 真实 DeepSeek 服务仅使用临时数据库和虚构数据。两次调用依次获得 4 条带引用的中英文要求、5 项合计 100 分的分工。两名成员通过 REST 接口同意提案后一次性建项。模型结果会变化，验收时应核对原文、预算、角色和状态，任务条数不必固定。
- 在只读 Android 16 模拟器上，三个隔离测试阶段均通过。测试覆盖英文切换、原文跳转、勾选、生成分工、打开编辑并保存、检查前置编号、发起提案、撤回后任务数不变和重新进入查看回执。此处模型由测试替身提供，与上面的真实请求分开验证。

- 满预算重分工真实联测使用两名虚构成员和两项任务，全部确认后仍为两项、共 100 分。组员、组长分别投票，首次投票后负责人不变。
- 真实语音接口成功转写一段合成英文录音。成果检查首次联测时，模型多返回了标题字段，后端拒绝保存。调整为仅提取经验证的字段后，复测虚构文字成果得到 67% 的建议。用户确认后个人细则为 2/3，结算未变。音频转写直达进度确认的整条流程另由模拟提供商测试。
- 使用虚构项目和临时数据库运行 `server/scripts/live-ai-check.js --yes`：`deepseek-flash` 完成作业解读、版本对比、风险解释、动态分工草稿及双人审批、贡献解读与报告快照，5 项真实调用全部通过服务端校验。验证器已忽略模型回显的无害附加元数据，引文定位和业务规则保持严格；该检查为后端 API 验收，新增 Android 页面仍需在模拟器或真机上人工操作复核。

## 2026-12-19 验收记录

使用本机 Android 16 模拟器 `medium_phone`、JDK 25 和 Node.js 24。以下检查均通过。

| 检查 | 实际结果 |
| --- | --- |
| 后端 `npm.cmd --prefix server test` | 28 项通过，覆盖权限、文件处理、并发验收、争议、拆分、通知、数据库恢复，以及延期预测、风险预警、动态调整、版本对比、贡献解读和报告快照 |
| 注册专项测试 | `registration` 通过。账号 2 和 64 个字符、密码 8 和 128 位可注册。空值、越界、格式无效和大小写重复账号均被拦截。错误密码无法登录，原密码可重新登录。SQLite 中有效用户 2 条，全部退出后会话 0 条 |
| 隔离集成测试 | `collaboration` 和 `restore` 均返回 `GROUPPILOT_PASS`。成员 B 提交文档后不能自己验收。A 验收 100% 后得分 7.5 和 2.5，重启后总分仍为 10。下载原件字节一致，JSON 报告总分一致 |
| 常规 Debug | 离线构建通过，包名和 8080 地址核验通过。覆盖安装后冷启动进入登录页，应用显示「服务已连接」 |
| Release | 离线构建及正式包签名校验通过。为保留 Debug 数据，以独立后缀 `.releasecheck` 安装同配置构建，冷启动确认登录、注册及 HTTPS 地址输入框可见。未连接公网 HTTPS 部署 |

自动化账号、项目与文件仅写入临时测试服务。测试结束后模拟器只保留常规 Debug 包。上述自动化用例没有验证手动操作系统文件选择器或真机网络；AI 服务在自动化中使用本地模拟响应，真实接口联测记录见下方。

## 实现索引

- `MainActivity.kt` 和 `ui/Nav.kt` 管理登录、项目库、项目标签与返回栈。
- `data/Api.kt` 用 HttpURLConnection 和平台 JSON 处理请求、上传与流式下载。
- `data/UiRepository.kt` 在后台顺序读取服务端数据，主线程替换 `Workspace` 快照。页面进入、用户刷新和写入后按需更新。当前没有后台推送或离线写入队列。
- `data/Session.kt` 使用 Android Keystore 加密保存与服务地址绑定的令牌，旧版演示登录标记不再生效。字号保存在本机。
- `screens/RiskFragment.kt`、`CompareFragment.kt`、`ContributionFragment.kt` 与 `ReportDetailFragment.kt` 分别承载延期预警和动态调整、版本对比、贡献分析与报告快照、快照详情和导出。
- [页面、入口与权限](UI功能与层级.md)和[可编辑图](ui-map/README.md)对应当前实现。
