# 架构与重构计划

## 边界

Android（普通应用） → 回环 HTTP / Bearer → Mihomo（运行时状态、订阅、TUN、升级、zashboard）

KernelSU Manager → 模块脚本或内置 WebUI → 本模块进程、文件日志和启动环境

客户端不需要知道模块目录。控制器客户端只连接 127.0.0.1，端口默认 9090；不通过系统 HTTP 代理，不跟随重定向。概览的 HTTPS 检测使用另一个无鉴权客户端，与控制器请求隔离。密钥仅在当前会话中使用。没有启动中的控制器时，应用不能替代 KernelSU 启动服务。

客户端将网络请求（Controller）、会话状态（DashboardModel）与 Compose 渲染分离。界面采用 Material 3 Expressive：小于 600dp 使用 ShortNavigationBar，其余使用折叠的 WideNavigationRail，配合 HorizontalPager 和连接式按钮。分组标题统一参考 ColdFront 的设置页，使用 titleSmall、primary 和 16dp 起始缩进，标题下留 8dp。一级页面依次为概览、代理、订阅和设置。手机底栏与宽屏侧栏共用目的地和图标选择逻辑；Material Symbols Rounded 默认实心，导航未选中时为空心。设置的「概览」和「日志」列表项分别进入统计偏好与日志二级页，暂时隐藏一级导航；返回恢复设置页滚动位置。设置下的「概览」不会触发首页的流量订阅、网络检测或日志流。各页独立保存 LargeFlexibleTopAppBar 折叠状态，顶栏不设图标或操作按钮。页面只经 DashboardActions 提交操作。MIUIX 留到后续阶段，复用同一模型和事件处理，不新增控制器。

## 客户端设置

- DashboardModel 从私有 ClientSettings 读取外观和端口。个性化选择即刻应用，重连保留外观，不因换色重建会话。默认跟随系统，可强制浅色或深色，系统栏图标随之调整。默认种子 #595A9E；Android 12 起可改用系统 accent1_500，无需读取壁纸。参考 ColdFront 的九种调色板：Tonal Spot（默认）、Neutral、Vibrant、Expressive 使用 SPEC_2025，Rainbow、Fruit Salad、Monochrome、Fidelity、Content 使用 SPEC_2021。对比度 0.0，页面用 surfaceContainer，列表和卡片用 surfaceBright。
- 连接页与设置页复用一组列表内文本字段。端口限 1–65535，密钥允许空值或可见 ASCII，仅保留在内存。草稿不进入可保存状态，取消、切页或提交即清空。点连接后记录端口、取消旧流和元数据请求，以输入值新建会话；HTTP 与 WebSocket 使用同一地址。刷新只重读当前会话，不更改端口、密钥或模块配置。
- 连接统计按端口隔离，9090 沿用原文件；异步保存绑定产生快照的存储实例，不能把旧端口的历史写入新端口。

## 接口契约

以设备核对的 [v1.19.34 路由](https://github.com/MetaCubeX/mihomo/tree/v1.19.34/hub/route)和 [API 文档](https://wiki.metacubex.one/api/) 为准。

|功能|控制器交互|判定|
|---|---|---|
|连接与刷新|GET /version、GET /configs、GET /proxies|读取核心版本、当前 rule/direct/global 模式和全部可见代理组；组按 GLOBAL.all 顺序优先排列，只有 Selector 可写，自动策略只读|
|实时图表|GET /traffic、GET /memory|按行读取每秒速率和累计流量、内存 inuse；过滤核心初始化输出的 0|
|连接|WebSocket /connections|Bearer 请求头鉴权，不把密钥放在 URL。按核心默认间隔每秒接收快照，8 秒无数据视为中断；同时更新连接数、统计及累计流量|
|订阅和节点信息|GET /providers/proxies|连接或刷新后读取一次，用同一响应补齐节点信息和 subscriptionInfo，不保存订阅地址、不触发测速或订阅更新|
|选择|PUT /proxies/{单个编码路径段}，JSON name|204 后重读代理组；失败不乐观改选项|
|模式|GET /configs、PATCH /configs|只读取和写入 `mode` 字段；写入 204 后重新 GET 确认，不保存或覆盖其他配置，选项为 rule、direct、global|
|代理测速|GET /proxies/{名称}/delay|使用核心代理测速接口，以 gstatic generate_204 和 5000ms 超时逐项测速；「全局测速」、组测速和节点测速均串行执行，去重名称，结果只更新延迟显示，不改变节点选择|
|日志|GET /logs?level=info|按行读取 type、payload，显示本机接收时间，搜索和级别过滤都在内存中进行|
|面板|POST /upgrade/ui|确认 status=ok；更新的是 external-ui，不是 KernelSU 的 webroot|
|核心|POST /upgrade|确认 status=ok 后重新查询版本；断连不代表成功，不自动重复 POST|

连接快照在应用前台持续订阅，以免切页丢失结束事件。流量、内存只在概览前台收取，日志只在设置的日志二级页前台且未暂停时收取，取消时关闭相应请求。日志流无消息不判为超时；正常结束或异常中断均需用户重连。代理操作不依赖统计和节点补充数据的可用性。

## 实时概览、订阅和连接统计

参考 [zashboard v3.30.0](https://github.com/Zephyruso/zashboard/tree/bf4f00bb8d905f8a78f627af7cf84457c4db53c4/src) 的 assembly、store/conn-history.ts、components/overview 与 api。原生实现不加载 WebView、不读取面板存储、不提供节点切换。各组直接在页面背景排版，不再包裹整组卡片，只给指标块和列表行着色。动态取色行只在按压时改变圆角，启用状态由开关表示。代理页顶部通过 `/configs` 选择规则、直连或全局模式，全部测速、组测速和节点测速均复用单节点 delay 接口，不使用会改变自动策略缓存的组测速接口；测试结果只回写延迟，不自动切换节点。代理页仅合并连续收起的标题；展开的标题各自独立，节点网格不参与分段。以代理组为键，标题上下圆角分别用同一套快速空间动效响应按压和分段变化，不随分段重建动画。

- **实时流量**：下载、上传和活动连接数保留 60 秒曲线及两点缓冲。下载实线和上传虚线共用一张原生 Canvas 图表、同一纵轴和时间轴。暂停、按住或拖动只固定用于显示的速率样本，不控制采集；恢复时追到最新值。活动连接趋势和内存并排显示。扣除页边距并按字体缩放后，宽度不足 260dp 时指标纵排，达到 680dp 时分为流量与统计、延迟与出口两栏。速率和累计流量为十进制，内存为二进制。保留缺失样本的空白，不伪造历史。速率流和连接快照均可提供累计值。
- **延迟与 IP**：应用进程首次进入前台概览即并发启动 HTTPS 延迟和双出口检测，不等待控制器鉴权或列表滚入视口。四个站点展示为两列只读卡片（可用宽度不超过 320dp 时单列），无样本时显示「—」。有成功样本时站点名下依次显示 Max 和 Min，各占一行，右侧只显示平均延迟数值和单位。进程内只自动触发一次，支持手动重测。Baidu、Cloudflare、GitHub、YouTube 并发，各串行取 10 次图标，按成功样本算最小、平均、最大耗时；非节点延迟测试。公网查询默认 IPIP.net 和 IP.SB，可换 IPWhois、ipapi.is，换源只重查对应槽位。独立客户端限制超时和响应大小，禁止重定向，不传入连接数据。延迟柱随新样本升起，峰值改变时平滑缩放。离开概览停止延迟检测，IP 查询结果和所选接口保留在当前前台会话，恢复地址遮罩，已发出的 IP 查询可以完成，不新增请求。IP 标题只取国家，优先用有效的 ISO 国家码离线显示中文名；不保留城市和运营商。无论停留在哪个页面，退到后台都取消所有检测并清除地址。跨会话仅在进程内保留启动标记及本轮延迟样本（含中断前的部分结果），重测替换，不跨进程保存。检测是否进行中独立于样本数量，已中止的检测仍可手动重测。
- **订阅**：参考 [ProxyProvider.vue](https://github.com/Zephyruso/zashboard/blob/bf4f00bb8d905f8a78f627af7cf84457c4db53c4/src/components/proxies/ProxyProvider.vue) 和 [核心提供商响应](https://github.com/MetaCubeX/mihomo/blob/v1.19.34/adapter/provider/provider.go)，复用同一份 providers 快照，排除 default 与 Compatible。单个提供商即一张卡，类型仅接受 HTTP、File、Inline，隐藏疑似地址的名称。按各自 proxies 中最近有效延迟和可用标记统计可用、不可用及未测节点；缺少数组不当作空数组。updatedAt 解析带时区时间，Expire 按秒转换，均用本地时间显示；无效时间不展示，有用量且明确 Expire 为 0 时显示不限时。无总额时仍可显示已知用量，不伪造进度。只有正额度参与合计，合计溢出不影响逐项明细。省略的 Upload 或 Download 计为 0，异常值或加法溢出不使用。剩余逐个截断至非负再合计，容量用二进制，百分比最多两位小数，70% 警告、90% 报错色，超额仍显示真实百分比。「添加订阅」为界面占位，无提交或写入路径。
- **连接统计**：首页只读展示汇总、统计起始时间和分组明细。明细与流量卡共用一个纵向懒加载列表，按需排序。「设置 → 概览」统一提供统计分组、排序方式、排序方向、自动清理和手动清空。排序偏好随同一端口的统计存档保存，旧存档默认下载量降序，改变排序不会触发过期清理。两处共用同一份统计状态和读写错误提示，切页不影响采集和持久化。按 ID 比较连续快照，消失的连接用最后一次观测值记入五份分组；活动项每次重新聚合与已结束项合并，不重复累加。来源用 sourceIP，出站节点和策略组分别取 chains 首项与末项，不提取命中规则。目标依次取 host、sniffHost、destinationIP，域名用 OkHttp 内置公共后缀表归到可注册域，含私有后缀。进程缺失时取路径末段。仅持久化分组键、计数、清理时间与偏好，不写入密钥、连接 ID、规则内容或原始响应。已结束分组超过 2000 条时保留下载量前 1500 条；变动每 30 秒和退后台时写入 noBackupFilesDir，手动清空和设置变更立即写。清理间隔为 7/30/90 天或从不。前后台间隙的短连接、关闭前最后一段流量和未保存的变化可能遗漏。

## 模块生命周期

按 [KernelSU 模块指南](https://kernelsu.org/zh_CN/guide/module.html) 和 [WebUI 指南](https://kernelsu.org/zh_CN/guide/module-webui.html) 使用普通 ZIP、默认解压、customize.sh、late_start 服务、action 和卸载入口。只面向 KernelSU ARM64，不挂载 system、不热安装、不改 SELinux 策略。管理器负责 WebUI 权限和上下文。

- 安装只准备模块目录，不捆绑或下载核心。运行数据位于 /data/adb/proxylink。首次准备配置时使用独立随机密钥；保留已有配置。
- 开机、操作按钮和 WebUI 共用 control.sh 与同一把文件锁。启动时先检查模块状态、服务冲突、配置占位符和 TUN。仅在核心缺失且检查通过时，才由 [core.sh](../module/core.sh) 从 GitHub 下载指定的 ARM64 发布件。优先使用系统 curl，未提供时使用 KernelSU BusyBox wget。
- 下载有时间和大小限制。先核对压缩包 SHA-256，再解压并核对可执行文件 SHA-256。通过后在同一文件系统用硬链接原子创建目标，拒绝覆盖。失败时清理临时文件，不启动服务。下载完成后重新检查启动条件，再由核心校验配置。
- 已有核心直接复用，不按初始摘要回退在线升级；已有文件无效时拒绝替换。后续核心升级、Geo 和面板下载仍由核心处理，客户端不参与文件部署。
- PID 文件仅是线索，必须核对 /proc 的可执行文件和参数；不按名称批量杀进程。进程存在不等于控制器就绪。
- 卸载仅停止本实例并保留运行目录，方便回退。不要通过卸载其他服务来切换。

## 交付顺序

1. 核对控制器行为和上游 Android ARM64 发布件摘要。
2. 先实现可独立连接现有控制器的客户端、独立模块生命周期和 CI 制品。用模拟控制器和隔离目录验证写请求及异常路径。
3. 用户确认后再做测试机安装、真实切换、更新重启和回退验证；验证通过前不做自动迁移。未来 Root 配置编辑单独设计授权、校验和回滚，本阶段没有该入口。
