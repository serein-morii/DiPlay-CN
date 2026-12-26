# DiPlay CN {{VERSION}}

基于官方 DiPlay v0.2.23。包名 `com.shihab.diplay.cn`，可与官方版并存。覆盖安装上一版 CN 即可保留设置。

**测试范围** 本版尚未实车验证。过去的汉 DM-i DiLink 5.0 测试不能代表本次整合结果。

**下载**

- APK：本 Release 附带的 `DiPlay-cn-v{{VERSION}}.apk`（Gitee 同步：https://gitee.com/oneeyear/DiPlay-CN/releases/latest）
- 完整优化记录：[docs/CN_OPTIMIZATIONS.md](https://github.com/serein-morii/DiPlay-CN/blob/main/docs/CN_OPTIMIZATIONS.md)

**签名风险：**为保留旧版 CN 的覆盖升级能力，当前 Android 发布签名密钥已公开；“签名一致”不能证明 APK 来自本项目。只从本仓库列出的 GitHub/Gitee 发布页下载，勿安装转发或未知镜像的 APK。详情：[SECURITY.md](https://github.com/serein-morii/DiPlay-CN/blob/main/SECURITY.md)。

**本版更新**

- 整合上游 0.2.23 的有线、无线、音频、启动选机、权限和仪表改动，保留 CN 车型适配、侧影像、小窗及四通道更新。
- 全蓝牙或仅音乐走蓝牙时均阻止断开 A2DP。无实际音乐流时可只读显示曲目。
- 侧影像 ADB 无进展时快速退出。仪表歌卡受导航总开关及厂商拒写状态约束。
- 上车前请核对[验收矩阵](https://github.com/serein-morii/DiPlay-CN/blob/v{{VERSION}}/docs/CN-0.2.23-VALIDATION.md)，尤其是覆盖安装、摄像头让位、通话和 HUD。

请安装在车机上，不要安装在 iPhone 上。车机必须允许安装 APK。

**免责声明与法律声明**

- **独立项目**：本软件为个人学习与技术研究所用的独立社区项目，非 Apple 认证产品（未参与 MFi 计划），与 Apple Inc.、比亚迪（BYD）及其任何关联公司不存在隶属、合作、代理、背书或授权关系。本项目不以任何形式暗示相反内容。
- **商标**：“Apple”“CarPlay”“iPhone”是 Apple Inc. 的商标，“BYD”“比亚迪”是其权利人的商标。本项目仅在说明兼容性与功能所必需的范围内以叙述方式使用上述词汇，不作商品名称、标识或宣传用途；应用内“应用名称”选项仅为使用者在本机自行选择的个性化显示，项目自身名称始终为 DiPlay CN。请在遵守商标权人条款及当地法律的前提下使用。
- **技术边界**：本项目不包含任何 Apple 专有代码、协议密钥或受保护技术资料，不破解、不规避任何数字版权保护或技术保护措施；运行所用配件身份为从公开渠道获得的既有实验性数据，其来源与局限见仓库文档。
- **非商业**：本软件免费提供，不销售、不内置广告、不收集用户数据用于商业目的。
- **免责与责任**：本软件按“现状”提供，不作任何明示或默示保证（含适销性、特定用途适用性、不侵权）。不保证在所有车机、固件、Android/iOS 版本上可用。因下载、安装、使用或分发本软件产生的任何直接或间接损失（包括设备损坏、数据丢失、车辆功能异常、保修受影响或交通事故），作者与贡献者不承担责任。请在停车时安装与设置，驾驶中请勿操作。
- **开源合规**：基于 xcertplay（GPL-3.0），界面与网站样式改编自 DiAuto（AGPL-3.0），许可与署名见 docs/THIRD_PARTY_NOTICES.md；再分发时须保留本声明及上述许可信息。
- **权利主张**：若任何权利人认为本项目内容侵犯其合法权益，请通过仓库 Issues 提出并附权利证明，核实后将及时处理。下载或使用本软件即表示已阅读并理解本声明。
