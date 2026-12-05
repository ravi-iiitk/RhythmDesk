import { app, safeStorage, shell } from 'electron';
import { createHash, randomBytes } from 'crypto';
import { createServer, Server } from 'http';
import { promises as fs } from 'fs';
import path from 'path';
import { CalendarAccessEvent, CalendarAccessWindow, CalendarEventView, calendarAccessWindows } from '../shared/calendarAccess';

interface Client { client_id: string; client_secret: string }
interface Account { email: string; refreshToken: string }
interface Vault { client: Client; accounts: Account[] }
export interface CalendarAccountStatus { email: string; error: string | null; lastSyncedAt: number | null }

const AUTH_URL = 'https://accounts.google.com/o/oauth2/v2/auth';
const TOKEN_URL = 'https://oauth2.googleapis.com/token';
const CALENDAR_URL = 'https://www.googleapis.com/calendar/v3';
const SCOPES = ['openid', 'email', 'https://www.googleapis.com/auth/calendar.readonly'];

async function calendarError(response: Response, operation: string): Promise<Error> {
  try {
    const body = await response.json() as { error?: { status?: string; errors?: { reason?: string }[]; details?: { reason?: string }[] } };
    const reasons = [body.error?.status, ...(body.error?.errors ?? []).map(item => item.reason), ...(body.error?.details ?? []).map(item => item.reason)];
    if (reasons.some(reason => reason === 'SERVICE_DISABLED' || reason === 'accessNotConfigured')) return new Error('Google Calendar API is disabled for this OAuth project. Enable it in Google Cloud, then select Sync now.');
    if (reasons.some(reason => reason === 'insufficientPermissions' || reason === 'ACCESS_TOKEN_SCOPE_INSUFFICIENT')) return new Error('Google Calendar permission was not granted. Reconnect this account and allow Calendar access.');
    if (reasons.some(reason => reason === 'rateLimitExceeded' || reason === 'userRateLimitExceeded' || reason === 'quotaExceeded')) return new Error('Google Calendar rate limit reached. Try syncing again later.');
  } catch { /* Some server errors do not contain JSON. */ }
  return new Error(`${operation} failed (${response.status}). Check the Calendar API and account permissions in Google Cloud.`);
}

/** All tokens and the desktop client are stored using the OS credential backend. */
export class GoogleCalendarService {
  private vault: Vault | null = null;
  private accounts = new Map<string, { events: CalendarAccessEvent[]; error: string | null; lastSyncedAt: number | null }>();
  private syncing: Promise<void> | null = null;
  private connecting = false;

  private get vaultPath(): string { return path.join(app.getPath('userData'), 'google-calendar-vault'); }

  async load(): Promise<void> {
    try {
      const data = await fs.readFile(this.vaultPath);
      if (!safeStorage.isEncryptionAvailable()) throw new Error('System credential storage is unavailable.');
      this.vault = JSON.parse(safeStorage.decryptString(data)) as Vault;
      for (const account of this.vault.accounts) this.accounts.set(account.email, { events: [], error: null, lastSyncedAt: null });
    } catch (error) {
      if ((error as NodeJS.ErrnoException).code !== 'ENOENT') throw error;
    }
  }

  private async save(): Promise<void> {
    if (!safeStorage.isEncryptionAvailable() || (process.platform === 'linux' && safeStorage.getSelectedStorageBackend() === 'basic_text')) throw new Error('System credential storage is unavailable; Google accounts cannot be saved safely.');
    const data = safeStorage.encryptString(JSON.stringify(this.vault));
    const temp = `${this.vaultPath}.tmp`;
    await fs.writeFile(temp, data, { mode: 0o600 });
    await fs.rename(temp, this.vaultPath);
  }

  async configureClient(file: string): Promise<void> {
    const parsed = JSON.parse(await fs.readFile(file, 'utf8')) as { installed?: Partial<Client> };
    if (!parsed.installed?.client_id || !parsed.installed.client_secret) throw new Error('Choose a Google Desktop OAuth client JSON file.');
    if (this.vault?.client.client_id !== parsed.installed.client_id && this.vault?.accounts.length) throw new Error('Disconnect existing accounts before changing the OAuth client.');
    const previous = this.vault;
    this.vault = { client: { client_id: parsed.installed.client_id, client_secret: parsed.installed.client_secret }, accounts: this.vault?.accounts ?? [] };
    try { await this.save(); } catch (error) { this.vault = previous; throw error; }
  }

  status(): { configured: boolean; accounts: CalendarAccountStatus[] } {
    return { configured: !!this.vault, accounts: [...this.accounts].map(([email, state]) => ({ email, error: state.error, lastSyncedAt: state.lastSyncedAt })) };
  }

  eventsByAccount(now = Date.now()): { email: string; events: CalendarEventView[] }[] {
    return [...this.accounts].map(([email, state]) => ({
      email,
      events: state.events.flatMap(event => {
        const window = calendarAccessWindows([event], 'busy')[0];
        const allDay = !!event.start?.date && !!event.end?.date;
        const start = window?.start ?? Date.parse(event.start?.dateTime ?? event.start?.date ?? '');
        const end = window?.end ?? Date.parse(event.end?.dateTime ?? event.end?.date ?? '');
        return Number.isFinite(start) && Number.isFinite(end) && end > start && end > now
          ? [{ id: event.id, title: event.summary?.trim() || 'Untitled event', start, end, accessEligible: !!window, allDay }] : [];
      }).sort((a, b) => a.start - b.start),
    }));
  }

  private async token(body: Record<string, string>): Promise<Record<string, string | number>> {
    const response = await fetch(TOKEN_URL, { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams(body), signal: AbortSignal.timeout(15000) });
    if (!response.ok) throw new Error(`Google authorization failed (${response.status}). Reconnect the account if needed.`);
    return await response.json() as Record<string, string | number>;
  }

  async connect(): Promise<void> {
    if (!this.vault) throw new Error('Choose a Desktop OAuth client first.');
    if (!safeStorage.isEncryptionAvailable() || (process.platform === 'linux' && safeStorage.getSelectedStorageBackend() === 'basic_text')) throw new Error('System credential storage is unavailable.');
    if (this.connecting) throw new Error('Google sign-in is already in progress. Complete it in your browser.');
    this.connecting = true;
    const client = this.vault.client;
    const verifier = randomBytes(48).toString('base64url');
    const challenge = createHash('sha256').update(verifier).digest('base64url');
    const state = randomBytes(32).toString('base64url');
    let server: Server | null = null;
    let timeout: NodeJS.Timeout | undefined;
    const codePromise = new Promise<string>((resolve, reject) => {
      server = createServer((req, res) => {
        const url = new URL(req.url ?? '/', 'http://127.0.0.1');
        if (url.pathname !== '/oauth/callback' || url.searchParams.get('state') !== state) { res.writeHead(400); res.end('Invalid authorization response.'); return; }
        const code = url.searchParams.get('code');
        res.writeHead(code ? 200 : 400, { 'Content-Type': 'text/plain; charset=utf-8' });
        res.end(code ? 'You can close this tab and return to RhythmDesk.' : 'Authorization was cancelled. You can close this tab.');
        if (code) resolve(code); else reject(new Error('Google authorization was cancelled.'));
      });
      server.on('error', reject);
      timeout = setTimeout(() => reject(new Error('Google sign-in expired. Return to Settings and connect again.')), 15 * 60 * 1000);
    });
    // A bind failure can reject before the authorization promise is awaited.
    void codePromise.catch(() => {});
    try {
      await new Promise<void>((resolve, reject) => { server!.once('error', reject); server!.listen(0, '127.0.0.1', resolve); });
      const address = server!.address();
      if (!address || typeof address === 'string') throw new Error('Could not open the sign-in callback.');
      const redirectUri = `http://127.0.0.1:${address.port}/oauth/callback`;
      const params = new URLSearchParams({ client_id: client.client_id, redirect_uri: redirectUri, response_type: 'code', scope: SCOPES.join(' '), access_type: 'offline', prompt: 'consent select_account', state, code_challenge: challenge, code_challenge_method: 'S256' });
      await shell.openExternal(`${AUTH_URL}?${params}`);
      const code = await codePromise;
      const token = await this.token({ code, client_id: client.client_id, client_secret: client.client_secret, redirect_uri: redirectUri, grant_type: 'authorization_code', code_verifier: verifier });
      if (typeof token.access_token !== 'string') throw new Error('Google did not return an access token.');
      const profile = await fetch('https://openidconnect.googleapis.com/v1/userinfo', { headers: { Authorization: `Bearer ${token.access_token}` }, signal: AbortSignal.timeout(15000) });
      if (!profile.ok) throw new Error('Could not identify the Google account.');
      const identity = await profile.json() as { email?: string; email_verified?: boolean };
      if (!identity.email || !identity.email_verified) throw new Error('Google did not provide a verified email address.');
      const previous = this.vault.accounts.find(a => a.email === identity.email);
      const refreshToken = typeof token.refresh_token === 'string' ? token.refresh_token : previous?.refreshToken;
      if (!refreshToken) throw new Error('Google did not grant offline access; try connecting again.');
      const oldAccounts = this.vault.accounts;
      this.vault.accounts = [...oldAccounts.filter(a => a.email !== identity.email), { email: identity.email, refreshToken }];
      try { await this.save(); } catch (error) { this.vault.accounts = oldAccounts; throw error; }
      this.accounts.set(identity.email, { events: [], error: null, lastSyncedAt: null });
      await this.refresh();
    } finally {
      if (timeout) clearTimeout(timeout);
      (server as Server | null)?.close();
      this.connecting = false;
    }
  }

  async disconnect(email: string): Promise<void> {
    if (!this.vault) return;
    const oldAccounts = this.vault.accounts;
    this.vault.accounts = oldAccounts.filter(account => account.email !== email);
    try { await this.save(); } catch (error) { this.vault.accounts = oldAccounts; throw error; }
    this.accounts.delete(email);
  }

  async refresh(): Promise<void> {
    if (this.syncing) return this.syncing;
    this.syncing = this.refreshAll().finally(() => { this.syncing = null; });
    return this.syncing;
  }

  private async refreshAll(): Promise<void> {
    if (!this.vault) return;
    const client = this.vault.client;
    await Promise.all(this.vault.accounts.map(async account => {
      const state = this.accounts.get(account.email);
      if (!state) return;
      try {
        const token = await this.token({ client_id: client.client_id, client_secret: client.client_secret, refresh_token: account.refreshToken, grant_type: 'refresh_token' });
        if (typeof token.access_token !== 'string') throw new Error('Google did not return an access token.');
        const events: CalendarAccessEvent[] = [];
        const calendars: string[] = [];
        let pageToken: string | undefined;
        do {
          const params = new URLSearchParams({ maxResults: '250', showHidden: 'false' });
          if (pageToken) params.set('pageToken', pageToken);
          const response = await fetch(`${CALENDAR_URL}/users/me/calendarList?${params}`, { headers: { Authorization: `Bearer ${token.access_token}` }, signal: AbortSignal.timeout(15000) });
          if (!response.ok) throw await calendarError(response, 'Calendar list');
          const result = await response.json() as { items?: { id?: string; selected?: boolean; primary?: boolean }[]; nextPageToken?: string };
          calendars.push(...(result.items ?? []).filter(calendar => calendar.id && (calendar.primary || calendar.selected)).map(calendar => calendar.id!));
          pageToken = result.nextPageToken;
        } while (pageToken);
        for (const calendarId of calendars) {
          pageToken = undefined;
          do {
          const now = Date.now();
          const params = new URLSearchParams({ timeMin: new Date(now - 86400000).toISOString(), timeMax: new Date(now + 2 * 86400000).toISOString(), singleEvents: 'true', maxResults: '2500' });
          if (pageToken) params.set('pageToken', pageToken);
          const response = await fetch(`${CALENDAR_URL}/calendars/${encodeURIComponent(calendarId)}/events?${params}`, { headers: { Authorization: `Bearer ${token.access_token}` }, signal: AbortSignal.timeout(15000) });
          if (!response.ok) throw await calendarError(response, 'Calendar sync');
          const result = await response.json() as { items?: CalendarAccessEvent[]; nextPageToken?: string };
          events.push(...(result.items ?? []).filter(event => event.id).map(event => ({ ...event, id: `${account.email}:${calendarId}:${event.id}` })));
          pageToken = result.nextPageToken;
          } while (pageToken);
        }
        // A disconnect or reconnect during a request must not resurrect old data.
        if (this.accounts.get(account.email) === state && this.vault?.accounts.some(a => a.email === account.email && a.refreshToken === account.refreshToken)) {
          state.events = events; state.error = null; state.lastSyncedAt = Date.now();
        }
      } catch (error) {
        state.error = error instanceof Error ? error.message : 'Calendar sync failed.';
      }
    }));
  }

  windows(): CalendarAccessWindow[] {
    return calendarAccessWindows([...this.accounts.values()].flatMap(account => account.events), 'busy');
  }
}

export const googleCalendar = new GoogleCalendarService();
