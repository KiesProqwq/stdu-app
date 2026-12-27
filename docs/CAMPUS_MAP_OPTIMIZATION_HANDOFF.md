# 铁大通 · 校本部 3D 校园地图优化交接

适用对象为接手 stdu-app 的前端、三维开发者或编程 AI。最近一次发布并验证的网页版本为 `73128366068c`。后续接手时请先核对当前线上入口和工作区差异。

## 1. 可直接转给接手人的任务

请基于现有三档画质继续优化。优先解决手机上首次打开慢、旋转卡顿和反复切换时的资源占用风险。先实测哪些问题存在，再按瓶颈改动。高清保持默认，高清与极致保留三栋教学楼原始模型、贴图和材质。极致以原视频的晴天低视角为参考，重点对齐玻璃反射、建筑明暗、树冠层次与远景。导航标记、室内路线和楼层文字始终要清楚。

第一轮请交付同机同视角的前后截图、性能记录、改动文件和回归结果，标明未验证项。未获站点负责人授权前只做本地预览。若只优化画质，保持离线地图、路由算法和 Android 发布版本不变。

## 2. 先复现当前版本

| 场景 | 打开链接 | 重点观察 |
| --- | --- | --- |
| 首次进入 | [校园总览](https://xn--psszg58co75h8ve4zs.icu/map/) | 用全新浏览器会话，右上角应为高清 |
| 三档横向比较 | [流畅](https://xn--psszg58co75h8ve4zs.icu/map/?building=A&quality=fast) / [高清](https://xn--psszg58co75h8ve4zs.icu/map/?building=A&quality=hd) / [极致](https://xn--psszg58co75h8ve4zs.icu/map/?building=A&quality=ultra) | 同一栋楼，拖到低视角看窗户、屋顶和背光处 |
| 单楼跨层 | [基础楼 612 → 313](https://xn--psszg58co75h8ve4zs.icu/map/?building=A&quality=ultra&from=A-F6-R12&to=A-F3-R13&explode=4) | 记录路线、展开程度和相机，切换画质后比对 |
| 跨楼 | [基础楼 → 一教](https://xn--psszg58co75h8ve4zs.icu/map/?building=A&view=3d&mode=fewer_stairs&signage=1&from=A-F6-R09&to=B-F2-R11) | 楼内路径、楼间虚线和少走楼梯选项 |
| 隔离环境开销 | [关闭周边环境](https://xn--psszg58co75h8ve4zs.icu/map/?building=A&quality=ultra&env=0) | 与开启环境的极致模式做对照 |

上次已做桌面和手机尺寸 Chromium 浏览器验证、240 条参考路线回归以及线上入口和 31 个资源的内容校验。手机尺寸模拟使用软件渲染，尚无 Android 真机帧率、显存和温升基线。附件中的截图取自线上浏览器，原始参考视频需另行提供，文件名为 `6d5d1ec0616f17b79eaca7d870ea013c.mp4`。

## 3. 已实现的范围

- 楼号已经项目方确认。A 为基础教学楼（1–6 层），B 为第一教学楼（1–5 层），C 为第二教学楼（1–5 层）。共 331 个房间或公共空间、11 个出入口。地点 ID 尾号不一定等于门牌号。
- 这三栋楼有原始 GLB。其余 35 栋为轮廓生成的外观，部分高度为估值。88 段道路和小径、33 处场地用于展示。树木和远景由程序生成。补建真实外观需要可用的照片、测绘或模型。
- 跨楼距离按外门直线距离乘 1.15 估算。室外虚线不能当作实测步行路线。保留推定房号提示、地图署名和数据下载入口。
- 当前网页使用晴天 HDR 天空。参考视频中的 AI 助手、人流仿真和动态天气应单独评估。当前网页没有实时人流或天气联动，模拟数据必须明确标注。
- App 的在线 3D 打开同一网站。离线平面图、检索和算路读取 APK 内的 `app/src/main/assets/campus_map.json`。只改网页渲染无需发布 APK。

| 档位 | 当前实现 | 优化边界 |
| --- | --- | --- |
| 流畅 fast | 轻量 GLB，降低植被、阴影与分辨率开销 | 冷启动不请求完整模型及极致后处理 |
| 高清 hd | 默认，原始 GLB、KTX2、材质、HDR 环境光、2048 阴影 | 保持原始资产，优先优化加载时序和绘制 |
| 极致 ultra | 复用高清模型，物理玻璃、最高 4096 阴影、N8AO、SMAA、辉光和暗角 | 按设备能力限像素，避免重复加载完整 GLB |

链接的 quality 优先于本地偏好，浏览器允许存储时记住手动选择。极致特效失败退回高清，原始贴图加载失败退回流畅，WebGL 不可用退回 2D。

## 4. 交付文件和代码入口

**交接时请检查 Git 状态。** 写作时 `server/map/` 与三个校园地图脚本仍是未跟踪文件，仅克隆已有提交可能缺失源码。请从当前工作区交付以下内容，另行提供有权使用的 campus-twin 原项目。不要发送 .env 文件、FTP 凭据、签名文件或整个 .local 目录。

| 相对 stdu-app 根目录 | 用途 |
| --- | --- |
| server/map/index.html、map.css、map.js | 画质菜单、链接参数、偏好、交互和降档 |
| server/map/scene.js | createScene、model 缓存、resizeBuffers 像素预算、setQuality、路线叠加 |
| server/map/detail.js | detailKit 加载 KTX2、玻璃材质，daylight 加载 HDR |
| server/map/cinematic.js | createEffects 后处理链，检查抗锯齿、环境光遮蔽和色调映射 |
| server/map/landscape.js、outdoor.json | vegetation、instances、lightingVariants，周边建筑与地表 |
| server/map/plan.js、router.js、router.test.js | 平面图、算路、参考路线回归 |
| server/map/bundle.mjs、package*.json | esbuild 打包及锁定依赖，交付时保留完整 server/map 源目录，排除 dist 和 node_modules |
| scripts/build_campus_map.py、build_campus_outdoor.py | 导出地图、打包网页、刷新室外数据 |
| scripts/deploy_campus_map.py、deploy_api.py | 静态资源白名单、部署和校验，新增资源同步检查白名单 |
| docs/CAMPUS_MAP.md、docs/THIRD_PARTY_NOTICES.md、UPDATE.md | 数据约束、授权署名及面向用户的更新日志 |

原项目在本机与 stdu-app 同级的 `../campus-twin-main/campus-twin-main`。保留 frontend/public/models/campus、frontend/src/scene、datasets/campus、backend 及相关依赖。建议交接完整的两个项目源码和测试数据，排除私密配置。输出目录 dist 是生成物，直接编辑会被下次构建覆盖。

## 5. 优化顺序和验收方法

### P0 · 建立可重复的真机基线

1. 至少选一部常用 Android 手机，在 App 实际打开的页面与桌面浏览器各跑一轮。记录机型、浏览器版本、屏幕尺寸、网络和省电状态。
2. 每档清缓存打开基础楼 3 次，再热启动 3 次。记录从进入页面到建筑可见且可拖动的时间，分别取中位数。网络面板记录实际传输量，区分缓存与首次下载。
3. 固定视角持续旋转 20 秒，记录中位帧率和 P95 帧耗时。静止时按需渲染，不把空闲期算入。依次切换高清、极致、流畅、高清，重复 10 轮，观察 renderer.info.memory、绘制调用和页面内存是否持续增加。纹理计数不能直接换算为显存。
4. 以下是建议目标，尚未实测。主测手机高清旋转中位帧率争取达到 30 FPS，首屏中位耗时不高于同机旧版。切档无黑屏、无路线丢失，缓存预热后资源数量趋于稳定。

| 设备与版本 | 构建号 / 档位 | 冷 / 热首屏秒 | 传输 MB | 中位 FPS / P95 毫秒 | 切档后纹理数 | 截图与异常 |
| --- | --- | --- | --- | --- | --- | --- |
| 待测 | 旧版 / 高清 | — | — | — | — | — |
| 待测 | 新版 / 高清 | — | — | — | — | — |

### P1 · 根据实测瓶颈逐项处理

- **首屏慢**。检查网络瀑布、KTX2 解码、首帧着色器编译耗时。若非目标楼和远景阻塞首屏，先呈现目标楼和当前路线涉及的楼，再调度其余内容。全景和跨楼场景单独验证。
- **拖动卡顿**。先用 env=0 对照，再逐个关闭阴影、N8AO 和辉光做本地测量。若 GPU 耗时占主导，尝试仅在拖动时降低内部像素数，停下后恢复。若绘制调用占主导，检查植被分区、实例化和远景可见性。
- **切档后变慢**。核对缓存中原版和轻量版的生命周期、后处理缓冲释放、异步加载完成顺序。避免旧请求覆盖新选择，也避免释放仍被其他楼层共用的纹理。
- **画面不像视频**。先固定镜头、太阳方向和曝光，再调玻璃粗糙度、天空亮度与接触阴影。对比低视角、俯视、室内三个场景，检查白墙过曝、玻璃发黑、树冠闪烁、路线被遮挡。每轮只改一组参数。

### P2 · 有新增素材再扩展

按使用频率补充周边楼的真实外观，先试做一栋，核验位置、方向、高度和资源开销。人流、天气与 AI 可独立立项，分别明确数据来源、更新频率和关闭方式，避免增加默认导航首屏成本。

## 6. 本地运行与回归

Windows PowerShell，在 stdu-app 根目录执行。准备 Node.js、Python、原项目依赖及已有地图数据。网页单独迭代使用以下命令。

~~~powershell
$env:PYTHONUTF8 = "1"
npm.cmd ci --prefix server/map --ignore-scripts
python scripts/build_campus_map.py --site-only --twin ../campus-twin-main/campus-twin-main
node --test server/map/router.test.js
python -m http.server 8080 --bind 127.0.0.1 --directory server/map/dist
~~~

打开 http://127.0.0.1:8080/?building=A&quality=hd 。可将第 2 节链接的域名和 /map/ 换成本地根路径，保留查询参数。若修改路网，去掉 --site-only 重建两端数据与测试样本，再运行网页测试和 `./gradlew.bat :app:testDebugUnitTest :app:assembleDebug`。不要手改生成的参考路线。

发布前逐项打勾。

- [ ] 新会话默认高清，手动切档可记忆，显式链接优先。快速连切后最后一次选择生效。
- [ ] 总览、三栋楼、单层、展开、跨楼、2D/3D 往返可用。切档保留起终点、路线、楼层和镜头。
- [ ] 高清与极致没有缺贴图，切换两档不重复下载同一 GLB。流畅冷启动与 2D 无多余大资源。
- [ ] 本地模拟极致模块和高清解码器加载失败，逐级降档可用。禁用 WebGL 后平面图可用。
- [ ] 手机竖屏和横屏都能操作，面板不遮挡画质菜单。真机测量与前后对比已附上。
- [ ] 用户可见改动按根目录 AGENTS.md 追加到 UPDATE.md，保留未发布条目。

## 7. 线上发布与回退

由获授权的站点维护者在已有 .env.deploy 的工作区执行。只发布 /map/，无需运行 App 正式发布流程。

~~~powershell
python scripts/deploy_campus_map.py
python scripts/deploy_campus_map.py --verify-only
~~~

发布脚本检查网页与 App 数据一致性，上传版本目录并逐文件 HTTPS 校验，再备份旧入口并切换 index.html。--verify-only 对照本地 dist 验证线上相同版本，不能用尚未发布的新构建校验旧站点。

上线后用新会话复查第 2 节链接。若出现黑屏、资源缺失或导航失效，先确认旧版本目录仍在远端，使用对应的本机 `.local/map-backup/<旧构建号>.html` 恢复远端 `/map/index.html`，再验证入口指向旧版本、模型可加载、跨楼路线可打开。保留新旧目录供排查。交接前把当前线上构建号、维护人和备份位置记录在团队内部。
