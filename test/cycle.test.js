'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const U = require('../lib/util');
const { seeded, makeApp } = require('./helpers');

test('cycle helpers: boundaries around the salary day (25th)', () => {
  assert.equal(U.monthKeyOf('2026-11-24', 25), '2026-10');
  assert.equal(U.monthKeyOf('2026-11-25', 25), '2026-11');
  assert.equal(U.monthKeyOf('2026-12-02', 25), '2026-11');
  assert.equal(U.monthKeyOf('2026-12-24', 25), '2026-11');
  assert.equal(U.monthKeyOf('2026-12-25', 25), '2026-12');
  assert.equal(U.monthKeyOf('2027-01-10', 25), '2026-12');   // year rollover
  assert.equal(U.monthStart('2026-11', 25), '2026-11-25');
  assert.equal(U.monthEnd('2026-11', 25), '2026-12-24');
  assert.equal(U.monthEnd('2026-12', 25), '2027-01-24');
  assert.equal(U.monthEnd('2026-02', 1), '2026-02-28');       // calendar months still work
  assert.throws(() => U.cycleDayOf(29), /1 to 28/);
});

test('an expense made on Dec 2 belongs to November, and Dec 25 starts December', async () => {
  const a = await seeded({ today: '2026-12-02', cycleDay: 25 });
  const mk = (date, amount) => a.d.createExpense({ date, description: 'x', amount, potId: a.commercial.id, categoryId: a.transport.id });
  await mk('2026-11-24', 100);   // October
  await mk('2026-11-25', 200);   // November
  await mk('2026-12-02', 300);   // November
  await mk('2026-12-24', 400);   // November
  await mk('2026-12-25', 500);   // December
  assert.equal(await a.d.currentMonth(), '2026-11');
  const nov = await a.reports.month('2026-11');
  assert.equal(nov.spending, 900);
  assert.equal(nov.from, '2026-11-25');
  assert.equal(nov.to, '2026-12-24');
  assert.equal((await a.reports.month('2026-10')).spending, 100);
  assert.equal((await a.reports.month('2026-12')).spending, 500);
  assert.equal((await a.reports.month('2026-11')).previousSpending, 100);
});

test('income follows the same cycle; the salary day setting can be changed through the API', async () => {
  const a = await seeded({ today: '2026-12-02', cycleDay: 25 });
  await a.d.createIncome({ date: '2026-11-25', type: 'SALARY', amount: 100000 });
  assert.equal((await a.reports.month('2026-11')).income, 100000);
  assert.equal((await a.reports.month('2026-12')).income, 0);
  const s = await a.call('GET', '/settings');
  assert.deepEqual([s.json.cycleDay, s.json.currentMonth], [25, '2026-11']);
  assert.equal((await a.call('PUT', '/settings', { body: { cycleDay: 40 } })).status, 400);
  const put = await a.call('PUT', '/settings', { body: { cycleDay: 1 } });
  assert.deepEqual([put.json.cycleDay, put.json.currentMonth], [1, '2026-12']);
  assert.equal((await a.reports.month('2026-11')).income, 100000); // Nov 25 is still inside calendar November
});

test('bills are only auto-created from the current cycle onward', async () => {
  const a = await seeded({ today: '2026-12-02', cycleDay: 25 });
  assert.ok((await a.d.billsList('2026-11')).length > 0);   // current cycle
  assert.equal((await a.d.billsList('2026-10')).length, 0); // past: never auto-filled
});

test('month-end reminder fires on the last day of the cycle (Dec 24), not on Dec 31', async () => {
  const a = await seeded({ today: '2026-12-24', cycleDay: 25 });
  await a.d.catchUp();
  assert.equal((await a.d.notifications()).filter((n) => n.month === '2026-11').length, 1);
  const b = await seeded({ today: '2026-12-31', cycleDay: 25 });
  await b.d.catchUp();
  assert.equal((await b.d.notifications()).length, 0);
});

test('CSV export of one cycle holds only its dates and labels them with the cycle month', async () => {
  const a = await seeded({ today: '2026-12-02', cycleDay: 25 });
  await a.d.createExpense({ date: '2026-12-02', description: 'in nov', amount: 10, potId: a.commercial.id, categoryId: a.transport.id });
  await a.d.createExpense({ date: '2026-12-26', description: 'in dec', amount: 20, potId: a.commercial.id, categoryId: a.transport.id });
  const out = await a.call('GET', '/export', { query: 'ym=2026-11' });
  const text = out.body.toString('utf8');
  assert.match(text, /EXPENSE,2026-11,2026-12-02,in nov/);
  assert.doesNotMatch(text, /in dec/);
});

test('balance: income - bills - savings, Peoples kept aside, the rest is the Commercial account', async () => {
  const a = await seeded({ today: '2026-12-02', cycleDay: 25 });
  await a.d.updatePot(a.peoples.id, { name: 'Peoples', defaultBudget: 60000 });
  await a.d.updatePot(a.commercial.id, { name: 'Commercial', defaultBudget: 0 });
  for (const t of await a.d.templates()) await a.d.deleteTemplate(t.id);
  await a.d.createTemplate({ name: 'Rent', defaultAmount: 84000 });
  await a.d.createIncome({ date: '2026-11-25', type: 'SALARY', amount: 259000 });
  await a.d.createSaving({ month: '2026-11', amount: 15000 });
  await a.d.createExpense({ date: '2026-12-02', description: 'lunch', amount: 200, potId: a.commercial.id, categoryId: a.transport.id });
  const r = (await a.reports.month('2026-11')).accounts;
  assert.equal(r.afterBills, 175000);
  assert.equal(r.afterSavings, 160000);
  assert.equal(r.others[0].left, 60000);
  assert.deepEqual([r.commercial.available, r.commercial.left], [100000, 99800]);
});

test('safe to spend per day = Commercial left / days left in the cycle (today included)', async () => {
  const a = await seeded({ today: '2026-12-15', cycleDay: 25 });   // 10 days left: Dec 15..Dec 24
  await a.d.updatePot(a.peoples.id, { name: 'Peoples', defaultBudget: 60000 });
  await a.d.updatePot(a.commercial.id, { name: 'Commercial', defaultBudget: 0 });
  for (const t of await a.d.templates()) await a.d.deleteTemplate(t.id);
  await a.d.createIncome({ date: '2026-11-25', type: 'SALARY', amount: 100000 });
  const r = await a.reports.month('2026-11');
  assert.equal(r.daysLeft, 10);
  assert.equal(r.safePerDay, 4000);                                // (100000 - 60000) / 10
  assert.equal((await a.reports.month('2026-10')).safePerDay, null);
});
