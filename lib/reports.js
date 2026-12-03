'use strict';
const U = require('./util');

const cmp = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
const groupSum = (list, key) => {
  const m = new Map();
  for (const e of list) m.set(key(e), (m.get(key(e)) || 0) + U.toCents(e.amount));
  return m;
};
const total = (map) => [...map.values()].reduce((s, v) => s + v, 0);

/**
 * Month and year reports. Every figure is computed here from the underlying rows
 * (expenses, income, bill entries, savings, loans); nothing is stored, so totals cannot drift.
 */
function createReports(db, d, clock) {
  /** One line per active pot, plus any inactive pot that still has spending in the period. */
  async function potLines(ym, spentByPot) {
    const all = await d.pots();
    const budgets = await d.effectiveBudgets(ym, all);
    const out = [];
    for (const p of all) {
      const spent = spentByPot.get(p.id) || 0;
      if (!p.active && spent === 0) continue;
      const budget = U.toCents(budgets[p.id]);
      out.push({ potId: p.id, name: p.name, budget: U.fromCents(budget), spent: U.fromCents(spent), remaining: U.fromCents(budget - spent), over: spent > budget, _b: budget });
    }
    return out;
  }
  const clean = (lines) => lines.map(({ _b, ...rest }) => rest);

  async function month(ym) {
    if (ym >= await d.currentMonth()) await d.ensureMonth(ym);
    const { from, to } = await d.range(ym), prev = U.shiftMonth(ym, -1), prevR = await d.range(prev);

    const inc = (await db.list('income')).filter((i) => U.inRange(i.date, from, to));
    const salary = U.sumC(inc.filter((i) => i.type === 'SALARY'), (i) => i.amount);
    const other = U.sumC(inc.filter((i) => i.type !== 'SALARY'), (i) => i.amount);
    const income = salary + other;

    const entries = await d.entriesFor(ym);
    const billsTotal = U.sumC(entries, (e) => e.amount);
    const billsPaid = U.sumC(entries.filter((e) => e.status === 'PAID'), (e) => e.amount);

    const expenses = await db.list('expenses');
    const monthEx = expenses.filter((e) => U.inRange(e.date, from, to));
    const spentByPot = groupSum(monthEx, (e) => e.potId);
    const spending = total(spentByPot);
    const pots = await potLines(ym, spentByPot);
    const budgetTotal = pots.reduce((s, p) => s + p._b, 0);

    const saved = U.sumC(await d.savingsFor(ym), (s) => s.amount);
    const left = income - billsTotal - spending - saved;
    const afterBills = income - billsTotal;
    const unallocated = afterBills - saved - budgetTotal;

    // Where the money sits: after bills and savings, the other pots (e.g. Peoples, kept at its monthly budget) are set
    // aside, and what remains belongs to the "Commercial" account, from which its own spending is taken.
    const commercial = pots.find((p) => /commercial/i.test(p.name));
    const afterSavings = afterBills - saved;
    const setAside = pots.filter((p) => p !== commercial).reduce((s, p) => s + p._b, 0);
    const comAvail = afterSavings - setAside;
    const accounts = {
      afterBills: U.fromCents(afterBills), savings: U.fromCents(saved), afterSavings: U.fromCents(afterSavings),
      others: clean(pots.filter((p) => p !== commercial)).map((p) => ({ name: p.name, kept: p.budget, spent: p.spent, left: p.remaining })),
      commercial: commercial ? { name: commercial.name, available: U.fromCents(comAvail), spent: commercial.spent, left: U.fromCents(comAvail - U.toCents(commercial.spent)) } : null,
    };

    // "Safe to spend per day": what is left in the Commercial account divided by the days left in this cycle (today included)
    let daysLeft = null, safePerDay = null;
    if (ym === await d.currentMonth()) {
      daysLeft = Math.round((new Date(`${to}T00:00:00Z`) - new Date(`${clock.today()}T00:00:00Z`)) / 86400000) + 1;
      if (accounts.commercial && daysLeft > 0) safePerDay = U.fromCents(Math.floor(Math.max(0, U.toCents(accounts.commercial.left)) / daysLeft));
    }

    const curByCat = groupSum(monthEx, (e) => e.categoryId);
    const prevByCat = groupSum(expenses.filter((e) => U.inRange(e.date, prevR.from, prevR.to)), (e) => e.categoryId);
    const names = new Map((await d.categories()).map((c) => [c.id, c.name]));
    const catIds = new Set([...curByCat.keys(), ...prevByCat.keys()]);
    const categories = [...catIds].map((id) => {
      const c = curByCat.get(id) || 0, p = prevByCat.get(id) || 0;
      const trend = p === 0 && c > 0 ? 'new' : c > p ? 'up' : c < p ? 'down' : 'same';
      return { categoryId: id, name: names.get(id) ?? '?', amount: U.fromCents(c), previous: U.fromCents(p), change: U.fromCents(c - p), trend };
    }).sort((a, b) => b.amount - a.amount || cmp(a.name, b.name));

    const top = monthEx.slice().sort((a, b) => U.toCents(b.amount) - U.toCents(a.amount) || a._row - b._row).slice(0, 10);

    return {
      ym, previousYm: prev, from, to,
      income: U.fromCents(income), salary: U.fromCents(salary), otherIncome: U.fromCents(other),
      billsTotal: U.fromCents(billsTotal), billsPaid: U.fromCents(billsPaid), billsPending: U.fromCents(billsTotal - billsPaid),
      spending: U.fromCents(spending), savings: U.fromCents(saved), budgetTotal: U.fromCents(budgetTotal), moneyLeft: U.fromCents(left),
      balanceAfterBills: U.fromCents(afterBills), unallocated: U.fromCents(unallocated),
      previousSpending: U.fromCents(total(prevByCat)),
      pots: clean(pots), accounts, daysLeft, safePerDay, categories,
      topExpenses: await d.expenseViews(top),
      pendingBills: entries.filter((e) => e.status === 'PENDING').map(d.billView),
      openLoans: await d.loanBalances(true),
    };
  }

  async function year(y) {
    const months = Array.from({ length: 12 }, (_, i) => `${String(y).padStart(4, '0')}-${U.pad2(i + 1)}`);
    const savings = await db.list('savings');
    const incomes = await db.list('income');
    const expenses = await db.list('expenses');

    const rows = [];
    const over = [];
    for (const ym of months) {
      const { from, to } = await d.range(ym);
      // same de-duplication as the month report
      const billsC = U.sumC(await d.entriesFor(ym), (e) => e.amount);
      const spentByPot = groupSum(expenses.filter((e) => U.inRange(e.date, from, to)), (e) => e.potId);
      const pots = await potLines(ym, spentByPot);
      const spending = total(spentByPot);
      const inc = U.sumC(incomes.filter((i) => U.inRange(i.date, from, to)), (i) => i.amount);
      const sv = U.sumC(savings.filter((s) => s.month === ym), (s) => s.amount);
      const overPots = pots.filter((p) => p.over).map((p) => p.name);
      if (overPots.length) over.push(ym);
      rows.push({
        ym, income: inc, bills: billsC, spending, savings: sv, budget: pots.reduce((s, p) => s + p._b, 0),
        left: inc - billsC - spending - sv, overBudget: overPots.length > 0, overPots,
      });
    }
    const out = (r) => ({ ...r, income: U.fromCents(r.income), bills: U.fromCents(r.bills), spending: U.fromCents(r.spending),
      savings: U.fromCents(r.savings), budget: U.fromCents(r.budget), left: U.fromCents(r.left) });
    const sum = (k) => rows.reduce((s, r) => s + r[k], 0);
    return {
      year: y, months: rows.map(out),
      totals: out({ ym: String(y), income: sum('income'), bills: sum('bills'), spending: sum('spending'), savings: sum('savings'),
        budget: sum('budget'), left: sum('left'), overBudget: over.length > 0, overPots: [] }),
      overBudgetMonths: over,
    };
  }

  return { month, year };
}

module.exports = { createReports };
