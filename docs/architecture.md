# 架构与重构计划

## 边界

Android（普通应用） → 回环 HTTP / Bearer → Mihomo（运行时状态、订阅、TUN、升级、zashboard）

KernelSU Manager → 模块脚本或内置 WebUI → 本模块进程、文件日志和启动环境

客户端不需要知道模块目录。控制器客户端只连接 127.0.0.1:9090；不通过系统 HTTP 代理，不跟随重定向。网络信息卡的可选 HTTPS 检测使用另一个无鉴权客户端，与控制器请求隔离。密钥仅在当前会话中使用。没有启动中的控制器时，应用不能替代 KernelSU 启动服务。

客户端将网络请求（Controller）、会话状态（DashboardModel）与 Compose 渲染分离。界面采用 Material 3 Expressive：手机使用 ShortNavigationBar，宽屏使用 NavigationRail，配合 HorizontalPager 和连接式按钮。参考 ColdFront：以 #595A9E、TonalSpot、SPEC_2025、标准对比度生成明暗色板，页面用 surfaceContainer，卡片用 surfaceBright。四个页面各有 LargeFlexibleTopAppBar 的折叠状态，不设导航图标或操作按钮。页面只经 DashboardActions 提交操作。MIUIX 留到后续阶段，复用同一模型和事件处理，不新增控制器。

## 接口契约

以设备核对的 [v1.19.34 路由](https://github.com/MetaCubeX/mihomo/tree/v1.19.34/hub/route)和 [API 文档](https://wiki.metacubex.one/api/) 为准。

|功能|控制器交互|判定|
|---|---|---|
|连接与刷新|GET /version、GET /proxies|按 GLOBAL.all 中的顺序优先排列可见代理组，只有 Selector 可写，自动策略只读|
|实时图表|GET /traffic、GET /memory|按行读取每秒速率和累计流量、内存 inuse；过滤核心初始化输出的 0|
|连接|WebSocket /connections|Bearer 请求头鉴权，不把密钥放在 URL。按核心默认间隔每秒接收快照，8 秒无数据视为中断；同时更新连接数、流向、统计及累计流量|
|订阅和节点信息|GET /providers/proxies|连接或刷新后读取一次，用同一响应补齐节点信息和 subscriptionInfo，不保存订阅地址、不触发测速或订阅更新|
|选择|PUT /proxies/{单个编码路径段}，JSON name|204 后重读代理组；失败不乐观改选项|
|日志|GET /logs?level=info|按行读取 type、payload，显示本机接收时间，搜索和级别过滤都在内存中进行|
|面板|POST /upgrade/ui|确认 status=ok；更新的是 external-ui，不是 KernelSU 的 webroot|
|核心|POST /upgrade|确认 status=ok 后重新查询版本；断连不代表成功，不自动重复 POST|

连接快照在应用前台持续订阅，以免切页丢失结束事件。流量、内存只在概览前台收取，日志只在日志页未暂停时收取，取消时关闭相应请求。日志流无消息不判为超时；正常结束或异常中断均需用户重连。代理操作不依赖统计和节点补充数据的可用性。

## 概览移植契约

参考 [zashboard v3.30.0](https://github.com/Zephyruso/zashboard/tree/bf4f00bb8d905f8a78f627af7cf84457c4db53c4/src) 的 assembly、store/conn-history.ts、components/overview 与 api。原生实现不加载 WebView、不读取面板存储、不提供节点切换。

- **连接**：上传、下载和活动连接数保留 60 秒曲线及两点缓冲，内存列在连接数下。速率和累计流量为十进制，内存为二进制。保留缺失样本的空白，不伪造历史。速率流和连接快照均可提供累计值。
- **网络布局**：metadata.sourceIP → rule 与 rulePayload → chains 末项 → chains 首项。空链不绘制，入口等于出口时从规则直连出口。节点按层和名称区分，相邻边按条数聚合，权重为 10 × log10(条数 + 1)。本地按四层标签过滤；点选时冻结拓扑，高亮相关路径并列出邻接流量条数，不暂停其他统计。
- **机场订阅用量**：排除 default 与 Compatible，只处理 subscriptionInfo.Total > 0。按上游约定，省略的 Upload 或 Download 计为 0，异常值或加法溢出不使用。用量为上下行之和，剩余逐个截断至非负再合计。按二进制显示容量，百分比最多两位小数，70% 警告、90% 报错色，超额仍显示真实百分比。
- **连接统计**：按 ID 比较连续快照，消失的连接用最后一次观测值记入五份分组；活动项每次重新聚合与已结束项合并，不重复累加。目标依次取 host、sniffHost、destinationIP，域名用 OkHttp 内置公共后缀表归到可注册域，含私有后缀。进程缺失时取路径末段。仅持久化分组键、计数、清理时间与偏好，不写入密钥、连接 ID、规则内容或原始响应。已结束分组超过 2000 条时保留下载量前 1500 条；变动每 30 秒和退后台时写入 noBackupFilesDir，手动清空和设置变更立即写。清理间隔为 7/30/90 天或从不。前后台间隙的短连接、关闭前最后一段流量和未保存的变化可能遗漏。
- **网络信息**：与 Web 版自动检测不同，ProxyLink 仅在用户主动确认后请求预设 HTTPS 站点。Baidu、Cloudflare、GitHub、YouTube 并发，各串行取 10 次图标，按成功样本算最小、平均、最大耗时；非节点延迟测试。公网查询默认 IPIP.net 和 IP.SB，可换 IPWhois、ipapi.is，换源只重查对应槽位。独立客户端限制超时和响应大小，禁止重定向，不传入连接数据。切页、退后台或撤销授权时取消任务，丢弃旧结果。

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
