# 开发与验证

## 云端流水线

唯一构建入口是 [ProxyLink 工作流](../.github/workflows/build.yml)。面向 main 的 PR、合并到 main 和手动触发各使用相同的两项检查；只授予读取仓库内容的权限。请核对运行记录的提交 SHA 和两个任务的结论，不将旧制品视为新提交的验证。

|任务|执行范围|Artifact|
|---|---|---|
|android|Temurin 17、Gradle 8.13、AGP 8.13.2、Kotlin 2.2.21、SDK 36；模拟控制器与 Compose 界面测试、R8 优化的 release APK 和界面预览|ProxyLink-Android-R8、ProxyLink-UI-previews|
|module|Shell 和 WebUI 语法、隔离目录中的服务保护与模拟下载、ZIP 内容与版本检查|ProxyLink-KernelSU-arm64|

两项任务通过 [ci/version.sh](../ci/version.sh) 读取同一份检出提交。PR 使用分支头提交而非临时合并提交，合入后使用 main 的新提交。版本名为 `test-` 加 SHA 前 7 位，APK 和模块的 versionCode 均固定为 1。

APK 启用 R8 代码压缩、优化、混淆与资源裁剪。CI 核对 mapping 文件、APK 签名、包名、版本和不可调试标志，以及 APK 内项目、zashboard、Material Symbols 和其他依赖的许可；模块 ZIP 内的 LICENSE 与根目录 LICENSE 逐字节比对。测试使用 debug 变体，不能代替优化包的运行验证。release 变体使用临时调试签名，不作为正式发布包。不同构建的签名可能不同。没有在仓库中保存签名材料，也没有自动发布 Release。当前 Android 客户端最低 API 26；模块制品的设备要求单独判断。

## 检查边界

- 本地只核对源码差异、脚本语法、文件摘要及获准的只读现场信息。构建、自动化测试和打包在 Actions 执行。不要运行生产服务脚本来模拟安装。
- MockWebServer 使用随机回环端口，覆盖鉴权、重定向拒绝、路径转义、分组与历史延迟、204 响应、流量、内存、WebSocket 连接快照、订阅用量、日志解析、模式读写、单节点测速与升级路由。纯数据测试覆盖空代理链、活动与关闭连接合并、分组存取、清理、域名后缀和多订阅超额。网络检测用内存传输替身验证进程内冷启动一次、点按直达、单槽换源、四站十轮、国家字段与地址掩码、前台跨页保留、后台清除、失败、取消、保留完整或部分延迟样本、重测替换和过期回调，测试不访问外部检测站点。不能证明实机核心已经重启或下载成功。
- Robolectric 用虚构数据验证九种调色板、主题模式、动态取色版本限制、偏好持久化、端口与密钥校验、历史按端口隔离、明暗配色层级、无操作的折叠标题、概览的手机和宽屏布局、无节点切换入口、单订阅与多订阅合计及溢出、双曲线拖动取值与暂停恢复、首页只读统计、窄屏与长列表滚动、设置中的清空确认和空数据禁用、切换分组、排序字段、方向与自动清理、单选菜单、检测触控区、延迟条动画与无弹窗操作、只读延迟卡片的两列与单列布局、Max 和 Min 分行显示、右侧平均延迟数值、窄屏和部分或全部失败、空数据、原生导航、代理模式选择、全部/分组/节点测速入口、代理组混排、按压与展开收起的圆角过渡、邻项同步变形及全部收起、节点选择和延迟排序、自动策略只读、提供商大卡片、订阅页加载和空态、添加按钮随列表滚动收缩及回顶展开、设置进入日志与返回停流、日志搜索筛选与暂停、更新确认、客户端版本和未连接状态。生成手机分段及宽屏深色 PNG 供视觉复核。预览不是设备截图，不读取运行配置或用户数据。
- 模块检查使用隔离目录和合成发布件，覆盖禁用、服务冲突、配置生成、文件权限、占位订阅、锁竞争、过期 PID 和保留用户文件。模拟 curl 和 wget，检查离线、两次摘要校验各自失败、符号链接、下载时禁用或目标已出现、失败清理和重试。CI 不下载真实核心；ZIP 逐项比对文件清单并限制在 128 KiB 以内。
- 初始核心版本、源码提交和两个 SHA-256 固定在 [module/core.sh](../module/core.sh)。变更前须独立核对官方发布件及解压后的摘要、源码版本、许可证、API 和设备兼容性。模拟下载不证明上游文件仍然可用。

## Material 3 Expressive 核对表

以 [Material 3 官网](https://m3.material.io/components) 的 Guidelines、Specs 和项目锁定的 [Compose Material 3](https://developer.android.com/jetpack/androidx/releases/compose-material3) API 为准。核对的是客户端，不含模块 WebUI。组件名称在不同版本间可能变化，重点复核交互、布局和可访问性。

|组件与官方规格|客户端检查点|
|---|---|
|[顶栏](https://m3.material.io/components/app-bars/specs) · [导航栏](https://m3.material.io/components/navigation-bar/specs) · [侧栏](https://m3.material.io/components/navigation-rail/specs)|大号灵活标题按页折叠；概览、代理、订阅、设置四个带标签的目的地。订阅使用 Cloud Download。圆润图标未选中为空心，选中为实心。设置下的概览与日志二级页隐藏一级导航。600dp 以下用短导航栏，其余用折叠侧栏，不同时显示。|
|[列表](https://m3.material.io/components/lists/specs) · [菜单](https://m3.material.io/components/menus/specs)|组标题采用 titleSmall 和 primary，距组起始侧 16dp、距内容 8dp。分段行间隔 2dp，外角 16dp、内角 4dp，单项四角 16dp。按住代理组再松手，展开时四角从当前弧度连续过渡到外角，相邻收起项同步变形；快速反向操作不跳变。整行打开单选菜单，当前值、选中语义和勾选一致。短屏菜单可滚动。只读行不伪造点击。|
|[扩展浮动操作按钮](https://m3.material.io/components/extended-fab/guidelines)|仅订阅页展示，顶部显示加号和「添加订阅」，列表滚动后缩成加号，回顶展开。底部预留按钮空间，不遮住末项。占位阶段无写操作，辅助功能标记为不可用。|
|[开关](https://m3.material.io/components/switch/guidelines)|整行切换，尾部开关只作状态指示。动态取色行只在按压时改变圆角，松开或取消后恢复，开启和关闭的静止轮廓相同。Android 12 以下禁用动态取色，不影响调色板和主题模式。|
|[按钮](https://m3.material.io/components/buttons/specs) · [按钮组](https://m3.material.io/components/button-groups/specs) · [图标按钮](https://m3.material.io/components/icon-buttons/specs) · [提示](https://m3.material.io/components/tooltips/guidelines)|主次操作按强调程度分层，仅日志级别筛选用连接式单选组；图标按钮有可读名称、长按提示和至少 48dp 触控区。|
|[卡片](https://m3.material.io/components/cards/specs) · [分隔线](https://m3.material.io/components/divider/guidelines) · [进度](https://m3.material.io/components/progress-indicators/specs) · [加载](https://m3.material.io/components/loading-indicator/guidelines)|概览各组无外层大卡片，独立指标块和列表行按主题分区，统计汇总和分组明细均为只读列表。订阅额度用确定进度，超额仍显示实际百分比；等待连接或更新用不确定加载指示。|
|[搜索](https://m3.material.io/components/search/specs) · [输入框](https://m3.material.io/components/text-fields/specs) · [对话框](https://m3.material.io/components/dialogs/guidelines) · [消息条](https://m3.material.io/components/snackbar/guidelines)|日志过滤用带清除按钮的输入框，不打开搜索页；端口和密钥在列表项内输入，密钥遮罩，错误替换辅助文字。更新和清空统计需确认，普通反馈用消息条。|

速率曲线、延迟柱图和节点网格是业务视图，不是 Material 标准组件。单独检查数值、状态、滚动、深浅色对比及大字体下的可读性。

控制器端口与密钥表单直接嵌入连接页或设置页。将 `OutlinedTextField` 放进 `AlertDialog` 会在 Robolectric 中重现 [AndroidX #503993979](https://issuetracker.google.com/issues/503993979) 所述的空闲等待超时；保留真实输入、校验和取消测试，不通过延长超时绕过。

## 授权后的实机回归清单

1. 冷启动会直接请求第三方站点，实机验证前须取得相应授权。在测试机上验证优化后的 app-release.apk 能冷启动，设置页版本与构建提交一致。独立验证客户端连接、密钥错误、中文与特殊字符组名、手动组与自动策略同屏显示、切换回读和日志搜索、浅色与深色、宽屏导航及大字体。确认各页顶栏无图标并随滚动折叠。概览不显示订阅用量，代理和订阅页不重复显示组标题。对照提供商卡片的节点状态、日期和用量，核对长列表末项可完全滚出按钮遮挡区。检查设置的概览、日志二级页返回时均恢复滚动位置，只有日志页启动日志流且退出即停。设置页可刷新，在已授权的本机端口连接时不会沿用旧密钥。重启应用核对端口与主题恢复、密钥未保存。检查动态取色随系统配色变化、切换调色板和强制明暗模式时内容及系统栏图标对比度。核对实时曲线、订阅额度、统计排序和清理，切页时已结束统计保留，退后台取消所有实时流和网络检测。确认下载和上传曲线共享同一尺度，按住、拖动、暂停、恢复不影响采集和页面纵向滚动。手机上「延迟」和「IP」紧随实时流量，宽屏时在右栏。冷启动时双出口与四站延迟同时检测；站点卡片不可展开、不显示检测次数。Max 在上、Min 在下，右侧显示平均延迟数值，组标题旁没有「平均值」字样。切页返回、回前台均保留已测延迟，不重复检测，手动重测无弹窗。IP 标题只显示国家，查看地址前后都无编号、城市或运营商。切换接口只更新对应行，切页再返回保留接口与结果、地址重新遮罩。从概览及其他页面分别退到后台，回到前台确认地址已清除。首页统计只有汇总与明细，长列表可直接纵向滚动。「设置 → 概览」检查分组、五个排序字段、升降序和自动清理，返回首页核对顺序和计数，重启后复查各端口偏好。仅在获准清空测试数据时验证清空确认与活动连接保留。
2. 核对安装不修改其他服务，首次准备保留占位订阅时没有下载。设置订阅后验证断网失败、恢复联网后启动、实际下载与双重校验、配置校验、TUN 和 DNS 连通性。验证已有核心不重新下载、重复启动、停止、日志轮换、禁用与重启。
3. 面板更新后检查 /ui/；核心更新后核对 /version、进程及 TUN，模拟断网时不得重复提交更新。确认服务停止后再验证卸载与数据保留。回退前先停用 ProxyLink，确保只有一套 TUN 服务运行。
4. 分享问题时只提供脱敏状态码、版本、失败阶段与最小复现。不要贴原始日志、完整控制器响应或设备配置。
