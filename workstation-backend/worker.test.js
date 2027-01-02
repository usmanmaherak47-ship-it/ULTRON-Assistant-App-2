const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const {
  isSafeExternalUrl,
  isAuthorizedRequest,
  createWorkerHandler,
} = require('./server.js');

const TEST_TOKEN = 'unit-test-worker-token-0123456789abcdef';

test('worker auth requires X-Workstation-Token in production and never accepts Authorization header collision', () => {
  assert.equal(isAuthorizedRequest({ headers: {} }, TEST_TOKEN, false), false);
  assert.equal(isAuthorizedRequest({ headers: { authorization: `Bearer ${TEST_TOKEN}` } }, TEST_TOKEN, false), false);
  assert.equal(isAuthorizedRequest({ headers: { 'x-workstation-token': 'wrong-token-value-12345' } }, TEST_TOKEN, false), false);
  assert.equal(isAuthorizedRequest({ headers: { 'x-workstation-token': TEST_TOKEN } }, TEST_TOKEN, false), true);
  // Separated headers: IAM ID token in Authorization + app token in X-Workstation-Token
  assert.equal(
    isAuthorizedRequest(
      { headers: { authorization: 'Bearer google-cloud-run-id-token', 'x-workstation-token': TEST_TOKEN } },
      TEST_TOKEN,
      false,
    ),
    true,
  );
  // Dev fallback only when explicitly enabled
  assert.equal(isAuthorizedRequest({ headers: { authorization: `Bearer ${TEST_TOKEN}` } }, TEST_TOKEN, true), true);
});

test('worker SSRF guard blocks private IPs, metadata, bad ports, schemes, and DNS-to-private', async () => {
  const publicDns = async () => [{ address: '93.184.216.34', family: 4 }];
  const privateDns = async () => [{ address: '169.254.169.254', family: 4 }];

  assert.equal((await isSafeExternalUrl('https://example.com/docs', publicDns)).ok, true);
  assert.equal((await isSafeExternalUrl('https://example.com:8443/docs', publicDns)).ok, false);
  assert.equal((await isSafeExternalUrl('http://localhost/admin', publicDns)).ok, false);
  assert.equal((await isSafeExternalUrl('http://169.254.169.254/computeMetadata/v1/', publicDns)).ok, false);
  assert.equal((await isSafeExternalUrl('http://[::ffff:127.0.0.1]/', publicDns)).ok, false);
  assert.equal((await isSafeExternalUrl('http://2130706433/', publicDns)).ok, false);
  assert.equal((await isSafeExternalUrl('file:///etc/passwd', publicDns)).ok, false);
  assert.equal((await isSafeExternalUrl('https://rebind.example.com/', privateDns)).ok, false);
});

test('worker HTTP handler exposes minimal /health and blocks unauthorized session creation', async () => {
  const { handler } = createWorkerHandler({ token: TEST_TOKEN, allowBearerFallback: false, port: 0 });
  const srv = http.createServer(handler);
  await new Promise((resolve) => srv.listen(0, '127.0.0.1', resolve));
  const port = srv.address().port;
  try {
    const h = await fetch(`http://127.0.0.1:${port}/health`);
    assert.equal(h.status, 200);
    const hJson = await h.json();
    assert.equal(hJson.ok, true);
    assert.equal(hJson.status, 'UP');
    assert.equal(hJson.activeSessions, undefined);

    const noTok = await fetch(`http://127.0.0.1:${port}/sessions`, { method: 'POST' });
    assert.equal(noTok.status, 401);

    const badBearer = await fetch(`http://127.0.0.1:${port}/sessions`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${TEST_TOKEN}` },
    });
    assert.equal(badBearer.status, 401);
  } finally {
    await new Promise((resolve) => srv.close(() => resolve()));
  }
});
