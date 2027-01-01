"use strict";
const byId = id => document.getElementById(id);
let info;
try {
  info = window.ksu && JSON.parse(window.ksu.moduleInfo());
} catch {
  // The bridge may not be available outside a supported manager.
}
let sequence = 0, busy = false, paused = false, coreVersion = "";

function command(action) {
  return new Promise((resolve, reject) => {
    if (!info || info.moduleDir !== "/data/adb/modules/proxylink") {
      reject(new Error("请从 KernelSU 管理器打开本页面"));
      return;
    }
    const callback = "proxyLinkCallback" + (++sequence);
    const timer = setTimeout(() => {
      delete window[callback];
      reject(new Error("命令超时，请刷新确认状态"));
    }, action === "start" ? 300000 : 90000);
    window[callback] = (code, stdout, stderr) => {
      clearTimeout(timer);
      delete window[callback];
      if (Number(code) === 0) resolve(stdout.trim());
      else reject(new Error(stderr || "模块操作失败"));
    };
    // Only internal action constants enter this command, never log or HTML content.
    const shell = "/data/adb/ksu/bin/busybox sh -o standalone " + info.moduleDir + "/control.sh " + action;
    try {
      window.ksu.exec(shell, "{}", callback);
    } catch (error) {
      clearTimeout(timer);
      delete window[callback];
      reject(error);
    }
  });
}

async function refresh(action) {
  if (busy) return;
  busy = true;
  const service = byId("toggle");
  const changing = action === "start" || action === "stop";
  service.disabled = byId("clear").disabled = true;
  service.onclick = null;
  let failure = "";
  if (action) {
    byId("error").textContent = "";
    if (changing) service.textContent = "正在处理…";
    try {
      await command(action);
    } catch (error) {
      failure = error.message;
    }
  }
  try {
    // Even an unsuccessful write may have changed the state. Only read back, never retry it.
    const state = await command("status");
    const running = state.startsWith("运行中");
    if (!running && !state.startsWith("已停止")) throw new Error("服务状态未知，请刷新");
    service.textContent = running ? "停止服务" : "启动服务";
    service.onclick = () => refresh(running ? "stop" : "start");
    byId("status").textContent = state;
    if (!coreVersion || changing) coreVersion = await command("version");
    byId("status").textContent = [state, coreVersion].filter(Boolean).join("\n");
    byId("logs").textContent = await command("logs") || "暂无日志";
    byId("error").textContent = failure;
  } catch (error) {
    if (!service.onclick) {
      service.textContent = "启动 / 停止";
      byId("status").textContent = "服务状态未知";
    }
    byId("error").textContent = [failure, error.message].filter(Boolean).join("\n");
  } finally {
    busy = false;
    service.disabled = !service.onclick;
    byId("clear").disabled = !info;
  }
}

const root = document.documentElement;
root.style.colorScheme = localStorage.theme || "light dark";
byId("theme").onclick = () => {
  const dark = root.style.colorScheme === "dark" ||
    (root.style.colorScheme === "light dark" && matchMedia("(prefers-color-scheme: dark)").matches);
  root.style.colorScheme = localStorage.theme = dark ? "light" : "dark";
};
byId("version").textContent = info ? info.version : "";
byId("refresh").onclick = () => refresh();
byId("pause").onclick = () => {
  paused = !paused;
  byId("pause").textContent = paused ? "继续" : "暂停";
  if (!paused) refresh();
};
byId("bottom").onclick = () => { byId("logs").scrollTop = byId("logs").scrollHeight; };
byId("clear").onclick = () => { if (confirm("清空服务日志？")) refresh("clear"); };
refresh();
setInterval(() => { if (!paused && !document.hidden) refresh(); }, 5000);
