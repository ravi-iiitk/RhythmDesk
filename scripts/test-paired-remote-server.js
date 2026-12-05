const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const https = require('node:https');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const { PairedRemoteServer } = require('../dist/main/main/pairedRemoteServer');
const { signRemoteRequest } = require('../dist/main/main/remoteAuthentication');
const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'rhythm-pair-test-'));
let server;
(async () => {
  execFileSync('openssl', ['req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-keyout', path.join(dir, 'key.pem'), '-out', path.join(dir, 'cert.pem'), '-days', '1', '-subj', '/CN=localhost'], { stdio: 'ignore' });
  const credentials = { key: fs.readFileSync(path.join(dir, 'key.pem')), cert: fs.readFileSync(path.join(dir, 'cert.pem')) };
  let actions = 0;
  server = new PairedRemoteServer(credentials, { status: async () => ({ phase: 'sit' }), action: async (_id, data) => { actions++; return data; } });
  const secret = crypto.randomBytes(32);
  server.addDevice('phone', secret);
  const port = await server.start('127.0.0.1');
  const post = async (signed, device = 'phone') => new Promise((resolve, reject) => {
    const req = https.request({ host: '127.0.0.1', port, method: signed.method, path: signed.path, ca: credentials.cert, servername: 'localhost', agent: false, headers: { 'x-rhythm-device': device, 'x-rhythm-time': String(signed.timestamp), 'x-rhythm-instance': signed.instance, 'x-rhythm-nonce': signed.nonce, 'x-rhythm-signature': signed.signature } }, res => { res.resume(); res.on('end', () => resolve(res.statusCode)); });
    req.on('error', reject); req.end(signed.body);
  });
  const instance = await new Promise((resolve, reject) => {
    https.get({ host: '127.0.0.1', port, path: '/v1/challenge', ca: credentials.cert, servername: 'localhost', agent: false }, res => {
      let body = ''; res.on('data', chunk => { body += chunk; }); res.on('end', () => resolve(JSON.parse(body).instance));
    }).on('error', reject);
  });
  const unsigned = { instance, method: 'POST', path: '/v1/action', timestamp: Date.now(), nonce: crypto.randomBytes(16).toString('hex'), body: '{"action":"pause"}' };
  const signed = { ...unsigned, signature: signRemoteRequest(secret, unsigned) };
  assert.equal(await post(signed, 'unknown'), 401);
  assert.equal(await post({ ...signed, body: '{"action":"skip"}' }), 401);
  assert.equal(await post(signed), 200);
  assert.equal(await post(signed), 401, 'replay must be rejected');
  assert.equal(actions, 1);
  server.revokeDevice('phone');
  const next = { ...unsigned, nonce: crypto.randomBytes(16).toString('hex') };
  assert.equal(await post({ ...next, signature: signRemoteRequest(secret, next) }), 401);
  const invitationSecret = crypto.randomBytes(32);
  let accepted = 0;
  server.inviteDevice('new_phone', invitationSecret, Date.now() + 10_000, async () => { accepted++; });
  const makeRequest = (path, key) => {
    const value = { instance, method: 'POST', path, timestamp: Date.now(), nonce: crypto.randomBytes(16).toString('hex'), body: '{}' };
    return { ...value, signature: signRemoteRequest(key, value) };
  };
  assert.equal(await post(makeRequest('/v1/action', invitationSecret), 'new_phone'), 401, 'invited phone must not control the laptop before pairing');
  assert.equal(await post(makeRequest('/v1/pair', crypto.randomBytes(32)), 'new_phone'), 401, 'wrong invitation secret must fail');
  const pair = makeRequest('/v1/pair', invitationSecret);
  assert.equal(await post(pair, 'new_phone'), 200);
  assert.equal(await post(pair, 'new_phone'), 401, 'invitation must be single-use');
  assert.equal(accepted, 1);
  assert.equal(await post(makeRequest('/v1/action', invitationSecret), 'new_phone'), 200);
  server.inviteDevice('cancelled', invitationSecret, Date.now() + 10_000, async () => { throw new Error('cancelled invitation accepted'); });
  server.cancelInvitation('cancelled');
  assert.equal(await post(makeRequest('/v1/pair', invitationSecret), 'cancelled'), 401);
  console.log('Paired HTTPS server verifies authentication, tampering, replay and revocation.');
})().catch(error => { console.error(error); process.exitCode = 1; }).finally(async () => { if (server) await server.stop(); fs.rmSync(dir, { recursive: true, force: true }); });
