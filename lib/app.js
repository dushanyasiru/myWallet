'use strict';
const { GoogleClient } = require('./google');
const { MemoryBackend, SheetsBackend } = require('./backends');
const { createServices } = require('./services');
const { createApi } = require('./api');
const { makeClock } = require('./util');

/** Builds the whole app from environment variables. */
function createApp(env = process.env) {
  const google = new GoogleClient({ env });
  const backend = env.WALLET_STORAGE === 'memory' ? new MemoryBackend() : new SheetsBackend(google);
  const clock = makeClock(env.APP_TIME_ZONE || 'Asia/Colombo');
  const services = createServices({ backend, clock, google });
  const api = createApi({ services, env, clock });

  /** Node request/response adapter (used by Vercel and by dev-server.js). */
  async function handle(req, res) {
    const url = new URL(req.url, 'http://localhost');
    const raw = await readBody(req);
    const out = await api.dispatch({ method: req.method, path: url.pathname, query: url.searchParams, headers: req.headers, raw });
    res.statusCode = out.status;
    res.setHeader('Cache-Control', 'no-store');
    res.setHeader('X-Content-Type-Options', 'nosniff');
    for (const [k, v] of Object.entries(out.headers || {})) res.setHeader(k, v);
    res.end(out.body);
  }

  return { handle, api, services };
}

async function readBody(req) {
  if (req.method === 'GET' || req.method === 'HEAD') return Buffer.alloc(0);
  if (req.body !== undefined && req.body !== null) { // Vercel may already have read the body
    if (Buffer.isBuffer(req.body)) return req.body;
    if (typeof req.body === 'string') return Buffer.from(req.body);
    return Buffer.from(JSON.stringify(req.body));
  }
  const chunks = [];
  for await (const c of req) chunks.push(c);
  return Buffer.concat(chunks);
}

module.exports = { createApp };
