# 铁大通

石家庄铁道大学（STDU）校园课表与生活服务 Android 客户端，基于开源项目 [有梧（Youwu）](https://github.com/f3ngka0/youwu) 适配重构，采用 Kotlin + Jetpack Compose 构建。

## 主要功能

- **纯 Kotlin 教务同步**：`StduAcademicClient` 使用 OkHttp 原生请求教务数据，自动兼容校内直连正方教务与校外 `webproxy.stdu.edu.cn` + `cas.stdu.edu.cn` 统一身份认证，同步个人课表、课程信息与校历周次。
- **多校区 / 学院作息与全天课表**：内置标准作息（08:00）、龙山校区作息（08:10）与自定义作息方案（12 节制），可在「我的 → 作息方案」切换；课表网格完整呈现全天课程。
- **校园服务（喝水与快递）**：
  - **喝水**：同时支持天猫校园直饮水（Mtop 客户端 / Cookie 导入）与慧生活798 饮水机，支持扫码识别与桌面一键启动微件。
  - **快递**：支持拼多多、淘宝取件身份码直达，并可添加桌面快捷方式。
- **杂项教务工具**：集成正方教务成绩查询（自动计算加权绩点 / 均分 / 已修学分，支持离线缓存与按学期筛选）、考试查询（入口显示剩余场次，按学期查看考试时间、考场和座位号，支持离线查看）和空教室查询（支持龙山校区 / 校本部、教学楼、周次、星期与节次组合检索）。
- **学习通通知与课程笔记**：支持学习通账号与网页登录，自动汇总作业、签到与课程公告；支持按课程记录笔记、作业、考点并配合本地通知提醒。
- **校园室内导航**：支持校本部基础教学楼、一教、二教，离线查看楼层图、找教室与附近设施。可从课程、考试和空教室详情进入，或打开[网页版 3D 校园](https://xn--psszg58co75h8ve4zs.icu/map/)查看周边楼群与道路。部分房号与跨楼室外距离为推定值。
- **统计分析与桌面微件**：统计学期进度、课时构成与每周空闲时间段；内置 2×2 / 4×2 课程桌面微件与校区实时天气提示（Open-Meteo）。
- **演示模式**：内置 `demo` 构建变体，使用虚构课程与服务数据展示完整界面。

## 项目结构

| 目录 | 内容 |
| --- | --- |
| [app/src/main](app/src/main) | Android 主程序、资源与清单 |
| [app/src/test](app/src/test) | JVM 单元测试，包路径与对应源码一致 |
| [app/src/debug](app/src/debug) / [app/src/demo](app/src/demo) | 调试工具与离线演示数据 |
| [server/api](server/api) | 社区 PHP 接口、管理页面和数据库表结构 |
| [server/map](server/map) | 校本部静态地图网页，见[数据构建与部署](docs/CAMPUS_MAP.md) |
| [scripts](scripts) | 发布、服务端部署与宣传视频制作脚本 |
| [config](config) | Android 本地配置示例 |
| [docs](docs) | 构建说明与第三方许可 |
| [gradle](gradle) | Gradle Wrapper 和依赖版本目录 |

Android 源码位于 [top/kiespro/stdu](app/src/main/java/top/kiespro/stdu)。`ui/` 按页面组织，`notify/` 负责提醒与实况通知，`widget/` 负责桌面微件。

在 [data/](app/src/main/java/top/kiespro/stdu/data) 下，同一功能的接口、专用模型和缓存放在一起。例如教务与课表在 `academic/`，校园卡在 `card/`，图书馆在 `library/`。跨功能复用的网络组件、数据模型和本地设置分别放在 `network/`、`model/` 和 `local/`。

## 构建与发布

在仓库根目录运行 `./gradlew :app:testDebugUnitTest :app:assembleDebug`。Windows 下可使用 `.\gradlew.bat`。环境要求、配置示例和本地文件位置见[构建指南](docs/BUILD.md)。

正式发布前在 [UPDATE.md](UPDATE.md) 追加面向用户的变更说明，再运行根目录的 `release.bat`。

## 开源许可与致谢

本项目代码遵循 [LICENSE](LICENSE)（MIT License），第三方组件与参考项目许可见[第三方声明](docs/THIRD_PARTY_NOTICES.md)。
