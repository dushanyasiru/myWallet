'use strict';
const U = require('./util');
const { ApiError, bad } = U;

const NO_CONTENT = Symbol('no-content');
const file = (body, filename, type) => ({ __file: { body, filename, type } });

function multipartFile(buf, contentType) {
  const m = /boundary=(?:"([^"]+)"|([^;]+))/i.exec(contentType || '');
  if (!m) return null;
  const boundary = Buffer.from('--' + (m[1] || m[2]));
  let pos = buf.indexOf(boundary);
  while (pos !== -1) {
    const next = buf.indexOf(boundary, pos + boundary.length);
    if (next === -1) break;
    const part = buf.subarray(pos + boundary.length, next);
    const headEnd = part.indexOf('\r\n\r\n');
    if (headEnd !== -1 && /filename=/i.test(part.subarray(0, headEnd).toString('latin1'))) {
      let body = part.subarray(headEnd + 4);
      if (body.length >= 2 && body[body.length - 2] === 13 && body[body.length - 1] === 10) body = body.subarray(0, body.length - 2);
      return body;
    }
    pos = next;
  }
  return null;
}

/** The REST API. `dispatch` is pure (no HTTP objects), so the tests can call it directly. */
function createApi({ services, env = process.env, clock }) {
  const { d, reports, csv } = services;
  const routes = [];
  const route = (method, pattern, fn) => routes.push({ method, re: new RegExp('^' + pattern.replace(/:(\w+)/g, '(?<$1>[^/]+)') + '/?$'), fn });
  const id = (c) => U.idOf(c.params.id, 'id');
  const ym = (c) => U.monthOf(c.q.get('ym'));

  route('GET', '/ping', () => ({ status: 'ok' }));

  // ---- pots (budgets first: "/pots/budgets" must not be read as an id)
  route('GET', '/pots/budgets', async (c) => d.effectiveBudgets(ym(c)));
  route('PUT', '/pots/budgets', (c) => d.setBudget(c.body));
  route('POST', '/pots/copy-last-month', (c) => d.copyLastMonth(ym(c)));
  route('GET', '/pots', async () => (await d.pots()).map(d.strip));
  route('POST', '/pots', (c) => d.createPot(c.body));
  route('PUT', '/pots/:id', (c) => d.updatePot(id(c), c.body));
  route('DELETE', '/pots/:id', async (c) => { await d.deletePot(id(c)); return NO_CONTENT; });

  route('GET', '/categories', async () => (await d.categories()).map(d.strip));
  route('POST', '/categories', (c) => d.createCategory(c.body));
  route('PUT', '/categories/:id', (c) => d.updateCategory(id(c), c.body));
  route('DELETE', '/categories/:id', async (c) => { await d.deleteCategory(id(c)); return NO_CONTENT; });

  // ---- expenses
  route('GET', '/expenses/suggest', async (c) => (await d.suggest(c.q.get('q'))) || NO_CONTENT);
  route('GET', '/expenses', (c) => (c.q.get('ym') ? d.expensesMonth(ym(c)) : d.expensesRecent(c.q.get('recent') || 10)));
  route('POST', '/expenses', (c) => d.createExpense(c.body));
  route('PUT', '/expenses/:id', (c) => d.updateExpense(id(c), c.body));
  route('DELETE', '/expenses/:id', async (c) => { await d.deleteExpense(id(c)); return NO_CONTENT; });

  // ---- income + savings
  route('GET', '/income', async (c) => (await d.incomeFor(ym(c))).map(d.strip));
  route('POST', '/income', (c) => d.createIncome(c.body));
  route('PUT', '/income/:id', (c) => d.updateIncome(id(c), c.body));
  route('DELETE', '/income/:id', async (c) => { await d.deleteIncome(id(c)); return NO_CONTENT; });
  route('GET', '/savings', async (c) => (await d.savingsFor(ym(c))).map(d.strip));
  route('POST', '/savings', (c) => d.createSaving(c.body));
  route('PUT', '/savings/:id', (c) => d.updateSaving(id(c), c.body));
  route('DELETE', '/savings/:id', async (c) => { await d.deleteSaving(id(c)); return NO_CONTENT; });

  // ---- bills
  route('GET', '/bills', (c) => d.billsList(ym(c)));
  route('POST', '/bills', (c) => d.createBill(c.body));
  route('PUT', '/bills/:id', (c) => d.updateBill(id(c), c.body));
  route('DELETE', '/bills/:id', async (c) => { await d.deleteBill(id(c)); return NO_CONTENT; });
  route('GET', '/bill-templates/total', async () => ({ total: await d.templatesTotal() }));
  route('GET', '/bill-templates', async () => (await d.templates()).map(d.strip));
  route('POST', '/bill-templates', (c) => d.createTemplate(c.body));
  route('PUT', '/bill-templates/:id', (c) => d.updateTemplate(id(c), c.body));
  route('DELETE', '/bill-templates/:id', async (c) => { await d.deleteTemplate(id(c)); return NO_CONTENT; });

  // ---- loans
  route('GET', '/loans', () => d.loanSummary());
  route('POST', '/loans', (c) => d.createLoan(c.body));
  route('DELETE', '/loans/repayments/:id', (c) => d.deleteRepayment(id(c)));
  route('PUT', '/loans/:id', (c) => d.updateLoan(id(c), c.body));
  route('DELETE', '/loans/:id', async (c) => { await d.deleteLoan(id(c)); return NO_CONTENT; });
  route('POST', '/loans/:id/repayments', (c) => d.addRepayment(id(c), c.body));

  // ---- reports
  route('GET', '/reports/month', (c) => reports.month(ym(c)));
  route('GET', '/reports/year', (c) => {
    const y = Number(c.q.get('y'));
    if (!Number.isInteger(y) || y < 2000 || y > 2200) throw bad('Year out of range');
    return reports.year(y);
  });

  // ---- export / import
  async function range(c) {
    if (c.q.get('ym')) { const m = ym(c); return { ...(await d.range(m)), name: `wallet-${m}`, months: [m] }; }
    const y = Number(c.q.get('y'));
    if (Number.isInteger(y) && y >= 2000 && y <= 2200) {
      const first = await d.range(`${y}-01`), last = await d.range(`${y}-12`);
      return { from: first.from, to: last.to, name: `wallet-${y}`, year: y, months: Array.from({ length: 12 }, (_, i) => `${y}-${U.pad2(i + 1)}`), whole: true };
    }
    throw bad('Give ym=2026-11 or y=2026');
  }
  route('GET', '/settings', () => d.settings());
  route('PUT', '/settings', async (c) => { if (c.body.cycleDay !== undefined) await d.setCycleDay(c.body.cycleDay); return d.settings(); });
  route('GET', '/export/xlsx', async (c) => {
    const r = await range(c);
    const months = r.whole ? await services.monthsWithData(r.year) : r.months;
    return file(await services.workbook(months), `${r.name}.xlsx`, 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet');
  });
  route('GET', '/export', async (c) => {
    const r = await range(c);
    const only = c.q.get('kind') === 'expenses';
    const body = '﻿' + (await csv.exportCsv(r.from, r.to, only, r.months)); // BOM so Excel reads UTF-8
    return file(Buffer.from(body, 'utf8'), `${r.name}${only ? '-expenses' : ''}.csv`, 'text/csv; charset=utf-8');
  });
  route('POST', '/import', async (c) => {
    const buf = multipartFile(c.raw, c.contentType);
    if (!buf || !buf.length) throw bad('Choose a CSV file');
    return csv.importCsv(buf.toString('utf8'));
  });

  // ---- notifications
  route('GET', '/notifications', () => d.notifications());
  route('POST', '/notifications/:id/read', (c) => d.markRead(id(c)));
  route('GET', '/cron/month-end', async () => { await d.catchUp(); return { ok: true }; });

  // ---- Google Sheet: report tabs
  route('GET', '/sheets/status', () => services.google.status());
  route('POST', '/sheets/sync', async (c) => {
    const r = await range(c);
    const months = r.whole ? await services.monthsWithData(r.year) : r.months;
    const tabs = await services.syncReports(months);
    return { tabs, url: services.google.status().sheetUrl };
  });

  // one request at a time per instance, so "create the month's bills" or "upsert a budget" can never race itself
  let tail = Promise.resolve();
  const serial = (fn) => { const run = tail.then(fn); tail = run.catch(() => {}); return run; };

  const cronSecret = String(env.CRON_SECRET || '').trim();
  const json = (status, obj) => ({ status, headers: { 'Content-Type': 'application/json; charset=utf-8' }, body: JSON.stringify(obj) });

  async function dispatch({ method, path, query, headers = {}, raw = Buffer.alloc(0) }) {
    try {
      const p = path.replace(/^\/api/, '') || '/';
      // no login: the only protected route is the cron job, and only when CRON_SECRET is set
      if (p.startsWith('/cron/') && cronSecret && headers.authorization !== `Bearer ${cronSecret}`) {
        return json(401, { error: 'Not allowed' });
      }
      const r = routes.find((x) => x.method === method && x.re.test(p));
      if (!r) {
        return json(routes.some((x) => x.re.test(p)) ? 405 : 404, { error: 'Not found' });
      }
      const contentType = headers['content-type'] || '';
      let body = {};
      if (raw.length && /json/i.test(contentType)) {
        try { body = JSON.parse(raw.toString('utf8')); } catch { throw bad('Invalid request: check dates, amounts and ids'); }
        if (body === null || typeof body !== 'object') throw bad('Invalid request: check dates, amounts and ids');
      }
      const ctx = { q: query, body, raw, contentType, params: r.re.exec(p).groups || {} };
      const out = await serial(() => r.fn(ctx));
      if (out === NO_CONTENT) return { status: 204, headers: {}, body: '' };
      if (out && out.__file) {
        const f = out.__file;
        return { status: 200, headers: { 'Content-Type': f.type, 'Content-Disposition': `attachment; filename="${f.filename}"` }, body: f.body };
      }
      return json(200, out);
    } catch (e) {
      if (e instanceof ApiError) return json(e.status, { error: e.message });
      console.error('Unexpected error:', e);
      return json(500, { error: 'Something went wrong. Please try again.' });
    }
  }

  return { dispatch, clock };
}

module.exports = { createApi, multipartFile };
