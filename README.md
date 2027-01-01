# ProxyLink

[![Build](https://github.com/wxmyyds/ProxyLink/actions/workflows/build.yml/badge.svg)](https://github.com/wxmyyds/ProxyLink/actions/workflows/build.yml)

Android 代理控制端与 KernelSU 服务模块。两者可独立使用：只要已有 Mihomo External Controller 或 sing-box Clash API，**无需更换现有服务**；KernelSU 模块本身仍只部署 Mihomo。

## 组成

| 模块 | 说明 |
|---|---|
| Android 客户端 | Kotlin + Jetpack Compose，Material 3 Expressive 界面，通过控制器 API 管理代理、连接、日志和订阅 |
| KernelSU 模块 | 面向 Android 14+ / ARM64，负责启动和管理 Mihomo、TUN 与 WebUI |

## 客户端

一级页面为**概览、代理、连接、设置**。支持手机底栏与宽屏侧栏，遵循系统深色模式与动态取色。

- **概览**：实时流量、延迟、出口 IP 和连接统计。延迟与 IP 检测在冷启动时自动进行，可手动重测；流量图支持按住查看与暂停。
- **代理**：切换规则 / 直连 / 全局模式，展开策略组并选择节点，支持全局、分组和单节点测速，可按名称或延迟排序。
- **连接**：筛选活动、全部或已关闭连接，搜索、分组、自定义字段与代理链展示；确认后可关闭单条或筛选结果。
- **设置**：配置后端、更新订阅与面板、更新核心、调整主题设置、查看日志和关于信息。

### 后端连接

默认连接本机 Mihomo（HTTP，`127.0.0.1:9090`）。HTTP 仅限本机回环地址；远程主机必须使用 HTTPS 并通过系统证书和主机名校验。主机只填域名或 IP，端口范围为 1–65535，指管理接口而非代理监听端口。

sing-box 需开启 Clash API，支持面板更新与标准模式切换，不提供核心升级或订阅管理。

只保存一套后端配置。密钥可留空；非空时使用 Android Keystore 加密保存，重启自动载入且不回填明文。修改类型、协议、主机或端口后不沿用旧密钥。

更多交互细节见[架构文档](docs/architecture.md)。

## KernelSU 模块

当前制品面向 Android 14+、ARM64 和 KernelSU。安装前请自行备份配置，避免同时运行多个 TUN 服务。

1. 使用 KernelSU 管理器安装模块并重启。首次准备时生成私有目录 `/data/adb/proxylink/` 和带随机密钥的 `config.yaml`。模板订阅未替换时不会下载核心，也不会启动代理。
2. 使用可信的本地管理员工具设置配置文件中 `proxy-providers` 的订阅 URL，保留 `secret` 和回环控制器。不要提交含订阅或密钥的文件。
3. 确认没有其他代理服务运行后，从管理器操作按钮或 WebUI 启动。缺少核心时会从 GitHub 下载固定版本并校验压缩包与可执行文件。**首次启动需能直接访问 GitHub 发布文件**，并联网获取 Geo 数据、订阅和面板。
4. 启动后在客户端填写密钥。停止或卸载模块不会清除运行目录；重新安装将复用现有配置和核心。移除模块前先停止服务并检查状态。

模块 WebUI 按钮按显示的「启动服务」或「停止服务」执行，状态未知时先刷新；管理器操作按钮按实际运行状态切换。模块 WebUI 管理服务和文件日志；客户端的「更新面板」针对控制器提供的 zashboard，不更新模块 WebUI。此版本为开发构建，尚需在独立测试设备上验证安装、TUN、升级和回退。

## 获取构建

从 [GitHub Actions](https://github.com/wxmyyds/ProxyLink/actions/workflows/build.yml) 选择成功的 `main` 构建并下载 Artifact：

| Artifact | 内容 |
|---|---|
| `ProxyLink-Android-R8` | `app-release.apk`，已开启 R8 代码优化和资源裁剪 |
| `ProxyLink-KernelSU-arm64` | `ProxyLink-KernelSU-arm64.zip`，包内不含代理核心，直接交给 KernelSU 管理器 |
| `ProxyLink-UI-previews` | 界面预览 PNG |

版本名均为 `test-<提交 SHA 前 7 位>`，版本号固定为 1。APK 使用临时测试签名；签名不同或已安装版本号更高时，Android 可能拒绝覆盖安装。

## 开发

[架构与设计](docs/architecture.md) · [验证与构建](docs/development.md) · [协作约定](AGENTS.md)
