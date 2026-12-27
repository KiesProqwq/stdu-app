# 校园室内导航

[校园总览](https://xn--psszg58co75h8ve4zs.icu/map/) · [基础教学楼外观](https://xn--psszg58co75h8ve4zs.icu/map/?building=A) · [基础教学楼南门到 405](https://xn--psszg58co75h8ve4zs.icu/map/?building=A&from=A-F1-ENTS&to=A-F4-R05&explode=4)

## 范围和数据

| campus-twin | 校本部楼名 | 楼层 | 楼内电梯 |
| --- | --- | --- | --- |
| A | 基础教学楼（基础楼） | 1–6 | 有模型 |
| B | 第一教学楼（一教） | 1–5 | 未收录 |
| C | 第二教学楼（二教） | 1–5 | 未收录 |

楼名按项目方确认的对应关系显示。数据来自 `datasets/campus` 的脱敏建筑模型，含 331 个房间或公共空间和 11 个出入口。课表等入口只按楼名、实际房号精确匹配。龙山校区、未知教学楼和单独的房号不会自动跳转。标有「推定」的房号需要现场核对。

没有实测室外路网。跨楼按两栋楼较近的外门配对，不选内院门。距离用两门间直线距离乘 1.15 估算，虚线仅表示楼间联系。找附近设施限同一栋楼。「不走楼梯」排除楼梯并取消推荐楼梯限制，不能保证电梯正常开放或全程无障碍。未接入定位或实时人流。

Android 的楼层图、地点检索和路线计算使用 APK 内的 `assets/campus_map.json`。打开「在线 3D」或分享链接时只传楼栋、楼层、起终点标识和显示及路线选项。网页在浏览器中算路，模型和解码器按需从同一站点加载。WebGL 不可用时自动切换到平面图。

## 更新地图

日常构建 Android 不需要 campus-twin、Node 或 Python。更新数据和生产网站需要另外准备原项目的 backend 依赖、`frontend/public/models/campus` 下的 GLB 及 Node 运行环境。Windows 推荐 JDK 21。以下命令在仓库根目录执行。

```powershell
$env:PYTHONUTF8 = "1"
npm.cmd ci --prefix server/map --ignore-scripts
python scripts/build_campus_map.py --twin ../campus-twin-main/campus-twin-main
node --test server/map/router.test.js
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
python -m http.server 8080 --bind 127.0.0.1 --directory server/map/dist
```

构建脚本先调用原项目校验工具，从同一份路网导出双向耗时和建筑几何，再生成 240 条 Python 参考路线供两端回归。不要手改生成的地图和测试数据。过渡到实测室外路网前需要改造室外边的导出与显示，脚本会拒绝直接混用两套路网。只更新网站代码时可传 `--site-only` 复用 APK 的数据文件，只更新离线地图及测试数据可传 `--data-only`。

网页入口支持 `building=A|B|C|all`、`floor=1..6`、`view=2d|3d`、`mode=fastest|fewer_stairs|step_free`、`signage=0|1`、`explode=0..10` 以及 `from`、`to` 地点标识。房号与标识末尾的序号可能不同，生成链接时从地图的地点列表取标识。

## 校园环境

网页默认显示校园总览。点击楼名进入整栋或楼层，树木按钮可切换周边环境，四角按钮可收起路线面板。链接可带 `env=0` 只加载教学楼。App 从「杂项」进入后，直接点「3D 校园总览」可查看全景。选择楼层或教室后，点「在线 3D」直达对应位置。

室外图层单独存放在 [outdoor.json](../server/map/outdoor.json)，数据 © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright)，采用 ODbL 1.0。网页页脚提供同一份数据下载。当前校界内的 38 个建筑轮廓有 3 个被教学楼模型替换，另外 35 个显示外观。88 段道路和小径及 33 处场地用于展示。缺失的高度沿用原项目估值，树木、楼体细节和校外城市远景由程序生成。室外图层不会为路线引入新节点。

构建网页时，`bundle.mjs` 用 esbuild 从原项目 `frontend/src/scene` 打包场景生成函数。常规构建不下载地图，不依赖原项目缺失的私有室外文件。

需要刷新室外数据时，从 OpenStreetMap 导出覆盖石家庄铁道大学校本部完整校界的 XML，保存在忽略目录后执行以下命令。

```powershell
python scripts/build_campus_outdoor.py .local/campus.osm
python scripts/build_campus_map.py --site-only
node --test server/map/router.test.js
```

脚本按校界裁切，用基础教学楼的朝向和中心对齐本地坐标，再检查一教、二教模型中心是否与对应轮廓相符。偏差超过 2 米会中止，需核查地图变动。对齐校验不能证明现场精度。原始经纬度、用户信息和 OSM 标识不会打入网站。

## 3D 画质

在右上角切换画质。首次进入默认高清。支持本地存储的浏览器会记住手动选择，分享链接中的 `quality` 参数优先。切换时保留当前路线和相机位置。

| 选项 | 参数 | 模型和光照 |
| --- | --- | --- |
| 流畅 | `fast` | 仅加载轻量模型，限制渲染分辨率，减少植被和阴影开销 |
| 高清 | `hd` | 原始 GLB、KTX2 贴图与原始材质，HDR 环境光、2048 阴影贴图 |
| 极致 | `ultra` | 复用高清模型，使用原项目的玻璃反射和写实模式参数，最高 4096 阴影贴图、N8AO、SMAA、辉光和暗角 |

极致模式按设备能力限制渲染像素数。极致特效加载失败时回到高清，原始贴图加载失败时改用流畅。2D 不加载上述三维资源。天空来自原项目晴天预设，校园环境不会随实时天气变化。

## 发布和回退

```powershell
python scripts/deploy_campus_map.py
python scripts/deploy_campus_map.py --verify-only
```

脚本沿用根目录 `.env.deploy` 的站点和 FTP 配置。发布仅写入 `/map/`，不部署 API 或迁移数据库。先在版本子目录上传白名单资源并通过 HTTPS 校验内容，再通过 FTP 重命名切换入口。旧入口备份在本机 `.local/map-backup/`。保留需要回退的远端版本目录，恢复时将对应备份上传为 `/map/index.html` 即可。每版约 14.4 MiB，浏览器按画质加载。定期检查存储并在确认旧链接不再使用后清理旧版本目录。
