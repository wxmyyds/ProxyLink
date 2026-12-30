# ProxyLink

Android 本机代理控制端与 KernelSU 服务模块。两者可独立使用：如果已有兼容的本机控制器，只需安装客户端，**不必更换服务**。

## 获取测试包

从 [GitHub Actions](https://github.com/wxmyyds/ProxyLink/actions/workflows/build.yml) 选择成功的 main 构建，按需下载并解开 Artifact 外层压缩包：

- **ProxyLink-Android-R8** → `app-release.apk`，已开启 R8 代码优化和资源裁剪。
- **ProxyLink-KernelSU-arm64** → `ProxyLink-KernelSU-arm64.zip`。请将内层 ZIP 交给管理器，包内不含代理核心。

两者的版本名都是 `test-<提交 SHA 前 7 位>`，版本号固定为 1。客户端可在「管理」页查看自身版本，核心版本另列。APK 使用临时测试签名；签名不同或已安装版本号更高时，Android 可能拒绝覆盖安装。

## 客户端

采用 Kotlin 和 Jetpack Compose。采用 ColdFront 的紫灰蓝配色、分段列表、单选菜单和 Material 3 Expressive 可折叠大标题，跟随系统深浅色。各页顶栏只显示标题；手机底部导航、宽屏侧边导航，支持左右滑页。

- **概览**：按 [zashboard v3.30.0](https://github.com/Zephyruso/zashboard/tree/v3.30.0/src/components/overview) 的数据与交互逻辑移植为原生卡片。节点切换只在「代理」页进行。
  1. **连接**：最近一分钟的上传、下载和活动连接曲线，显示累计上下行及当前内存。按住曲线可查看采样值。
  2. **网络信息**：冷启动时自动查询两个公网出口、检测四站延迟，延迟条随采样动态变化。点仪表图标或「查询出口」可重测，更换接口只查询该行。第三方站点能看到出口 IP，不会收到控制器密钥、节点或连接记录。结果默认遮罩，离开概览或退后台即取消并清空，返回不重复自动检测。
  3. **机场订阅用量**：仅显示正额度订阅。列出已用、总量、百分比、剩余和多订阅合计；无可用额度时隐藏。通过「管理 → 刷新」重读控制器缓存，不会更新订阅。
  4. **连接统计**：合并当前活动连接与应用前台观察到的已结束连接。按来源 IP、目标、进程、出站节点或策略组分组，点表头排序，可横向滚动。已结束连接的分组名称与计数保存在应用私有目录，默认每 30 天清理，可改为每周、每季度或从不。「清空」不影响活动连接。数据不是核心全部历史，不用于计费。
- **代理**：展开手动选择组，在节点网格中切换，控制器回读确认后才改变选中状态。支持搜索组名或节点名、按上次检测延迟排序。可在搜索结果中展开或收起组，清空搜索后恢复原有展开状态。自动策略只读，不主动测速。没有可用数据时显示「—」。
- **日志**：按关键词、接收时间和级别筛选，支持暂停、重连和清空。仅前台实时接收，最多在内存中保留 200 条，不是历史文件日志。
- **管理**：刷新控制器数据、设置控制器密钥，分别确认更新 Web 面板或核心。核心更新会重启服务，可能暂时中断网络；结果不明时先刷新，不要反复提交。

应用使用联网权限，控制器固定为本机 127.0.0.1:9090。点「设置密钥」在当前页输入控制器的 secret 值（不带引号），点「连接」应用。取消或切页会丢弃未提交的输入，密钥不写入磁盘。建议启用鉴权：回环地址并不阻止同机其他应用访问。客户端不提供 Root 配置编辑。

## KernelSU 模块

当前制品面向 Android 14+、ARM64 和 KernelSU。安装前请自行备份配置，避免同时运行多个 TUN 服务。

1. 使用 KernelSU 管理器安装模块并重启。首次准备时生成私有目录 `/data/adb/proxylink/` 和带随机密钥的 `config.yaml`。模板订阅未替换时，不下载核心，也不启动代理。
2. 由设备所有者使用可信的本地管理员工具设置配置文件中 proxy-providers 的订阅 URL，保留 secret 和回环控制器。不要把含订阅或密钥的文件提交到仓库。
3. 确认没有其他代理服务运行后，从管理器的操作按钮或 WebUI 启动。缺少核心时，模块会从 GitHub 下载固定版本并校验压缩包与可执行文件。**首次启动需要设备能直接访问 GitHub 发布文件**，还需联网获取 Geo 数据、订阅和面板。下载或校验失败时服务不会启动，请检查网络和存储，确认已停止后再启动。
4. 服务启动后在客户端填写密钥。开机启动由模块负责。停止或卸载模块不清除运行目录；重新安装将复用现有配置和核心。移除模块前先停止服务并检查状态。

模块 WebUI 管理服务和文件日志；客户端的「更新面板」针对控制器提供的 zashboard，不更新模块 WebUI。此版本为开发构建，尚需在独立测试设备上验证安装、TUN、升级和回退。

## 开发

[架构与计划](docs/architecture.md) · [验证与构建](docs/development.md) · [协作约定](AGENTS.md)

## 许可

ProxyLink 自有代码和文档采用 [MIT 许可证](LICENSE)。概览移植自 zashboard（Copyright 2024 Zephyruso，MIT），保留[原始许可与来源说明](app/src/main/assets/licenses/zashboard.txt)。APK 随附[项目及相关许可](app/src/main/assets/licenses/)，模块 ZIP 随附项目 LICENSE。第三方软件和数据各自的许可不变。

模块按需下载 [Mihomo v1.19.34](https://github.com/MetaCubeX/mihomo/releases/tag/v1.19.34) 官方 Android ARM64 文件，许可证为 [GPL-3.0](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/LICENSE)，[对应源码](https://github.com/MetaCubeX/mihomo/tree/0455d0d28c4526937380505153e65a843d8612e8)。模块内的 `NOTICE` 列出许可证和源码链接。模板指定的 [zashboard](https://github.com/Zephyruso/zashboard) 及 Geo 数据由核心另行下载。
