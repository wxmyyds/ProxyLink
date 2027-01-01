// GitHub Actions only. No shell bridge or device data: emulate command completions in memory.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';

const elements = new Map();
function getElementById(id) {
  if (!elements.has(id)) elements.set(id, {});
  return elements.get(id);
}
let running = true, rejectAction = '', poll;
const calls = [];
const window = { ksu: {
  moduleInfo: () => JSON.stringify({ moduleDir: '/data/adb/modules/proxylink' }),
  exec(shell, options, callback) {
    const action = shell.split(' ').at(-1);
    calls.push(action);
    if (action === rejectAction) return window[callback](1, '', '模拟失败');
    if (action === 'start' || action === 'stop') running = action === 'start';
    const status = running ? '运行中 · PID 123' : '已停止';
    window[callback](0, action === 'status' ? status : 'fixture', '');
  },
} };
runInNewContext(readFileSync('module/webroot/app.js', 'utf8'), {
  window, document: { documentElement: { style: {} }, getElementById }, localStorage: {},
  setTimeout, clearTimeout, setInterval(fn) { poll = fn; },
});
const tick = () => new Promise(resolve => setImmediate(resolve));
await tick();
const service = getElementById('toggle');
assert.equal(service.textContent, '停止服务');
running = false; // The process exited after the last poll.
await service.onclick();
assert.equal(running, false);
assert.equal(service.textContent, '启动服务');
running = true; // The action button started the service outside WebUI.
await service.onclick();
assert.equal(running, true);
rejectAction = 'stop';
await service.onclick();
assert.equal(service.textContent, '停止服务');
assert.equal(getElementById('error').textContent, '模拟失败');
rejectAction = 'status';
poll();
await tick();
assert.equal(service.disabled, true);
rejectAction = '';
poll();
await tick();
assert.equal(service.disabled, false);
assert.equal(getElementById('error').textContent, '');
assert.deepEqual(calls.filter(action => ['toggle', 'start', 'stop'].includes(action)), ['stop', 'start', 'stop']);
