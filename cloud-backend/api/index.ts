import type { IncomingMessage, ServerResponse } from 'node:http';
import { buildDefaultDeps, createApiHandler } from '../src/app.ts';
import { loadConfig } from '../src/config.ts';

let cachedHandler: ((req: IncomingMessage, res: ServerResponse) => Promise<void>) | null = null;

function getHandler() {
  if (!cachedHandler) {
    const env = { ...process.env };
    if (!env.NODE_ENV || env.NODE_ENV === 'production') {
      if (!env.GCP_PROJECT_ID) env.NODE_ENV = 'personal';
    }
    if (!env.LOCAL_STORE_PATH && env.NODE_ENV === 'personal') {
      env.LOCAL_STORE_PATH = '/tmp/aira-store.json';
    }
    const cfg = loadConfig(env);
    cachedHandler = createApiHandler(buildDefaultDeps(cfg));
  }
  return cachedHandler;
}

export default async function handler(req: IncomingMessage, res: ServerResponse): Promise<void> {
  await getHandler()(req, res);
}
