'use strict';
const { tab, colLetter } = require('./schema');

/** Everything in memory: used by the tests (and WALLET_STORAGE=memory for a quick local try-out). */
class MemoryBackend {
  constructor() {
    this.tables = {};
  }

  async init(schema) {
    for (const t of Object.keys(schema)) this.tables[t] = this.tables[t] || [];
  }

  async readAll(schema) {
    const out = {};
    for (const t of Object.keys(schema)) out[t] = (this.tables[t] || []).map((r) => r.slice());
    return out;
  }

  async appendMany(table, rows) {
    const start = this.tables[table].length + 2;
    rows.forEach((r) => this.tables[table].push(r.slice()));
    return start;
  }

  async writeRow(table, row, arr) {
    this.tables[table][row - 2] = arr.slice();
  }

  async rowHasId(table, row, id) {
    const r = this.tables[table][row - 2];
    return !!r && r[0] === id;
  }
}

/** The Google Sheet: one "db_<table>" tab per table, header in row 1. */
class SheetsBackend {
  constructor(google) {
    this.g = google;
  }

  get base() {
    return this.g.base;
  }

  async init(schema) {
    this.g.requireConfigured();
    const have = async () => {
      const meta = await this.g.call('GET', `${this.base}?fields=sheets.properties(sheetId,title)`);
      return new Set((meta.sheets || []).map((s) => s.properties.title.toLowerCase()));
    };
    const present = await have();
    const todo = Object.keys(schema).filter((t) => !present.has(tab(t)));
    if (!todo.length) return;
    try {
      await this.g.call('POST', `${this.base}:batchUpdate`, {
        requests: todo.map((t) => ({ addSheet: { properties: { title: tab(t), gridProperties: { frozenRowCount: 1 } } } })),
      });
    } catch (e) {
      // another instance may have created them a moment ago
      const now = await have();
      if (todo.some((t) => !now.has(tab(t)))) throw e;
    }
    await this.g.call('POST', `${this.base}/values:batchUpdate`, {
      valueInputOption: 'RAW',
      data: todo.map((t) => ({ range: `${tab(t)}!A1`, values: [schema[t].map((c) => c[0])] })),
    });
  }

  async readAll(schema) {
    const tables = Object.keys(schema);
    const qs = tables.map((t) => 'ranges=' + encodeURIComponent(`${tab(t)}!A:${colLetter(schema[t].length)}`)).join('&');
    const r = await this.g.call('GET', `${this.base}/values:batchGet?${qs}&valueRenderOption=UNFORMATTED_VALUE`);
    const out = {};
    tables.forEach((t, i) => { out[t] = ((r.valueRanges && r.valueRanges[i] && r.valueRanges[i].values) || []).slice(1); });
    return out;
  }

  async appendMany(table, rows) {
    const range = encodeURIComponent(`${tab(table)}!A1`);
    const r = await this.g.call('POST', `${this.base}/values/${range}:append?valueInputOption=RAW&insertDataOption=INSERT_ROWS`, { values: rows });
    const m = String((r.updates && r.updates.updatedRange) || '').match(/!A(\d+)/);
    if (!m) throw new Error('Could not tell which row was written');
    return Number(m[1]);
  }

  async writeRow(table, row, arr) {
    const L = colLetter(arr.length);
    const range = encodeURIComponent(`${tab(table)}!A${row}:${L}${row}`);
    await this.g.call('PUT', `${this.base}/values/${range}?valueInputOption=RAW`, { values: [arr] });
  }

  async rowHasId(table, row, id) {
    const range = encodeURIComponent(`${tab(table)}!A${row}`);
    const r = await this.g.call('GET', `${this.base}/values/${range}?valueRenderOption=UNFORMATTED_VALUE`);
    return !!(r.values && r.values[0] && r.values[0][0] === id);
  }
}

module.exports = { MemoryBackend, SheetsBackend };
