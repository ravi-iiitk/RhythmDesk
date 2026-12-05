const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const Module = require('node:module');
const original = Module._load;
let available = true;
Module._load = function (request, parent, main) {
  if (request === 'electron') return { safeStorage: { isEncryptionAvailable: () => available, getSelectedStorageBackend: () => 'gnome_libsecret', encryptString: str => Buffer.from([...Buffer.from(str)].map(x => x ^ 0x5a)), decryptString: data => Buffer.from([...data].map(x => x ^ 0x5a)).toString() } };
  return original.call(this, request, parent, main);
};
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rhythm-identity-test-'));
(async () => {
  const { loadOrCreateRemoteIdentity } = require('../dist/main/main/remoteIdentity');
  const file = path.join(dir, 'identity');
  const [first, simultaneous] = await Promise.all([loadOrCreateRemoteIdentity(file), loadOrCreateRemoteIdentity(file)]);
  assert.equal(first.fingerprint, simultaneous.fingerprint);
  const reloaded = await loadOrCreateRemoteIdentity(file);
  assert.equal(reloaded.fingerprint, first.fingerprint);
  assert.equal(fs.readFileSync(file).includes(Buffer.from('PRIVATE KEY')), false);
  assert.equal(fs.statSync(file).mode & 0o777, 0o600);
  available = false;
  await assert.rejects(() => loadOrCreateRemoteIdentity(file), /credential storage/);
  console.log('Encrypted local TLS identity persists, validates and handles concurrent initialization.');
})().catch(error => { console.error(error); process.exitCode = 1; }).finally(() => { Module._load = original; fs.rmSync(dir, { recursive: true, force: true }); });
