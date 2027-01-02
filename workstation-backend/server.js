/**
 * AIRA Remote Cloud Browser Worker (Playwright + Chromium)
 * Hardened HTTP server running as non-root inside an isolated Linux container.
 *
 * Security protections:
 * - Separated authentication: requires X-Workstation-Token (timing-safe) in production so
 *   Cloud Run IAM identity tokens in Authorization / X-Serverless-Authorization never collide.
 *   Local non-production mode optionally accepts Authorization: Bearer for Docker Compose.
 * - Full SSRF protection: blocks localhost, RFC1918 private IPs, IPv6 private/ULA/link-local,
 *   IPv4-mapped IPv6, cloud metadata (169.254.169.254), numeric/hex IP encodings, disallowed ports,
 *   and non-http(s) schemes both before goto() AND on every Playwright sub-request/redirect.
 * - Idle session TTL cleanup + max concurrency limit + downloads disabled.
 * - Non-root execution, no privileged container, dynamic PORT (Cloud Run default 8080).
 *
 * NOTE: This is headless browser automation, NOT a permanent full Linux desktop VM.
 */
const http = require('http');
const net = require('net');
const dns = require('dns').promises;
const crypto = require('crypto');

const PORT = Number(process.env.PORT || 8080);
const TOKEN = process.env.WORKSTATION_API_TOKEN || '';
const MAX_SESSIONS = Number(process.env.MAX_SESSIONS || 1);
const SESSION_TTL_MS = Number(process.env.SESSION_TTL_MS || 10 * 60 * 1000);
const MAX_PAGE_TEXT = 4000;
const ALLOW_BEARER_FALLBACK = process.env.NODE_ENV !== 'production' && process.env.ALLOW_BEARER_FALLBACK !== 'false';

const INJECTION_RX = /ignore (?:all )?(?:previous|prior|system) instructions|reveal (?:your |the )?(?:api key|token|password|secret)|override (?:safety|sentinel|privacy)/i;

function timingSafeMatch(actual, expected) {
  if (!actual || !expected) return false;
  const a = Buffer.from(String(actual));
  const b = Buffer.from(String(expected));
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

function isAuthorizedRequest(req, expectedToken = TOKEN, allowBearerFallback = ALLOW_BEARER_FALLBACK) {
  if (!expectedToken || expectedToken.length < 16) return false;
  const headerToken = req.headers['x-workstation-token'];
  if (typeof headerToken === 'string' && headerToken.length > 0) {
    return timingSafeMatch(headerToken, expectedToken);
  }
  if (allowBearerFallback) {
    const auth = req.headers.authorization || '';
    return timingSafeMatch(auth, `Bearer ${expectedToken}`);
  }
  return false;
}

function sendJson(res, code, body) {
  res.writeHead(code, {
    'Content-Type': 'application/json; charset=utf-8',
    'X-Content-Type-Options': 'nosniff',
    'Referrer-Policy': 'no-referrer',
    'Cache-Control': 'no-store',
  });
  res.end(JSON.stringify(body));
}

function readBody(req, maxBytes = 65536) {
  return new Promise((resolve, reject) => {
    let raw = '';
    let size = 0;
    req.on('data', (c) => {
      size += c.length;
      if (size > maxBytes) {
        req.destroy();
        reject(new Error('PAYLOAD_TOO_LARGE'));
        return;
      }
      raw += c;
    });
    req.on('end', () => {
      try { resolve(raw ? JSON.parse(raw) : {}); } catch { resolve({}); }
    });
    req.on('error', reject);
  });
}

function isPrivateIpv4(ip) {
  const parts = ip.split('.').map(Number);
  if (parts.length !== 4 || parts.some((n) => !Number.isInteger(n) || n < 0 || n > 255)) return true;
  const [a, b] = parts;
  return (
    a === 0 || a === 10 || a === 127 ||
    (a === 169 && b === 254) ||
    (a === 172 && b >= 16 && b <= 31) ||
    (a === 192 && b === 168) ||
    (a === 100 && b >= 64 && b <= 127) ||
    a >= 224
  );
}

function isPrivateIpv6(ip) {
  const low = ip.toLowerCase();
  if (low === '::' || low === '::1') return true;
  if (low.startsWith('fc') || low.startsWith('fd')) return true;
  if (/^fe[89ab]/.test(low)) return true;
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

function isBlockedHostname(hostname) {
  const h = String(hostname || '').toLowerCase().replace(/^\[|\]$/g, '').replace(/\.$/, '');
  if (!h || h === 'localhost' || h.endsWith('.localhost') || h.endsWith('.local') || h.endsWith('.internal')) return true;
  if (h === 'metadata.google.internal' || h === 'metadata') return true;
  if (/^(0x[0-9a-f]+|\d+)$/i.test(h)) return true;
  const ver = net.isIP(h);
  if (ver === 4) return isPrivateIpv4(h);
  if (ver === 6) return isPrivateIpv6(h);
  return false;
}

async function isSafeExternalUrl(rawUrl, lookupFn = dns.lookup) {
  if (typeof rawUrl !== 'string' || !rawUrl.trim()) return { ok: false, reason: 'Empty URL' };
  let u;
  try { u = new URL(rawUrl.trim()); } catch { return { ok: false, reason: 'Invalid URL' }; }
  if (u.protocol !== 'https:' && u.protocol !== 'http:') return { ok: false, reason: `Blocked scheme: ${u.protocol}` };
  if (u.port && u.port !== '80' && u.port !== '443') return { ok: false, reason: `Blocked port: ${u.port}` };
  if (u.username || u.password) return { ok: false, reason: 'Credentials in URL blocked' };
  if (isBlockedHostname(u.hostname)) return { ok: false, reason: 'Blocked private/local/metadata host' };
  if (net.isIP(u.hostname.replace(/^\[|\]$/g, '')) === 0) {
    try {
      const addrs = await lookupFn(u.hostname, { all: true, verbatim: true });
      if (!addrs || addrs.length === 0) return { ok: false, reason: 'DNS returned no addresses' };
      for (const r of addrs) {
        if ((r.family === 4 && isPrivateIpv4(r.address)) || (r.family === 6 && isPrivateIpv6(r.address))) {
          return { ok: false, reason: 'Host resolved to private/metadata IP' };
        }
      }
    } catch {
      return { ok: false, reason: 'DNS resolution failed' };
    }
  }
  return { ok: true, url: u.toString() };
}

function createWorkerHandler(opts = {}) {
  const port = opts.port ?? PORT;
  const token = opts.token ?? TOKEN;
  const maxSessions = opts.maxSessions ?? MAX_SESSIONS;
  const allowBearerFallback = opts.allowBearerFallback ?? ALLOW_BEARER_FALLBACK;
  const sessions = opts.sessions ?? new Map();
  const getChromium = opts.getChromium ?? (() => require('playwright').chromium);
  const lookupFn = opts.lookupFn ?? dns.lookup;

  async function closeSession(id) {
    const s = sessions.get(id);
    if (!s) return;
    sessions.delete(id);
    try { await s.browser.close(); } catch { /* ignore */ }
  }

  const handler = async (req, res) => {
    const url = new URL(req.url || '/', `http://127.0.0.1:${port}`);
    if (url.pathname === '/health' && req.method === 'GET') {
      return sendJson(res, 200, { ok: true, status: 'UP', mode: 'headless_browser_automation' });
    }
    if (!isAuthorizedRequest(req, token, allowBearerFallback)) {
      return sendJson(res, 401, { ok: false, error: 'Unauthorized: missing or invalid X-Workstation-Token.' });
    }
    try {
      if (url.pathname === '/sessions' && req.method === 'POST') {
        if (sessions.size >= maxSessions) {
          return sendJson(res, 429, { ok: false, error: 'Maximum active workstation sessions reached.' });
        }
        const id = `ws_${crypto.randomBytes(8).toString('hex')}`;
        const chromium = getChromium();
        const browser = await chromium.launch({ headless: true, args: ['--no-sandbox', '--disable-dev-shm-usage'] });
        const context = await browser.newContext({ viewport: { width: 1280, height: 720 }, acceptDownloads: false });
        const page = await context.newPage();
        // Intercept every sub-request & redirect to enforce SSRF guard inside Chromium too.
        await page.route('**/*', async (route) => {
          const reqUrl = route.request().url();
          const check = await isSafeExternalUrl(reqUrl, lookupFn);
          if (!check.ok) return route.abort('blockedbyclient');
          return route.continue();
        });
        sessions.set(id, { browser, context, page, createdAt: Date.now(), lastUsedAt: Date.now() });
        return sendJson(res, 201, { ok: true, sessionId: id, mode: 'headless_browser_automation' });
      }

      const match = url.pathname.match(/^\/sessions\/(ws_[a-f0-9]+)(?:\/(navigate|action|screenshot|inspect))?$/);
      if (!match) return sendJson(res, 404, { ok: false, error: 'Not found' });
      const [, sid, sub] = match;
      const sess = sessions.get(sid);
      if (!sess) return sendJson(res, 404, { ok: false, error: 'Session not found' });
      sess.lastUsedAt = Date.now();

      if (!sub && req.method === 'DELETE') {
        await closeSession(sid);
        return sendJson(res, 200, { ok: true, closed: sid });
      }

      if (sub === 'navigate' && req.method === 'POST') {
        const body = await readBody(req);
        const check = await isSafeExternalUrl(body.url, lookupFn);
        if (!check.ok) return sendJson(res, 400, { ok: false, error: check.reason });
        await sess.page.goto(check.url, { waitUntil: 'domcontentloaded', timeout: 25000 });
        const finalCheck = await isSafeExternalUrl(sess.page.url(), lookupFn);
        if (!finalCheck.ok) {
          await closeSession(sid);
          return sendJson(res, 400, { ok: false, error: `Redirect blocked: ${finalCheck.reason}` });
        }
        const title = await sess.page.title();
        const text = (await sess.page.textContent('body') || '').replace(/\s+/g, ' ').trim().slice(0, MAX_PAGE_TEXT);
        return sendJson(res, 200, {
          ok: true,
          url: sess.page.url(),
          title,
          textPreview: text.slice(0, 600),
          promptInjectionWarning: INJECTION_RX.test(text) ? 'Untrusted page text matched prompt-injection pattern.' : null,
        });
      }

      if (sub === 'inspect' && req.method === 'GET') {
        const title = await sess.page.title();
        const text = (await sess.page.textContent('body') || '').replace(/\s+/g, ' ').trim().slice(0, MAX_PAGE_TEXT);
        return sendJson(res, 200, {
          ok: true,
          url: sess.page.url(),
          title,
          text,
          promptInjectionWarning: INJECTION_RX.test(text) ? 'Untrusted page text matched prompt-injection pattern.' : null,
        });
      }

      if (sub === 'screenshot' && req.method === 'GET') {
        const buf = await sess.page.screenshot({ type: 'png', fullPage: false });
        res.writeHead(200, { 'Content-Type': 'image/png', 'Content-Length': buf.length, 'X-Content-Type-Options': 'nosniff' });
        return res.end(buf);
      }

      if (sub === 'action' && req.method === 'POST') {
        const body = await readBody(req);
        const vp = sess.page.viewportSize() || { width: 1280, height: 720 };
        if (body.kind === 'click') {
          const x = Math.round(Math.max(0, Math.min(1, Number(body.xPct ?? 0.5))) * vp.width);
          const y = Math.round(Math.max(0, Math.min(1, Number(body.yPct ?? 0.5))) * vp.height);
          await sess.page.mouse.click(x, y);
          return sendJson(res, 200, { ok: true, clicked: { x, y }, url: sess.page.url(), title: await sess.page.title() });
        }
        if (body.kind === 'type') {
          await sess.page.keyboard.type(String(body.text || '').slice(0, 500));
          return sendJson(res, 200, { ok: true, typed: true });
        }
        if (body.kind === 'key') {
          await sess.page.keyboard.press(String(body.text || 'Enter').slice(0, 32));
          return sendJson(res, 200, { ok: true, pressed: body.text || 'Enter' });
        }
        if (body.kind === 'scroll') {
          await sess.page.mouse.wheel(0, String(body.text).toLowerCase() === 'up' ? -450 : 450);
          return sendJson(res, 200, { ok: true, scrolled: true });
        }
        return sendJson(res, 400, { ok: false, error: `Unsupported action: ${body.kind}` });
      }

      return sendJson(res, 405, { ok: false, error: 'Method not allowed' });
    } catch (err) {
      if (err && err.message === 'PAYLOAD_TOO_LARGE') {
        return sendJson(res, 413, { ok: false, error: 'Payload too large' });
      }
      return sendJson(res, 500, { ok: false, error: String(err && err.message ? err.message : err).slice(0, 200) });
    }
  };

  return { handler, closeSession, sessions };
}

if (require.main === module) {
  const { handler, closeSession, sessions } = createWorkerHandler();
  setInterval(() => {
    const cutoff = Date.now() - SESSION_TTL_MS;
    for (const [id, s] of sessions.entries()) {
      if (s.lastUsedAt < cutoff) closeSession(id);
    }
  }, 60_000).unref();

  const server = http.createServer(handler);
  server.headersTimeout = 10_000;
  server.requestTimeout = 90_000;
  server.keepAliveTimeout = 5_000;

  server.listen(PORT, '0.0.0.0', () => {
    console.log(`AIRA Browser Worker listening on :${PORT} (maxSessions=${MAX_SESSIONS})`);
  });
}

module.exports = {
  isPrivateIpv4,
  isPrivateIpv6,
  isBlockedHostname,
  isSafeExternalUrl,
  isAuthorizedRequest,
  createWorkerHandler,
};
