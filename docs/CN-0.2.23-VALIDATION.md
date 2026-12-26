# DiPlay CN 0.2.23-cn.1 本地验收记录

## 基线与合并

CN e14e5732 为第一父链起点。CN 导入点 28d6002b 与上游 27c342ab 仅有五行文档差异，#1169 f9ff814c 与 27c342ab 同树。984b6194a 只记录父关系，内容与 CN 相同。随后合入 #1472 的 1586afea，包含前序 146 项主线合并及发布本身。本地预检时远端 main 仍指向 e14e5732，79 个有效 CN 标签中最大版本码为 122。

- #1300、#1301、#1295 与 CN 补丁一致。保留有线回答限制及重试。
- #1206 采用带 RTP 去重、回绕和播放余量上限的补帧逻辑。#1291 保留未消费按键报告、长按及可选焦点恢复。仅音乐蓝牙单独提供只读会话。
- 侧影像 ADB 独立处理无进展。保留原车 AVM/AVC 查询、侧影像图层、小窗状态与 CN 设置。叠加首帧、拒绝退避、按配置复用菜单及新权限流程。
- 直连 HUD 保留 CN 包名与原厂验证，按完整固件匹配。歌卡普通与常驻写入服从导航总开关及拒写状态。
- 保留四通道、包名、签名配置、CN 发布触发和实验版隔离。查版回退与资产下载分开。安装前核对校验和与包名。保留首次语言回退策略。
- 发布前须核实 Android 签名、可信来源与摘要。公开兼容签名本身无法证明来源。禁止用未含独立认证素材的源码包作为实车正式版。

## 实车及发布矩阵

下表沿用升级评审中的测试设计，软件单测不代替设备验收。测试时分别记录固件完整指纹、手机系统、连接方式、设置快照、首帧时间和脱敏日志。

| 车型或固件 | 风险 | 条件 | 状态 |
|---|---|---|---|
| P0　2025 汉 DM-i，DiLink 5.0 | CN 历史主要验证车型，不能等同于 5.1。侧影像软件及 cn.2 五项未获整版实车背书。 | 固定旧配置做覆盖，反复切全屏、小窗与中控。保留独立位置、透明度、车道和“然后”预览；地图、歌卡、速度表不得相互遮挡。 | 待验证 |
| P0　唐 L 指纹外及未知 OTA | 上游按完整 Build.FINGERPRINT 匹配，不能按车名或分辨率扩展。 | 只改一个版本字符也不应命中特殊路径。使用普通图层，无强制直连 HUD，无反复创建窗口。缺图层、包、证书或版本不符均拒绝特殊输出。 | 待验证 |
| P1　唐 L，#1430 | 仅 eng.build20260423.233011 对应完整固件。1920×720，场景主题默认为侧图，地图主题全图。贡献者称可用，上游缺整车验收。 | 右侧 600×720 从 x=1320 起。默认地图，已开的旧选项仍可关闭。无地图约 15 秒归还仪表。直连 HUD 默认关，授权后下一次连接核对箭头、街名、距离与仪表提示并存，关闭后恢复。 | 待验证 |
| P1　腾势 N9，#1315、#1462 | V1.8、V1.9、34.1.33.2609152.1 分别对应 20260705.011226、20260902.221210、20261115.181121。第三版缺实测图层转储。 | 2560×720，侧图 x=1960、宽 600、高 720。HUD 字段 26 优先到达时刻，降级为帧时刻加剩余时间。12/24 小时、跨午夜、取消均正确，不重复“到”。第三版缺层时不绘制，不错误启动唐 L 直连。 | 待验证 |
| P1　5.1 已知基准及豹 5 Ultra | 20260722.221155 与 20260705.021352 均可走已知布局。豹 5 不在直连 HUD 接收器集合内。 | 核对 1920×720 主题、对比度及空闲保层。与唐 L 的归还策略分开，不能把仪表白名单直接复用为直连 HUD 白名单。 | 待验证 |
| P1　DiLink 3.0 | #1281、#1462。测 1280×480 与 1920×720 两组，后者全屏效果未确认。 | 镜像时保留仪表。切半屏、全屏对照截图，记录是否实变。保存 DiLink 4 路由时不显示无效选项。核对 9,950 m 进位和长按按键。 | 待验证 |
| P1　DiLink 4 / Platform 21 | #1365 限 BYD。无目标屏时可能浪费第二视频流。 | 有屏与无屏各测，持续 30 秒未发现目标后下次连接降档；重新出现能恢复。记录 adbClusterRouteActive 和 routeTargetMissing，倒车退出尺寸正常。 | 待验证 |
| P0　非 BYD 与低版本 | 吉利 / 领克 ECARX，旧 Android 7.1–8.1。#1221、#1394。上游 minSdk 24 不改变 CN 安装下限。 | 旧 BYD 路由即使残留也无效。速度、挡位分别恢复。API 25、27 各测 USB 和无线，断网能退出。API 24 不应作为 CN 支持范围。 | 待验证 |

| 编号 | 等级 | 项目 | 操作 | 通过条件 | 状态 |
|---|---|---|---|---|---|
| 01 | P0 | 安装与签名 | 原版并存、CN 全新安装、122 覆盖到 123。检查 APK 清单、证书、别名、签名摘要与升级后首次启动。 | 包名与证书连续，原版数据隔离，CN 设置、配对、桌面图标保留且只有选中别名启用。 | 待验证 |
| 02 | P0 | 中文与备份 | API 25、29、33+，简中、繁中、跟随系统、未知语言；恢复旧备份、错误类型与缺失字段。 | 旧选择不变；未知语言首次回退正确，中文无重复键、占位符错误及意外英文。拒绝不合法类型，不导出凭据。 | 待验证 |
| 03 | P0 | 更新源 | 四种首选源逐一成功、超时、无资产、列表含草稿、官方包、镜像前缀错误、非法 URL。 | 按定义回退，拒绝外部包和非法 URL。区分查版不可用与已最新，单源失败不破坏既有缓存。 | 待验证 |
| 04 | P0 | 版本和安装器 | 测 cn.2 与 cn.10、四段旧版、溢出、缺摘要、损坏缓存、断点失败、离线复用、重复弹窗。 | 数值比较正确；坏包不唤起安装，合格缓存不重下。下载进度可见，失败可重试。仅显式开启后同版本至多提示一次。 | 待验证 |
| 05 | P0 | USB 与双机 | 保留旧记录，A→B→A，9 台模拟记录轮换，冷热插拔各 10 次，复现切换后无 attach、重复 SYN+ACK 与慢关闭。 | 首次迁移成功，最多 8 份记录。首包前可用 300 ms 状态读取；无重复信任、无双栈并发，超时有提示且可重试。 | 待验证 |
| 06 | P0 | 协议防护 | 回放正常配对、未完成验证的状态请求、畸形 0x4300 后正常帧、重复通知、异常长度与断流。 | 控制状态受保护；合法连接照常，坏帧不拆 iAP2，回复有限。日志无热点口令。#1426 关闭及开启分别测。 | 待验证 |
| 07 | P0 | 无线后台 | 车机热点、Wi-Fi Direct、同一局域网；关屏有音频或视频 10 分钟，再测无数据、失活与恢复。 | 有效数据不触发约 50 秒重启循环；空会话仍恢复。IPv4 / IPv6 单栈失效能切换，记忆不会阻止换网。 | 待验证 |
| 08 | P0 | 热点副作用 | ADB 已授权与未授权、热点旁 Wi-Fi 空闲与已联网。进入、退出、异常杀进程再启动。 | #1346 默认暂停扫描的适用范围及恢复可观察；已连接 Wi-Fi 不误切。希望自动入网的用户可关掉该项。 | 待验证 |
| 09 | P0 | 无线音乐 | 模拟单丢包、连续丢包、重复、迟到、序号回绕、主动丢弃、时间戳重置、耗尽与再缓冲。 | 仅真实丢包且仍在播放时补帧，不累计延迟；切歌和回连无旧帧。运行 LostMusicFillTest、RtpSequenceGapTest。 | 待验证 |
| 10 | P0 | 蓝牙四组合 | 全蓝牙 × 仅音乐，再交叉断开 A2DP、恢复焦点、来电和导航。播放、暂停、换歌、收音机切回、方向盘长按。 | 按第三节真值表。无重复控制、断错链路、双播或抢焦点。真实流出现时只读会话正确移交。 | 待验证 |
| 11 | P0 | 麦克风 | USB 与无线各做 10 次接挂，模拟慢录、纯静音、极短通话、挂断后立即再拨、微信语音、Siri。 | 通话中能重建，无线 120 ms 起始缓冲与 USB 采样开关独立；TEARDOWN 不被阻塞，旧工作线程释放，迟到回调不影响新通话。 | 待验证 |
| 12 | P0 | 侧影像优先级 | 回放灯值 2、4、6、9、低速、倒挡、原车 360、超 750 ms 无新遥测、无首帧和画面停滞。 | 原车优先，侧窗及时隐藏。灯灭后的 10 秒是相机保温，不能持续遮挡。检查旋转、镜像、校准、BSD 和撤权释放。 | 待验证 |
| 13 | P0 | ADB 与歌卡 | 共享和 sideview 两条读路径分别模拟零字节和 EOF。切掉导航总开关，模拟厂商拒写，再开下一会话。 | 无空转。普通与常驻写入都服从开关、拒写停发和清理；曲名截断不损坏中文与 emoji，不残留旧卡。 | 待验证 |
| 14 | P0 | 导航与布局 | 小窗自动 / 手动、全屏、速度表、歌曲卡、窄卡和桌面组件，连续两次转向后取消导航。 | 全屏和小窗坐标分离。“然后”无第二转向时隐藏，不捏造距离，不污染厂商 HUD。拒绝窗口后指数退避，显示变化能重试。 | 待验证 |
| 15 | P0 | 下滑设置 | 紧凑 / 宽屏、大字体、阿拉伯语 RTL、分屏和返回；打开菜单时改多项，再取消或确认重连。 | 分类状态、滚动位置、退出与保存入口均可用，未确认不掉线。覆盖遮挡重连和恢复尺寸，权限页可返回。 | 待验证 |
| 16 | P1 | 可选仪表与车控 | 测试 #1188、#1290、#1413、#1415、#1417、#1418 的开关、适用车型和撤权。 | 默认地图，特殊 5.1 布局不强出播放器。关掉后无后台写入、额外过滤或持续占用。核对车辆卡片与侧影像互不覆盖。 | 待验证 |
| 17 | P1 | 视频与低性能 | 仅驻车验证 #1243、#1414、#1431、#1433；覆盖切后台、返回、断流、弱设备、解码器重建。 | 实验项默认不主动改变网络。返回原会话、恢复进度，无黑屏、卡死或停车限制回退。 | 待验证 |
| 18 | P0 | 发布演练 | 本地检查 release 与实验构建隔离、APK 和摘要配对、站点与说明链接、GitHub / Gitee 同一产物。 | 无上游下载替换，无正式包混入实验版，不触发真实发布。所有阻断用例已记录结果，回滚包可按更高 code 覆盖。 | 待验证 |

## 回退

原工作树和分支保留在原处。软件回退可在 e14e5732 新建独立工作树。若设备已安装 123，需用旧版代码、同一可信签名和高于设备及已发布版本的版本码重新构建，先核对新偏好兼容性。不要通过卸载或清空数据实现降级。

## 冲突路径

- .github/workflows/android.yml
- README.md
- README.zh-CN.md
- README.zh-TW.md
- common/src/main/AndroidManifest.xml
- common/src/main/java/com/shilapi/xcertplay/AirPlayPersistence.kt
- common/src/main/java/com/shilapi/xcertplay/CarPlayHostActivity.kt
- common/src/main/java/com/shilapi/xcertplay/CarPlayMediaKeys.kt
- common/src/main/java/com/shilapi/xcertplay/ClusterMapPresentation.kt
- common/src/main/java/com/shilapi/xcertplay/ClusterSpeedometerView.kt
- common/src/main/java/com/shilapi/xcertplay/DiPlayActivity.kt
- common/src/main/java/com/shilapi/xcertplay/update/UpdateCatalog.kt
- common/src/main/java/com/shilapi/xcertplay/update/UpdateVersion.kt
- common/src/main/res/values-ar/strings.xml
- common/src/main/res/values-es/strings.xml
- common/src/main/res/values-it/strings.xml
- common/src/main/res/values-ja/strings.xml
- common/src/main/res/values-ru/strings.xml
- common/src/main/res/values-uk/strings.xml
- common/src/main/res/values-zh-rCN/strings.xml
- common/src/main/res/values-zh-rTW/strings.xml
- common/src/main/res/values/strings.xml
- common/src/test/java/com/shilapi/xcertplay/AdaptiveSettingsUiTest.kt
- common/src/test/java/com/shilapi/xcertplay/CarPlayDisplayOnlySessionTest.kt
- common/src/test/java/com/shilapi/xcertplay/CarPlayHostSettingsTest.kt
- common/src/test/java/com/shilapi/xcertplay/DiLink3ClusterRouteSettingsTest.kt
- common/src/test/java/com/shilapi/xcertplay/update/UpdateAvailabilityTest.kt
- common/src/test/java/com/shilapi/xcertplay/update/UpdateCatalogTest.kt
- docs/BUILD.zh-TW.md
- docs/INSTALL.md
- docs/INSTALL.zh-TW.md
- docs/VALIDATION.md
- mobile/build.gradle.kts
- mobile/src/debug/java/com/shilapi/xcertplay/hud/StandaloneHudDemoActivity.kt
- scripts/build_site.py
- shared/src/main/java/com/shilapi/xcertplay/airplay/AirPlayConfig.kt
- shared/src/main/java/com/shilapi/xcertplay/hud/BydClusterSong.kt
- shared/src/main/java/com/shilapi/xcertplay/hud/BydStandaloneHudOutput.kt
- shared/src/main/java/com/shilapi/xcertplay/media/AndroidMediaSink.kt
- shared/src/main/java/com/shilapi/xcertplay/media/LostMusicFill.kt
- shared/src/test/java/com/shilapi/xcertplay/airplay/AirPlayInfoPlistTest.kt
- shared/src/test/java/com/shilapi/xcertplay/media/LostMusicFillTest.kt

## Mac 本地软件验收结果

代码提交 83f4862e8654d3d71843772eea2028d75e8bcdfa。基线取自 e14e5732 的 git archive。首次基线并发执行耗尽磁盘，旧测试索引损坏，后续在隔离目录降至单 worker 重跑。以下只计完整重跑的 XML 结果。

| 版本 | shared | common | home | 通过 | 跳过 | 失败 |
|---|---:|---:|---:|---:|---:|---:|
| 122 | 1817 | 1940 | 11 | 3759 | 9 | 0 |
| 123 | 2775 | 2916 | 12 | 5696 | 7 | 0 |

- 两版都通过 AGENTS.md 中的九项 Gradle 检查。候选版三个 Debug APK 均通过 ZIP 完整性测试与 apksigner 校验。主包清单为 com.shihab.diplay.cn，minSdk 25，targetSdk 37，保留桌面别名、更新 FileProvider 及 AVM、AVC 和 Android 蓝牙查询。
- 版本 123 的 7 项跳过均在基线中出现，涉及端口占用 1 项、等待页 2 项、无线蓝牙 2 项、方向盘 Siri 2 项。基线中忽略的两项 DiLink 3/4 测试已恢复并通过。
- Debug Lint 三模块均为零错误。mobile 18、home 11、maphost 2 条警告。相比基线，home 增加一条法语 TypographyDashes。主包依赖的两条 TrustAllX509TrustManager 仍需审查。
- 通过 5 项版本脚本测试、候选版本检查、20 项备份页面模拟流程、公开树检查、12 种语言的站点生成及 CN 链接复核。Robolectric 覆盖设置、连接、更新、侧影像与仪表入口。未安装到车机，未采集设备设置、原车表现或覆盖安装证据。
- 独立构建预检 verifyStandaloneAuthentication 因未配置 DIPLAY_AUTH_ASSETS_DIR 失败。Debug 包不含 offline-mfi 运行身份材料，不能当作正式独立车测版。因磁盘压力未在 Mac 执行 lintRelease 和 assembleStandaloneRelease。正式包校验另见云端发布记录。仅使用有权使用的本地身份素材，不上传凭据。
- 完整 APK 摘要、签名、分项测试结果与跳过列表保存在工作树相邻验证目录的 SHA256SUMS.txt、baseline-verified.txt 和 audit/verified.txt。主包 Debug SHA-256 为 8c112b461eff47a2eccba3b5262382b4830386c59cdfbc12021ab38ff844c2ab。Debug 证书摘要 bb3b1f1fdaf5db8e4a1465c8ece3b4f4b476912720d100ccbd8c819c2e294037 与本机基线 Debug 相同。
