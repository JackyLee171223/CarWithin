> ## 春风 450CLC 专用版 · CarWithin Fork（v1.1.0）
>
> 本仓库是 **[xmz28/CarWithin](https://github.com/xmz28/CarWithin)** 的 Android 端 Fork，**专为春风 CFMOTO 450CLC 的 3.5 寸圆屏仪表打造**：包名 `com.cfmoto.carwithin`，应用名 `CFMOTO CarWithin`。已移除与本车型无关入口，仅保留春风投屏所需功能。
>
> **本项目不是原项目的官方版本**，仅供个人学习与设备适配研究使用。原作者与全部贡献者的署名、版权与许可证在文末原样保留。
>
> ### v1.1.0 更新（春风 450CLC 专用）
>
> - **Car+ 画面调节**：新增「画面位移」（左右/上下，−100~100）、「画面缩放」（50~200%）、「四边边距」三项调节，均为可折叠面板（未展开 `>` / 展开向下），滑块收起后点开对应项才显示；投屏输出与圆屏预览严格一致、所见即所得，均基于 544×512 仪表画布。
> - **画面裁切算法统一**：四边边距内缩 → 按比例裁切填充 → 缩放 → 位移，投屏编码与预览共用同一套 `drawCropped`，所见即所得。
> - **投屏自动重连**：仪表端 TCP 断连（EOFException/超时）或转码失败后按 2/4/8/15 秒退避自动重连，稳定推流后清零；用户主动停止、CarLife/仪表断开时不重连；失败态界面复位、可重新投屏。
> - **测试图与定位标定图**：原「动态测试图」保留为动态彩条，「投送测试图」新增下拉可选「动态测试图 / 定位标定图」；内置 12 定位点抗遮挡标定图，投到仪表后拍照可精确校正透视、定位原生 UI 遮挡区域。
> - **界面图标统一**：帧率/码率下拉箭头改向下、扫描仪表改刷新符号、日志条目改动作图标。
> - **精简与瘦身**：删除无关车型与入口代码资源，开启 R8 与资源压缩，APK 约 3 MB，zipalign + v2/v3 签名校验通过，可覆盖安装。
>
> ### 基础适配（相对上游 Android 1.0.0）
>
> | # | 文件 | 改动 |
> |---|---|---|
> | 1 | `StreamProfile.java` | 仅保留春风 `CFMOTO_CLC` 圆屏输出预设（544×512） |
> | 2 | `DeviceCatalog.java` | 新增 `cfmotoCandidate()`，匹配 `CFMOTO-XXXXXX` 与 `DIRECT-go-CFMOTO-XXXXXX` 设备名 |
> | 3 | `InstrumentOutput.kt` | `InstrumentModel.CFMOTO_CLC`；`VideoPreview` 四边边距 + 缩放 + 位移统一裁切绘制 |
> | 4 | `TailingConnection.java` | **春风 PXC 协议完整移植**：10930 探测重试、响应命令识别、SN 校验应答、`0x10470` 等通知 identifier 保持 ack、媒体尺寸协商、逐帧 `[4字节长度][AnnexB]` 推流；修复 60 秒控制通道超时误断连 |
> | 5 | `TailingProtocol.java` | `Message` 保留第 4 字段 identifier，`message()` 支持回显（通知 ack 必需） |
> | 6 | `MirrorSession.java` | 春风 H.264 推流分支、编码宽高/FPS/码率使用仪表协商结果、动态/标定两种测试图帧源 |
> | 7 | `ProjectionService.kt` | 四边边距/缩放/位移状态持久化、断线自动重连、带时间戳日志缓冲与一键复制/清空 |
> | 8 | `MainActivity.kt` | 主页连接状态与设备扫描、设置页「Car+ 画面调节」「投屏」「日志」分组、图标语义统一 |
>
> 所有改动仅涉及 Android 端，未修改上游 iOS 代码。
>
> ### 下载与构建
>
> - **正式版 APK**：见本仓库 [Releases](https://github.com/JackyLee171223/CarWithin/releases) 的 **v1.1.0**（春风450专用），下载 `CarWithin-450CLC.apk`。
> - 云端构建：仓库 **Actions** 页签 `Build Android (450CLC)` 工作流，成功运行的 **Artifacts** 可下载。
> - 本地构建：用 Android Studio 打开 `android/` 目录，需 **JDK 21 + Android SDK 37**，执行 `./gradlew assembleDebug`（Windows 用 `.\gradlew.bat`）。产物在 `android/app/build/outputs/apk/debug/`。
> - 使用方法见 [android/README.md](android/README.md)。
>
> ### 真机验证
>
> 已在 **OnePlus PLZ110 / Android 17**、春风 **CFMOTO-8C48FB** 仪表的 450CLC 3.5 寸圆屏上验证：P2P 连接、协议握手、媒体协商（544×512@30fps）与 H.264 推流均跑通，连续投屏 10+ 分钟（11000+ 帧）。其他手机、系统版本与仪表固件仍需独立验证；画面调节与自动重连为 1.1.0 新增，建议实车进一步确认。
>
> ### 🙏 致敬原作者
>
> 这个 Fork 完全建立在 **[xmz28](https://github.com/xmz28)** 的出色工作之上。CarWithin 是一套设计精良、协议实现扎实的开源项目，没有原作者的开源贡献，本项目不可能完成。春风协议的关键信号与行为也参考了原项目 iOS 端 `PxcConnection.swift` / `CfmotoOutput.swift` 的实现。同时感谢原项目 [README 中鸣谢](https://github.com/xmz28/CarWithin#反馈赞赏与贡献者)的全部贡献者。
>
> 本项目遵循与原项目相同的 **AGPL-3.0** 许可证。

---

# CarWithin

[English](README.en.md) · **简体中文**

[![Platform: iOS 16.0+](https://img.shields.io/badge/iOS-16.0%2B-blue)](#下载与安装) [![Status: released](https://img.shields.io/badge/status-released-brightgreen)](#快速开始) [![Release](https://img.shields.io/github/v/release/xmz28/CarWithin?label=release)](https://github.com/xmz28/CarWithin/releases/latest)

CarWithin 在同一台 iPhone 上启动、显示和触控本机 CarPlay。你可以直接在 iPhone 上用导航、音乐等 CarPlay 应用，也可以把画面送到同一局域网的车机浏览器、平板、电脑或另一台手机。浏览器接收支持触控回传。




## 快速开始

1. **在 iPhone 上用 CarPlay。** 打开 CarWithin，按提示在「Wi-Fi 与网络」保存当前 Wi-Fi 信息，然后点「启动 CarPlay」。画面出现后即可在 iPhone 上触控，或切换全屏。
2. **用另一台设备接收。** 在「设置 → 当前输出」选择「浏览器」，进入「输出设置」打开「局域网接收页」。让接收设备和 iPhone 连到同一 Wi-Fi。网络可以没有互联网，也可以使用其他设备的热点；运行 CarWithin 的 iPhone 必须加入 Wi-Fi。启动 CarPlay 后，在接收设备的浏览器打开 App 显示的 HTTP 地址。
3. **用本机 Safari 接收。** CarPlay 启动后，进入「设置 → 输出设置」，点「在本机浏览器打开」。如果网页显示「开始播放」，点一下即可。
4. **停止共享。** 用完在 iPhone 上停止 CarPlay。局域网接收页目前没有登录校验，可访问地址的设备可以观看与触控。请在信任的网络中使用。

## 浏览器的 HTTP、HTTPS 与声音

| 方式 | 适用场景 | 默认端口 |
| --- | --- | --- |
| HTTP | 首次连接、排查网络，或浏览器需要 MSE 兼容播放时 | 9888 |
| HTTPS | 浏览器支持 WebCodecs，且希望减少画面延迟时 | 9889 |

HTTP 端口在「设置 → 输出设置」修改；HTTPS 端口和证书在「设置 → HTTPS 设置」修改。HTTPS 端口留空时通常使用 HTTP 端口加 1。始终以 App 当前显示的完整地址为准。

### 配置 HTTPS

1. 先在**接收设备**上打开 HTTP 接收页，再点「配置 HTTPS」。核对页面提示与 iPhone 日志中的证书指纹。
2. **iPhone 或 iPad** 下载并安装描述文件，然后在系统「通用 → 关于本机 → 证书信任设置」中开启对该证书的完全信任。**Android** 下载 Android 证书，按页面指引在系统设置中安装为 CA 证书。菜单名称随系统和品牌而异。
3. 打开 App 显示的 HTTPS 地址。如果浏览器没有 WebCodecs，网页会使用兼容播放。

### 使用域名地址

在「HTTPS 设置」选择地址方案：

- **本地 IP**：直接用手机的局域网地址，按上面步骤安装并信任本地证书。
- **sslip.io**：根据当前 IP 生成域名，无需注册账号。它仍使用本地证书，需要接收设备信任；DNS 解析通常需要互联网。IP 改变后，以 App 显示的新地址为准。
- **DuckDNS**：填写专用的 `name.duckdns.org` 与 Token，点「更新到当前 IP」更新解析。使用外部 ACME 工具申请域名证书，并将含私钥和完整证书链的 P12/PFX 导入 App。App 不自动申请或续期证书；IP 改变后需重新更新解析，证书到期前需重新导入。Token、证书和文件密码保存在本机 Keychain。

域名不建立公网隧道，也不保证绕过特斯拉等车机对局域网访问的限制。DuckDNS 的真实域名、公开证书和车机完整连接尚未验证，不把它写成已适配特斯拉。

### 选择声音输出

- **由 iPhone 输出**是默认方式。声音走 iPhone 当前选中的扬声器或蓝牙设备，iPhone 连上车机蓝牙时可由车机播放。
- **随画面传输（Wi-Fi）**会让浏览器播放伴音。在「设置 → 声音」选择后重新启动 CarPlay。网页先播放画面，再尝试自动出声。如果浏览器拦截音频自动播放，点「开启声音」即可。通话和 Siri 的声音留在 iPhone。
- 电脑网页点「全屏」后可按 Esc 退出。点「统计」可以查看解码模式、丢帧和音频缓冲等信息。

## 画面设置与车辆按钮

- **跟随车机。** 浏览器会报告接收窗口尺寸。多个接收页同时连接时，第一个接收页决定画面规格，其他接收页观看同一视频流。主接收页关闭后，可由剩余接收页接管。
- **固定尺寸。** 如果车机拉伸画面，或遇到黑屏、卡顿，可在「设置 → 画面」试用固定分辨率、30 FPS 和 H.264。配置改变可能需要重启 CarPlay。
- **车辆按钮。** 在「设置 → 车辆」可启用车辆按钮、选取自己的图标，或恢复默认。图标更改在下次启动 CarPlay 时生效。App 全屏时，可从 CarPlay 主屏幕点车辆按钮退出。如果未显示车辆按钮，可以点左上角退出。
- **画中画与后台。** 在设置首页的「后台与画中画」分组选择开启时机，默认为「离开 App 时」，也可选择「出画面后立即」或关闭自动开启。使用锁屏继续运行前，在 iPhone 的「设置 → 通用 → CarPlay → CarWithin」开启「锁定时允许 CarPlay」。画中画只显示实时画面，触控在 App 或浏览器中完成。

## Wi-Fi 预设与常用设置

设置顶部提供「使用说明」「Wi-Fi 与网络」「Wi-Fi 预设」「当前输出」和「输出设置」。选择浏览器输出时也可进入「HTTPS 设置」。

在「Wi-Fi 与网络」添加名称、密码等信息，完成后返回即可自动保存；在「Wi-Fi 预设」可编辑当前预设，开放网络可打开无密码选项。同名 Wi-Fi 只保存一项，再次修改密码会更新原预设。切换网络时，在「Wi-Fi 预设」点选即可。左滑删除预设后还需确认，同时删除该网络保存的密码。Wi-Fi 名称和密码输入时不再反复重建设置页面，减少输入卡顿。固定画面尺寸支持选择常见横屏和竖屏比例。

CarPlay 运行中部分连接设置会锁定，停止后再修改。CarPlay 外观、驾驶位和声音在设置首页；日志位于「诊断与实验」，版本与更新入口位于「关于」。

## 其他输出方式

- **无线 CarLife。** 适用于兼容无线 CarLife 的车机。让车机与 iPhone 连到同一 Wi-Fi，在 CarWithin 选择 CarLife，再打开车机上的 CarLife，最后启动本机 CarPlay。车机 IP 可手动填写，留空时自动发现。画面与触控走 CarLife，声音可以走车机蓝牙。输出最高为 H.264、1080p、30 FPS。
- **AirPlay（实验）。** 在输出方式选择 AirPlay，启动 CarPlay 并等待画面就绪。在主界面连接卡片点 AirPlay 图标，选取同一网络中的视频接收器。AirPlay 画面有缓冲，触控仍在 iPhone 上完成，声音沿用 iPhone 或车机蓝牙。



**启动顺序：先在 CarWithin 点「启动本机 CarPlay」，再到九号出行开启投屏导航。** 不要先让九号出行占用投屏端口，再启动 CarWithin。如果提示 `绑定 …:5012 失败：Address already in use (errno 48)`，先停止 CarWithin、退出九号出行投屏导航及其他投屏 App，再按上述顺序重试。这个错误表示手机本地端口被占用；若 Wi-Fi 同时断开，请另附启动日志排查。五寸仪表是否需要保留九号出行会话因型号而异，以实际出画情况为准；



## 常见问题

- **一直停在正在连接 CarPlay。** 等待超过约 5 秒后，App 会显示小字提示。可尝试关闭再打开 iPhone 的 Wi-Fi，并确认网络信息正确；该提示不会打断当前启动。
- **网页打不开。** 确认 CarPlay 已启动、局域网接收页已打开、两台设备能互访，并用 App 显示的 HTTP 地址先试。能开 HTTP、HTTPS 提示证书问题时，按上面的步骤在接收设备上配置证书。
- **连接成功但不出画面。** 试用 H.264、较低的分辨率或帧率，也可换浏览器。
- **网页有画面但没声音。** 检查是否已选「随画面传输（Wi-Fi）」并重新启动 CarPlay。若网页显示「开启声音」，点一下，再检查接收设备的音量。

## 工作原理与许可

iPhone 通过虚拟配件与本机接收端建立 CarPlay 会话。CarWithin 接收 iOS 生成的画面和声音，并把触控传回系统。开启网页输出后，视频通过 WebSocket 送到接收设备，兼容模式用 MSE，支持时可用 WebCodecs 逐帧解码。

CarWithin 基于 tds-car-kit，完整组合程序按 AGPL-3.0-only 分发。原有 GPL-3.0-or-later 代码及第三方组件保留各自许可，详见 LICENSE 和 THIRD_PARTY_NOTICES.txt。CarLife 实现移植自 [OpenXPlay-Stream](https://github.com/OpenXPlay/OpenXPlay-Stream)，采用 AGPL-3.0-only。协议实现参考了 [PlayPort](https://github.com/youcci/playport)、[DiPlay](https://github.com/shihabal3amri/DiPlay) 与 [xcertplay](https://github.com/shilapi/xcertplay)，并使用 MIT 许可的 [BigInt](https://github.com/attaswift/BigInt)。CarWithin 与 Apple 无官方关联。



Copyright © 2026
