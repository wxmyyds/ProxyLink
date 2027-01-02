# 架构与设计

## 边界

Android（普通应用）→ 本机 HTTP 或 HTTPS / Bearer → Mihomo External Controller 或 sing-box Clash API

KernelSU Manager → 模块脚本或内置 WebUI → 本模块进程、文件日志和启动环境

确认添加订阅或显式编辑规则 → 预授权 KernelSU → 系统 app_process 运行 APK 中的 Kotlin 固定操作入口 → 本模块已有配置

热点设置 → libxposed 远程偏好 → 网络共享进程中的 Wi-Fi 地址分配

客户端默认连接 `127.0.0.1:9090`。仅 `127.0.0.1`、`localhost`（固定映射至 `127.0.0.1`）与 `::1` 可使用 HTTP；HTTPS 使用系统信任链与主机名校验。API 与 WebSocket 共享同一经校验的端点，不使用系统 HTTP 代理，不跟随重定向。概览的 HTTPS 检测使用单独的无鉴权客户端。应用不自行启停进程，重启只向当前控制器提交 API 请求。

## 客户端结构与设置

客户端将网络请求（`Controller`）、会话状态（`DashboardModel`）与 Compose 渲染分离。界面采用 Material 3 Expressive：小于 600dp 使用 `ShortNavigationBar`，其余使用折叠的 `WideNavigationRail`，配合 `HorizontalPager` 和连接式按钮。分组标题参考 ColdFront 设置页，使用 `titleSmall`、`primary` 和 16dp 起始缩进，标题下留 8dp。

一级页面依次为概览、代理、连接和设置。手机底栏与宽屏侧栏共用目的地和图标选择逻辑；Material Symbols Rounded 默认实心，导航未选中时为空心。每个分页内的 `LargeFlexibleTopAppBar` 与正文共用横向位移和独立的纵向折叠状态；概览在线时在 actions 放统计设置，连接和日志页放搜索、暂停及更多操作。设置二级页隐藏一级导航，在 `navigationIcon` 使用 28dp 返回箭头，支持 RTL 镜像，各自保留列表与顶栏位置。页面只经 `DashboardActions` 提交操作；MIUIX 留待后续阶段复用同一模型和事件处理。

- 设置首页按「核心」「通用」「其他」排列：核心含后端、订阅、规则、在线更新；通用含主题设置、LSP Hook、日志；其他含关于。一级页每行显示标题和简短用途说明，按组内实际行数计算分段圆角。「后端」只提供类型、通信协议、主机、端口、密钥，不显示输入框下方说明、版本、更新列表或进程操作。校验通过错误语义和输入框状态反馈，「保存并连接」使用随滚动收展的扩展 FAB。
- 未连接时可进入「后端」「主题设置」「LSP Hook」「关于」。预授权本机模块允许离线进入「订阅」以添加首条订阅；列表和更新仍依赖控制器。日志和在线更新仅在线可用，重启等待期间保留在线更新页，重连不恢复旧确认框。
- `DashboardModel` 从私有 `ClientSettings` 读取外观、后端端点和加密凭据。外观调整即时生效并跨重连保留，不因换色重建会话。默认跟随系统，可强制浅色或深色；默认种子 `#595A9E`，Android 12 起可改用系统 `accent1_500`。参考 ColdFront 的九种调色板：Tonal Spot（默认）、Neutral、Vibrant、Expressive 使用 SPEC_2025，Rainbow、Fruit Salad、Monochrome、Fidelity、Content 使用 SPEC_2021。页面用 `surfaceContainer`，列表和卡片用 `surfaceBright`；全局消息条使用当前主题的 `surfaceContainerHighest` 与 `onSurface`。选项较多的单选设置用列表行显示当前值，点击后打开可滚动下拉菜单。
- 设置二级页通过 AndroidX Activity 的 [PredictiveBackHandler](https://developer.android.com/develop/ui/compose/system/predictive-back) 接收返回进度，Compose 绘制前景页和包含导航栏的设置首页。拖动只更新整页缩放、圆角、偏移和底层明暗，确认返回后才切换页面；Android 14 起默认开启，开关随外观保存在本机。预览不改变选中页、不响应底层操作，取消保留当前页和日志订阅。顶栏箭头也走系统返回分发。
- 离线表单与「设置 → 后端」复用 `BackendPage`。保存时校验端点、端口范围和可见 ASCII 密钥。Android Keystore 生成 AES-GCM 密钥，附加认证数据绑定类型、协议、规范化主机和端口；密文与端点同一文件原子替换，禁止备份。仅同一端点可保留已存密钥，主动移除后保存空密钥；读取失败不自动回退或匿名连接。原端点不可读时，提交默认空白配置必须先明确重置；密钥不可读时，同一规范化端点须重新输入或主动移除。保存成功后取消旧流、测速和元数据请求，清空草稿并连接。
- 连接统计和视图偏好按完整后端身份隔离，本机 HTTP Mihomo 兼容所有旧端口存档。异步保存绑定原存储实例，不把旧记录写入新后端。

### 「核心」组配置扩展方向（规划，未接入）

逐步覆盖 Mihomo 配置文件中的选项。在「核心」组按功能增加二级入口，不为每个字段单独增加一级行：

| 分类 | 计划内容 |
|---|---|
| 网络与监听 | IPv6、局域网访问、HTTP / SOCKS / 混合代理端口 |
| DNS | 解析模式、上游服务器、分流策略与例外 |
| 代理与规则 | 代理组、规则提供商及子规则管理（顶层规则已接入） |
| 流量接管 | TUN、路由与排除项 |

「后端」端口只决定客户端连接哪个管理接口，不等同于代理监听端口；外观和统计偏好仍是本地设置。配置项应区分只读、运行时可改和需要持久化或重载的变更，不把运行时修改当成已写入配置。涉及配置文件的能力需另行设计授权、校验、应用与回滚，未接入前不提供占位开关。两套界面共用配置状态和操作。

## 接口契约

以设备核对的 [Mihomo v1.19.34 路由](https://github.com/MetaCubeX/mihomo/tree/v1.19.34/hub/route)和 [API 文档](https://wiki.metacubex.one/api/)为准。另核对 [sing-box v1.13.14 Clash API](https://github.com/SagerNet/sing-box/tree/v1.13.14/experimental/clashapi)：版本含 sing-box 前缀，模式按 `mode-list` 与三种标准模式的交集显示。不请求占位的 provider 接口，不提供核心升级；面板更新只在服务启用 `external_ui` 时可用。

| 功能 | 控制器交互 | 判定 |
|---|---|---|
| 连接与刷新 | `GET /version`、`GET /configs`、`GET /proxies` | 读取核心版本、当前模式和全部可见代理组；组按 `GLOBAL.all` 顺序优先排列，只有 Selector 可写，自动策略只读 |
| 实时图表 | `GET /traffic`、`GET /memory` | 按行读取每秒速率、累计流量和内存 inuse；过滤核心初始化输出的 0 |
| 连接 | WebSocket `/connections` | Bearer 请求头鉴权，密钥不放在 URL。按核心默认间隔每秒接收快照，8 秒无数据视为中断；同步更新连接数、统计及累计流量 |
| 断开连接 | `DELETE /connections/{单段编码 ID}` | 只提交确认过且仍活动的目标，204 后等待快照；不提交可能断开新连接的全量 DELETE |
| 订阅与节点信息 | `GET /providers/proxies` | 连接或刷新后读取一次，补齐节点信息和 `subscriptionInfo`；不保存订阅地址、不触发测速或订阅更新 |
| 运行规则 | [GET /rules 和 PATCH /rules/disable](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/hub/route/rules.go) | 以 index 和 extra.disabled 核对状态。提交一份从零开始的索引到停用布尔值的映射，204 后回读；仅改临时状态时不重载、不写文件 |
| 规则配置重载 | [PUT /configs](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/hub/route/configs.go) | 发送空 JSON 对象，使用默认路径，不上传配置；仅接受 204。重载后重新匹配运行规则，再恢复所需的临时状态 |
| 更新单条订阅 | `PUT /providers/proxies/{提供商键}` | 确认后提交一次空请求体，仅 204 视为成功；回读 providers 和 proxies 后一起替换。回读失败保留原快照并提示手动刷新，不重复 PUT |
| 选择 | `PUT /proxies/{单个编码路径段}`，JSON `name` | 204 后重读代理组；失败不乐观改选项 |
| 模式 | `GET /configs`、`PATCH /configs` | 只读写 `mode`；204 后重新 GET 确认，不保存或覆盖其他配置。初次读取失败时不预选模式，禁用模式按钮，其余代理功能可用 |
| 代理测速 | `GET /proxies/{节点}/delay`、`GET /providers/proxies/{提供商}/{节点}/healthcheck` | 按来源选一个单节点接口，路径逐段编码；由核心访问 `https://www.gstatic.com/generate_204`，超时 5000ms，只接受正整数延迟，失败不换接口重试 |
| 日志 | `GET /logs?level=info` | 按行读取 `type`、`payload`，显示本机接收时间；搜索和级别过滤在内存中进行 |
| 重启后端 | [Mihomo 独立版](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/hub/route/restart.go) `POST /restart` | 只提交一次。HTTP 200 且 `status=ok` 表示受理，不证明 exec 成功。停止旧流，每 1.5 秒尝试回读同一控制器版本，最多 8 次；同版本也可恢复，再读模式、代理组和订阅。sing-box 不提供该接口，不回退为本机重启。 |
| 面板 | `POST /upgrade/ui` | 确认 `status=ok`；更新的是 external-ui，不是 KernelSU 的 webroot |
| 核心 | `POST /upgrade` | `status=ok` 只表示受理。每 1.5 秒查询版本，最多 8 次；仅确认版本变化后恢复数据，代理组读取失败不撤销已确认版本。断连不代表成功，不自动重复 POST |

连接或刷新以有效的 `/version` 为准。代理组读取失败与空列表分开显示。单项写入失败不清空会话或停流；节点和模式写入获 204 后回读失败单独提示，节点保留上次确认值，模式禁用至刷新。重启等待期间更新页显示进度，未确认版本时也在设置页提示结果。

连接快照在应用前台持续订阅，以免切页丢失结束事件。流量和内存只在概览前台收取，日志只在日志二级页前台且未暂停时收取，取消时关闭相应请求。日志流无消息不判为超时，正常结束或异常中断均需用户重连。代理操作不依赖统计和节点补充数据的可用性。

## 代理模式、排序与测速

代理页顶部是「规则 / 直连 / 全局」连接式单选组，选中态以核心回读为准。sing-box 的当前值必须存在于 `mode-list`，自定义模式不预选标准项，仍可切回列表中的标准模式。仅一个可切换目标时用单个操作按钮，无目标时只显示状态；读取失败不猜测支持项。

「全局测速」测试所有可见组的直接成员并按名称去重，与转发模式相互独立。点组标题的延迟只测该组直接成员，嵌套组作为单个出站测试；点节点延迟只测该节点。延迟文本有独立触控区，不触发展开或选中。三者都不提交选择，也不调用会清空部分自动策略固定选择的组测速接口。核心仍可按自身策略使用健康检查结果。

组名后的可用数/总数按组内去重后的直接成员统计；有正延迟且未标记为不可用或失败才计入可用数，缺少元数据只计入总数。代理页按配置顺序显示组内成员；排序拆分按钮可切换名称或延迟升降序，左侧主按钮恢复配置顺序。按名称排序忽略大小写；按延迟排序仅反转有效值，未测、不可用和失败项始终置后；相同值保持配置顺序，排序不修改控制器数据。

优先使用 `/proxies` 中的名称。仅在订阅中出现的节点等待本次元数据读取，按[提供商路由](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/hub/route/provider.go)使用唯一来源键，不使用显示名。缺失、多个来源重名或来源键疑似 URL 时跳过。每次只运行一批，最多三个并发请求；将 16ms 内的结果合并为一次不可变快照，末项立即发布，失败清除旧延迟。停止、刷新、重连、写操作或退后台会取消未完成请求并忽略过期响应，核心已开始的探测可能自行完成。

## 连接与日志

两页共用 `StreamPage`，搜索、暂停与更多菜单放在折叠顶栏。标题下固定一行筛选芯片和计数；`StreamFilter` 始终显示当前值，「全部」也是有效选项。连接状态与日志级别共用填充式全圆角外观和 `ChoiceMenu`，菜单开合与选项切换分别驱动动画，计数更新不重启动画。搜索框按需展开，返回先收起搜索并清空关键词。

- 参考 zashboard 的 `ConnectionsPage`、`store/connections` 和搜索实现。连接页与统计共用一个前台 WebSocket，按相邻帧计数差与采样间隔推算速率，首帧及重连后首帧标记未知。只保留活动连接和最近 500 条已关闭明细，断流不视为全部关闭；暂停显示不停止统计。过滤支持多词、RE2/J 正则、来源和快速排除。
- 手机和宽屏使用同一套连接卡片。卡片首项作标题，后续字段保持用户顺序；仅相邻的时长与类型、上下行流量或速率可按宽度并排，长文本不截断。默认显示完整代理链；卡片、代理链分组标题、底部面板的「详情」「代理链」共用链路方向，策略组按显示顺序排列。仅卡片可省略中间节点，原始链、分组标识和 JSON 数组顺序不随显示方向改变。详情的按压反馈覆盖整张卡片，包括右侧图标所在列；断开按钮独立消费点击，仅打开断开确认。
- 卡片字段及次序、排序和分组按后端保存，忽略旧紧凑显示、布局和列偏好，保存时移除旧键。连接和代理共用 `ExpandableGroupHeader` 及相邻折叠头分段规则，切换时箭头连续旋转。详情仅显示允许字段，不保留原响应，不对目标做第三方查询。代理链只定位并展开对应策略组，节点切换仍在代理页完成。每条连接仅在 ID 和开始时间相同且快照连续时复用内存标识；确认和逐条提交前均按此标识核对，断流或队列丢帧即失效。无可解析开始时间的记录仅用于展示和统计，不可断开。
- 日志页面只消费当前会话的内存队列，内存最多保留 200 条。原始视图是可选中文本快照，格式为接收时间、级别和正文，不是原始控制器响应。复制标记为敏感内容；显式导出使用系统 CreateDocument，固定当次筛选快照，取消不写入，不请求存储权限。

## 实时概览、订阅和连接统计

参考 [zashboard v3.30.0](https://github.com/Zephyruso/zashboard/tree/bf4f00bb8d905f8a78f627af7cf84457c4db53c4/src) 的 assembly、`store/conn-history.ts`、`components/overview` 与 api。原生概览不加载 WebView、不读取面板存储、不提供节点切换。各组件直接在页面背景排版，只给指标块和列表行动态着色。以代理组为键，展开的标题各自独立，连续收起的标题合并分段；圆角随按压和分段变化，不随分段重建动画。

- **实时流量**：下载、上传和活动连接数保留 60 秒曲线及两点缓冲；下载实线和上传虚线共用原生 Canvas 图表、纵轴和时间轴。暂停、按住或拖动只固定显示样本，不控制采集；恢复时追到最新值。活动连接趋势和内存并排显示。扣除页边距并按字体缩放后，宽度不足 260dp 时指标纵排，达到 680dp 时分为流量与统计、延迟与出口两栏。速率和累计流量为十进制，内存为二进制；保留缺失样本空白，不伪造历史。
- **延迟与 IP**：进程首次进入前台概览即并发启动 HTTPS 延迟和双出口检测，不等待控制器鉴权或列表滚入视口。四个站点展示为只读卡片（可用宽度不超过 320dp 时单列），无样本显示「—」；有成功样本时依次显示 Max、Min 和平均延迟。进程内只自动触发一次，支持手动重测。Baidu、Cloudflare、GitHub、YouTube 并发，各串行取 10 次，按成功样本计算最小、平均和最大耗时；非节点延迟测试。公网查询默认 IPIP.net 和 IP.SB，可换 IPWhois、ipapi.is，换源只重查对应槽位。独立客户端限制超时和响应大小，禁止重定向，不传入连接数据。离开概览停止延迟检测并恢复地址遮罩；无论停留在哪个页面，退到后台都取消所有检测并恢复遮罩。`NetworkSession` 仅在进程内保留启动标记、本轮延迟样本、每行所选接口和已完成结果，地址不落盘。
- **订阅**：参考 [ProxyProvider.vue](https://github.com/Zephyruso/zashboard/blob/bf4f00bb8d905f8a78f627af7cf84457c4db53c4/src/components/proxies/ProxyProvider.vue) 和[核心提供商响应](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/adapter/provider/provider.go)，复用同一份 providers 快照，排除 `default` 与 `Compatible`。单个提供商即一张卡，类型仅接受 HTTP、File、Inline，隐藏疑似地址的名称。先将 `Expire` 按秒转换为本地日期，有用量且明确 `Expire` 为 0 时显示不限时；再将带时区的 `updatedAt` 显示为相对时间，无效时间或未来时间不展示。订阅页前台时每分钟更新相对时间，不向控制器发请求。已用百分比在日期信息右侧垂直居中，合计百分比在合计标题右侧，下方显示通栏进度条；无总额时省略，只有正额度参与合计。剩余量逐个截断至非负再合计，70% 和 90% 分别使用警告色和错误色，超额时封顶；无障碍描述保留二进制用量、总额、剩余量和真实百分比。卡片参照 ColdFront 的 `SavedDeviceCard`，用 `rowShapes` 和 `RowGap` 连成分段，合计不参与分段。单条更新仅用于 HTTP 和 File，按[核心更新路由](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/hub/route/provider.go)使用原始映射键编码为单个路径段，绝不使用显示名；Inline 不提供更新。添加本机订阅使用下述独立控制器，不将原始地址加入 providers 快照。
- **连接统计**：首页只读展示汇总、统计起始时间和分组明细，与流量卡共用纵向懒加载列表。概览顶栏右侧的底部面板统一提供分组、排序字段、排序方向、自动清理和手动清空；排序偏好随同一后端的统计存档保存，旧存档默认下载量降序，改变排序不触发过期清理。按 ID 和开始时间比较连续快照，消失或被同 ID 新连接替换的连接用最后观测值记入汇总及五份分组；断流或退后台丢弃活动基线，不推断关闭时间。活动项在概览可见时重新聚合与已结束项合并，不重复累加；其他页面继续记账，回到概览立即生成展示快照。来源取 `sourceIP`，出站节点和策略组分别取 `chains` 首项与末项，不提取规则；目标依次取 `host`、`sniffHost`、`destinationIP`，域名用 OkHttp 内置公共后缀表归到可注册域；进程缺失时取路径末段。仅持久化已结束连接的汇总、分组键、计数、清理时间与偏好，不写入密钥、连接 ID、规则内容或原始响应。每个维度的已结束分组超过 2000 条时保留下载量前 1500 条，不裁剪汇总；旧存档缺少汇总时只取保留连接数最多的一个维度估算，不跨维度相加。变动每 30 秒和退后台时写入 `noBackupFilesDir`，手动清空和设置变更立即写。清理间隔为 7/30/90 天或从不。前后台间隙的短连接、关闭前最后一段流量和未保存变化可能遗漏。

## 规则编辑

仅在线 Mihomo 提供查看。显式进入编辑时才通过预授权入口取回顶层规则字符串及全文件摘要，不传回其他配置。仅允许本机 HTTP 端点；后端或页面切换清理读取与草稿。支持模块模板的单行块序列及空列表，不展开引用；不把控制器的展示字段反序列化回 YAML。核对类型、策略、内容及顺序，无法可靠对应的复杂规则仅供查看。开关与排序绑定草稿行身份，不用内容或原下标作为永久身份。

提交前重新读取并核对运行列表。改变规则文本或顺序时复核编辑基线，用与订阅相同的私有暂存及原子替换流程，仅替换顶层规则。核心明确拒绝重载时，只在写入后摘要仍一致的情况下恢复原规则列表；超时、冲突或回读失败不自动重试。重载重新生成规则对象，已停用行在新顺序核实后再临时停用。写文件、重载和临时状态不是一个原子事务；其他控制器仍可能在核对与提交之间修改状态。

## 订阅导入与模块写入

- `MainActivity` 的冷启动和 `onNewIntent` 接收 [Clash install-config](https://github.com/MetaCubeX/ClashMetaForAndroid/blob/main/app/src/main/java/com/github/kr328/clash/ExternalControlActivity.kt)、HTTP(S) YAML 链接和纯文本分享。手动添加和导入共用内存草稿，不读文件 URI、不下载、不在 Intent 中接受模块路径，不自动保存或覆盖正在编辑的草稿。确认框只展示目标来源，不展示令牌。
- 进程首次加载只读检查 [KernelSU sucompat](https://github.com/tiann/KernelSU/blob/0225fe2780312e9a8187eb289356c78da5551d86/kernel/feature/sucompat.c) 的白名单虚拟路径；不执行授权探测命令，无法确认时禁用。确认添加订阅、进入规则编辑或提交结构变更时通过 [ksud 的参数转发](https://github.com/tiann/KernelSU/blob/0225fe2780312e9a8187eb289356c78da5551d86/userspace/ksud/src/su.rs) 启动系统 [app_process](https://android.googlesource.com/platform/frameworks/base/+/refs/heads/android14-release/cmds/app_process/app_main.cpp)，只从已安装 APK 加载固定 Kotlin 入口，不运行 Shell。仅通过 stdin 接收有长度上限的请求：订阅传端口、名称和 URL；规则读取传端口，写入另传原文件摘要、条数与单行规则。入口重新校验，不接收路径。只有退出码和固定回执一致才采信结果，异常不重试。需要支持直接转交可执行文件及参数的 KernelSU。
- [SubscriptionWriter](../app/src/main/java/io/github/wxmyyds/proxylink/SubscriptionWriter.kt) 不常驻、不联网。只在本模块启用、`module.prop` 唯一 ID 为 `proxylink`、路径和身份安全、已有配置与当前 HTTP 回环端口一致时写入。用 SnakeYAML Engine 读取单份不超过 2 MiB 的 YAML 事件，不构造业务对象或展开别名。新模板省略 `proxy-providers`，首次保存时创建该段，后续按位置插入带独立缓存路径的 HTTP provider。新订阅每 3600 秒更新，健康检查间隔 600 秒、超时 3000 毫秒。升级时仅替换精确匹配的旧模板占位块（超时 1500 毫秒，兼容带 `client-fingerprint: chrome` 的版本），不改已有真实订阅。[提供商解析器](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/adapter/provider/parser.go) 不读取该指纹字段；实际健康检查只配置在提供商上，不在[代理组](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/adapter/outboundgroup/parser.go)重复嵌套。保留其他字节、锚点与注释；拒绝与代理组同名、与已有来源地址规范化后相同以及组名无法明确读取的配置；不重排签名参数。
- [SubscriptionStore](../app/src/main/java/io/github/wxmyyds/proxylink/SubscriptionStore.kt) 不参与模块生命周期锁。先重新解析结果，同目录 0600 暂存、同步并回读；发布前复核模块状态、原文件身份、时间和完整内容，发现变化即放弃。仅用原子重命名替换，不回退为截断写；同步目录并回读，发布后无法确认时不自动覆盖回滚。复核和替换之间仍有竞争窗口，无法排除外部同时写入或核心启动前后读到不同版本。保存后和从管理器返回时，空闲的本机 HTTP Mihomo 会话使用已保存的凭据重新读取控制器；不自动启动或重启服务。保存不等于核心已重载，节点和订阅列表仍由 Mihomo API 提供。

## Wi-Fi 热点 Hook

「LSP Hook」页顶部展示本机保存的网段与同步回执，不代表设备当前租约。输入框下方只预览草稿的网关或显示校验错误。保存失败保留草稿；恢复系统默认成功后才清除已保存的网段。

参考公开 [Your-AP 地址分配机制](https://github.com/quanuanc/Your-AP/blob/d97c19c2cda7aab528e6af4836d26160c147c1bf/app/src/main/java/dev/cheng/yourap/ModuleEntry.java)，按 [AOSP IpServer](https://android.googlesource.com/platform/packages/modules/Connectivity/+/refs/heads/android14-release/Tethering/src/android/net/ip/IpServer.java) 适配。现代 [libxposed API 101](https://github.com/libxposed/api/tree/101.0.1) 在指定 Tethering 包就绪时挂接 `android.net.ip.IpServer.requestIpv4Address(int, boolean)`。仅动态 Wi-Fi 热点（`mInterfaceType == 0`）使用私有网络首个主机地址作为 LinkAddress，交给系统配置接口、直连路由和 DHCP。遵循 [DhcpServingParams](https://android.googlesource.com/platform/packages/modules/NetworkStack/+/refs/heads/android14-release/src/android/net/dhcp/DhcpServingParams.java) 的 /16–/30 限制。保留 [Android 14 地址协调器](https://android.googlesource.com/platform/packages/modules/Connectivity/+/refs/heads/android14-release/Tethering/src/com/android/networkstack/tethering/PrivateAddressCoordinator.java) 的原始调用：启动时先检查上游、已用及保留网段，临时提供同作用域的候选地址，由系统登记下游并监听冲突，返回后恢复历史候选。静态请求、旧 DHCP、冲突重分配、接口不匹配及读取失败沿用原行为。只同步单独的网段偏好，空值表示恢复系统分配，不共享密钥或订阅。不修改 DNS、转发或其他接口。

## 模块生命周期

按 [KernelSU 模块指南](https://kernelsu.org/zh_CN/guide/module.html)和 [WebUI 指南](https://kernelsu.org/zh_CN/guide/module-webui.html)使用普通 ZIP、默认解压、`customize.sh`、`late_start` 服务、action 和卸载入口。只面向 KernelSU ARM64，不挂载 system、不热安装、不改 SELinux 策略；管理器负责 WebUI 权限和上下文。

- 安装时由 `customize.sh` 在 `/data/adb/proxylink/bin` 复用已有核心。缺失时调用 [core.sh](../module/core.sh) 从 GitHub 下载指定 ARM64 发布件，优先系统 curl，缺失时使用 KernelSU BusyBox wget。限制时间和大小，分别核对压缩包和可执行文件的 SHA-256，同文件系统硬链接发布，不覆盖现有文件。失败清理暂存文件并中止安装，不启动服务。
- 开机、操作按钮和 WebUI 共用 `control.sh`。启停、切换与清日志使用同一把生命周期锁；只读状态、版本和日志不占锁，不创建运行目录，轮询结果不作为发信号的依据。首次只在目标不存在时发布 0600 的配置模板；回环控制器默认无密钥，其他本机应用也可能访问。升级不改已有配置。默认 TUN 保留 auto-route 和 strict-route，关闭额外的 TCP auto-redirect，显式劫持 UDP/TCP 53。全局和 DNS 启用 IPv6，DNS 监听所有 IPv4 接口的 1053 端口，可能对局域网开放；普通域名、国内分类及节点域名使用腾讯与阿里 DoH，私有分类使用 223.5.5.5，境外与 GFW 分类经「代理设置」访问 Google / Cloudflare DoH。节点解析不经过代理组以避免循环依赖。HTTP 嗅探端口为 80 和 8080–8880；[NTP 间隔](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/ntp/ntp/service.go)为 30 分钟。`pr` 手动组间隔 3600 秒，`autotest` 自动组间隔 300 秒、容差 50 毫秒。启动时检查模块状态、服务冲突、未配置来源或旧占位订阅、TUN 和本地核心；配置校验后复核启动条件。核心缺失时报错，不回退到启动时下载。
- [Mihomo v1.19.34 UIUpdater](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/component/updater/update_ui.go) 对空目录自动下载。保留默认 `external-ui` 以启用 `/ui` 路由，在默认空目录放置 `.manual-install`，避免自动下载。用户确认后由 `POST /upgrade/ui` 显式安装或更新。已有资源不清理，自定义目录按核心配置处理。Geo 数据、订阅和在线更新仍由 Mihomo 处理。
- PID 文件仅是线索，必须核对 `/proc` 的可执行文件和参数，不按名称批量杀进程；进程存在不等于控制器就绪。PID 写入失败时仅尝试停止本次已核实的子进程，无法确认回滚时明确报错。WebUI 按已展示的操作提交 `start` 或 `stop`，失败也回读状态；只有管理器的操作按钮使用 `toggle`。
- 卸载仅停止本实例并保留运行目录，方便回退；不要通过卸载其他服务来切换。

## 交付顺序

1. 核对控制器行为和上游 Android ARM64 发布件摘要。
2. 实现可独立连接现有控制器的客户端、独立模块生命周期和 CI 制品；用模拟控制器和隔离目录验证写请求与异常路径。
3. 用户确认后做测试机安装、真实切换、更新重启和回退验证；验证通过前不做自动迁移。除添加订阅和编辑顶层规则外，不开放其他文件编辑。
