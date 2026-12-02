'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('crypto');
const { makeApp, fakeSheets } = require('./helpers');
const { GoogleClient, extractId } = require('../lib/google');
const { SCHEMA } = require('../lib/schema');

async function firstIds(a) {
  const pots = (await a.call('GET', '/pots')).json;
  const cats = (await a.call('GET', '/categories')).json;
  return { pot: pots[0].id, cat: cats[0].id };
}

test('first start creates the db_ tabs with headers and seeds the defaults', async () => {
  const fake = fakeSheets();
  const a = makeApp({ fake });
  const pots = await a.call('GET', '/pots');
  assert.equal(pots.status, 200);
  assert.deepEqual(pots.json.map((p) => p.name), ['Commercial', 'Peoples', 'Extra']);
  for (const t of Object.keys(SCHEMA)) {
    assert.ok(fake.tabs.has('db_' + t), `tab db_${t} exists`);
    assert.deepEqual(fake.tabs.get('db_' + t)[0], SCHEMA[t].map((c) => c[0]), `header of db_${t}`);
  }
  assert.equal(fake.tabs.get('db_categories').length, 13); // header + 12
  assert.equal(fake.tabs.get('db_bill_templates').length, 12);
});

test('data survives a restart: a new app instance reads it back from the sheet', async () => {
  const fake = fakeSheets();
  const a = makeApp({ fake });
  const { pot, cat } = await firstIds(a);
  const made = await a.call('POST', '/expenses', { body: { date: '2026-11-02', description: 'car fuel', amount: 1250.5, potId: pot, categoryId: cat } });
  assert.equal(made.status, 200);
  await a.call('POST', '/income', { body: { date: '2026-11-01', type: 'SALARY', amount: 259000 } });

  const b = makeApp({ fake }); // cold start: empty cache, same sheet
  const list = await b.call('GET', '/expenses', { query: 'ym=2026-11' });
  assert.equal(list.json.length, 1);
  assert.equal(list.json[0].description, 'car fuel');
  assert.equal(list.json[0].amount, 1250.5);
  assert.equal((await b.call('GET', '/reports/month', { query: 'ym=2026-11' })).json.income, 259000);
  // no second seeding on the second start
  assert.equal(fake.tabs.get('db_pots').length, 4);
});

test('edit writes the same row; delete only marks it, rows never move', async () => {
  const fake = fakeSheets();
  const a = makeApp({ fake });
  const { pot, cat } = await firstIds(a);
  const e1 = (await a.call('POST', '/expenses', { body: { date: '2026-11-02', description: 'one', amount: 10, potId: pot, categoryId: cat } })).json;
  const e2 = (await a.call('POST', '/expenses', { body: { date: '2026-11-03', description: 'two', amount: 20, potId: pot, categoryId: cat } })).json;
  await a.call('PUT', `/expenses/${e1.id}`, { body: { date: '2026-11-02', description: 'one edited', amount: 11, potId: pot, categoryId: cat } });
  await a.call('DELETE', `/expenses/${e1.id}`);
  const rows = fake.tabs.get('db_expenses');
  assert.equal(rows.length, 3);                       // header + 2, nothing removed
  assert.equal(rows[1][2], 'one edited');
  assert.equal(rows[1][6], true);                     // deleted flag
  assert.equal(rows[2][0], e2.id);                    // the other row did not shift
  assert.deepEqual((await a.call('GET', '/expenses', { query: 'ym=2026-11' })).json.map((e) => e.id), [e2.id]);
});

test('if someone inserts a row by hand in the sheet, an edit still hits the right record', async () => {
  const fake = fakeSheets();
  const a = makeApp({ fake });
  const { pot, cat } = await firstIds(a);
  const e = (await a.call('POST', '/expenses', { body: { date: '2026-11-02', description: 'mine', amount: 10, potId: pot, categoryId: cat } })).json;
  fake.tabs.get('db_expenses').splice(1, 0, ['']);   // a blank row appears above it
  const out = await a.call('PUT', `/expenses/${e.id}`, { body: { date: '2026-11-02', description: 'mine edited', amount: 12, potId: pot, categoryId: cat } });
  assert.equal(out.status, 200);
  const rows = fake.tabs.get('db_expenses');
  assert.equal(rows[2][2], 'mine edited');
  assert.equal(rows[1][0], '');                      // the blank row was not overwritten
});

test('amounts are stored as real numbers and ids stay below 16 digits', async () => {
  const fake = fakeSheets();
  const a = makeApp({ fake });
  const { pot, cat } = await firstIds(a);
  const e = (await a.call('POST', '/expenses', { body: { date: '2026-11-02', description: 'x', amount: 99.99, potId: pot, categoryId: cat } })).json;
  const row = fake.tabs.get('db_expenses')[1];
  assert.equal(typeof row[3], 'number');
  assert.equal(row[3], 99.99);
  assert.ok(e.id < 1e15, 'id fits a Sheets cell without losing digits');
});

test('reads are cached for a few seconds: one batchGet serves many requests', async () => {
  const fake = fakeSheets();
  const a = makeApp({ fake });
  await a.call('GET', '/pots');
  const before = fake.calls.filter((c) => c.url.includes('values:batchGet')).length;
  for (let i = 0; i < 5; i++) { await a.call('GET', '/pots'); await a.call('GET', '/categories'); }
  assert.equal(fake.calls.filter((c) => c.url.includes('values:batchGet')).length, before);
});

test('sheet access problems give a helpful message', async () => {
  const fake = fakeSheets({ failWith: 403 });
  const a = makeApp({ fake });
  const out = await a.call('GET', '/pots');
  assert.equal(out.status, 502);
  assert.match(out.json.error, /wallet@proj\.iam\.gserviceaccount\.com/);
  assert.match(out.json.error, /Editor/);
  const busy = await makeApp({ fake: fakeSheets({ failWith: 429 }) }).call('GET', '/pots');
  assert.equal(busy.status, 503);
});

test('not configured: a clear error, and status says what is missing', async () => {
  const a = makeApp(); // memory backend but an unconfigured Google client
  const st = await a.call('GET', '/sheets/status');
  assert.equal(st.json.configured, false);
  assert.match(st.json.problem, /GOOGLE_SA_JSON/);
  const sync = await a.call('POST', '/sheets/sync', { query: 'ym=2026-11' });
  assert.equal(sync.status, 503);
});

test('report sync writes only "Wallet YYYY-MM" tabs and leaves other tabs alone', async () => {
  const fake = fakeSheets();
  fake.meta.set('My November', 7); fake.tabs.set('My November', [['keep', 'me']]);
  const a = makeApp({ fake });
  const { pot, cat } = await firstIds(a);
  await a.call('POST', '/income', { body: { date: '2026-11-01', type: 'SALARY', amount: 259000 } });
  await a.call('POST', '/expenses', { body: { date: '2026-11-02', description: 'fuel', amount: 3000, potId: pot, categoryId: cat } });

  const out = await a.call('POST', '/sheets/sync', { query: 'ym=2026-11' });
  assert.equal(out.status, 200);
  assert.deepEqual(out.json.tabs, ['Wallet 2026-11']);
  assert.equal(out.json.url, 'https://docs.google.com/spreadsheets/d/SHEET');
  const tab = fake.tabs.get('Wallet 2026-11');
  assert.ok(tab, 'tab was created');
  const flat = tab.flat();
  assert.ok(flat.includes('Bal 1 (income - bills)'));
  assert.ok(flat.includes(259000));
  assert.deepEqual(fake.tabs.get('My November'), [['keep', 'me']]);
  // formatting + clearing requests only ever target the new tab's sheetId
  const batch = fake.calls.filter((c) => c.body && c.body.requests && c.body.requests.some((r) => r.updateCells));
  assert.ok(batch.length === 1);
  assert.ok(JSON.stringify(batch[0].body).includes(`"sheetId":${fake.meta.get('Wallet 2026-11')}`));
  assert.ok(!JSON.stringify(batch[0].body).includes('"sheetId":7'));
  // syncing again reuses the tab
  await a.call('POST', '/sheets/sync', { query: 'ym=2026-11' });
  assert.equal(fake.calls.filter((c) => c.body && c.body.requests && c.body.requests.some((r) => r.addSheet && r.addSheet.properties.title === 'Wallet 2026-11')).length, 1);
});

test('google client: sheet id from a full URL, signed JWT verifies, bad keys are reported', () => {
  assert.equal(extractId('https://docs.google.com/spreadsheets/d/AbC-123_x/edit?usp=sharing'), 'AbC-123_x');
  assert.equal(extractId(' plainId '), 'plainId');
  const { publicKey, privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const env = { GOOGLE_SHEET_ID: 's', GOOGLE_SA_JSON: JSON.stringify({ client_email: 'x@y.z', private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }) }) };
  const g = new GoogleClient({ env });
  const [h, c, s] = g.jwt(1_700_000_000).split('.');
  const claims = JSON.parse(Buffer.from(c, 'base64url'));
  assert.equal(claims.iss, 'x@y.z');
  assert.equal(claims.exp, 1_700_003_600);
  assert.ok(crypto.createVerify('RSA-SHA256').update(`${h}.${c}`).verify(publicKey, Buffer.from(s, 'base64url')));
  assert.match(new GoogleClient({ env: { GOOGLE_SA_JSON: '{nope' } }).status().problem, /not valid/);
  assert.match(new GoogleClient({ env: {} }).status().problem, /GOOGLE_SA_JSON/);
  assert.match(new GoogleClient({ env: { GOOGLE_SA_JSON: env.GOOGLE_SA_JSON } }).status().problem, /GOOGLE_SHEET_ID/);
});
