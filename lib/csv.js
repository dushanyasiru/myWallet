'use strict';
const U = require('./util');

/** Minimal RFC 4180 parser: quoted fields, doubled quotes, commas/newlines inside quotes, BOM. */
function parse(text) {
  const rows = [];
  if (!text) return rows;
  if (text.charCodeAt(0) === 0xfeff) text = text.slice(1);
  let row = [], cur = '', quoted = false;
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (quoted) {
      if (c === '"') {
        if (text[i + 1] === '"') { cur += '"'; i++; } else quoted = false;
      } else cur += c;
    } else if (c === '"') quoted = true;
    else if (c === ',') { row.push(cur); cur = ''; }
    else if (c === '\n' || c === '\r') {
      if (c === '\r' && text[i + 1] === '\n') i++;
      row.push(cur); cur = ''; rows.push(row); row = [];
    } else cur += c;
  }
  if (cur.length > 0 || row.length > 0) { row.push(cur); rows.push(row); }
  return rows;
}

function cell(v) {
  let s = v === undefined || v === null ? '' : String(v);
  if (s && '=+@'.includes(s[0])) s = `'${s}`; // stop spreadsheet formula injection
  if (/[",\r\n]/.test(s)) s = `"${s.replace(/"/g, '""')}"`;
  return s;
}
const line = (cells) => cells.map(cell).join(',') + '\r\n';

const MONTHS = ['jan', 'feb', 'mar', 'apr', 'may', 'jun', 'jul', 'aug', 'sep', 'oct', 'nov', 'dec'];

function ymd(y, m, d) {
  const s = `${String(y).padStart(4, '0')}-${U.pad2(m)}-${U.pad2(d)}`;
  const dt = new Date(`${s}T00:00:00Z`);
  return !Number.isNaN(dt.getTime()) && dt.toISOString().slice(0, 10) === s ? s : null;
}

function parseDate(s) {
  const t = String(s || '').trim();
  let m;
  if ((m = t.match(/^(\d{4})-(\d{1,2})-(\d{1,2})$/))) return ymd(+m[1], +m[2], +m[3]);
  if ((m = t.match(/^(\d{4})\/(\d{1,2})\/(\d{1,2})$/))) return ymd(+m[1], +m[2], +m[3]);
  if ((m = t.match(/^(\d{1,2})[/.-](\d{1,2})[/.-](\d{4})$/))) return ymd(+m[3], +m[2], +m[1]); // day first
  if ((m = t.match(/^(\d{1,2}) ([A-Za-z]{3,}),? (\d{4})$/))) { const i = MONTHS.indexOf(m[2].slice(0, 3).toLowerCase()); return i < 0 ? null : ymd(+m[3], i + 1, +m[1]); }
  if ((m = t.match(/^([A-Za-z]{3,}) (\d{1,2}),? (\d{4})$/))) { const i = MONTHS.indexOf(m[1].slice(0, 3).toLowerCase()); return i < 0 ? null : ymd(+m[3], i + 1, +m[2]); }
  return null;
}

function parseAmount(s) {
  const t = String(s || '').replace(/rs\.?|lkr/gi, '').replace(/,/g, '').replace(/\s/g, '').trim();
  if (!t) throw new Error('missing amount');
  if (!/^-?\d*\.?\d+$/.test(t)) throw new Error(`unreadable amount '${s}'`);
  const n = Number(t);
  if (n < 0) throw new Error('amount cannot be negative');
  if (!/^\d*(\.\d{1,2})?$/.test(t)) throw new Error('amount has more than 2 decimals');
  if (n >= 1e12) throw new Error('amount is too large');
  return U.fromCents(U.toCents(n));
}

function createCsv(db, d) {
  /** @param expensesOnly true = the layout /api/import reads (date, description, amount, pot, category) */
  async function exportCsv(from, to, expensesOnly, monthList) {
    const day = await d.cycleDay();
    const ex = await d.expenseViews((await db.list('expenses')).filter((e) => U.inRange(e.date, from, to))
      .sort((a, b) => (a.date < b.date ? -1 : a.date > b.date ? 1 : 0) || a._row - b._row));
    if (expensesOnly) {
      return line(['date', 'description', 'amount', 'pot', 'category']) + ex.map((e) => line([e.date, e.description, e.amount.toFixed(2), e.potName, e.categoryName])).join('');
    }
    const months = new Set(monthList || []);
    if (!monthList) for (let m = U.monthKeyOf(from, day); m <= U.monthKeyOf(to, day); m = U.shiftMonth(m, 1)) months.add(m);
    let out = line(['type', 'month', 'date', 'description', 'amount', 'pot', 'category', 'status']);
    for (const i of (await db.list('income')).filter((x) => U.inRange(x.date, from, to)).sort((a, b) => a._row - b._row)) {
      out += line(['INCOME', U.monthKeyOf(i.date, day), i.date, (i.source || '') + (i.note ? ` - ${i.note}` : ''), i.amount.toFixed(2), '', '', i.type]);
    }
    for (const b of (await db.list('bill_entries')).filter((x) => months.has(x.month)).sort((a, b2) => a._row - b2._row)) {
      out += line(['BILL', b.month, b.paidDate || '', b.name, b.amount.toFixed(2), '', '', b.status]);
    }
    for (const e of ex) out += line(['EXPENSE', U.monthKeyOf(e.date, day), e.date, e.description, e.amount.toFixed(2), e.potName, e.categoryName, '']);
    for (const s of (await db.list('savings')).filter((x) => months.has(x.month)).sort((a, b) => a._row - b._row)) {
      out += line(['SAVING', s.month, '', s.note || '', s.amount.toFixed(2), '', '', '']);
    }
    return out;
  }

  /** CSV: date, description, amount, pot, category (header row optional). Unknown pots/categories are created. */
  async function importCsv(text) {
    const rows = parse(text);
    if (!rows.length) return { imported: 0, duplicates: 0, skipped: 0, errors: ['The file is empty'] };
    let cDate = 0, cDesc = 1, cAmt = 2, cPot = 3, cCat = 4, first = 0;
    if (!parseDate((rows[0] || [])[0])) {
      first = 1;
      const lower = rows[0].map((s) => s.trim().toLowerCase());
      const idx = (n, f) => (lower.indexOf(n) >= 0 ? lower.indexOf(n) : f);
      cDate = idx('date', cDate); cDesc = idx('description', cDesc); cAmt = idx('amount', cAmt); cPot = idx('pot', cPot); cCat = idx('category', cCat);
    }
    const pots = new Map((await d.pots()).map((p) => [p.name.toLowerCase(), p]));
    const cats = new Map((await d.categories()).map((c) => [c.name.toLowerCase(), c]));
    const defaultPot = (await d.pots()).find((p) => p.active);
    const existing = new Set((await db.list('expenses')).map((e) => `${e.date}|${e.description}|${U.toCents(e.amount)}|${e.potId}`));
    const toSave = [];
    const errors = [];
    let duplicates = 0, skipped = 0;
    const at = (r, i) => (i < r.length && r[i] != null ? r[i] : '');

    for (let i = first; i < rows.length; i++) {
      const r = rows[i];
      if (r.every((c) => !String(c).trim())) continue;
      try {
        const date = parseDate(at(r, cDate));
        if (!date) throw new Error(`unreadable date '${at(r, cDate)}'`);
        const amount = parseAmount(at(r, cAmt));
        const desc = at(r, cDesc).trim();
        if (!desc) throw new Error('missing description');
        const potName = at(r, cPot).trim();
        let pot = potName ? pots.get(potName.toLowerCase()) : defaultPot;
        if (!pot) {
          if (!potName) throw new Error('no pot given and no pots exist');
          pot = await d.createPot({ name: potName, defaultBudget: 0, active: true });
          pots.set(pot.name.toLowerCase(), pot);
        }
        const catName = at(r, cCat).trim() || 'Other';
        let cat = cats.get(catName.toLowerCase());
        if (!cat) {
          cat = await d.createCategory({ name: catName, active: true });
          cats.set(cat.name.toLowerCase(), cat);
        }
        const text255 = desc.length > 255 ? desc.slice(0, 255) : desc;
        const key = `${date}|${text255}|${U.toCents(amount)}|${pot.id}`;
        if (existing.has(key)) { duplicates++; continue; }
        existing.add(key);
        toSave.push({ date, description: text255, amount, potId: pot.id, categoryId: cat.id });
      } catch (e) {
        skipped++;
        if (errors.length < 50) errors.push(`Line ${i + 1}: ${e.message}`);
      }
    }
    await db.insertMany('expenses', toSave);
    return { imported: toSave.length, duplicates, skipped, errors };
  }

  return { exportCsv, importCsv };
}

module.exports = { parse, parseDate, parseAmount, createCsv, cell };
