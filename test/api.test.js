'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const { seeded, makeApp } = require('./helpers');
const { parse, parseDate, parseAmount } = require('../lib/csv');

const NOV = '2026-11';

test('validation: amounts are never negative and have at most 2 decimals', async () => {
  const a = await seeded();
  const pot = a.commercial.id, cat = a.transport.id;
  const post = (amount) => a.call('POST', '/expenses', { body: { date: '2026-11-01', description: 'x', amount, potId: pot, categoryId: cat } });
  const neg = await post(-5);
  assert.equal(neg.status, 400);
  assert.match(neg.json.error, /amount must not be negative/);
  assert.equal((await post(1.234)).status, 400);
  assert.equal((await post('abc')).status, 400);
  assert.equal((await post(null)).status, 400);
  assert.equal((await post(0)).status, 200);
  assert.equal((await post('1,250')).status, 400);
  const badDate = await a.call('POST', '/expenses', { body: { date: '2026-02-31', description: 'x', amount: 5, potId: pot, categoryId: cat } });
  assert.equal(badDate.status, 400);
  assert.equal((await a.call('POST', '/expenses', { body: { date: '2026-11-01', description: '  ', amount: 5, potId: pot, categoryId: cat } })).status, 400);
  assert.equal((await a.call('POST', '/expenses', { body: { date: '2026-11-01', description: 'x', amount: 5, potId: 999, categoryId: cat } })).status, 404);
  assert.equal((await a.call('GET', '/reports/month', { query: 'ym=2026-13' })).status, 400);
});

test('API: add, list, edit, delete an expense; pots and categories carry the seeded data', async () => {
  const a = await seeded();
  const pot = a.commercial.id, cat = a.transport.id;
  const made = await a.call('POST', '/expenses', { body: { date: '2026-11-02', description: 'car fuel', amount: 8000, potId: pot, categoryId: cat } });
  assert.equal(made.status, 200);
  assert.equal(made.json.potName, 'Commercial');
  assert.equal(made.json.categoryName, 'Transport');
  const recent = await a.call('GET', '/expenses', { query: 'recent=10' });
  assert.equal(recent.json.length, 1);
  const upd = await a.call('PUT', `/expenses/${made.json.id}`, { body: { date: '2026-11-02', description: 'fuel', amount: 9000, potId: pot, categoryId: cat } });
  assert.equal(upd.json.amount, 9000);
  assert.equal((await a.call('GET', '/expenses', { query: `ym=${NOV}` })).json[0].description, 'fuel');
  assert.equal((await a.call('DELETE', `/expenses/${made.json.id}`)).status, 204);
  assert.equal((await a.call('DELETE', `/expenses/${made.json.id}`)).status, 404);
  assert.equal((await a.call('GET', '/expenses', { query: 'recent=10' })).json.length, 0);
  const cats = await a.call('GET', '/categories');
  assert.equal(cats.json.length, 12);
  assert.deepEqual(Object.keys(cats.json[0]).sort(), ['active', 'id', 'name', 'sortOrder']); // internals never leak
});

test('API: suggest returns 204 when nothing matches', async () => {
  const a = await seeded();
  assert.equal((await a.call('GET', '/expenses/suggest', { query: 'q=zzzz' })).status, 204);
  assert.equal((await a.call('GET', '/expenses/suggest', { query: 'q=petrol' })).json.name, 'Transport');
});

test('API: pots budgets route is not mistaken for a pot id', async () => {
  const a = await seeded();
  const put = await a.call('PUT', '/pots/budgets', { body: { month: NOV, potId: a.commercial.id, amount: 1234 } });
  assert.equal(put.status, 200);
  assert.equal((await a.call('GET', '/pots/budgets', { query: `ym=${NOV}` })).json[a.commercial.id], 1234);
});

test('deleting a pot that holds expenses hides it instead; an unused pot is removed', async () => {
  const a = await seeded();
  await a.d.createExpense({ date: '2026-11-01', description: 'x', amount: 1, potId: a.peoples.id, categoryId: a.transport.id });
  await a.call('DELETE', `/pots/${a.peoples.id}`);
  assert.equal((await a.d.pot(a.peoples.id)).active, false);
  const extra = await a.d.createPot({ name: 'Temp', defaultBudget: 0 });
  await a.call('DELETE', `/pots/${extra.id}`);
  assert.equal((await a.call('GET', '/pots')).json.some((p) => p.name === 'Temp'), false);
});

test('access key: required for /api when set, never for ping', async () => {
  const a = makeApp({ env: { APP_ACCESS_KEY: 's3cret' } });
  assert.equal((await a.call('GET', '/ping')).status, 200);
  assert.equal((await a.call('GET', '/pots')).status, 401);
  assert.equal((await a.call('GET', '/pots', { headers: { 'x-access-key': 'wrong' } })).status, 401);
  assert.equal((await a.call('GET', '/pots', { headers: { 'x-access-key': 's3cret' } })).status, 200);
  const open = makeApp();
  assert.equal((await open.call('GET', '/pots')).status, 200);
});

test('cron endpoint needs the cron secret when one is set', async () => {
  const a = makeApp({ env: { CRON_SECRET: 'abc', APP_ACCESS_KEY: 'k' } });
  assert.equal((await a.call('GET', '/cron/month-end')).status, 401);
  assert.equal((await a.call('GET', '/cron/month-end', { headers: { authorization: 'Bearer abc' } })).status, 200);
});

test('unknown route is 404, wrong method is 405, bad JSON is 400', async () => {
  const a = makeApp();
  assert.equal((await a.call('GET', '/nope')).status, 404);
  assert.equal((await a.call('PATCH', '/pots')).status, 405);
  const out = await a.api.dispatch({ method: 'POST', path: '/api/expenses', query: new URLSearchParams(), headers: { 'content-type': 'application/json' }, raw: Buffer.from('{not json') });
  assert.equal(out.status, 400);
});

test('csv parser, date and amount readers', () => {
  assert.deepEqual(parse('﻿a,"b,c","d ""q"""\r\n1,2,3\n'), [['a', 'b,c', 'd "q"'], ['1', '2', '3']]);
  assert.equal(parseDate('5/3/2026'), '2026-03-05');
  assert.equal(parseDate('2026-3-5'), '2026-03-05');
  assert.equal(parseDate('5 Mar 2026'), '2026-03-05');
  assert.equal(parseDate('Mar 5, 2026'), '2026-03-05');
  assert.equal(parseDate('31/02/2026'), null);
  assert.equal(parseDate('nope'), null);
  assert.equal(parseAmount('Rs 1,250.50'), 1250.5);
  assert.throws(() => parseAmount('-500'), /negative/);
  assert.throws(() => parseAmount('1.234'), /2 decimals/);
  assert.throws(() => parseAmount('abc'), /unreadable/);
});

test('import: sheet-style CSV, duplicates, new pots/categories; negative rows rejected', async () => {
  const a = await seeded();
  const csv = 'Date,Description,Amount,Pot,Category\n'
    + '5/11/2026,"Lunch, office","Rs 1,250.50",Peoples,Groceries\n'
    + '2026-11-06,Fuel,8000,Commercial,Transport\n'
    + '2026-11-06,Fuel,8000,Commercial,Transport\n'
    + '2026-11-07,Gift,500,NewPot,Gifts\n'
    + 'not-a-date,Bad,100,Commercial,Transport\n'
    + '2026-11-08,refund,-500,Commercial,Transport\n';
  const res = await a.csv.importCsv(csv);
  assert.deepEqual([res.imported, res.duplicates, res.skipped], [3, 1, 2]);
  assert.ok(res.errors.some((e) => /negative/.test(e)));
  assert.equal((await a.reports.month(NOV)).spending, 9750.5);
  assert.ok((await a.d.pots()).some((p) => p.name === 'NewPot'));
  assert.ok((await a.d.categories()).some((c) => c.name === 'Gifts'));
  assert.equal((await a.csv.importCsv(csv)).imported, 0); // same file again adds nothing
});

test('import through the API (multipart upload) and CSV export round trip', async () => {
  const a = await seeded();
  const csv = 'date,description,amount,pot,category\n2026-11-02,"tea, biscuits",350,Peoples,Groceries\n';
  const boundary = 'xBOUNDARYx';
  const raw = Buffer.from(`--${boundary}\r\nContent-Disposition: form-data; name="file"; filename="a.csv"\r\nContent-Type: text/csv\r\n\r\n${csv}\r\n--${boundary}--\r\n`);
  const up = await a.call('POST', '/import', { raw, contentType: `multipart/form-data; boundary=${boundary}` });
  assert.equal(up.status, 200);
  assert.equal(up.json.imported, 1);

  const out = await a.call('GET', '/export', { query: `ym=${NOV}&kind=expenses` });
  assert.equal(out.status, 200);
  assert.match(out.headers['Content-Disposition'], /wallet-2026-11-expenses\.csv/);
  assert.match(out.body.toString('utf8'), /"tea, biscuits"/);
  for (const e of await a.d.expensesMonth(NOV)) await a.d.deleteExpense(e.id);
  const again = await a.csv.importCsv(out.body.toString('utf8'));
  assert.equal(again.imported, 1);
  assert.equal((await a.reports.month(NOV)).spending, 350);

  assert.equal((await a.call('POST', '/import', { raw: Buffer.from('nothing'), contentType: 'multipart/form-data; boundary=zzz' })).status, 400);
});

test('CSV export neutralises formulas', async () => {
  const a = await seeded();
  await a.d.createExpense({ date: '2026-11-02', description: '=1+1', amount: 5, potId: a.commercial.id, categoryId: a.transport.id });
  const csv = await a.csv.exportCsv('2026-11-01', '2026-11-30', true);
  assert.match(csv, /'=1\+1/);
});

test('bills: toggling paid sets and clears the paid date; one-off bills; template total', async () => {
  const a = await seeded({ today: '2026-11-15' });
  for (const t of await a.d.templates()) await a.d.deleteTemplate(t.id);
  await a.d.createTemplate({ name: 'Rent', defaultAmount: 60000 });
  await a.d.createTemplate({ name: 'Netflix', defaultAmount: 3000 });
  assert.equal((await a.call('GET', '/bill-templates/total')).json.total, 63000);
  const list = (await a.call('GET', '/bills', { query: `ym=${NOV}` })).json;
  assert.equal(list.length, 2);
  const paid = await a.call('PUT', `/bills/${list[0].id}`, { body: { status: 'PAID' } });
  assert.equal(paid.json.paidDate, '2026-11-15');                  // defaults to today
  const back = await a.call('PUT', `/bills/${list[0].id}`, { body: { status: 'PENDING' } });
  assert.equal(back.json.paidDate, null);
  await a.call('POST', '/bills', { body: { month: NOV, name: 'Sofa', amount: 10500 } });
  assert.equal((await a.reports.month(NOV)).billsTotal, 73500);
  assert.equal((await a.call('PUT', `/bills/${list[0].id}`, { body: { amount: -1 } })).status, 400);
});

test('requests are handled one at a time, so parallel opens never duplicate a month\'s bills', async () => {
  const a = await seeded({ today: '2026-11-15' });
  const n = (await a.d.templates()).filter((t) => t.active).length;
  await Promise.all(Array.from({ length: 8 }, () => a.call('GET', '/bills', { query: `ym=${NOV}` })));
  assert.equal((await a.call('GET', '/bills', { query: `ym=${NOV}` })).json.length, n);
});
