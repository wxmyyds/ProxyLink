# 开发与验证

## 云端流水线

唯一构建入口是 [ProxyLink 工作流](../.github/workflows/build.yml)。面向 `main` 的 PR、合并到 `main` 和手动触发执行相同的两项检查，仅授予读取仓库内容权限。核对运行记录的提交 SHA 和两个任务结论，不把旧制品视为新提交的验证。

| 任务 | 执行范围 | Artifact |
|---|---|---|
| android | Temurin 17、Gradle 8.13、AGP 8.13.2、Kotlin 2.2.21、SDK 36；Kotlin 订阅与规则写入测试、模拟控制器与 Compose 测试、R8 优化的 release APK 和界面预览 | `ProxyLink-Android-R8`、`ProxyLink-UI-previews` |
| module | Shell 和 WebUI 语法、隔离目录中的服务保护与模拟下载、ZIP 内容和版本检查 | `ProxyLink-KernelSU-arm64` |

两项任务通过 [ci/version.sh](../ci/version.sh) 读取同一份检出提交；PR 使用分支头提交而非临时合并提交。版本名为 `test-` 加 SHA 前 7 位，APK 和模块的 `versionCode` 均固定为 1。

APK 启用 R8 代码压缩、优化、混淆与资源裁剪。CI 核对 mapping 文件、APK 签名、包名、版本和不可调试标志，以及 APK 实际随附的项目、zashboard 改编代码、MaterialKolor、colormath、RE2/J、libxposed 和 Material Symbols 许可及三份 Xposed 入口资源。检查优化后 DEX 的 Kotlin 订阅入口、SnakeYAML Engine 许可和旧原生写入工具的移除；模块 ZIP 仅附项目 LICENSE，不含原生程序。测试使用 debug 变体，不能代替优化包运行验证；release 变体使用临时调试签名，不作为正式发布包，签名材料不保存在仓库中，也不自动发布 Release。客户端最低 API 26；模块设备要求单独判断。

## 检查边界

- 本地只核对源码差异、脚本语法、文件摘要及获准的只读现场信息。构建、自动化测试和打包在 Actions 执行，不运行生产服务脚本模拟安装。
- `DashboardModelTest` 使用 Robolectric 暂停主线程时钟和回环 MockWebServer，验证业务拒绝不清空会话、204 后回读失败不重复写入、自定义模式仅切到已列出的标准模式，以及核心更新确认新版本后代理组返回 504、连续八次返回旧版本两条路径都只提交一次 POST。界面测试检查重启等待和离线结果提示。
- MockWebServer 覆盖鉴权、重定向拒绝、路径转义、分组与历史延迟、204 响应、流量、内存、WebSocket 连接快照、跨页记账与回到概览生成统计、订阅用量、日志解析、模式读写、普通及订阅节点单项测速、来源键转义、单条订阅更新空请求体和 204 校验、拒绝重试与升级路由。代理测速用虚构协程传输验证去重、等待元数据、重名跳过、直接成员范围、三路并发上限、短窗口合并发布、失败重测、取消和过期响应。纯数据测试覆盖空代理链、活动与关闭连接合并、同 ID 更换开始时间、断流清空、系统时钟跳变、分组裁剪与全局汇总独立存取、旧存档迁移、清理、域名后缀和多订阅超额。网络检测用内存传输替身验证冷启动一次、点按直达、单槽换源、四站十轮、国家字段与地址掩码、切页与退后台保留结果、恢复遮罩、同进程重建、换源和刷新中断、失败、取消、部分样本保留、重测替换和过期回调；测试不访问外部站点。
- Robolectric 使用虚构数据验证九种调色板、主题模式、动态取色版本限制、偏好持久化、主机和端口校验、密钥恢复与后端隔离、明暗配色层级、折叠顶栏、连接和日志操作区、二级页返回箭头、预测性返回、概览布局、订阅卡片与进度、流量曲线与暂停恢复、首页只读统计、统计面板、单选菜单、代理模式与读取失败、测速和排序、节点选择、自动策略只读、设置首页与离线页面、日志流与筛选、更新确认等。`app/build/ui-previews/*.png` 为合成预览，不是设备截图。
- 模块检查使用隔离目录和合成发布件，覆盖禁用、服务冲突、配置生成、文件权限、无订阅模板、旧占位订阅、显式节点、锁竞争、过期 PID 和保留用户文件。在隔离的安装器中模拟 curl 和 wget，检查离线、两次摘要校验各自失败、符号链接、下载时目标已出现、失败清理和重试。校验无密钥回环控制器、IPv6、DNS 全 IPv4 接口监听与劫持、HTTP 嗅探、NTP 和组间隔、核心缺失拒绝启动、默认空面板目录占位与保留已安装面板。模拟配置部署失败、校验期间禁用/移除/冲突和 PID 写入失败，以合成进程目录及模拟信号验证回滚和连续两次运行的启停。确认只读轮询不抢占操作锁，五条 IP-ASN 使用 MMDB 数字编号。WebUI 使用模拟桥验证轮询间状态变化、失败回读和按钮意图，不发送真实命令。CI 不下载真实核心；ZIP 逐项比对文件清单并限制在 128 KiB 以内。
- `SubscriptionWriterTest` 用无锁文件的临时目录和公开模板检查输入边界、模块 ID、首次创建订阅段、两种旧占位替换、3000 毫秒健康检查超时、重复拒绝、YAML 保真、端口、链接拒绝、原子替换、临时文件清理、同尺寸原地编辑和同内容不同文件的冲突。JVM 测试不证明设备上已获得权限。
- 初始核心版本、源码提交和两个 SHA-256 固定在 [module/core.sh](../module/core.sh)。变更前须独立核对官方发布件及解压后的摘要、源码版本、许可证、API 和设备兼容性；模拟下载不证明上游文件仍可用。

## Material 3 Expressive 核对表

以 [Material 3 官网](https://m3.material.io/components)的 Guidelines、Specs 和项目锁定的 [Compose Material 3](https://developer.android.com/jetpack/androidx/releases/compose-material3) API 为准。核对范围仅客户端，不含模块 WebUI。

| 组件与官方规格 | 客户端检查点 |
|---|---|
| [顶栏](https://m3.material.io/components/app-bars/specs) · [导航栏](https://m3.material.io/components/navigation-bar/specs) · [侧栏](https://m3.material.io/components/navigation-rail/specs) | 大号灵活标题按页折叠并与页面一同横移；概览、代理、连接、设置为带标签目的地，图标未选中空心、选中实心。设置二级页隐藏一级导航，左上角显示 28dp 返回箭头，触控区至少 48dp。600dp 以下用短导航栏，其余用折叠侧栏，不同时显示。 |
| [列表](https://m3.material.io/components/lists/specs) · [菜单](https://m3.material.io/components/menus/specs) | 组标题采用 `titleSmall` 和 `primary`，距组起始侧 16dp、距内容 8dp。分段行间隔 2dp，外角 16dp、内角 4dp，单项四角 16dp。代理组和连接分组按压、展开、收起时圆角与相邻项连续过渡；整行打开单选菜单，当前值和选中语义一致，短屏可滚动；只读行不伪造点击。 |
| [扩展浮动操作按钮](https://m3.material.io/components/extended-fab/guidelines) | 后端「保存并连接」和订阅「添加订阅」使用 MD3E 小型扩展 FAB，位于右下角，列表滚动后缩成图标，回顶展开。收起后仍读出完整操作名，末项可滚出遮挡区；无效或忙碌时不可用。 |
| [筛选芯片](https://m3.material.io/components/chips/guidelines) · [尺寸](https://m3.material.io/components/chips/specs) | 连接和日志共用单操作芯片，整枚打开单选菜单，触控区至少 48dp。「全部」视作当前单选值，与各选项同用填充式全圆角。项目动效：展开收起箭头旋转、底色过渡，选项切换文字滑动淡入淡出、宽度过渡；计数更新不触发动效。 |
| [底部面板](https://m3.material.io/components/bottom-sheets/guidelines) | 已连接时点概览顶栏调节图标打开统计设置，短屏可滚动；下滑、点遮罩或返回可关闭。关闭后保留概览滚动位置，流量订阅不重启。 |
| [开关](https://m3.material.io/components/switch/guidelines) | 整行切换，尾部开关只作状态指示。动态取色行只在按压时改变圆角；Android 12 以下禁用动态取色，不影响调色板和主题模式。 |
| [按钮](https://m3.material.io/components/buttons/specs) · [按钮组](https://m3.material.io/components/button-groups/specs) · [图标按钮](https://m3.material.io/components/icon-buttons/specs) · [提示](https://m3.material.io/components/tooltips/guidelines) | 主次操作按强调程度分层；代理模式和连接详情页签共用[连接式单选组](https://m3.material.io/components/button-groups/guidelines)，`TonalToggleButton` 常规 40dp 高、触控至少 48dp，间距 2dp，默认内角 8dp、按压 4dp，选中全圆且不挤压邻项。整组不换行；全局测速与排序拆分按钮优先保证排序文字和箭头触控宽度。图标按钮有可读名称、长按提示和至少 48dp 触控区。 |
| [卡片](https://m3.material.io/components/cards/specs) · [分隔线](https://m3.material.io/components/divider/guidelines) · [进度](https://m3.material.io/components/progress-indicators/specs) · [加载](https://m3.material.io/components/loading-indicator/guidelines) | 概览各组无外层大卡片；订阅采用 ColdFront 设备页分段卡片，顶部留 8dp，左右各 16dp，间隔 2dp，单张四角 16dp，多张内角 4dp、外角 16dp。卡内留 16dp，内容行间隔 8dp；日期信息与合计标题右侧显示已用百分比，下方为通栏进度条，缺少总额时省略；超额仍报实际百分比。等待连接或更新用不确定加载指示。 |
| [搜索](https://m3.material.io/components/search/specs) · [输入框](https://m3.material.io/components/text-fields/specs) · [对话框](https://m3.material.io/components/dialogs/guidelines) · [消息条](https://m3.material.io/components/snackbar/guidelines) | 日志过滤用带清除按钮的输入框；主机、端口、密钥各占独立列表项，单行输入，密钥遮罩，不显示辅助文字；校验失败标记输入框错误并提供无障碍说明。更新和清空统计需确认；普通反馈用消息条，并随当前主题同步深浅色。 |

Material 3 Expressive 已将旧的 [Segmented buttons](https://m3.material.io/components/segmented-buttons/overview) 标为 deprecated；这里用连接式按钮组表达单选，不用旧分段按钮或按压时拉伸邻项的标准按钮组。速率曲线、延迟柱图和节点网格属于业务视图，不是 Material 标准组件，需单独检查数值、状态、滚动、深浅色对比和大字体可读性。

后端表单直接嵌入离线页或「设置 → 后端」。将 `OutlinedTextField` 放进 `AlertDialog` 会在 Robolectric 中重现 [AndroidX #503993979](https://issuetracker.google.com/issues/503993979)所述的空闲等待超时；保留真实输入、校验和取消测试，不通过延长超时绕过。

### 规则页

- [列表](https://m3.material.io/components/lists/guidelines) · [复选框](https://m3.material.io/components/checkbox/guidelines) · [开关](https://m3.material.io/components/switch/guidelines) · [菜单](https://m3.material.io/components/menus/guidelines) · [扩展 FAB](https://m3.material.io/components/extended-fab/guidelines)。项目取舍：查看态用静态列表，编辑时用可勾选分段行表达待提交的状态，不用表示即时生效的开关。拖动手柄提供点击菜单，支持不用拖动的排序和删除；大字体下检查长规则、手柄与底部操作。
- 用合成数据验证进入只读、无预授权禁用编辑、拖动、增删、放弃草稿和保存。MockWebServer 检查新旧索引、配置冲突、204 后回读、拒绝后按摘要恢复、超时及 503 不重发。实机获授权后再验证优化包的 SU 通道与运行规则一致性、临时停用和重载恢复，勿对真实网络执行自动化写请求。

### 热点表单与连接卡片

- [文本框](https://m3.material.io/components/text-fields/guidelines) · [按钮](https://m3.material.io/components/buttons/guidelines) · [卡片](https://m3.material.io/components/cards/guidelines) · [图标按钮无障碍](https://m3.material.io/components/icon-buttons/accessibility) · [Compose 手势消费](https://developer.android.com/develop/ui/compose/touch-input/pointer-input/understand-gestures)。项目取舍：用主题色卡片显示本机设置，输入框辅助文字预览网关；填充按钮保存，低强调文字按钮恢复，窄屏可换行。检查首次配置、待同步、失败、恢复和 200% 字体。
- 连接详情点击层覆盖整行。按住左侧文字，检查波纹延伸至右侧列并受卡片圆角裁剪；点击图标下方空白打开详情，点击图标只打开确认。CI 验证点击范围和实际触摸分发，动态波纹需实机核对。

### 重启和图标核查

- [按钮指南](https://m3.material.io/components/buttons/guidelines) · [无障碍](https://m3.material.io/components/buttons/accessibility) · [Compose 点击目标](https://developer.android.com/develop/ui/compose/accessibility/api-defaults) · [进度](https://m3.material.io/components/progress-indicators/guidelines)。项目取舍：在独立「在线更新」页用次级 FilledTonalButton，不再加一个 FAB。重启会中断流量，先用对话框显示实际目标，取消不提交；确认后锁定操作，用不确定进度条和可播报文字说明等待，结果用消息条或离线状态反馈。检查 48dp 触控区、200% 字体及 TalkBack。MockWebServer 验证拒绝、同版本恢复、八次未恢复、连按不重发和 sing-box 不请求。
- [自适应图标规范](https://developer.android.com/develop/ui/views/launch/icon_design_adaptive)：Google Material Symbols Rounded route，108dp 前景和背景，Android 12 系统色、13 起单色层。在支持主题图标的桌面检查圆形、方圆形裁剪、壁纸和主题图标切换；桌面缓存行为需实机复核。

## 新页面验证

- 确认连接和日志默认只有一行筛选下拉与计数，未展开搜索时无输入框。点筛选项后菜单关闭，当前值和列表同步更新。打开搜索时先返回收起搜索，再返回离页。检查「⋮」中的批量断开、原始视图、复制、导出和清空在空结果下的可用性，核对窄屏顶栏触控范围。
- 使用虚构数据验证手机和宽屏的连接卡片、分组收展、字段配置、暂停恢复、筛选、断开确认和已关闭记录上限。在 320dp 和放大字体下用长域名、多跳代理链和较大流量检查排版，不允许省略或覆盖断开按钮。切换完整链、首尾、反向和字段次序，确认仅搜可见字段与展示一致，核对卡片和面板方向、首选策略组，JSON 的 `chains` 顺序不变。真实断开需另获授权；确认前替换同 ID 连接或分批中断流，不得再对失效目标发请求。
- 日志长按复制、原始视图跨行选择、筛选后复制与导出、取消和写入失败均用合成内容核对，禁止上传实际日志。Android Keystore 的设备实现、系统剪贴板和文件提供器需实机复核。

## 授权后的实机回归

1. 冷启动会直接请求第三方站点，实机验证前须取得授权。在测试机验证优化后的 `app-release.apk` 能冷启动，「设置 → 关于」的版本与构建提交一致。核对后端记录或密钥读取失败不能默认覆盖、保存失败不丢草稿、取消外部导入返回原表单、连接、密钥错误、特殊字符组名、手动组与自动策略、模式回读、日志搜索、深浅色、宽屏导航、大字体和三档主题设置；各页顶栏随滚动折叠，二级页返回箭头在展开和折叠时均可操作，横滑切页时顶栏与页面同步移动。
2. 核对概览：连接成功后右侧显示统计设置，仅连接和日志页有搜索、暂停和更多操作；实时曲线共享尺度，按住、拖动、暂停、恢复不影响采集和纵向滚动；冷启动时延迟与 IP 同时检测，切页或回前台保留结果且不重复检测，IP 标题只显示国家，地址默认遮罩，换源只更新对应行；活动连接不可点击，统计面板的分组、排序、清理和确认行为正确，重启后各后端偏好保留。
3. 核对代理与订阅：全局、分组和单节点测速范围正确，点击延迟不触发选择或展开，组名后的可用数随测速更新，停止或退后台后不再派发新请求；排序有五个选项并可按配置恢复，窄屏完整显示；订阅卡片圆角、内容高度、相对时间更新和百分比相符，更新确认只提交一次且失败不清空会话；长列表末项可滚出按钮遮挡区。
4. 核对设置与安全：未连接时可进入后端、主题设置、LSP Hook 和关于，预授权的本机 Mihomo 也可添加订阅；保存后取消旧流、显示结果且不沿用旧密钥；后端和主题重启后恢复，明文密钥不回填，远程 HTTP 和无效证书被拒绝；动态取色和系统栏图标对比度正常；预测性返回在 Android 14+ 支持手势导航的设备上拖回取消和提交确认正确，关闭后仅响应普通返回；退出日志页即停流；退后台取消所有实时流和网络检测。
5. 核对模块：首次安装断网失败，联网重装校验下载及双重摘要；安装不启动服务，无订阅的新模板及旧占位订阅均拒绝启动。核对首次使用无密钥回环连接、配置密钥后 401 与恢复、管理器返回后的连接状态、TUN 代理和 UDP/TCP 53；已有核心不重新下载，重复启动、停止、日志轮换、禁用和重启正常。
6. 核对更新与卸载：确认安装模块和启动核心均不下载面板，应用中明确确认安装或更新后检查 `/ui/`；核心更新后核对 `/version`、进程及 TUN，断网时不得重复提交；确认服务停止后验证卸载和数据保留。回退前停用 ProxyLink，确保只有一套 TUN 服务运行。
7. 核对冷启动、热启动、旋转、返回和重复打开外部链接，Android 12 及以上检查多点文件名及路径的 `.yaml` 和 `.yml` 分发（Robolectric 的旧解析器只验证普通路径，另用系统 PatternMatcher 核对后缀）。确认无 SU 时不弹窗且添加/保存按钮禁用，取消不会写文件。在获准的 ARM64 隔离设备上，保留原有纯脚本模块、只更新 APK，核对 KernelSU 可直接转交参数给系统 `app_process`，优化后的 Kotlin 入口可加载、仅在确认时执行且调用结束即退出，再用合成 URL 验证初次替换、重复拒绝、端口不符、模块禁用、撤销授权、重新连接、重启后的列表与配置一致；不能向真实服务发送测试订阅。
8. 用支持 API 101 的 LSP 环境核对推荐作用域、启用前保存、重启后恢复、热点重新开启后主机网关与客户端 DHCP 租约/前缀一致，恢复默认后再次核对；USB 共享和已有静态请求不受影响。框架同步回执不能替代这项验证。
9. 分享问题时只提供脱敏状态码、版本、失败阶段和最小复现，不贴原始日志、完整控制器响应或设备配置。
