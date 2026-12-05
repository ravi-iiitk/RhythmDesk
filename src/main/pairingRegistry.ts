import { randomBytes, randomUUID } from 'crypto';

export interface PendingPairing { deviceId: string; secret: Buffer; expiresAt: number }

/** Pending invitations are short-lived, single-use, and never start a listener by themselves. */
export class PairingRegistry {
  private pending: PendingPairing | null = null;
  create(now: number): PendingPairing {
    if (!Number.isSafeInteger(now)) throw new Error('Invalid pairing time.');
    const pairing = { deviceId: randomUUID(), secret: randomBytes(32), expiresAt: now + 120_000 };
    this.pending = pairing;
    return { ...pairing, secret: Buffer.from(pairing.secret) };
  }
  peek(now: number): PendingPairing | null {
    if (!this.pending || now >= this.pending.expiresAt) { this.pending = null; return null; }
    return { ...this.pending, secret: Buffer.from(this.pending.secret) };
  }
  /** Call only after verifying the invitation's secret over the pinned HTTPS connection. */
  consumeAuthenticated(deviceId: string, now: number): PendingPairing | null {
    const candidate = this.peek(now);
    if (!candidate || candidate.deviceId !== deviceId) return null;
    this.pending = null;
    return candidate;
  }
  cancel(): void { this.pending = null; }
}
