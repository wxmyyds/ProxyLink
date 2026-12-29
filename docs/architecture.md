# 架构与重构计划

## 边界

Android（普通应用） → 回环 HTTP / Bearer → Mihomo（运行时状态、订阅、TUN、升级、zashboard）

KernelSU Manager → 模块脚本或内置 WebUI → 本模块进程、文件日志和启动环境

客户端不需要知道模块目录。客户端只连接 127.0.0.1:9090；不通过系统 HTTP 代理，不跟随重定向。密钥仅在当前会话中使用。没有启动中的控制器时，应用不能替代 KernelSU 启动服务。

客户端将网络请求（Controller）、会话状态（DashboardModel）与 Compose 渲染分离。首版用 Material 3 Expressive 的主题、连接式按钮和加载指示器。MIUIX 留到后续阶段，复用同一模型和事件处理，不新增控制器。

## 接口契约

以设备核对的 [v1.19.34 路由](https://github.com/MetaCubeX/mihomo/tree/v1.19.34/hub/route)和 [API 文档](https://wiki.metacubex.one/api/) 为准。

|功能|控制器交互|判定|
|---|---|---|
|连接与刷新|GET /version、GET /proxies|读取版本及可见 Selector 的 all、now，不硬编码组名，不修改自动组|
|选择|PUT /proxies/{单个编码路径段}，JSON name|204 后重读代理组；失败不乐观改选项|
|日志|GET /logs?level=info|按行读取 type、payload，仅前台订阅，不写文件|
|面板|POST /upgrade/ui|确认 status=ok；更新的是 external-ui，不是 KernelSU 的 webroot|
|核心|POST /upgrade|确认 status=ok 后重新查询版本；断连不代表成功，不自动重复 POST|

## 模块生命周期

按 [KernelSU 模块指南](https://kernelsu.org/zh_CN/guide/module.html) 和 [WebUI 指南](https://kernelsu.org/zh_CN/guide/module-webui.html) 使用普通 ZIP、默认解压、customize.sh、late_start 服务、action 和卸载入口。只面向 KernelSU ARM64，不挂载 system、不热安装、不改 SELinux 策略。管理器负责 WebUI 权限和上下文。

- 安装只准备模块目录，运行数据位于 /data/adb/proxylink。首次准备配置时使用独立随机密钥；用户提供订阅前不接管流量。已有配置、在线升级过的核心均不覆盖。Geo 和面板沿用核心的下载机制，首次使用需要网络。
- 所有启停入口共用一把文件锁。PID 文件仅是线索，必须核对 /proc 的可执行文件和参数；不按名称批量杀进程。启动前检查服务冲突、配置、TUN 和核心校验结果。进程存在不等于控制器就绪。
- 卸载仅停止本实例并保留运行目录，方便回退。不要通过卸载其他服务来切换。

## 交付顺序

1. 核对控制器行为和上游 Android ARM64 发布件摘要。
2. 先实现可独立连接现有控制器的客户端、独立模块生命周期和 CI 制品。用模拟控制器和隔离目录验证写请求及异常路径。
3. 用户确认后再做测试机安装、真实切换、更新重启和回退验证；验证通过前不做自动迁移。未来 Root 配置编辑单独设计授权、校验和回滚，本阶段没有该入口。
