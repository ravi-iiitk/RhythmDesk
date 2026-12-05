const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const https = require('node:https');
const os = require('node:os');
const path = require('node:path');
const Module = require('node:module');
const original = Module._load;
Module._load = function(request, parent, main) {
  if (request === 'electron') return { safeStorage: { isEncryptionAvailable: () => true, getSelectedStorageBackend: () => 'gnome_libsecret', encryptString: value => Buffer.from([...Buffer.from(value)].map(x => x ^ 0x5a)), decryptString: value => Buffer.from([...value].map(x => x ^ 0x5a)).toString() } };
  return original.call(this, request, parent, main);
};
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rhythm-host-test-'));
let host;
(async () => {
  const { RemoteHost } = require('../dist/main/main/remoteHost');
  const { signRemoteRequest } = require('../dist/main/main/remoteAuthentication');
  RemoteHost.addresses = () => ['127.0.0.1'];
  host = new RemoteHost(dir, { status: async () => ({ phase: 'sit' }), action: async () => ({ applied: true }) });
  await assert.rejects(() => host.start('0.0.0.0'), /private network/);
  await host.start('127.0.0.1');
  const offer = JSON.parse(host.invite().code);
  const request = (method, route, headers = {}, body = '') => new Promise((resolve, reject) => {
    const req = https.request({ host: offer.host, port: offer.port, method, path: route, rejectUnauthorized: false, agent: false, headers }, res => {
      assert.equal(res.socket.getPeerCertificate().fingerprint256.replace(/:/g, '').toLowerCase(), offer.fingerprint);
      let data = ''; res.on('data', chunk => { data += chunk; }); res.on('end', () => resolve({ status: res.statusCode, body: JSON.parse(data) }));
    }); req.on('error', reject); req.end(body);
  });
  const instance = (await request('GET', '/v1/challenge')).body.instance;
  const signed = (method, route, body = '') => {
    const value = { method, path: route, body, timestamp: Date.now(), instance, nonce: crypto.randomBytes(16).toString('hex') };
    return { 'x-rhythm-device': offer.deviceId, 'x-rhythm-time': String(value.timestamp), 'x-rhythm-instance': instance, 'x-rhythm-nonce': value.nonce, 'x-rhythm-signature': signRemoteRequest(Buffer.from(offer.secret, 'hex'), value) };
  };
  assert.equal((await request('GET', '/v1/status', signed('GET', '/v1/status'))).status, 401);
  assert.equal((await request('POST', '/v1/pair', signed('POST', '/v1/pair', '{}'), '{}')).status, 200);
  assert.equal(host.status().devices.length, 1);
  assert.equal((await request('GET', '/v1/status', signed('GET', '/v1/status'))).body.phase, 'sit');
  await host.revoke(offer.deviceId);
  assert.equal((await request('GET', '/v1/status', signed('GET', '/v1/status'))).status, 401);
  assert.equal(host.status().devices.length, 0);
  console.log('Remote host pairs over pinned TLS, protects status and revokes the device.');
})().catch(error => { console.error(error); process.exitCode = 1; }).finally(async () => { if (host) await host.stop(); Module._load = original; fs.rmSync(dir, { recursive: true, force: true }); });
