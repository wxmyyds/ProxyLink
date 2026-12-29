# 架构与重构计划

## 边界

Android（普通应用） → 回环 HTTP / Bearer → Mihomo（运行时状态、订阅、TUN、升级、zashboard）

KernelSU Manager → 模块脚本或内置 WebUI → 本模块进程、文件日志和启动环境

客户端不需要知道模块目录。客户端只连接 127.0.0.1:9090；不通过系统 HTTP 代理，不跟随重定向。密钥仅在当前会话中使用。没有启动中的控制器时，应用不能替代 KernelSU 启动服务。

客户端将网络请求（Controller）、会话状态（DashboardModel）与 Compose 渲染分离。界面采用 Material 3 Expressive：手机使用 ShortNavigationBar，宽屏使用 NavigationRail，配合 HorizontalPager、连接式按钮及动态配色。页面只经 DashboardActions 提交操作。MIUIX 留到后续阶段，复用同一模型和事件处理，不新增控制器。

## 接口契约

以设备核对的 [v1.19.34 路由](https://github.com/MetaCubeX/mihomo/tree/v1.19.34/hub/route)和 [API 文档](https://wiki.metacubex.one/api/) 为准。

|功能|控制器交互|判定|
|---|---|---|
|连接与刷新|GET /version、GET /proxies|按 GLOBAL.all 中的顺序优先排列可见代理组，只有 Selector 可写，自动策略只读|
|概览|GET /traffic、GET /connections|前者按行读取速率和累计流量，后者每 5 秒只提取连接数和内存占用，不保留连接记录|
|节点信息|GET /providers/proxies|仅当 /proxies 缺少候选节点时补充类型、当前选择、最近延迟与可用性；不保存订阅地址，不触发测速|
|选择|PUT /proxies/{单个编码路径段}，JSON name|204 后重读代理组；失败不乐观改选项|
|日志|GET /logs?level=info|按行读取 type、payload，显示本机接收时间，搜索和级别过滤都在内存中进行|
|面板|POST /upgrade/ui|确认 status=ok；更新的是 external-ui，不是 KernelSU 的 webroot|
|核心|POST /upgrade|确认 status=ok 后重新查询版本；断连不代表成功，不自动重复 POST|

概览和日志只在相应页面处于前台时订阅，切页、退后台或更换控制器时取消旧请求。概览曲线只展示当前订阅期间最近约一分钟的样本，缺失指标不补零。连接统计和节点资料是辅助信息，读取失败不阻止选择。日志流无消息不判为超时；正常结束或异常中断均需用户重连。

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
