# ProxyLink

[![Build](https://github.com/wxmyyds/ProxyLink/actions/workflows/build.yml/badge.svg)](https://github.com/wxmyyds/ProxyLink/actions/workflows/build.yml)

Android 代理控制端与 KernelSU 服务模块。两者可独立使用：只要已有 Mihomo External Controller 或 sing-box Clash API，**无需更换现有服务**；KernelSU 模块本身仍只部署 Mihomo。

## 组成

| 模块 | 说明 |
|---|---|
| Android 客户端 | Kotlin + Jetpack Compose，Material 3 Expressive 界面，通过控制器 API 管理代理、连接、日志和订阅 |
| KernelSU 模块 | 面向 Android 14+ / ARM64，负责启动和管理 Mihomo、TUN 与 WebUI |

## 客户端

一级页面为**概览、代理、连接、设置**。支持手机底栏与宽屏侧栏，支持跟随系统深色模式与动态取色。应用图标采用 Material Symbols Rounded 的 route。Android 12 起彩色图标使用系统壁纸色，Android 13 起支持桌面「主题图标」的单色层；桌面是否着色和刷新由系统及启动器决定。

- **概览**：实时流量、延迟、出口 IP 和连接统计。延迟与 IP 检测在冷启动时自动进行，可手动重测；流量图支持按住查看与暂停。
- **代理**：切换规则 / 直连 / 全局模式，展开策略组并选择节点，支持全局、分组和单节点测速，可按名称或延迟排序。
- **连接**：筛选活动、全部或已关闭连接，搜索、分组、自定义字段与代理链展示；确认后可关闭单条或筛选结果。
- **设置**：配置后端、管理订阅、更新核心与面板、重启 Mihomo、设置热点网段与主题、查看日志和关于信息。

### 后端连接

默认连接本机 Mihomo（HTTP，`127.0.0.1:9090`）。HTTP 仅限本机回环地址；远程主机必须使用 HTTPS 并通过系统证书和主机名校验。主机只填域名或 IP，端口范围为 1–65535，指管理接口而非代理监听端口。

sing-box 需开启 Clash API，支持面板更新与标准模式切换，不提供核心升级或订阅管理。

只保存一套后端配置。密钥可留空；非空时使用 Android Keystore 加密保存，重启自动载入且不回填明文。修改类型、协议、主机或端口后不沿用旧密钥。

「设置 → 后端」只配置后端类型、通信协议、主机、端口和密钥。「设置 → 在线更新」保留更新列表，并提供独立的「重启后端」操作。先核对确认框中的控制器地址；重启会短暂中断网络。仅独立运行且支持重启接口的 Mihomo 可用，不会替你启动未运行的服务。

### 添加和导入订阅

确认添加时，应用通过已预授权的 KernelSU 运行一次 Kotlin 写入操作，不常驻。已有兼容配置时只需更新应用，无需重刷模块。请避开模块启动或手动编辑配置期间保存；发现原文件已变化时会停止写入。

1. 确保已安装并启用 ProxyLink KernelSU 模块，且已生成首次配置。在 KernelSU 管理器中预先为 ProxyLink 授权，重新启动应用进程。应用不弹窗申请，不能确认预授权时添加和保存不可用；通过控制器查看、更新已有订阅不需要 SU。
2. 选择本机 HTTP Mihomo（回环地址，端口须与模块匹配）。打开「设置 → 订阅 → 添加订阅」，即使核心尚未启动也可添加。填写名称、HTTP(S) 地址，建议使用 HTTPS。
3. 也可打开网站的 `clash://install-config?url=…&name=…`、`clashmeta://`、`clash-verge://` 或 `mihomo://` 同类链接，或将链接以纯文本分享给 ProxyLink。系统能分发的 HTTP(S) YAML 链接也可打开。Android 12 起未验证域名通常直接进入浏览器，这时请用「分享」。不接管全部网站，不导入本地文件或整份规则。
4. 核对来源后点右下角「保存」并确认。首次替换模板占位订阅，此后新增独立提供商，不覆盖已有同名或同地址订阅。保存后应用会检查本机后端，保存不等于已下载或生效：首次请从管理器启动，再切回应用；已运行时可在「在线更新」重启后端。自定义代理组需自行引用新提供商，默认模板的 `include-all` 组会包含新节点。

### Wi-Fi 热点网段

在支持现代 Xposed API 101 和远程偏好的 LSP 框架中启用 ProxyLink，勾选推荐的网络共享作用域并重启设备。在「设置 → 通用 → LSP Hook」输入私有 IPv4 网络地址，例如 `192.168.1.0/24`，保存后关闭再开启热点，网关为 `192.168.1.1`。允许 /16–/30，请避开上游网络。点「恢复系统默认」可撤销。此功能不需要应用的 SU 权限。

未连接 LSP 时仅保存到本机，框架连上后同步。同步成功不代表系统分配已发生；不匹配的厂商实现、显式静态地址或旧式 DHCP 不覆盖，不修改 USB、蓝牙及以太网共享。

更多交互细节见[架构文档](docs/architecture.md)。

## KernelSU 模块

当前制品面向 Android 14+、ARM64 和 KernelSU。安装前请自行备份配置，避免同时运行多个 TUN 服务。

1. 使用 KernelSU 管理器安装模块并重启。**缺少核心时，安装阶段需要能访问 GitHub 发布文件**。安装器校验压缩包和解压后的核心，失败则中止安装。已有核心不重新下载。启动和导入订阅不补下载核心。
2. 首次启动准备私有目录中的 `/data/adb/proxylink/config.yaml`。默认控制器为 `127.0.0.1:9090`，**不设密钥，设备上其他应用也可能控制代理**。建议自行在配置中设置 `secret`，重启后在「设置 → 后端」填入相同密钥。不向局域网开放无鉴权控制器。升级保留原配置和原密钥，不会自动迁移。
3. 模板仍含占位订阅时不启动代理。添加订阅并确认没有其他代理服务运行后，在管理器点「运行」启动，再点一次停止。首次启动仍可能需要联网获取 Geo 数据和订阅。模块 WebUI 提供明确的「启动服务」「停止服务」和日志。停止或卸载不清除运行目录。
4. 默认不下载浏览器面板。连接后，按需在「设置 → 在线更新 → 安装或更新面板」确认下载 zashboard。已有面板不删除。它和随模块提供的管理器 WebUI 相互独立。

此版本为开发构建，尚需在独立测试设备上验证安装、TUN、升级和回退。

## 获取构建

从 [GitHub Actions](https://github.com/wxmyyds/ProxyLink/actions/workflows/build.yml) 选择成功的 `main` 构建并下载 Artifact：

| Artifact | 内容 |
|---|---|
| `ProxyLink-Android-R8` | `app-release.apk`，已开启 R8 代码优化和资源裁剪 |
| `ProxyLink-KernelSU-arm64` | `ProxyLink-KernelSU-arm64.zip`，不含代理核心或订阅写入工具，直接交给 KernelSU 管理器 |
| `ProxyLink-UI-previews` | 界面预览 PNG |

版本名均为 `test-<提交 SHA 前 7 位>`，版本号固定为 1。APK 使用临时测试签名；签名不同或已安装版本号更高时，Android 可能拒绝覆盖安装。

## 开发

[架构与设计](docs/architecture.md) · [验证与构建](docs/development.md) · [协作约定](AGENTS.md)
