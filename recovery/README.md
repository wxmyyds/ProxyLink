# Mihomo for Android · 安装快照

来源为 KernelSU 下的 `/data/adb/modules/mihomo-for-android`（v1.0.1 / 101，作者字段 mihomo-mod）。只读采集；没有执行模块脚本或测试运行中的配置。**不要在设备上运行此目录的脚本，尤其是卸载脚本。**

## 文件与证据

- [installed/](installed/)：模块目录全部 9 个普通文件，逐文件对照[设备 SHA-256](installed.sha256)。根目录及 webroot 为 0755，4 个脚本为 0755，其他文件为 0644。配置是带 example.com 占位订阅的模块模板，不是正在使用的配置。没有发现安装器、原构建工程、签名、CI 或 Android 客户端。
- 运行目录独立于安装目录。设备上另有两个核心、31 个 zashboard 资源和 3 个 Geo 文件（GeoSite.dat、geoip.metadb、ASN.mmdb）；[清单](runtime.sha256)中的 36 项均逐文件校验，副本仅在本地 runtime/，二进制副本已移除执行位。配置、订阅缓存、cache.db、日志及 PID 不纳入快照。没有面板源码映射文件，不从资源文件名推定版本。
- 两个核心都是 stripped Android arm64 ELF，解释器为 /system/bin/linker64，ELF 标注 Android 34、NDK r29-beta1。嵌入 Go 构建信息见 [active](buildinfo/active.txt) 和 [backup](buildinfo/backup.txt)，含模块依赖、with_gvisor、trimpath、CGO_ENABLED=1、GOARM64=v8.0、vcs.modified=true。这里的 revision 是上游核心的，不是模块仓库的提交。

|运行目录相对路径|核心版本与依据|Go|上游提交|
|---|---|---|---|
|bin/mihomo|v1.19.34，GET /version、运行进程 exe 与上游 Android ARM64 v8 发布件解压后摘要三者核对|1.26.11|[0455d0d](https://github.com/MetaCubeX/mihomo/commit/0455d0d28c4526937380505153e65a843d8612e8)|
|bin/meta-backup/mihomo|v1.19.33，二进制字符串与 tag 提交核对，未运行|1.26.10|[3f27ef3](https://github.com/MetaCubeX/mihomo/commit/3f27ef39f8c96bbfbc8b0b9bb10f5c9ef60149d8)|

## 现场调用链

1. service.sh 在启动阶段检查 disable；action.sh 按运行状态切换。二者加载 start-mihomo.sh，共用目录锁、PID 文件与 /proc 命令行匹配，并用 pgrep 兜底。状态描述尝试用 ksud/apd 覆盖。
2. 启动只在配置缺失时复制模板，检查 TUN 和执行位，超过 5 MiB 时保留上一份日志，运行核心 -t 校验。BusyBox setuidgid 切换到 root:net_raw 后执行 bin/mihomo -d /data/adb/mihomo；脚本有无 BusyBox 时的分支。现场进程 UID 0、GID 3004，PID 文件、cmdline、exe 一致，工作目录为模块目录。mihomo 接口 UP，MTU 1400。路由由核心 TUN 管理，未见另写防火墙的脚本。
3. 模板使用 rule、mixed TUN、fake-ip DNS、嗅探、1 个订阅提供者、31 个组和 23 条规则；选择与 fake-ip 持久化。实际配置与模板不同，不能覆盖。脚本预警的 Geo 文件名和实际文件名不一致，预警不能替代核心校验。
4. KernelSU webroot 通过 window.ksu 读取模块信息和执行命令；每 5 秒刷新状态与日志末 100 行，支持暂停、清空、主题及 action.sh。核心的 /ui/ 是独立的 zashboard，不是这个 WebUI。回环控制器只读核对了 /version、/configs、/proxies、/logs 和 /ui/；日志为逐行 type/payload。未调用切换、重启或升级接口。
5. 停止时先 TERM，等待后检查身份并按需 KILL。**旧 uninstall.sh 会递归删除整个 /data/adb/mihomo，即使停止失败也会继续**。切换项目时不要用卸载来代替禁用。

恢复范围止于安装文件、资源、构建元数据和可观察行为。安装前的目录历史、安装时下载或内置了哪些资源以及原始构建步骤无法从这些文件确定。
