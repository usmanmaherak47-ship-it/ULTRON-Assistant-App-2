import http from 'node:http';
import { buildDefaultDeps, createApiHandler } from './app.ts';
import { loadConfig } from './config.ts';
import { safeLog } from './security.ts';

const cfg = loadConfig();
const deps = buildDefaultDeps(cfg);
const server = http.createServer(createApiHandler(deps));
server.headersTimeout = 10_000;
server.requestTimeout = 30_000;
server.keepAliveTimeout = 5_000;

server.listen(cfg.port, '0.0.0.0', () => {
  safeLog('INFO', 'aira_api_started', {
    port: cfg.port,
    env: cfg.nodeEnv,
    storeMode: deps.store.mode,
    cryptoMode: deps.crypto.mode,
  });
});
