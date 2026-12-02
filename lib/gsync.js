'use strict';
const { S } = require('./sheetmodel');

const TAB_PREFIX = 'Wallet ';

/**
 * One-way copy of the month reports into "Wallet YYYY-MM" tabs of the Google Sheet.
 * Only tabs with that prefix are ever created, cleared or written, so the owner's own tabs
 * (and the "db_*" data tabs) are never touched.
 */
function createSheetSync(google) {
  const bg = (r, g, b) => ({ backgroundColor: { red: r, green: g, blue: b } });
  const number = { numberFormat: { type: 'NUMBER', pattern: '#,##0.00' } };

  function values(sheet) {
    return sheet.rows.map((row) => row.map((c) => (c === null || c === undefined || c.v === null || c.v === undefined ? '' : c.v)));
  }

  /** Clears the tab (values + formatting), sets column widths and cell styles. */
  function formatRequests(sid, sheet) {
    const reqs = [{ updateCells: { range: { sheetId: sid }, fields: 'userEnteredValue,userEnteredFormat' } }];
    sheet.widths.forEach((w, i) => reqs.push({
      updateDimensionProperties: { range: { sheetId: sid, dimension: 'COLUMNS', startIndex: i, endIndex: i + 1 }, properties: { pixelSize: Math.round(w * 7) }, fields: 'pixelSize' },
    }));
    sheet.rows.forEach((row, r) => row.forEach((c, i) => {
      if (!c || c.v === null || c.v === undefined || c.s === S.NORMAL) return;
      let fmt = {};
      if (c.s === S.HEADER) fmt = { ...bg(0.714, 0.843, 0.659), textFormat: { bold: true } };
      else if (c.s === S.TITLE) fmt = { ...bg(1, 0.851, 0.4), textFormat: { bold: true, fontSize: 14 } };
      else if (c.s === S.BOLD) fmt = { textFormat: { bold: true } };
      else if (c.s === S.MONEY) fmt = { ...number };
      else if (c.s === S.MONEY_BOLD) fmt = { ...number, textFormat: { bold: true } };
      reqs.push({
        repeatCell: {
          range: { sheetId: sid, startRowIndex: r, endRowIndex: r + 1, startColumnIndex: i, endColumnIndex: i + 1 },
          cell: { userEnteredFormat: fmt }, fields: 'userEnteredFormat(textFormat,backgroundColor,numberFormat)',
        },
      });
    }));
    return reqs;
  }

  /** @param tabs Map of tab name -> Sheet model */
  async function writeTabs(tabs) {
    google.requireConfigured();
    const base = google.base;
    const meta = await google.call('GET', `${base}?fields=sheets.properties(sheetId,title)`);
    const ids = new Map((meta.sheets || []).map((s) => [s.properties.title.toLowerCase(), s.properties.sheetId]));
    for (const [tab, sheet] of tabs) {
      if (!tab.startsWith(TAB_PREFIX)) throw new Error(`Refusing to touch a tab outside the "${TAB_PREFIX}" prefix: ${tab}`);
      let sid = ids.get(tab.toLowerCase());
      if (sid === undefined) {
        const r = await google.call('POST', `${base}:batchUpdate`, { requests: [{ addSheet: { properties: { title: tab } } }] });
        sid = r.replies[0].addSheet.properties.sheetId;
        ids.set(tab.toLowerCase(), sid);
      }
      await google.call('POST', `${base}:batchUpdate`, { requests: formatRequests(sid, sheet) });
      const range = `'${tab.replace(/'/g, "''")}'!A1`;
      await google.call('PUT', `${base}/values/${encodeURIComponent(range)}?valueInputOption=RAW`, { range, majorDimension: 'ROWS', values: values(sheet) });
    }
    return [...tabs.keys()];
  }

  return { writeTabs, formatRequests, values, TAB_PREFIX };
}

module.exports = { createSheetSync, TAB_PREFIX };
