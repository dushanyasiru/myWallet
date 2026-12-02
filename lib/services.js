'use strict';
const { Db } = require('./db');
const { createDomain } = require('./domain');
const { createReports } = require('./reports');
const { createCsv } = require('./csv');
const { monthSheet, buildXlsx } = require('./sheetmodel');
const { createSheetSync, TAB_PREFIX } = require('./gsync');
const U = require('./util');

/** Wires storage + rules + reports + export/import together. */
function createServices({ backend, clock, google, defaultCycleDay }) {
  const db = new Db(backend);
  const d = createDomain(db, clock, defaultCycleDay);
  const reports = createReports(db, d, clock);
  const csv = createCsv(db, d);
  const sync = createSheetSync(google);

  async function monthData(ym) {
    return {
      report: await reports.month(ym),
      incomes: await d.incomeFor(ym),
      bills: await d.billsList(ym),
      expenses: await d.expensesMonth(ym),
    };
  }

  /** Months of `year` up to the current month that hold any data (at least one month is always returned). */
  async function monthsWithData(year) {
    const now = await d.currentMonth();
    const out = [];
    for (let m = 1; m <= 12; m++) {
      const ym = `${String(year).padStart(4, '0')}-${U.pad2(m)}`;
      if (ym > now) break;
      const r = await reports.month(ym);
      if (r.income || r.billsTotal || r.spending || r.savings) out.push(ym);
    }
    if (!out.length) out.push(String(year) === now.slice(0, 4) ? now : `${String(year).padStart(4, '0')}-01`);
    return out;
  }

  /** .xlsx workbook with one tab per month, titled like "December 2026". */
  async function workbook(months) {
    const sheets = [];
    for (const ym of months) sheets.push(monthSheet(U.monthLabel(ym), ym, await monthData(ym)));
    return buildXlsx(sheets);
  }

  /** Copies the month reports into "Wallet YYYY-MM" tabs of the Google Sheet. */
  async function syncReports(months) {
    const tabs = new Map();
    for (const ym of months) tabs.set(TAB_PREFIX + ym, monthSheet(U.monthLabel(ym), ym, await monthData(ym)));
    return sync.writeTabs(tabs);
  }

  return { db, d, reports, csv, google, monthData, monthsWithData, workbook, syncReports };
}

module.exports = { createServices };
