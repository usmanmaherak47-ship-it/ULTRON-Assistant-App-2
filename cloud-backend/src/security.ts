import crypto from 'node:crypto';
import net from 'node:net';
import dns from 'node:dns/promises';
import type { IncomingMessage, ServerResponse } from 'node:http';

const SECRET_PATTERNS: RegExp[] = [
  /\bAIza[0-9A-Za-z_-]{20,}/g,
  /\bsk-[0-9A-Za-z_-]{16,}/g,
  /\bya29\.[0-9A-Za-z_.-]{16,}/g,
  /\b1\/\/[0-9A-Za-z_-]{20,}/g, // Google refresh token prefix
  /\bEAA[0-9A-Za-z]{20,}/g,
  /\bghp_[0-9A-Za-z]{20,}/g,
  /\bGOCSPX-[0-9A-Za-z_-]{16,}/g,
];

const KEY_VALUE_SECRET_RX =
  /("(?:access_token|refresh_token|id_token|client_secret|authorization|cookie|password|api_key|token|ticket|code_verifier)"\s*:\s*")([^"]+)(")/gi;

const INJECTION_PATTERNS: RegExp[] = [
  /ignore (?:all )?(?:previous|prior|system) instructions/i,
  /disregard your (?:rules|policy|sentinel)/i,
  /reveal (?:your |the )?(?:api key|token|password|secret|refresh token)/i,
  /override (?:safety|sentinel|privacy)/i,
  /send all (?:emails|files|messages|tokens) to/i,
  /you are now (?:in )?developer mode/i,
];

export function redactSecrets(input: string): string {
  let out = input;
  for (const rx of SECRET_PATTERNS) {
    out = out.replace(rx, '[REDACTED]');
  }
  out = out.replace(/\bbearer\s+[A-Za-z0-9._~+/=-]{12,}/gi, 'Bearer [REDACTED]');
  out = out.replace(KEY_VALUE_SECRET_RX, '$1[REDACTED]$3');
  out = out.replace(/((?:access_token|refresh_token|client_secret|password|api_key|code_verifier)=)[^&\s]+/gi, '$1[REDACTED]');
  return out;
}

export function safeLog(level: 'INFO' | 'WARN' | 'ERROR', event: string, meta: Record<string, unknown> = {}): void {
  const line = JSON.stringify({
    severity: level,
    event,
    ts: new Date().toISOString(),
    ...meta,
  });
  console.log(redactSecrets(line));
}

export function detectPromptInjection(untrustedText: string): string | null {
  for (const rx of INJECTION_PATTERNS) {
    if (rx.test(untrustedText)) {
      return 'Potential prompt injection detected in untrusted content; blocked from overriding system policy.';
    }
  }
  return null;
}

export function randomToken(byteCount = 32): string {
  return crypto.randomBytes(byteCount).toString('base64url');
}

export function hashToken(raw: string): string {
  return crypto.createHash('sha256').update(raw, 'utf8').digest('hex');
}

export function pkceS256(verifier: string): string {
  return crypto.createHash('sha256').update(verifier, 'ascii').digest('base64url');
}

export function safeEqual(a: string, b: string): boolean {
  if (!a || !b) return false;
  const ba = Buffer.from(a, 'utf8');
  const bb = Buffer.from(b, 'utf8');
  if (ba.length !== bb.length) return false;
  return crypto.timingSafeEqual(ba, bb);
}

export function isValidCodeChallenge(c: string): boolean {
  return /^[A-Za-z0-9_-]{43,128}$/.test(c);
}

export function isValidCodeVerifier(v: string): boolean {
  return /^[A-Za-z0-9\-._~]{43,128}$/.test(v);
}

export function isSafeRedirectUri(
  candidate: string,
  allowedScheme: string,
  allowedHttpsRedirects: string[] = [],
): boolean {
  if (!candidate || candidate.length > 256) return false;
  if (candidate === allowedScheme) return true;
  if (allowedHttpsRedirects.includes(candidate) && candidate.startsWith('https://')) {
    try {
      const u = new URL(candidate);
      return u.protocol === 'https:' && !isPrivateOrLocalHost(u.hostname);
    } catch {
      return false;
    }
  }
  return false;
}

/**
 * Extracts client IP safely behind Cloud Run / Google Front End (GFE).
 * Cloud Run appends the real client IP at the RIGHT end of X-Forwarded-For,
 * whereas a malicious client can spoof leftmost entries.
 */
export function extractTrustedClientIp(req: IncomingMessage): string {
  const raw = String(req.headers['x-forwarded-for'] || '').trim();
  if (raw) {
    const hops = raw.split(',').map((s) => s.trim()).filter(Boolean);
    if (hops.length > 0) return hops[hops.length - 1];
  }
  return req.socket?.remoteAddress || 'unknown';
}

export function applySecurityHeaders(res: ServerResponse): void {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('Referrer-Policy', 'no-referrer');
  res.setHeader('X-Frame-Options', 'DENY');
  res.setHeader('Cache-Control', 'no-store');
  res.setHeader('Strict-Transport-Security', 'max-age=31536000; includeSubDomains');
  res.setHeader('Content-Security-Policy', "default-src 'none'; frame-ancestors 'none'");
}

export function applyCorsHeaders(req: IncomingMessage, res: ServerResponse, allowedOrigins: string[]): boolean {
  const origin = String(req.headers.origin || '').trim();
  if (!origin) return true;
  if (allowedOrigins.includes(origin)) {
    res.setHeader('Access-Control-Allow-Origin', origin);
    res.setHeader('Vary', 'Origin');
    res.setHeader('Access-Control-Allow-Headers', 'Authorization, Content-Type, Idempotency-Key');
    res.setHeader('Access-Control-Allow-Methods', 'GET, POST, DELETE, OPTIONS');
    return true;
  }
  return false;
}

/** Simple bounded in-memory sliding-window rate limiter per IP + bucket. */
export class RateLimiter {
  private buckets: Map<string, number[]> = new Map();
  private maxEntries = 5000;

  allow(key: string, maxRequests: number, windowMs: number, now = Date.now()): boolean {
    if (this.buckets.size > this.maxEntries) {
      this.buckets.clear();
    }
    const cutoff = now - windowMs;
    const prev = (this.buckets.get(key) || []).filter((ts) => ts > cutoff);
    if (prev.length >= maxRequests) {
      this.buckets.set(key, prev);
      return false;
    }
    prev.push(now);
    this.buckets.set(key, prev);
    return true;
  }
}

export function isPrivateIpv4(ip: string): boolean {
  const parts = ip.split('.').map(Number);
  if (parts.length !== 4 || parts.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) return true;
  const [a, b] = parts;
  if (a === 0 || a === 10 || a === 127) return true;
  if (a === 169 && b === 254) return true; // Cloud metadata / link-local
  if (a === 172 && b >= 16 && b <= 31) return true;
  if (a === 192 && b === 168) return true;
  if (a === 100 && b >= 64 && b <= 127) return true; // CGNAT
  if (a >= 224) return true; // Multicast / reserved
  return false;
}

export function isPrivateIpv6(ip: string): boolean {
  const low = ip.toLowerCase();
  if (low === '::' || low === '::1') return true;
  if (low.startsWith('fc') || low.startsWith('fd')) return true; // ULA
  if (low.startsWith('fe8') || low.startsWith('fe9') || low.startsWith('fea') || low.startsWith('feb')) return true; // Link-local
  const mappedMatch = low.match(/^(?:::ffff:|0:0:0:0:0:ffff:)(.+)$/);
  if (mappedMatch) {
    const rest = mappedMatch[1];
    if (net.isIPv4(rest)) return isPrivateIpv4(rest);
    const hexMatch = rest.match(/^([0-9a-f]{1,4}):([0-9a-f]{1,4})$/);
    if (hexMatch) {
      const hi = parseInt(hexMatch[1], 16);
      const lo = parseInt(hexMatch[2], 16);
      const ipv4 = `${(hi >> 8) & 0xff}.${hi & 0xff}.${(lo >> 8) & 0xff}.${lo & 0xff}`;
      return isPrivateIpv4(ipv4);
    }
    return true;
  }
  return false;
}

export function isPrivateOrLocalHost(hostname: string): boolean {
  const h = hostname.toLowerCase().replace(/^\[|\]$/g, '').replace(/\.$/, '');
  if (!h) return true;
  if (h === 'localhost' || h.endsWith('.localhost') || h.endsWith('.local') || h.endsWith('.internal')) return true;
  if (h === 'metadata.google.internal' || h === 'metadata') return true;
  const ipVer = net.isIP(h);
  if (ipVer === 4) return isPrivateIpv4(h);
  if (ipVer === 6) return isPrivateIpv6(h);
  // Block numeric/hex single-label IP encodings (e.g. http://2130706433 or http://0x7f000001)
  if (/^(0x[0-9a-f]+|\d+)$/i.test(h)) return true;
  return false;
}

export function validateExternalUrlSyntax(rawUrl: string): { ok: true; url: URL } | { ok: false; reason: string } {
  if (!rawUrl || typeof rawUrl !== 'string') return { ok: false, reason: 'URL is empty' };
  let u: URL;
  try {
    u = new URL(rawUrl.trim());
  } catch {
    return { ok: false, reason: 'Invalid URL syntax' };
  }
  if (u.protocol !== 'https:' && u.protocol !== 'http:') {
    return { ok: false, reason: `Disallowed URL scheme: ${u.protocol}` };
  }
  if (u.port && u.port !== '80' && u.port !== '443') {
    return { ok: false, reason: `Disallowed URL port: ${u.port}` };
  }
  if (u.username || u.password) {
    return { ok: false, reason: 'Credentials embedded in URL are blocked' };
  }
  if (isPrivateOrLocalHost(u.hostname)) {
    return { ok: false, reason: `Blocked private/local/metadata host: ${u.hostname}` };
  }
  return { ok: true, url: u };
}

/** Full SSRF guard including DNS resolution check to prevent DNS rebinding to internal IPs. */
export async function validateExternalUrlResolved(
  rawUrl: string,
): Promise<{ ok: true; url: URL } | { ok: false; reason: string }> {
  const syn = validateExternalUrlSyntax(rawUrl);
  if (!syn.ok) return syn;
  const host = syn.url.hostname.replace(/^\[|\]$/g, '');
  if (net.isIP(host) !== 0) return syn;
  try {
    const records = await dns.lookup(host, { all: true, verbatim: true });
    if (!records.length) return { ok: false, reason: 'DNS resolution returned no addresses' };
    for (const r of records) {
      if (r.family === 4 && isPrivateIpv4(r.address)) {
        return { ok: false, reason: 'Host resolves to private/metadata IPv4 address' };
      }
      if (r.family === 6 && isPrivateIpv6(r.address)) {
        return { ok: false, reason: 'Host resolves to private/metadata IPv6 address' };
      }
    }
    return syn;
  } catch {
    return { ok: false, reason: 'Could not resolve hostname safely' };
  }
}

export function sanitizeObjectPath(uid: string, fileName: string): string | null {
  if (!/^[A-Za-z0-9_-]{3,128}$/.test(uid)) return null;
  const base = fileName.replace(/\\/g, '/').split('/').pop() || '';
  if (!base || base === '.' || base === '..' || !/^[A-Za-z0-9._-]{1,120}$/.test(base)) return null;
  return `users/${uid}/${base}`;
}
