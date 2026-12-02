'use strict';
const U = require('./util');
const { bad, notFound } = U;

const strip = ({ _row, deleted, ...rest }) => rest;
const byRow = (a, b) => a._row - b._row;
const bySort = (a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0) || a._row - b._row;
const cmp = (a, b) => (a < b ? -1 : a > b ? 1 : 0);

const KEYWORDS = {
  transport: ['fuel', 'petrol', 'diesel', 'bus', 'train', 'uber', 'pickme', 'taxi', 'parking', 'toll', 'tuk'],
  groceries: ['grocery', 'groceries', 'vegetable', 'vegetables', 'rice', 'keells', 'cargills', 'supermarket', 'fruit', 'egg', 'eggs'],
  baby: ['baby', 'diaper', 'diapers', 'nappy', 'formula', 'pampers'],
  'eating out & snacks': ['lunch', 'dinner', 'breakfast', 'kottu', 'restaurant', 'cafe', 'tea', 'snack', 'snacks', 'pizza', 'burger', 'coffee'],
  health: ['medicine', 'pharmacy', 'doctor', 'hospital', 'clinic', 'channel'],
  home: ['repair', 'gas', 'cleaning', 'furniture', 'plumber'],
  pet: ['dog', 'cat', 'vet', 'pet'],
  'personal & clothes': ['shirt', 'clothes', 'salon', 'haircut', 'shoes', 'dress'],
  outings: ['movie', 'trip', 'outing', 'cinema', 'beach'],
  'business/promo': ['promo', 'ad', 'ads', 'boost', 'facebook', 'marketing'],
};

/** All household rules. Nothing here keeps state: every total is recomputed from the rows. */
function createDomain(db, clock, defaultCycleDay = 25) {
  // ================================================================ settings: the pay cycle
  async function cycleDay() {
    const s = (await db.list('settings')).filter((x) => x.key === 'cycleDay').sort(byRow)[0];
    return s ? U.cycleDayOf(s.value) : defaultCycleDay;
  }
  async function setCycleDay(v) {
    const day = U.cycleDayOf(v);
    const s = (await db.list('settings')).filter((x) => x.key === 'cycleDay').sort(byRow)[0];
    if (s) await db.update('settings', s.id, { value: String(day) });
    else await db.insert('settings', { key: 'cycleDay', value: String(day) });
    return settings();
  }
  /** First and last date of a month (pay cycle). */
  async function range(ym) {
    const day = await cycleDay();
    return { from: U.monthStart(ym, day), to: U.monthEnd(ym, day), day };
  }
  async function monthOfDate(date) { return U.monthKeyOf(date, await cycleDay()); }
  /** The month that today belongs to. */
  async function currentMonth() { return monthOfDate(clock.today()); }
  async function settings() {
    const day = await cycleDay();
    const ym = await currentMonth();
    return { cycleDay: day, currentMonth: ym, today: clock.today(), cycleLabel: U.cycleLabel(ym, day) };
  }

  // ================================================================ pots
  const pots = async () => (await db.list('pots')).sort(bySort);

  async function pot(id) {
    const p = await db.get('pots', id);
    if (!p) throw notFound('Pot');
    return p;
  }

  async function createPot(b) {
    const all = await pots();
    return strip(await db.insert('pots', {
      name: U.textOf(b.name, 'name', { max: 100 }),
      defaultBudget: U.amountOf(b.defaultBudget, 'defaultBudget'),
      active: b.active === undefined || b.active === null ? true : !!b.active,
      sortOrder: Number.isInteger(b.sortOrder) ? b.sortOrder : all.length + 1,
    }));
  }

  async function updatePot(id, b) {
    await pot(id);
    const patch = { name: U.textOf(b.name, 'name', { max: 100 }), defaultBudget: U.amountOf(b.defaultBudget, 'defaultBudget') };
    if (b.active !== undefined && b.active !== null) patch.active = !!b.active;
    if (Number.isInteger(b.sortOrder)) patch.sortOrder = b.sortOrder;
    return strip(await db.update('pots', id, patch));
  }

  /** A pot that already holds expenses is only hidden, so history keeps its meaning. */
  async function deletePot(id) {
    await pot(id);
    if ((await db.list('expenses')).some((e) => e.potId === id)) {
      await db.update('pots', id, { active: false });
      return;
    }
    for (const b of (await db.list('pot_budgets')).filter((x) => x.potId === id)) await db.remove('pot_budgets', b.id);
    await db.remove('pots', id);
  }

  /** potId -> budget for the month: that month's own budget, otherwise the pot's default. */
  async function effectiveBudgets(ym, allPots) {
    const explicit = {};
    for (const r of (await db.list('pot_budgets')).filter((x) => x.month === ym).sort(byRow)) {
      if (!(r.potId in explicit)) explicit[r.potId] = r.amount;
    }
    const out = {};
    for (const p of allPots || (await pots())) out[p.id] = U.fromCents(U.toCents(explicit[p.id] ?? p.defaultBudget));
    return out;
  }

  async function setBudget(b) {
    const p = await pot(U.idOf(b.potId, 'potId'));
    const month = U.monthOf(b.month);
    const amount = U.amountOf(b.amount);
    const existing = (await db.list('pot_budgets')).filter((x) => x.potId === p.id && x.month === month).sort(byRow)[0];
    const rec = existing ? await db.update('pot_budgets', existing.id, { amount }) : await db.insert('pot_budgets', { potId: p.id, month, amount });
    return strip(rec);
  }

  /** New month: copy last month's budgets and bill amounts. */
  async function copyLastMonth(ym) {
    const prev = U.shiftMonth(ym, -1);
    const all = await pots();
    const prevBudgets = await effectiveBudgets(prev, all);
    let budgetsCopied = 0;
    for (const p of all) {
      if (!p.active) continue;
      await setBudget({ month: ym, potId: p.id, amount: prevBudgets[p.id] });
      budgetsCopied++;
    }
    const billsCopied = await copyBills(ym);
    return { month: ym, budgetsCopied, billsCopied };
  }

  // ================================================================ categories
  const categories = async () => (await db.list('categories')).sort(bySort);

  async function category(id) {
    const c = await db.get('categories', id);
    if (!c) throw notFound('Category');
    return c;
  }

  async function createCategory(b) {
    const all = await categories();
    return strip(await db.insert('categories', {
      name: U.textOf(b.name, 'name', { max: 100 }),
      active: b.active === undefined || b.active === null ? true : !!b.active,
      sortOrder: Number.isInteger(b.sortOrder) ? b.sortOrder : all.length + 1,
    }));
  }

  async function updateCategory(id, b) {
    await category(id);
    const patch = { name: U.textOf(b.name, 'name', { max: 100 }) };
    if (b.active !== undefined && b.active !== null) patch.active = !!b.active;
    if (Number.isInteger(b.sortOrder)) patch.sortOrder = b.sortOrder;
    return strip(await db.update('categories', id, patch));
  }

  async function deleteCategory(id) {
    await category(id);
    if ((await db.list('expenses')).some((e) => e.categoryId === id)) await db.update('categories', id, { active: false });
    else await db.remove('categories', id);
  }

  // ================================================================ fixed bills
  const templates = async () => (await db.list('bill_templates')).sort(bySort);

  async function templatesTotal() {
    return U.fromCents(U.sumC((await templates()).filter((t) => t.active), (t) => t.defaultAmount));
  }

  async function template(id) {
    const t = await db.get('bill_templates', id);
    if (!t) throw notFound('Bill template');
    return t;
  }

  async function createTemplate(b) {
    const all = await templates();
    return strip(await db.insert('bill_templates', {
      name: U.textOf(b.name, 'name'),
      defaultAmount: U.amountOf(b.defaultAmount, 'defaultAmount'),
      active: b.active === undefined || b.active === null ? true : !!b.active,
      sortOrder: Number.isInteger(b.sortOrder) ? b.sortOrder : all.length + 1,
    }));
  }

  async function updateTemplate(id, b) {
    await template(id);
    const patch = { name: U.textOf(b.name, 'name'), defaultAmount: U.amountOf(b.defaultAmount, 'defaultAmount') };
    if (b.active !== undefined && b.active !== null) patch.active = !!b.active;
    if (Number.isInteger(b.sortOrder)) patch.sortOrder = b.sortOrder;
    return strip(await db.update('bill_templates', id, patch));
  }

  async function deleteTemplate(id) {
    await template(id);
    await db.remove('bill_templates', id);
  }

  /** Entries of one month. If parallel requests ever created a template's entry twice, only the first counts. */
  async function entriesFor(ym) {
    const seen = new Set();
    return (await db.list('bill_entries')).filter((e) => e.month === ym).sort(byRow).filter((e) => {
      if (e.templateId === null) return true;
      if (seen.has(e.templateId)) return false;
      seen.add(e.templateId);
      return true;
    });
  }

  /** Creates the month's entries from active templates (default amount) when they do not exist yet. */
  async function ensureMonth(ym) {
    const have = new Set((await entriesFor(ym)).filter((e) => e.templateId !== null).map((e) => e.templateId));
    const missing = (await templates()).filter((t) => t.active && !have.has(t.id));
    await db.insertMany('bill_entries', missing.map((t) => ({
      templateId: t.id, name: t.name, month: ym, amount: t.defaultAmount, status: 'PENDING', paidDate: null,
    })));
  }

  const billView = (e) => ({ id: e.id, templateId: e.templateId, name: e.name, month: e.month, amount: e.amount, status: e.status, paidDate: e.paidDate });

  /** Past months are never auto-filled, so history stays as recorded. */
  async function billsList(ym) {
    if (ym >= await currentMonth()) await ensureMonth(ym);
    return (await entriesFor(ym)).map(billView);
  }

  async function bill(id) {
    const e = await db.get('bill_entries', id);
    if (!e) throw notFound('Bill');
    return e;
  }

  async function createBill(b) {
    return billView(await db.insert('bill_entries', {
      templateId: null, name: U.textOf(b.name, 'name'), month: U.monthOf(b.month), amount: U.amountOf(b.amount),
      status: 'PENDING', paidDate: null,
    }));
  }

  async function updateBill(id, b) {
    const e = await bill(id);
    const patch = {};
    if (b.name !== undefined && b.name !== null && String(b.name).trim()) patch.name = U.textOf(b.name, 'name');
    if (b.amount !== undefined && b.amount !== null && b.amount !== '') patch.amount = U.amountOf(b.amount);
    const paid = b.paidDate ? U.dateOf(b.paidDate, 'paidDate') : null;
    if (b.status !== undefined && b.status !== null) {
      patch.status = U.oneOf(b.status, ['PENDING', 'PAID'], 'status');
      patch.paidDate = patch.status === 'PAID' ? (paid || e.paidDate || clock.today()) : null;
    } else if (paid && e.status === 'PAID') {
      patch.paidDate = paid;
    }
    return billView(await db.update('bill_entries', id, patch));
  }

  async function deleteBill(id) {
    await bill(id);
    await db.remove('bill_entries', id);
  }

  /**
   * Copy last month's bill amounts into ym: pending entries get last month's amount, missing ones are created.
   * Paid entries are never touched. Returns how many entries were created or changed.
   */
  async function copyBills(ym) {
    await ensureMonth(ym);
    const prev = await entriesFor(U.shiftMonth(ym, -1));
    const cur = await entriesFor(ym);
    const byTemplate = new Map(cur.filter((e) => e.templateId !== null).map((e) => [e.templateId, e]));
    const oneOffs = new Set(cur.filter((e) => e.templateId === null).map((e) => e.name.toLowerCase()));
    const toInsert = [];
    let touched = 0;
    for (const p of prev) {
      if (p.templateId !== null) {
        const c = byTemplate.get(p.templateId);
        if (!c) {
          toInsert.push({ templateId: p.templateId, name: p.name, month: ym, amount: p.amount, status: 'PENDING', paidDate: null });
          touched++;
        } else if (c.status === 'PENDING' && U.toCents(c.amount) !== U.toCents(p.amount)) {
          await db.update('bill_entries', c.id, { amount: p.amount });
          touched++;
        }
      } else if (!oneOffs.has(p.name.toLowerCase())) {
        toInsert.push({ templateId: null, name: p.name, month: ym, amount: p.amount, status: 'PENDING', paidDate: null });
        touched++;
      }
    }
    await db.insertMany('bill_entries', toInsert);
    return touched;
  }

  // ================================================================ expenses
  async function expenseViews(list) {
    const pm = new Map((await pots()).map((p) => [p.id, p.name]));
    const cm = new Map((await categories()).map((c) => [c.id, c.name]));
    return list.map((e) => ({
      id: e.id, date: e.date, description: e.description, amount: e.amount,
      potId: e.potId, potName: pm.get(e.potId) ?? '?', categoryId: e.categoryId, categoryName: cm.get(e.categoryId) ?? '?',
    }));
  }

  async function expensesRecent(n) {
    const size = Math.max(1, Math.min(Number(n) || 10, 200));
    const list = (await db.list('expenses')).sort((a, b) => cmp(b.date, a.date) || b._row - a._row).slice(0, size);
    return expenseViews(list);
  }

  async function expensesMonth(ym) {
    const { from, to } = await range(ym);
    return expenseViews((await db.list('expenses')).filter((e) => U.inRange(e.date, from, to)).sort((a, b) => cmp(a.date, b.date) || a._row - b._row));
  }

  async function expenseBody(b) {
    const e = {
      date: U.dateOf(b.date),
      description: U.textOf(b.description, 'description'),
      amount: U.amountOf(b.amount),
      potId: U.idOf(b.potId, 'potId'),
      categoryId: U.idOf(b.categoryId, 'categoryId'),
    };
    await pot(e.potId);
    await category(e.categoryId);
    return e;
  }

  async function createExpense(b) {
    const rec = await db.insert('expenses', await expenseBody(b));
    return (await expenseViews([rec]))[0];
  }

  async function updateExpense(id, b) {
    if (!(await db.get('expenses', id))) throw notFound('Expense');
    const rec = await db.update('expenses', id, await expenseBody(b));
    return (await expenseViews([rec]))[0];
  }

  async function deleteExpense(id) {
    if (!(await db.get('expenses', id))) throw notFound('Expense');
    await db.remove('expenses', id);
  }

  /** Most frequent category among past expenses sharing a word with the description; falls back to a keyword list. */
  async function suggest(q) {
    if (!q || !String(q).trim()) return null;
    const words = [...new Set(String(q).toLowerCase().split(/[^\p{L}\p{N}]+/u).filter((w) => w.length >= 3))].slice(0, 6);
    const cats = (await categories()).filter((c) => c.active);
    const byId = new Map(cats.map((c) => [c.id, c]));
    const score = new Map();
    const all = await db.list('expenses');
    for (const w of words) {
      for (const e of all) if (e.description.toLowerCase().includes(w)) score.set(e.categoryId, (score.get(e.categoryId) || 0) + 1);
    }
    let best = null;
    for (const [id, s] of score) if (byId.has(id) && (best === null || s > score.get(best))) best = id;
    if (best !== null) return { categoryId: best, name: byId.get(best).name };
    const byName = new Map(cats.map((c) => [c.name.toLowerCase(), c]));
    for (const [name, keys] of Object.entries(KEYWORDS)) {
      const c = byName.get(name);
      if (c && words.some((w) => keys.includes(w))) return { categoryId: c.id, name: c.name };
    }
    return null;
  }

  // ================================================================ income + savings
  function incomeBody(b) {
    const type = U.oneOf(b.type, ['SALARY', 'OTHER'], 'type');
    return {
      date: U.dateOf(b.date), type,
      source: U.textOf(b.source, 'source', { required: false }) || (type === 'SALARY' ? 'Salary' : 'Other'),
      amount: U.amountOf(b.amount),
      note: U.textOf(b.note, 'note', { required: false }) || null,
    };
  }

  async function incomeFor(ym) {
    const { from, to } = await range(ym);
    return (await db.list('income')).filter((i) => U.inRange(i.date, from, to)).sort((a, b) => cmp(a.date, b.date) || a._row - b._row);
  }
  const createIncome = async (b) => strip(await db.insert('income', incomeBody(b)));
  async function updateIncome(id, b) {
    if (!(await db.get('income', id))) throw notFound('Income');
    return strip(await db.update('income', id, incomeBody(b)));
  }
  async function deleteIncome(id) {
    if (!(await db.get('income', id))) throw notFound('Income');
    await db.remove('income', id);
  }

  const savingBody = (b) => ({ month: U.monthOf(b.month), amount: U.amountOf(b.amount), note: U.textOf(b.note, 'note', { required: false }) || null });
  const savingsFor = async (ym) => (await db.list('savings')).filter((s) => s.month === ym).sort(byRow);
  const createSaving = async (b) => strip(await db.insert('savings', savingBody(b)));
  async function updateSaving(id, b) {
    if (!(await db.get('savings', id))) throw notFound('Saving');
    return strip(await db.update('savings', id, savingBody(b)));
  }
  async function deleteSaving(id) {
    if (!(await db.get('savings', id))) throw notFound('Saving');
    await db.remove('savings', id);
  }

  // ================================================================ loans (balances are always derived)
  function loanView(l, reps) {
    const repaid = U.sumC(reps, (r) => r.amount);
    return {
      id: l.id, person: l.person, direction: l.direction, amount: l.amount, date: l.date, note: l.note, status: l.status,
      repaid: U.fromCents(repaid), balance: U.fromCents(U.toCents(l.amount) - repaid),
      repayments: reps.map((r) => ({ id: r.id, loanId: r.loanId, date: r.date, amount: r.amount, note: r.note })),
    };
  }

  async function repaymentsByLoan() {
    const map = new Map();
    for (const r of (await db.list('repayments')).sort((a, b) => cmp(a.date, b.date) || a._row - b._row)) {
      if (!map.has(r.loanId)) map.set(r.loanId, []);
      map.get(r.loanId).push(r);
    }
    return map;
  }

  async function loanViews() {
    const by = await repaymentsByLoan();
    return (await db.list('loans')).sort((a, b) => cmp(b.date, a.date) || b._row - a._row).map((l) => loanView(l, by.get(l.id) || []));
  }

  /** Per person: outstanding lent, outstanding borrowed, net (positive = they owe you). */
  async function loanBalances(onlyOutstanding) {
    const people = new Map();
    for (const v of await loanViews()) {
      const key = v.person.trim().toLowerCase();
      if (!people.has(key)) people.set(key, { person: v.person.trim(), lent: 0, borrowed: 0 });
      const p = people.get(key);
      if (v.direction === 'LENT') p.lent += U.toCents(v.balance); else p.borrowed += U.toCents(v.balance);
    }
    const out = [];
    for (const p of people.values()) {
      if (onlyOutstanding && p.lent === 0 && p.borrowed === 0) continue;
      out.push({ person: p.person, lent: U.fromCents(p.lent), borrowed: U.fromCents(p.borrowed), net: U.fromCents(p.lent - p.borrowed) });
    }
    return out;
  }

  async function loanSummary() {
    return { people: await loanBalances(false), loans: await loanViews() };
  }

  const loanBody = (b) => ({
    person: U.textOf(b.person, 'person', { max: 100 }), direction: U.oneOf(b.direction, ['LENT', 'BORROWED'], 'direction'),
    amount: U.amountOf(b.amount), date: U.dateOf(b.date), note: U.textOf(b.note, 'note', { required: false }) || null,
  });

  async function loan(id) {
    const l = await db.get('loans', id);
    if (!l) throw notFound('Loan');
    return l;
  }

  async function refreshStatus(l) {
    const reps = (await db.list('repayments')).filter((r) => r.loanId === l.id);
    const status = U.toCents(l.amount) - U.sumC(reps, (r) => r.amount) <= 0 ? 'SETTLED' : 'OPEN';
    if (status !== l.status) await db.update('loans', l.id, { status });
    return reps;
  }

  async function createLoan(b) {
    const l = await db.insert('loans', { ...loanBody(b), status: 'OPEN' });
    await refreshStatus(l);
    return loanView(l, []);
  }

  async function updateLoan(id, b) {
    const l = await loan(id);
    const body = loanBody(b);
    const reps = (await db.list('repayments')).filter((r) => r.loanId === id);
    const repaid = U.sumC(reps, (r) => r.amount);
    if (U.toCents(body.amount) < repaid) throw bad(`Amount cannot be less than what has already been repaid (${U.rs(U.fromCents(repaid))})`);
    const updated = await db.update('loans', id, body);
    await refreshStatus(updated);
    return loanView(updated, await repaymentsFor(l.id));
  }

  async function repaymentsFor(loanId) {
    return (await db.list('repayments')).filter((r) => r.loanId === loanId).sort((a, b) => cmp(a.date, b.date) || a._row - b._row);
  }

  async function deleteLoan(id) {
    await loan(id);
    for (const r of (await db.list('repayments')).filter((x) => x.loanId === id)) await db.remove('repayments', r.id);
    await db.remove('loans', id);
  }

  async function addRepayment(loanId, b) {
    const l = await loan(loanId);
    const amount = U.amountOf(b.amount);
    if (amount <= 0) throw bad('Repayment must be more than zero');
    const date = U.dateOf(b.date);
    const balance = U.toCents(l.amount) - U.sumC(await repaymentsFor(loanId), (r) => r.amount);
    if (U.toCents(amount) > balance) throw bad(`Repayment is more than the balance (${U.rs(U.fromCents(balance))})`);
    await db.insert('repayments', { loanId, date, amount, note: U.textOf(b.note, 'note', { required: false }) || null });
    await refreshStatus(l);
    return loanView(await loan(loanId), await repaymentsFor(loanId));
  }

  async function deleteRepayment(id) {
    const r = await db.get('repayments', id);
    if (!r) throw notFound('Repayment');
    const l = await loan(r.loanId);
    await db.remove('repayments', id);
    await refreshStatus(l);
    return loanView(await loan(l.id), await repaymentsFor(l.id));
  }

  // ================================================================ notifications (month-end reminder)
  async function monthEnd(ym) {
    const exists = (await db.list('notifications')).some((n) => n.type === 'MONTH_END' && n.month === ym);
    if (exists) return false;
    if (ym >= await currentMonth()) await ensureMonth(ym);
    const all = await entriesFor(ym);
    const pending = all.filter((e) => e.status === 'PENDING');
    let body = all.length === 0 ? 'No bills were recorded for this month.'
      : pending.length === 0 ? 'All bills are paid.'
        : `Pending bills (${pending.length}, ${U.rs(U.fromCents(U.sumC(pending, (e) => e.amount)))}): ${pending.map((e) => `${e.name} ${U.rs(e.amount)}`).join('; ')}`;
    if (body.length > 1900) body = `${body.slice(0, 1900)}...`;
    await db.insert('notifications', { type: 'MONTH_END', title: 'Month-end report ready', body, month: ym, createdAt: new Date().toISOString(), readAt: null });
    return true;
  }

  /** On the last day of the pay cycle, and (in case nobody opened the app) in the first 5 days of the next one. */
  async function catchUp() {
    const today = clock.today();
    const { from, to } = await range(await currentMonth());
    const ym = await currentMonth();
    if (today === to) await monthEnd(ym);
    if (today <= U.addDays(from, 4)) await monthEnd(U.shiftMonth(ym, -1));
  }

  async function notifications() {
    await catchUp();
    return (await db.list('notifications')).sort((a, b) => b._row - a._row).map(strip);
  }

  async function markRead(id) {
    const n = await db.get('notifications', id);
    if (!n) throw notFound('Notification');
    return strip(n.readAt ? n : await db.update('notifications', id, { readAt: new Date().toISOString() }));
  }

  return {
    strip, currentMonth, cycleDay, setCycleDay, range, monthOfDate, settings,
    pots, pot, createPot, updatePot, deletePot, effectiveBudgets, setBudget, copyLastMonth,
    categories, category, createCategory, updateCategory, deleteCategory,
    templates, templatesTotal, createTemplate, updateTemplate, deleteTemplate,
    entriesFor, ensureMonth, billView, billsList, createBill, updateBill, deleteBill, copyBills,
    expenseViews, expensesRecent, expensesMonth, createExpense, updateExpense, deleteExpense, suggest,
    incomeFor, createIncome, updateIncome, deleteIncome, savingsFor, createSaving, updateSaving, deleteSaving,
    loanViews, loanBalances, loanSummary, createLoan, updateLoan, deleteLoan, addRepayment, deleteRepayment,
    monthEnd, catchUp, notifications, markRead,
  };
}

module.exports = { createDomain, strip };
