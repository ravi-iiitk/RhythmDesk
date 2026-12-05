import { createHmac, timingSafeEqual } from 'crypto';

/** Request signing primitive for a future paired connection. This does not provide encryption or pairing. */
export interface SignedRemoteRequest {
  method: string;
  path: string;
  timestamp: number;
  instance: string;
  nonce: string;
  body: string;
  signature: string;
}
const MAX_SKEW_MS = 60_000;
const MAX_NONCES = 10_000;
const validNonce = /^[0-9a-f]{32}$/;

function canonical(request: Omit<SignedRemoteRequest, 'signature'>): string {
  return `${request.method}\n${request.path}\n${request.timestamp}\n${request.instance}\n${request.nonce}\n${request.body}`;
}
export function signRemoteRequest(secret: Buffer, request: Omit<SignedRemoteRequest, 'signature'>): string {
  if (secret.length < 32) throw new Error('A paired device requires a 256-bit secret.');
  return createHmac('sha256', secret).update(canonical(request), 'utf8').digest('hex');
}

/** The server owns one verifier per device and rejects replayed requests. */
export class RemoteRequestVerifier {
  private readonly nonces = new Map<string, number>();
  constructor(private readonly secret: Buffer, private readonly instance: string) { if (secret.length < 32 || !validNonce.test(instance)) throw new Error('A paired device requires a 256-bit secret and valid server instance.'); }
  verify(request: SignedRemoteRequest, now: number): boolean {
    if (!Number.isSafeInteger(request.timestamp) || !Number.isSafeInteger(now) || Math.abs(now - request.timestamp) > MAX_SKEW_MS
      || request.instance !== this.instance || !validNonce.test(request.nonce) || !/^[a-f0-9]{64}$/.test(request.signature)
      || !/^[A-Z]+$/.test(request.method) || !request.path.startsWith('/') || request.path.includes('\n') || request.body.includes('\n')) return false;
    for (const [nonce, expiresAt] of this.nonces) if (expiresAt < now) this.nonces.delete(nonce);
    if (this.nonces.has(request.nonce) || this.nonces.size >= MAX_NONCES) return false;
    const expected = Buffer.from(signRemoteRequest(this.secret, request), 'hex');
    const received = Buffer.from(request.signature, 'hex');
    if (!timingSafeEqual(expected, received)) return false;
    this.nonces.set(request.nonce, request.timestamp + MAX_SKEW_MS);
    return true;
  }
}
