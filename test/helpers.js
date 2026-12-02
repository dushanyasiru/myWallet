'use strict';
const crypto = require('crypto');
const { GoogleClient } = require('../lib/google');
const { MemoryBackend, SheetsBackend } = require('../lib/backends');
const { createServices } = require('../lib/services');
const { createApi } = require('../lib/api');

/** A tiny in-memory imitation of the Google Sheets REST API (just what Wallet uses). */
function fakeSheets({ failWith } = {}) {
  const tabs = new Map(); // title -> rows (array of arrays; row 1 = header)
  const calls = [];
  let nextId = 100;
  const meta = new Map(); // title -> sheetId
  const fetchImpl = async (url, opts = {}) => {
    const u = new URL(url);
    const reply = (status, obj) => ({ status, text: async () => JSON.stringify(obj), json: async () => obj });
    if (u.hostname === 'oauth2.example') return reply(200, { access_token: 'tok', expires_in: 3600 });
    const method = opts.method || 'GET';
    const body = opts.body ? JSON.parse(opts.body) : undefined;
    calls.push({ method, url, body });
    if (failWith) return reply(failWith, { error: { message: 'nope' } });
    const path = decodeURIComponent(u.pathname.replace('/v4/spreadsheets/SHEET', ''));
    const trim = (row) => { const r = row.slice(); while (r.length && (r[r.length - 1] === '' || r[r.length - 1] === undefined)) r.pop(); return r; };
    const title = (range) => range.replace(/^'/, '').replace(/'?!.*$/, '').replace(/''/g, "'");
    const rowOf = (range) => Number((/!A(\d+)/.exec(range) || [])[1]);

    if (path === '' && method === 'GET') return reply(200, { sheets: [...meta].map(([t, id]) => ({ properties: { title: t, sheetId: id } })) });
    if (path === ':batchUpdate') {
      const replies = body.requests.map((r) => {
        if (r.addSheet) {
          const t = r.addSheet.properties.title;
          if (meta.has(t)) return null;
          meta.set(t, nextId); tabs.set(t, []);
          return { addSheet: { properties: { sheetId: nextId++, title: t } } };
        }
        return {};
      });
      if (replies.includes(null)) return reply(400, { error: { message: 'already exists' } });
      return reply(200, { replies });
    }
    if (path === '/values:batchUpdate') {
      for (const d of body.data) tabs.set(title(d.range), [d.values[0]]);
      return reply(200, {});
    }
    if (path === '/values:batchGet') {
      return reply(200, { valueRanges: u.searchParams.getAll('ranges').map((r) => ({ values: (tabs.get(title(r)) || []).map(trim) })) });
    }
    if (path.endsWith(':append')) {
      const range = path.slice('/values/'.length, -':append'.length);
      const rows = tabs.get(title(range));
      const start = rows.length + 1;
      body.values.forEach((v) => rows.push(v));
      return reply(200, { updates: { updatedRange: `${title(range)}!A${start}:Z${start + body.values.length - 1}` } });
    }
    if (path.startsWith('/values/')) {
      const range = path.slice('/values/'.length);
      const rows = tabs.get(title(range));
      if (method === 'PUT') { body.values.forEach((v, i) => { rows[rowOf(range) - 1 + i] = v; }); return reply(200, {}); }
      const cell = rows[rowOf(range) - 1];
      return reply(200, cell && cell[0] !== undefined ? { values: [[cell[0]]] } : {});
    }
    return reply(404, { error: { message: 'unknown ' + path } });
  };
  return { fetchImpl, tabs, calls, meta };
}

function serviceAccountEnv() {
  const { privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const pem = privateKey.export({ type: 'pkcs8', format: 'pem' });
  return {
    GOOGLE_SHEET_ID: 'SHEET',
    GOOGLE_SA_JSON: JSON.stringify({ client_email: 'wallet@proj.iam.gserviceaccount.com', private_key: pem, token_uri: 'https://oauth2.example/token' }),
  };
}

/** Build an app. `fake` = use the fake Google Sheet as storage; otherwise plain memory. */
function makeApp({ today = '2026-11-15', env = {}, fake = null, cycleDay = 1 } = {}) {
  const clock = { today: () => today };
  const gEnv = fake ? serviceAccountEnv() : {};
  const google = new GoogleClient({ env: gEnv, fetchImpl: fake ? fake.fetchImpl : async () => { throw new Error('no network in tests'); } });
  const backend = fake ? new SheetsBackend(google) : new MemoryBackend();
  const services = createServices({ backend, clock, google, defaultCycleDay: cycleDay });
  const api = createApi({ services, env, clock });
  const call = async (method, path, { body, query = '', headers = {}, raw, contentType } = {}) => {
    const hdrs = { ...headers };
    let buf = Buffer.alloc(0);
    if (raw) { buf = raw; hdrs['content-type'] = contentType; } else if (body !== undefined) { buf = Buffer.from(JSON.stringify(body)); hdrs['content-type'] = 'application/json'; }
    const out = await api.dispatch({ method, path: '/api' + path, query: new URLSearchParams(query), headers: hdrs, raw: buf });
    let json = null;
    if (out.body && /json/.test(out.headers['Content-Type'] || '')) json = JSON.parse(out.body);
    return { status: out.status, json, headers: out.headers, body: out.body };
  };
  return { services, api, d: services.d, reports: services.reports, csv: services.csv, call, backend, clock };
}

/** App with the same shape as the old Java tests: pots Commercial (50 000) + Peoples (20 000), categories Transport + Groceries. */
async function seeded(opts) {
  const a = makeApp(opts);
  const d = a.d;
  const pots = await d.pots();
  const find = (n) => pots.find((p) => p.name === n);
  await d.deletePot(find('Extra').id);
  await d.updatePot(find('Commercial').id, { name: 'Commercial', defaultBudget: 50000 });
  await d.updatePot(find('Peoples').id, { name: 'Peoples', defaultBudget: 20000 });
  const cats = await d.categories();
  return { ...a, commercial: find('Commercial'), peoples: find('Peoples'),
    transport: cats.find((c) => c.name === 'Transport'), groceries: cats.find((c) => c.name === 'Groceries') };
}

module.exports = { makeApp, seeded, fakeSheets };
