const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const Module = require('node:module');
const http = require('node:http');

const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'rhythmdesk-google-test-'));
const clientFile = path.join(directory, 'client.json');
fs.writeFileSync(clientFile, JSON.stringify({ installed: { client_id: 'example.apps.googleusercontent.com', client_secret: 'test-secret' } }));
let identity = 'first@example.test';
let encryptionAvailable = true;
let calendarFailure = null;
let deferBrowser = false;
let releaseBrowser;
const originalLoad = Module._load;
const realFetch = global.fetch;
Module._load = function (request, parent, isMain) {
  if (request === 'electron') return {
    app: { getPath: () => directory },
    safeStorage: {
      isEncryptionAvailable: () => encryptionAvailable,
      getSelectedStorageBackend: () => 'gnome_libsecret',
      encryptString: text => Buffer.from([...Buffer.from(text)].map(byte => byte ^ 0x5a)),
      decryptString: data => Buffer.from([...data].map(byte => byte ^ 0x5a)).toString(),
    },
    shell: { openExternal: async raw => {
      if (deferBrowser) await new Promise(resolve => { releaseBrowser = resolve; });
      const url = new URL(raw);
      assert.equal(url.searchParams.get('code_challenge_method'), 'S256');
      const callback = new URL(url.searchParams.get('redirect_uri'));
      callback.searchParams.set('state', url.searchParams.get('state'));
      callback.searchParams.set('code', 'test-code');
      await new Promise((resolve, reject) => http.get(callback, response => { response.resume(); response.on('end', resolve); }).on('error', reject));
    } },
  };
  return originalLoad.call(this, request, parent, isMain);
};

global.fetch = async (url, options) => {
  const address = String(url);
  if (address.includes('oauth2.googleapis.com/token')) {
    const form = new URLSearchParams(options.body);
    if (form.get('grant_type') === 'authorization_code') assert.ok(form.get('code_verifier'));
    return { ok: true, json: async () => ({ access_token: 'access', refresh_token: `refresh-${identity}` }) };
  }
  if (address.includes('openidconnect.googleapis.com')) return { ok: true, json: async () => ({ email: identity, email_verified: true }) };
  if (address.includes('/calendar/v3/users/me/calendarList')) return calendarFailure
    ? { ok: false, status: 403, json: async () => ({ error: { details: [{ reason: calendarFailure }] } }) }
    : { ok: true, json: async () => ({ items: [{ id: 'primary', primary: true }] }) };
  if (address.includes('/calendar/v3/')) return { ok: true, json: async () => ({ items: [{ id: identity, summary: 'Interview', start: { dateTime: '2026-12-07T09:00:00Z' }, end: { dateTime: '2026-12-07T10:00:00Z' } }, { id: 'free', transparency: 'transparent', start: { dateTime: '2026-12-07T09:00:00Z' }, end: { dateTime: '2026-12-07T10:00:00Z' } }] }) };
  throw new Error('Unexpected network request');
};

(async () => {
  const { GoogleCalendarService } = require('../dist/main/main/googleCalendar');
  const service = new GoogleCalendarService();
  await service.load();
  await service.configureClient(clientFile);
  await service.connect();
  identity = 'second@example.test';
  await service.connect();
  assert.equal(service.status().accounts.length, 2);
  assert.equal(service.windows().length, 1, 'Overlapping accounts form one window');
  const views = service.eventsByAccount(Date.parse('2026-12-07T08:00:00Z'));
  assert.equal(views.length, 2, 'Each connected account has its own events');
  assert.ok(views.every(account => account.events.length === 2 && account.events.some(event => event.title === 'Interview' && event.accessEligible) && account.events.some(event => !event.accessEligible)), 'Busy and free events are shown with their access eligibility');
  const vaultBytes = fs.readFileSync(path.join(directory, 'google-calendar-vault'));
  assert.equal(vaultBytes.includes(Buffer.from('test-secret')), false, 'Client secret is not stored in plaintext');
  const recovered = new GoogleCalendarService();
  await recovered.load();
  assert.equal(recovered.status().configured, true, 'Client remains configured after restart without choosing JSON again');
  assert.equal(recovered.status().accounts.length, 2);
  deferBrowser = true;
  const pendingConnection = recovered.connect();
  while (!releaseBrowser) await new Promise(resolve => setTimeout(resolve, 1));
  await assert.rejects(() => recovered.connect(), /already in progress/);
  releaseBrowser();
  await pendingConnection;
  deferBrowser = false;
  calendarFailure = 'SERVICE_DISABLED';
  await recovered.refresh();
  assert.match(recovered.status().accounts[0].error, /Calendar API is disabled/);
  calendarFailure = null;
  await recovered.refresh();
  assert.equal(recovered.status().accounts[0].error, null);
  await recovered.disconnect('first@example.test');
  assert.equal(recovered.status().accounts.length, 1);
  encryptionAvailable = false;
  await assert.rejects(() => recovered.configureClient(clientFile), /credential storage/);
  console.log('Google OAuth flow, encrypted storage, multi-account sync, and disconnect passed (mocked Google)');
})().catch(error => { console.error(error); process.exitCode = 1; }).finally(() => {
  global.fetch = realFetch;
  Module._load = originalLoad;
  fs.rmSync(directory, { recursive: true, force: true });
});
