# GroupPilot 当前 UI 层级图

[浏览总页](index.html) · [页面与权限](../UI功能与层级.md) · [服务端接口](../../server/README.md)

总图覆盖 24 个 Fragment，包括与其他页面共用 Kotlin 文件的类。

- [00 页面导航总图](00-app-navigation.svg)
- [01 个人信息与任务总览](01-profile-and-task-overview.svg)
- [02 小组与项目管理](02-group-overview-and-permissions.svg)
- [03 任务、材料与结算](03-task-material-and-analysis.svg)

SVG 可在浏览器中查看，底部链接可跳转。树线表示包含关系，虚线框表示复用入口。同目录的旧版 PNG 作为历史资料与 OCR 测试样本保留。

在仓库根目录运行 `node docs/ui-map/generate.mjs` 重新生成图、浏览页和清单。生成器检查总图是否覆盖 screens 目录中的各 Fragment 类。图尺寸和覆盖信息见 [manifest.json](manifest.json)。
