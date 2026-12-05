// Exercise the generated monitor against real, isolated processes. No systemd
// services or user settings are touched.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn } = require('node:child_process');
const { buildFocusGuardianScript } = require('../dist/main/main/focusGuardian');
const root = fs.mkdtempSync(path.join(os.tmpdir(), 'rhythmdesk-guardian-'));
const name = `guard'${process.pid}`.slice(0, 15);
const executable = path.join(root, name);
const launches = path.join(root, 'launches');
const script = path.join(root, 'monitor.sh');
const delay = ms => new Promise(resolve => setTimeout(resolve, ms));
const pids = () => fs.existsSync(launches)
  ? fs.readFileSync(launches, 'utf8').trim().split('\n').map(Number) : [];
async function waitFor(count) {
  for (let i = 0; i < 60; i++) {
    if (pids().length >= count) return;
    await delay(100);
  }
  throw new Error(`Expected ${count} launches, got ${pids().length}`);
}
fs.writeFileSync(executable, `#!/usr/bin/python3
import ctypes, os, time
ctypes.CDLL(None).prctl(15, ${JSON.stringify(name)}.encode(), 0, 0, 0)
with open(${JSON.stringify(launches)}, 'a') as log:
    log.write(str(os.getpid()) + '\\n')
time.sleep(60)
`, { mode: 0o700 });
fs.writeFileSync(script, buildFocusGuardianScript(executable));
let monitor;
const original = spawn(executable, [], { stdio: 'ignore' });
(async () => {
  try {
    await waitFor(1);
    monitor = spawn('/bin/sh', [script], { stdio: 'ignore' });
    await delay(2300);
    assert.equal(pids().length, 1, 'Monitor must not launch a duplicate desktop instance');
    original.kill('SIGKILL');
    await waitFor(2);
    const replacement = pids()[1];
    process.kill(replacement, 0);
    monitor.kill('SIGTERM');
    await new Promise(resolve => monitor.once('exit', resolve));
    process.kill(replacement, 0); // Focus expiry stops monitoring, not the app.
    await delay(2300);
    assert.equal(pids().length, 2, 'Stopped monitor cannot restart the application');
    console.log('Guardian regression passed: no duplicates, replacement after kill, clean monitor shutdown.');
  } finally {
    if (monitor) monitor.kill('SIGKILL');
    original.kill('SIGKILL');
    for (const pid of pids()) { try { process.kill(pid, 'SIGKILL'); } catch {} }
    fs.rmSync(root, { recursive: true, force: true });
  }
})().catch(error => { console.error(error); process.exitCode = 1; });
