# ProxyLink

Android 本机代理控制端与 KernelSU 服务模块。两者可独立使用：如果已有兼容的本机控制器，只需安装客户端，**不必更换服务**。

## 客户端

Kotlin + Jetpack Compose，采用 Material 3 Expressive（MD3E），跟随系统深浅色和动态配色。手机使用底部导航栏，宽屏使用侧边导航栏，也可以左右滑动切页。

- **概览**：查看实时上传、下载、累计流量、活动连接和内存占用。轻触快捷切换列表中的代理组可直接展开该组。
- **代理**：展开手动选择组，在节点网格中切换，控制器回读确认后才改变选中状态。支持搜索组名或节点名、按上次检测延迟排序。自动策略只读，不主动测速。没有可用数据时显示「—」。
- **日志**：按关键词、接收时间和级别筛选，支持暂停、重连和清空。仅前台实时接收，最多在内存中保留 200 条，不是历史文件日志。
- **管理**：设置控制器密钥，分别确认更新 Web 面板或核心。核心更新会重启服务，可能暂时中断网络；结果不明时先刷新，不要反复提交。

应用仅请求网络权限，固定连接本机 127.0.0.1:9090。在「管理 → 设置密钥」输入控制器的 secret 值（不带引号），不写入磁盘。建议启用鉴权：回环地址并不阻止同机其他应用访问。客户端不提供 Root 配置编辑。

## KernelSU 模块

当前制品面向 Android 14+、ARM64 和 KernelSU。安装前请自行备份配置，避免同时运行多个 TUN 服务。

1. 从 [GitHub Actions](https://github.com/wxmyyds/ProxyLink/actions/workflows/build.yml) 选择成功的 main 构建。解开下载的 Artifact 外层压缩包：客户端为 app-debug.apk，模块为 **ProxyLink-KernelSU-arm64.zip**。不要把外层压缩包交给管理器。
2. 使用 KernelSU 管理器安装模块并重启。首次服务准备会生成私有目录 `/data/adb/proxylink/`、核心和带随机密钥的 `config.yaml`。模板订阅未替换时不会启动代理。
3. 由设备所有者使用可信的本地管理员工具设置配置文件中 proxy-providers 的订阅 URL，保留 secret 和回环控制器。不要把含订阅或密钥的文件提交到仓库。确认没有其他代理服务运行后，再从管理器的操作按钮或 WebUI 启动。首次拉取 Geo 数据、订阅和面板需要网络。
4. 服务启动后在客户端填写密钥。开机启动由模块负责。停止或卸载模块不清除运行目录；重新安装将复用现有配置和核心。移除模块前先停止服务并检查状态。

模块 WebUI 管理服务和文件日志；客户端的「更新面板」针对控制器提供的 zashboard，不更新模块 WebUI。此版本为开发构建，尚需在独立测试设备上验证安装、TUN、升级和回退。

## 开发

[架构与计划](docs/architecture.md) · [验证与构建](docs/development.md) · [协作约定](AGENTS.md)

ProxyLink 为独立项目。模块使用 [Mihomo v1.19.34](https://github.com/MetaCubeX/mihomo/releases/tag/v1.19.34) 官方 Android ARM64 文件，许可证为 [GPL-3.0](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/LICENSE)，[对应源码](https://github.com/MetaCubeX/mihomo/tree/0455d0d28c4526937380505153e65a843d8612e8)。模块内附许可和源码链接。模板指定的 [zashboard](https://github.com/Zephyruso/zashboard) 及 Geo 数据由核心另行下载。
