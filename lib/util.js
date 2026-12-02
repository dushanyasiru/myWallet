'use strict';

class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}
const bad = (m) => new ApiError(400, m);
const notFound = (what) => new ApiError(404, `${what} not found`);

/* ---- money: everything is calculated in integer cents, stored/returned as numbers with 2 decimals ---- */
const toCents = (v) => Math.round(Number(v || 0) * 100);
const fromCents = (c) => Math.round(c) / 100;
const sumC = (list, f) => list.reduce((s, x) => s + toCents(f(x)), 0);

/** Validates a request amount: required, a number, never negative, max 2 decimals. Returns a number. */
function amountOf(v, field = 'amount') {
  if (v === undefined || v === null || v === '') throw bad(`${field} must not be null`);
  const n = typeof v === 'number' ? v : Number(String(v).trim());
  if (!Number.isFinite(n)) throw bad(`${field} must be a number`);
  if (n < 0) throw bad(`${field} must not be negative`);
  const c = Math.round(n * 100);
  if (Math.abs(n * 100 - c) > 1e-6) throw bad(`${field} must have at most 2 decimals`);
  if (n >= 1e12) throw bad(`${field} is too large`);
  return fromCents(c);
}

function textOf(v, field, { max = 255, required = true } = {}) {
  const s = v === undefined || v === null ? '' : String(v).trim();
  if (!s && required) throw bad(`${field} must not be blank`);
  if (s.length > max) throw bad(`${field} is too long (max ${max} characters)`);
  return s;
}

function idOf(v, field) {
  const n = Number(v);
  if (v === undefined || v === null || !Number.isFinite(n) || n <= 0) throw bad(`${field} must not be null`);
  return n;
}

function oneOf(v, list, field) {
  if (!list.includes(v)) throw bad(`${field} must be one of ${list.join(', ')}`);
  return v;
}

/* ---- dates and months (calendar months, "YYYY-MM") ---- */
const pad2 = (n) => String(n).padStart(2, '0');

function dateOf(v, field = 'date') {
  if (typeof v !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(v)) throw bad(`${field} must be a date like 2026-12-01`);
  const d = new Date(`${v}T00:00:00Z`);
  if (Number.isNaN(d.getTime()) || d.toISOString().slice(0, 10) !== v) throw bad(`${field} is not a real date`);
  return v;
}

function monthOf(v) {
  if (typeof v !== 'string' || !/^\d{4}-(0[1-9]|1[0-2])$/.test(v)) throw bad('Month must look like 2026-11');
  return v;
}

function shiftMonth(ym, delta) {
  const [y, m] = ym.split('-').map(Number);
  const t = y * 12 + (m - 1) + delta;
  return `${String(Math.floor(t / 12)).padStart(4, '0')}-${pad2((t % 12) + 1)}`;
}
/**
 * A "month" is a pay cycle that starts on `day` (the salary day, 1..28). Month "2026-11" with day 25 runs
 * 2026-11-25 .. 2026-12-24. With day 1 it is the plain calendar month.
 */
const cycleDayOf = (v, field = 'cycleDay') => {
  const n = Number(v);
  if (!Number.isInteger(n) || n < 1 || n > 28) throw bad(`${field} must be a whole day from 1 to 28`);
  return n;
};
function monthStart(ym, day = 1) { return `${ym}-${pad2(day)}`; }
function monthEnd(ym, day = 1) {
  if (day <= 1) {
    const [y, m] = ym.split('-').map(Number);
    return `${ym}-${pad2(new Date(Date.UTC(y, m, 0)).getUTCDate())}`;
  }
  return `${shiftMonth(ym, 1)}-${pad2(day - 1)}`;
}
const inRange = (d, from, to) => typeof d === 'string' && d >= from && d <= to;
/** Which month (pay cycle) a date belongs to. */
const monthKeyOf = (date, day = 1) => (Number(date.slice(8, 10)) >= day ? date.slice(0, 7) : shiftMonth(date.slice(0, 7), -1));
function addDays(date, n) {
  const t = new Date(`${date}T00:00:00Z`);
  t.setUTCDate(t.getUTCDate() + n);
  return t.toISOString().slice(0, 10);
}

function monthLabel(ym) {
  const [y, m] = ym.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, 1)).toLocaleDateString('en-GB', { month: 'long', year: 'numeric', timeZone: 'UTC' });
}
/** "25 Nov – 24 Dec 2026" (empty for calendar months) */
function cycleLabel(ym, day = 1) {
  if (day <= 1) return '';
  const f = (d) => new Date(`${d}T00:00:00Z`).toLocaleDateString('en-GB', { day: 'numeric', month: 'short', timeZone: 'UTC' });
  const to = monthEnd(ym, day);
  return `${f(monthStart(ym, day))} – ${f(to)} ${to.slice(0, 4)}`;
}

/** "Rs 12,500" (decimals only when needed) */
function rs(v) {
  const n = Number(v || 0);
  const whole = Math.abs(n - Math.round(n)) < 1e-9;
  return 'Rs ' + n.toLocaleString('en-US', { minimumFractionDigits: whole ? 0 : 2, maximumFractionDigits: whole ? 0 : 2 });
}

/** "Today" in the household's time zone. Tests pass a fixed clock instead. */
function makeClock(tz = 'Asia/Colombo') {
  const fmt = new Intl.DateTimeFormat('en-CA', { timeZone: tz, year: 'numeric', month: '2-digit', day: '2-digit' });
  return { today: () => fmt.format(new Date()) };
}

/** Ids fit in 15 digits (Google Sheets keeps 15 significant digits). */
function newId(used) {
  for (;;) {
    const id = Date.now() * 100 + Math.floor(Math.random() * 100);
    if (!used.has(id)) return id;
  }
}

module.exports = {
  ApiError, bad, notFound, toCents, fromCents, sumC, amountOf, textOf, idOf, oneOf, pad2, dateOf, monthOf,
  shiftMonth, monthStart, monthEnd, inRange, monthLabel, rs, makeClock, newId, cycleDayOf, monthKeyOf, addDays, cycleLabel,
};
