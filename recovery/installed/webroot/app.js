(function () {
  "use strict";

  var DATA_DIR = "/data/adb/mihomo";
  var LOG_FILE = DATA_DIR + "/mihomo.log";
  var PID_FILE = DATA_DIR + "/mihomo.pid";
  var CONFIG_FILE = DATA_DIR + "/config.yaml";
  var COMMAND_TIMEOUT_MS = 10000;
  var COMMAND_ACTION_TIMEOUT_MS = 60000;
  var commandId = 0;
  var statusInFlight = false;
  var logInFlight = false;
  var autoRefresh = true;
  var snackbarTimer = null;
  var state = {
    moduleDir: "",
    running: false,
    coreVersion: "-",
    coreVersionLoaded: false,
    logLevel: "",
  };

  var elements = {
    headerStatus: document.getElementById("header-status"),
    headerStatusText: document.getElementById("header-status-text"),
    stateValue: document.getElementById("state-value"),
    pidValue: document.getElementById("pid-value"),
    coreVersionValue: document.getElementById("core-version-value"),
    headerModuleVersion: document.getElementById("header-module-version"),
    logLevelValue: document.getElementById("log-level-value"),
    updatedAtValue: document.getElementById("updated-at-value"),
    serviceAction: document.getElementById("service-action"),
    clearLog: document.getElementById("clear-log"),
    logOutput: document.getElementById("log-output"),
    logHint: document.getElementById("log-hint"),
    logRefresh: document.getElementById("log-refresh"),
    logPause: document.getElementById("log-pause"),
    logBottom: document.getElementById("log-bottom"),
    themeToggle: document.getElementById("theme-toggle"),
    snackbar: document.getElementById("snackbar"),
  };

  function hasBridge() {
    return Boolean(window.ksu && typeof window.ksu.exec === "function");
  }

  function shellQuote(value) {
    return "'" + String(value).replace(/'/g, "'\\''") + "'";
  }

  function execShell(command, timeoutMs) {
    return new Promise(function (resolve, reject) {
      var callbackName = "mihomoWebUiCommand" + (++commandId);
      var timeoutId = window.setTimeout(function () {
        delete window[callbackName];
        reject(new Error("命令执行超时"));
      }, timeoutMs || COMMAND_TIMEOUT_MS);
      window[callbackName] = function (exitCode, stdout, stderr) {
        window.clearTimeout(timeoutId);
        delete window[callbackName];
        resolve({
          exitCode: Number(exitCode),
          stdout: stdout || "",
          stderr: stderr || "",
        });
      };

      try {
        window.ksu.exec(command, callbackName);
      } catch (error) {
        window.clearTimeout(timeoutId);
        delete window[callbackName];
        reject(error);
      }
    });
  }

  function showSnackbar(message, isError) {
    window.clearTimeout(snackbarTimer);
    elements.snackbar.textContent = message;
    elements.snackbar.classList.toggle("error", Boolean(isError));
    elements.snackbar.classList.add("visible");
    snackbarTimer = window.setTimeout(function () {
      elements.snackbar.classList.remove("visible");
    }, 3600);

    if (hasBridge() && typeof window.ksu.toast === "function") {
      window.ksu.toast(message);
    }
  }

  function setStatus(running, pid, coreVersion) {
    var status = running ? "running" : "stopped";
    var statusText = running ? "运行中" : "已停止";
    state.running = running;
    elements.headerStatus.dataset.status = status;
    elements.headerStatusText.textContent = statusText;
    elements.stateValue.dataset.status = status;
    elements.stateValue.textContent = statusText;
    elements.pidValue.textContent = pid || "-";
    elements.coreVersionValue.textContent = coreVersion || "-";
    elements.serviceAction.disabled = false;
    elements.clearLog.disabled = false;
    elements.serviceAction.dataset.action = running ? "stop" : "start";
    elements.serviceAction.textContent = running ? "停止 mihomo" : "启动 mihomo";
  }

  function setUnknownStatus() {
    state.running = false;
    elements.headerStatus.dataset.status = "unknown";
    elements.headerStatusText.textContent = "状态未知";
    elements.stateValue.dataset.status = "unknown";
    elements.stateValue.textContent = "状态未知";
    elements.pidValue.textContent = "-";
    elements.coreVersionValue.textContent = "-";
    elements.serviceAction.disabled = true;
    elements.clearLog.disabled = true;
    elements.serviceAction.dataset.action = "unknown";
    elements.serviceAction.textContent = "状态未知";
  }

  function parseProperties(output) {
    return output.split("\n").reduce(function (properties, line) {
      var separator = line.indexOf("=");
      if (separator > 0) {
        properties[line.slice(0, separator)] = line.slice(separator + 1);
      }
      return properties;
    }, {});
  }

  function compactCoreVersion(value) {
    var match = String(value || "").match(/v?\d+\.\d+\.\d+(?:-[A-Za-z0-9.-]+)?/);
    return match ? match[0] : (value || "-");
  }

  async function loadCoreVersion() {
    if (!hasBridge() || state.coreVersionLoaded) {
      return;
    }

    try {
      var result = await execShell(shellQuote(DATA_DIR + "/bin/mihomo") + " -v 2>/dev/null | head -n 1");
      if (result.exitCode === 0) {
        state.coreVersion = compactCoreVersion(result.stdout.trim());
        elements.coreVersionValue.textContent = state.coreVersion;
      }
    } catch (error) {
      // Version is supplementary; status remains usable when it cannot be read.
    } finally {
      state.coreVersionLoaded = true;
    }
  }

  async function refreshStatus() {
    if (!hasBridge() || statusInFlight) {
      return;
    }

    statusInFlight = true;
    try {
      var command = [
        "PID=$(cat " + shellQuote(PID_FILE) + " 2>/dev/null)",
        "if [ -z \"$PID\" ]; then",
        "  for CANDIDATE in $(pgrep -f " + shellQuote(DATA_DIR + "/bin/mihomo -d " + DATA_DIR) + " 2>/dev/null); do",
        "    CANDIDATE_CMDLINE=$(tr '\\0' ' ' < \"/proc/$CANDIDATE/cmdline\" 2>/dev/null)",
        "    case \"$CANDIDATE_CMDLINE\" in",
        "      " + shellQuote(DATA_DIR + "/bin/mihomo -d " + DATA_DIR) + "|" + shellQuote(DATA_DIR + "/bin/mihomo -d " + DATA_DIR + " ") + "*) PID=$CANDIDATE; break ;;",
        "    esac",
        "  done",
        "fi",
        "CMDLINE=",
        "if [ -n \"$PID\" ] && [ -r \"/proc/$PID/cmdline\" ]; then",
        "  CMDLINE=$(tr '\\0' ' ' < \"/proc/$PID/cmdline\" 2>/dev/null)",
        "fi",
        "case \"$CMDLINE\" in",
        "  " + shellQuote(DATA_DIR + "/bin/mihomo -d " + DATA_DIR) + "|" + shellQuote(DATA_DIR + "/bin/mihomo -d " + DATA_DIR + " ") + "*) printf 'running=1\\npid=%s\\n' \"$PID\" ;;",
        "  *) printf 'running=0\\npid=\\n' ;;",
        "esac",
        "LOG_LEVEL=$(sed -n 's/^log-level:[[:space:]]*//p' " + shellQuote(CONFIG_FILE) + " | sed 's/[[:space:]]*#.*$//' | sed 's/^[[:space:]]*//; s/[[:space:]]*$//') || exit $?",
        "printf 'log_level=%s\\n' \"$LOG_LEVEL\"",
      ].join("\n");
      var result = await execShell(command);
      if (result.exitCode !== 0) {
        throw new Error(result.stderr || "status command failed");
      }
      var properties = parseProperties(result.stdout);
      var running = properties.running === "1";

      state.logLevel = properties.log_level || "未设置";
      setStatus(running, properties.pid, state.coreVersion);
      elements.logLevelValue.textContent = state.logLevel;
      elements.updatedAtValue.textContent = new Date().toLocaleTimeString();
    } catch (error) {
      setUnknownStatus();
      showSnackbar("无法读取 mihomo 状态", true);
    } finally {
      statusInFlight = false;
    }
  }

  function updateLogHint(logText) {
    var isEmpty = !logText.trim();
    elements.logHint.hidden = !isEmpty;
    if (isEmpty) {
      elements.logHint.textContent = state.logLevel === "error"
        ? "当前日志级别为 error，正常运行时可能没有日志输出。"
        : "尚未生成运行日志。";
    }
  }

  async function refreshLog() {
    if (!hasBridge() || logInFlight) {
      return;
    }

    logInFlight = true;
    try {
      var result = await execShell("if [ -f " + shellQuote(LOG_FILE) + " ]; then tail -n 100 " + shellQuote(LOG_FILE) + "; fi");
      if (result.exitCode !== 0) {
        throw new Error(result.stderr || "tail failed");
      }
      elements.logOutput.textContent = result.stdout || "";
      updateLogHint(result.stdout || "");
    } catch (error) {
      elements.logOutput.textContent = "无法读取日志。";
      elements.logHint.hidden = false;
      elements.logHint.textContent = "请检查 /data/adb/mihomo/mihomo.log 是否可读。";
    } finally {
      logInFlight = false;
    }
  }

  async function toggleService() {
    if (!hasBridge() || !state.moduleDir) {
      return;
    }

    elements.serviceAction.disabled = true;
    elements.clearLog.disabled = true;
    elements.serviceAction.textContent = state.running ? "正在停止" : "正在启动";
    try {
      var result = await execShell("sh " + shellQuote(state.moduleDir + "/action.sh"), COMMAND_ACTION_TIMEOUT_MS);
      if (result.exitCode !== 0) {
        throw new Error(result.stderr || result.stdout || "action failed");
      }
      showSnackbar(state.running ? "mihomo 已停止" : "mihomo 已启动", false);
    } catch (error) {
      showSnackbar("操作失败：" + String(error.message || error).trim(), true);
    } finally {
      await refreshStatus();
      await refreshLog();
    }
  }

  async function clearLog() {
    if (!hasBridge()) {
      return;
    }

    elements.serviceAction.disabled = true;
    elements.clearLog.disabled = true;
    try {
      var result = await execShell(": > " + shellQuote(LOG_FILE));
      if (result.exitCode !== 0) {
        throw new Error(result.stderr || "log clear failed");
      }
      showSnackbar("运行日志已清空", false);
      await refreshLog();
    } catch (error) {
      showSnackbar("清空日志失败：" + String(error.message || error).trim(), true);
    } finally {
      await refreshStatus();
    }
  }

  function scrollLogToBottom() {
    elements.logOutput.scrollTop = elements.logOutput.scrollHeight;
  }

  function toggleAutoRefresh() {
    autoRefresh = !autoRefresh;
    elements.logPause.innerHTML = autoRefresh
      ? '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M8 5v14M16 5v14"/></svg>'
      : '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="m8 5 11 7-11 7Z"/></svg>';
    elements.logPause.setAttribute("aria-label", autoRefresh ? "暂停自动刷新" : "继续自动刷新");
    elements.logPause.title = autoRefresh ? "暂停自动刷新" : "继续自动刷新";
    showSnackbar(autoRefresh ? "已开启自动刷新" : "已暂停自动刷新", false);
  }

  function applyTheme(theme) {
    if (theme === "light" || theme === "dark") {
      document.documentElement.dataset.theme = theme;
    } else {
      delete document.documentElement.dataset.theme;
    }
    var activeTheme = document.documentElement.dataset.theme || (window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light");
    elements.themeToggle.dataset.theme = activeTheme;
    elements.themeToggle.setAttribute("aria-checked", activeTheme === "dark" ? "true" : "false");
  }

  function toggleTheme() {
    var currentTheme = document.documentElement.dataset.theme || (window.matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light");
    var nextTheme = currentTheme === "dark" ? "light" : "dark";
    window.localStorage.setItem("mihomo-webui-theme", nextTheme);
    applyTheme(nextTheme);
  }

  async function initialize() {
    applyTheme(window.localStorage.getItem("mihomo-webui-theme"));
    elements.themeToggle.addEventListener("click", toggleTheme);
    elements.logRefresh.addEventListener("click", refreshLog);
    elements.logPause.addEventListener("click", toggleAutoRefresh);
    elements.logBottom.addEventListener("click", scrollLogToBottom);
    elements.clearLog.addEventListener("click", clearLog);
    elements.serviceAction.addEventListener("click", toggleService);

    if (!hasBridge()) {
      elements.headerStatusText.textContent = "不可用";
      elements.headerStatus.dataset.status = "stopped";
      elements.stateValue.dataset.status = "stopped";
      elements.stateValue.textContent = "不可用";
      elements.logOutput.textContent = "无法访问 KernelSU root bridge。";
      return;
    }

    try {
      var moduleInfo = JSON.parse(window.ksu.moduleInfo());
      state.moduleDir = moduleInfo.moduleDir || "";
      elements.headerModuleVersion.textContent = "Module " + (moduleInfo.version || "-");
      if (!state.moduleDir) {
        throw new Error("moduleDir missing");
      }
    } catch (error) {
      elements.logOutput.textContent = "无法读取当前模块信息。";
      return;
    }

    await loadCoreVersion();
    await refreshStatus();
    await refreshLog();
    window.setInterval(function () {
      if (autoRefresh && document.visibilityState === "visible") {
        refreshStatus();
        refreshLog();
      }
    }, 5000);
    document.addEventListener("visibilitychange", function () {
      if (document.visibilityState === "visible" && autoRefresh) {
        refreshStatus();
        refreshLog();
      }
    });
  }

  initialize();
}());
