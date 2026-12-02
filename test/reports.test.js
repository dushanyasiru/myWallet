'use strict';
const test = require('node:test');
const assert = require('node:assert/strict');
const zlib = require('zlib');
const { seeded } = require('./helpers');

const NOV = '2026-11', OCT = '2026-10';

async function expense(a, date, description, amount, pot, cat) {
  return a.d.createExpense({ date, description, amount, potId: pot.id, categoryId: cat.id });
}

test('month totals are calculated from entries', async () => {
  const a = await seeded();
  await a.d.createIncome({ date: '2026-11-01', type: 'SALARY', source: 'Salary', amount: 200000 });
  await a.d.createIncome({ date: '2026-11-10', type: 'OTHER', source: 'Freelance', amount: 15000.5 });
  await a.d.createTemplate({ name: 'Rent', defaultAmount: 60000 });
  await a.d.createTemplate({ name: 'SLT', defaultAmount: 5000 });
  // the seeded bill list (11 bills at Rs 0) is part of every month; remove it so the numbers match the old scenario
  for (const t of (await a.d.templates()).filter((t) => t.defaultAmount === 0)) await a.d.deleteTemplate(t.id);
  await a.d.createSaving({ month: NOV, amount: 10000 });
  await expense(a, '2026-11-02', 'car fuel', 8000, a.commercial, a.transport);
  await expense(a, '2026-11-05', 'vegetables', 3500.25, a.peoples, a.groceries);
  await expense(a, '2026-12-01', 'next month, must be ignored', 999, a.peoples, a.groceries);

  const rent = (await a.d.billsList(NOV)).find((b) => b.name === 'Rent');
  await a.d.updateBill(rent.id, { status: 'PAID', paidDate: '2026-11-03' });

  const r = await a.reports.month(NOV);
  assert.equal(r.income, 215000.5);
  assert.equal(r.salary, 200000);
  assert.equal(r.otherIncome, 15000.5);
  assert.equal(r.billsTotal, 65000);
  assert.equal(r.billsPaid, 60000);
  assert.equal(r.billsPending, 5000);
  assert.equal(r.spending, 11500.25);
  assert.equal(r.savings, 10000);
  assert.equal(r.moneyLeft, 128500.25);              // income - bills - spending - savings
  assert.equal(r.balanceAfterBills, 150000.5);       // Bal 1
  assert.equal(r.unallocated, 70000.5);              // Bal 1 - savings - pot budgets (50 000 + 20 000)
  assert.deepEqual(r.pendingBills.map((b) => b.name), ['SLT']);
});

test('editing or deleting an expense changes the totals, nothing is stored', async () => {
  const a = await seeded();
  await expense(a, '2026-11-02', 'fuel', 1000, a.commercial, a.transport);
  const e = (await a.d.expensesRecent(1))[0];
  assert.equal((await a.reports.month(NOV)).spending, 1000);
  await a.d.updateExpense(e.id, { date: e.date, description: e.description, amount: 1500, potId: a.commercial.id, categoryId: a.transport.id });
  assert.equal((await a.reports.month(NOV)).spending, 1500);
  await a.d.deleteExpense(e.id);
  assert.equal((await a.reports.month(NOV)).spending, 0);
});

test('pot budget vs actual, and the over flag', async () => {
  const a = await seeded();
  await a.d.setBudget({ month: NOV, potId: a.commercial.id, amount: 10000 });
  await expense(a, '2026-11-02', 'a', 7000, a.commercial, a.transport);
  await expense(a, '2026-11-03', 'b', 4000, a.commercial, a.transport);   // 11 000 > 10 000
  await expense(a, '2026-11-03', 'c', 5000, a.peoples, a.groceries);      // default budget 20 000
  const r = await a.reports.month(NOV);
  const c = r.pots.find((p) => p.name === 'Commercial'), p = r.pots.find((x) => x.name === 'Peoples');
  assert.deepEqual([c.budget, c.spent, c.remaining, c.over], [10000, 11000, -1000, true]);
  assert.deepEqual([p.budget, p.remaining, p.over], [20000, 15000, false]);
  assert.equal(r.budgetTotal, 30000);
});

test('spending exactly the budget is not over', async () => {
  const a = await seeded();
  await a.d.setBudget({ month: NOV, potId: a.commercial.id, amount: 5000 });
  await expense(a, '2026-11-02', 'a', 5000, a.commercial, a.transport);
  assert.equal((await a.reports.month(NOV)).pots[0].over, false);
});

test('setting a budget twice updates it, it does not add a second one', async () => {
  const a = await seeded();
  await a.d.setBudget({ month: NOV, potId: a.commercial.id, amount: 1000 });
  await a.d.setBudget({ month: NOV, potId: a.commercial.id, amount: 2000 });
  assert.equal((await a.d.effectiveBudgets(NOV))[a.commercial.id], 2000);
  assert.equal((await a.services.db.list('pot_budgets')).length, 1);
});

test('category comparison with the previous month', async () => {
  const a = await seeded();
  await expense(a, '2026-10-05', 'fuel', 5000, a.commercial, a.transport);
  await expense(a, '2026-10-06', 'food', 4000, a.commercial, a.groceries);
  await expense(a, '2026-11-05', 'fuel', 7000, a.commercial, a.transport);
  await expense(a, '2026-11-06', 'food', 1000, a.commercial, a.groceries);
  const r = await a.reports.month(NOV);
  const t = r.categories.find((c) => c.name === 'Transport'), g = r.categories.find((c) => c.name === 'Groceries');
  assert.deepEqual([t.trend, t.change], ['up', 2000]);
  assert.deepEqual([g.trend, g.change], ['down', -3000]);
  assert.equal(r.previousSpending, 9000);
  assert.equal(r.previousYm, OCT);
  assert.equal(r.categories[0].name, 'Transport'); // biggest first
});

test('top 10 expenses are sorted and limited', async () => {
  const a = await seeded();
  for (let i = 1; i <= 12; i++) await expense(a, `2026-11-${String(i).padStart(2, '0')}`, `item ${i}`, i * 100, a.commercial, a.transport);
  const top = (await a.reports.month(NOV)).topExpenses;
  assert.equal(top.length, 10);
  assert.equal(top[0].amount, 1200);
  assert.equal(top[9].amount, 300);
});

test('year view: 12 months, totals, over-budget months', async () => {
  const a = await seeded();
  await a.d.setBudget({ month: '2026-03', potId: a.commercial.id, amount: 1000 });
  await expense(a, '2026-03-05', 'a', 1500, a.commercial, a.transport); // over in March
  await expense(a, '2026-06-05', 'b', 900, a.commercial, a.transport);
  await a.d.createIncome({ date: '2026-03-01', type: 'SALARY', amount: 100000 });
  await a.d.createSaving({ month: '2026-06', amount: 2500 });
  const y = await a.reports.year(2026);
  assert.equal(y.months.length, 12);
  assert.deepEqual(y.overBudgetMonths, ['2026-03']);
  assert.deepEqual(y.months[2].overPots, ['Commercial']);
  assert.equal(y.totals.spending, 2400);
  assert.equal(y.totals.income, 100000);
  assert.equal(y.totals.savings, 2500);
  assert.equal(y.totals.left, 95100);
  assert.equal(y.months[2].spending, (await a.reports.month('2026-03')).spending);
});

test('loans: per-person balances, repayments, settling', async () => {
  const a = await seeded();
  const l1 = await a.d.createLoan({ person: 'Nimal', direction: 'LENT', amount: 10000, date: '2026-10-01' });
  await a.d.createLoan({ person: 'nimal ', direction: 'BORROWED', amount: 2000, date: '2026-10-05' });
  await a.d.addRepayment(l1.id, { date: '2026-10-20', amount: 4000 });
  const bal = await a.d.loanBalances(true);
  assert.equal(bal.length, 1); // "Nimal" and "nimal " are the same person
  assert.deepEqual([bal[0].lent, bal[0].borrowed, bal[0].net], [6000, 2000, 4000]);
  await assert.rejects(() => a.d.addRepayment(l1.id, { date: '2026-10-21', amount: 7000 }), /more than the balance/);
  const settled = await a.d.addRepayment(l1.id, { date: '2026-10-25', amount: 6000 });
  assert.equal(settled.status, 'SETTLED');
  assert.equal(settled.balance, 0);
  const open = (await a.reports.month(NOV)).openLoans;
  assert.equal(open.length, 1);
  assert.equal(open[0].net, -2000);
  await assert.rejects(() => a.d.updateLoan(l1.id, { person: 'Nimal', direction: 'LENT', amount: 100, date: '2026-10-01' }), /already been repaid/);
});

test('copy last month copies budgets and pending bill amounts, and never duplicates', async () => {
  const a = await seeded({ today: '2026-11-15' });
  for (const t of (await a.d.templates())) await a.d.deleteTemplate(t.id);
  const rent = await a.d.createTemplate({ name: 'Rent', defaultAmount: 60000 });
  await a.d.setBudget({ month: OCT, potId: a.commercial.id, amount: 42000 });
  await a.services.db.insert('bill_entries', { templateId: rent.id, name: 'Rent', month: OCT, amount: 65000, status: 'PENDING', paidDate: null });
  await a.d.copyLastMonth(NOV);
  assert.equal((await a.d.effectiveBudgets(NOV))[a.commercial.id], 42000);
  assert.equal((await a.d.billsList(NOV)).length, 1);
  assert.equal((await a.d.billsList(NOV))[0].amount, 65000);
  await a.d.copyLastMonth(NOV);
  assert.equal((await a.d.billsList(NOV)).length, 1);
});

test('paid bills are not changed by copy last month', async () => {
  const a = await seeded();
  for (const t of (await a.d.templates())) await a.d.deleteTemplate(t.id);
  const rent = await a.d.createTemplate({ name: 'Rent', defaultAmount: 60000 });
  await a.services.db.insert('bill_entries', { templateId: rent.id, name: 'Rent', month: OCT, amount: 65000, status: 'PENDING', paidDate: null });
  const nov = (await a.d.billsList(NOV))[0];
  await a.d.updateBill(nov.id, { status: 'PAID', paidDate: '2026-11-02' });
  await a.d.copyLastMonth(NOV);
  assert.equal((await a.d.billsList(NOV))[0].amount, 60000); // still the paid amount
});

test('bills of past months are never auto-created', async () => {
  const a = await seeded({ today: '2026-11-15' });
  assert.equal((await a.d.billsList('2026-09')).length, 0);
  assert.ok((await a.d.billsList('2026-11')).length > 0);
});

test('month-end reminder lists pending bills once per month', async () => {
  const a = await seeded();
  for (const t of (await a.d.templates())) await a.d.deleteTemplate(t.id);
  await a.d.createTemplate({ name: 'Rent', defaultAmount: 60000 });
  assert.equal(await a.d.monthEnd(NOV), true);
  assert.equal(await a.d.monthEnd(NOV), false);
  const n = await a.d.notifications();
  assert.equal(n.length, 1);
  assert.equal(n[0].title, 'Month-end report ready');
  assert.match(n[0].body, /Rent Rs 60,000/);
});

test('month-end job runs on the last day, and catches up in the first days of the next month', async () => {
  const last = await seeded({ today: '2026-11-30' });
  await last.d.notifications();
  assert.equal((await last.services.db.list('notifications')).length, 1);
  const early = await seeded({ today: '2026-12-02' });
  await early.d.notifications();
  assert.equal((await early.services.db.list('notifications'))[0].month, NOV);
  const mid = await seeded({ today: '2026-11-15' });
  await mid.d.notifications();
  assert.equal((await mid.services.db.list('notifications')).length, 0);
});

test('category suggestion learns from past descriptions, then falls back to keywords', async () => {
  const a = await seeded();
  await expense(a, '2026-11-02', 'car fuel', 8000, a.commercial, a.groceries); // the user filed it under Groceries
  assert.equal((await a.d.suggest('Car fuel again')).name, 'Groceries');      // history wins over keywords
  assert.equal((await a.d.suggest('petrol')).name, 'Transport');              // keyword fallback
  assert.equal(await a.d.suggest('zzzz'), null);
});

test('xlsx workbook: valid zip, one tab per month, calculated totals, escaped text', async () => {
  const a = await seeded();
  await a.d.createIncome({ date: '2026-11-01', type: 'SALARY', source: 'Salary', amount: 259000 });
  await a.d.createTemplate({ name: 'Rent', defaultAmount: 60000 });
  for (const t of (await a.d.templates()).filter((t) => t.defaultAmount === 0)) await a.d.deleteTemplate(t.id);
  await expense(a, '2026-11-02', 'R&D <fuel>', 3000, a.commercial, a.transport);
  await expense(a, '2026-10-02', 'oct fuel', 500, a.commercial, a.transport);

  const buf = await a.services.workbook([OCT, NOV]);
  // read the zip's central directory
  const entries = {};
  let end = buf.length - 22;
  assert.equal(buf.readUInt32LE(end), 0x06054b50);
  const n = buf.readUInt16LE(end + 10);
  let p = buf.readUInt32LE(end + 16);
  for (let i = 0; i < n; i++) {
    const nameLen = buf.readUInt16LE(p + 28), off = buf.readUInt32LE(p + 42), size = buf.readUInt32LE(p + 20);
    const name = buf.toString('utf8', p + 46, p + 46 + nameLen);
    const dataStart = off + 30 + buf.readUInt16LE(off + 26) + buf.readUInt16LE(off + 28);
    const data = buf.subarray(dataStart, dataStart + size);
    assert.equal(zlib.crc32 ? zlib.crc32(data) >>> 0 : buf.readUInt32LE(p + 16), buf.readUInt32LE(p + 16), 'crc matches');
    entries[name] = data.toString('utf8');
    p += 46 + nameLen;
  }
  assert.ok(entries['[Content_Types].xml'] && entries['xl/workbook.xml'] && entries['xl/styles.xml']);
  assert.match(entries['xl/workbook.xml'], /October 2026/);
  assert.match(entries['xl/workbook.xml'], /November 2026/);
  const nov = entries['xl/worksheets/sheet2.xml'];
  assert.match(nov, /<v>259000<\/v>/);              // total income
  assert.match(nov, /Bal 1 \(income - bills\)/);
  assert.match(nov, /<v>199000<\/v>/);              // Bal 1 = 259000 - 60000
  assert.match(nov, /R&amp;D &lt;fuel&gt;/);
  assert.ok(!entries['xl/worksheets/sheet1.xml'].includes('R&amp;D'));
  assert.deepEqual(await a.services.monthsWithData(2026), [OCT, NOV]);
});
