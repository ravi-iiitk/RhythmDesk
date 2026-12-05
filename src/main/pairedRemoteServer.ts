import https, { Server } from 'https';
import { randomBytes } from 'crypto';
import { RemoteRequestVerifier } from './remoteAuthentication';
import logger from '../core/logger';

const MAX_BODY_BYTES = 16 * 1024;
export interface RemoteServerHandler {
  status(deviceId: string): Promise<unknown>;
  action(deviceId: string, payload: unknown): Promise<unknown>;
  configuration?(deviceId: string): Promise<unknown>;
}

/** An explicitly started server. Pairing, certificate creation and command policy are provided by its caller. */
export class PairedRemoteServer {
  private readonly verifiers = new Map<string, RemoteRequestVerifier>();
  private readonly invitations = new Map<string, { verifier: RemoteRequestVerifier; expiresAt: number; accept: () => Promise<void> }>();
  private server: Server | null = null;
  private instance = randomBytes(16).toString('hex');
  private startedOnce = false;
  constructor(private readonly credentials: { key: string | Buffer; cert: string | Buffer }, private readonly handler: RemoteServerHandler) {}

  addDevice(id: string, secret: Buffer): void {
    if (!/^[a-zA-Z0-9_-]{1,80}$/.test(id)) throw new Error('Invalid device ID.');
    this.verifiers.set(id, new RemoteRequestVerifier(secret, this.instance));
  }
  revokeDevice(id: string): void { this.verifiers.delete(id); }
  inviteDevice(id: string, secret: Buffer, expiresAt: number, accept: () => Promise<void>): void {
    if (!/^[a-zA-Z0-9_-]{1,80}$/.test(id) || !Number.isSafeInteger(expiresAt) || expiresAt <= Date.now() || this.verifiers.has(id)) throw new Error('Invalid pairing invitation.');
    this.invitations.set(id, { verifier: new RemoteRequestVerifier(secret, this.instance), expiresAt, accept });
  }
  cancelInvitation(id: string): void { this.invitations.delete(id); }

  async start(host: string, port = 0): Promise<number> {
    if (this.server || this.startedOnce) throw new Error('Create a new remote server for each start.');
    const server = https.createServer(this.credentials, (request, response) => {
      const send = (code: number, body: unknown) => {
        if (response.writableEnded) return;
        response.writeHead(code, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
        response.end(JSON.stringify(body));
      };
      const method = request.method ?? '';
      const path = request.url ?? '';
      if (method === 'GET' && path === '/v1/challenge') { logger.info('PhoneRemote', 'Secure challenge requested'); send(200, { instance: this.instance }); return; }
      if (!(method === 'GET' && (path === '/v1/status' || path === '/v1/configuration')) && !(method === 'POST' && (path === '/v1/action' || path === '/v1/pair'))) { send(404, { error: 'Not found' }); return; }
      let size = 0;
      const chunks: Buffer[] = [];
      request.on('data', (chunk: Buffer) => {
        size += chunk.length;
        if (size > MAX_BODY_BYTES) { send(413, { error: 'Request too large' }); request.destroy(); }
        else chunks.push(chunk);
      });
      request.on('end', () => {
        if (response.writableEnded) return;
        const device = request.headers['x-rhythm-device'];
        const stamp = request.headers['x-rhythm-time'];
        const nonce = request.headers['x-rhythm-nonce'];
        const instance = request.headers['x-rhythm-instance'];
        const signature = request.headers['x-rhythm-signature'];
        const body = Buffer.concat(chunks).toString('utf8');
        const invitation = typeof device === 'string' && path === '/v1/pair' ? this.invitations.get(device) : undefined;
        if (invitation && invitation.expiresAt <= Date.now()) this.invitations.delete(device as string);
        const verifier = path === '/v1/pair' ? (invitation && invitation.expiresAt > Date.now() ? invitation.verifier : undefined) : (typeof device === 'string' ? this.verifiers.get(device) : undefined);
        if (typeof device !== 'string' || typeof stamp !== 'string' || typeof nonce !== 'string' || typeof signature !== 'string' || typeof instance !== 'string'
          || !/^\d{1,16}$/.test(stamp) || !verifier?.verify({ method, path, timestamp: Number(stamp), instance, nonce, signature, body }, Date.now())) { if (path === '/v1/pair') logger.warn('PhoneRemote', 'Pairing authentication rejected', { invitationAvailable: !!verifier }); send(401, { error: 'Unauthorized' }); return; }
        let payload: unknown = null;
        try { if (method === 'POST') payload = JSON.parse(body); }
        catch { send(400, { error: 'Invalid request' }); return; }
        if (path === '/v1/pair' && invitation) {
          this.invitations.delete(device);
          Promise.resolve().then(() => invitation.accept()).then(() => { this.verifiers.set(device, invitation.verifier); send(200, { paired: true }); }).catch(() => { logger.warn('PhoneRemote', 'Pairing could not be saved'); send(400, { error: 'Pairing unavailable' }); });
          return;
        }
        Promise.resolve().then(() => path === '/v1/configuration' ? (this.handler.configuration ? this.handler.configuration(device) : Promise.reject(new Error('Unavailable'))) : method === 'GET' ? this.handler.status(device) : this.handler.action(device, payload))
          .then(value => send(200, value)).catch(() => send(400, { error: 'Action unavailable' }));
      });
    });
    server.on('tlsClientError', () => logger.warn('PhoneRemote', 'A secure connection could not be established'));
    server.requestTimeout = 10000;
    server.headersTimeout = 10000;
    await new Promise<void>((resolve, reject) => { server.once('error', reject); server.listen(port, host, resolve); });
    this.server = server;
    this.startedOnce = true;
    const address = server.address();
    if (!address || typeof address === 'string') { await this.stop(); throw new Error('Unable to start remote server.'); }
    return address.port;
  }
  async stop(): Promise<void> {
    const server = this.server;
    this.server = null;
    if (server) await new Promise<void>((resolve, reject) => server.close(error => error ? reject(error) : resolve()));
  }
}
