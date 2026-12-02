'use strict';
const { SCHEMA, DEFAULTS } = require('./schema');
const { notFound, newId } = require('./util');

function toObj(table, row, rowNo) {
  const o = { _row: rowNo };
  SCHEMA[table].forEach(([name, kind], i) => {
    let v = row[i];
    if (v === undefined || v === '') v = null;
    if (kind === 'num') {
      if (v !== null) { v = Number(v); if (!Number.isFinite(v)) v = null; }
    } else if (kind === 'bool') {
      v = v === true || v === 1 || v === 'TRUE' || v === 'true';
    } else if (kind === 'boolT') {
      v = v === null ? true : !(v === false || v === 0 || v === 'FALSE' || v === 'false');
    } else if (v !== null) {
      v = String(v);
    }
    o[name] = v;
  });
  return o;
}

function toRow(table, obj) {
  return SCHEMA[table].map(([name, kind]) => {
    const v = obj[name];
    if (v === undefined || v === null) return kind === 'bool' ? false : '';
    return v;
  });
}

/**
 * Table access over a storage backend (the Google Sheet, or memory in tests), with a short-lived cache.
 * The cache is patched on every write, so the instance that wrote always sees its own changes immediately;
 * another instance can lag by at most `ttlMs`.
 */
class Db {
  constructor(backend, { ttlMs = 8000, now = Date.now } = {}) {
    this.backend = backend;
    this.ttl = ttlMs;
    this.now = now;
    this.cache = null;
    this.inflight = null;
    this.readyP = null;
  }

  ready() {
    if (!this.readyP) {
      this.readyP = this.backend.init(SCHEMA).then(() => this._seed()).catch((e) => { this.readyP = null; throw e; });
    }
    return this.readyP;
  }

  async _load(force = false) {
    if (!force && this.cache && this.now() - this.cache.at < this.ttl) return this.cache.data;
    if (!force && this.inflight) return this.inflight;
    const p = this.backend.readAll(SCHEMA).then((raw) => {
      const data = {};
      for (const t of Object.keys(SCHEMA)) data[t] = (raw[t] || []).map((r, i) => toObj(t, r, i + 2)).filter((o) => o.id !== null);
      this.cache = { at: this.now(), data };
      return data;
    }).catch((e) => {
      if (this.cache) return this.cache.data; // rate-limited or offline: serve the last known data
      throw e;
    }).finally(() => { if (this.inflight === p) this.inflight = null; });
    this.inflight = p;
    return p;
  }

  async _insertMany(table, objs) {
    if (!objs.length) return [];
    const data = await this._load();
    const used = new Set(data[table].map((r) => r.id));
    const recs = objs.map((o) => {
      const r = { ...o, deleted: false };
      r.id = newId(used);
      used.add(r.id);
      return r;
    });
    const start = await this.backend.appendMany(table, recs.map((r) => toRow(table, r)));
    recs.forEach((r, i) => { r._row = start + i; data[table].push(r); });
    return recs;
  }

  async _seed() {
    const data = await this._load(true);
    if (data.pots.length || data.categories.length) return;
    await this._insertMany('pots', DEFAULTS.pots.map((name, i) => ({ name, sortOrder: i + 1, active: true, defaultBudget: 0 })));
    await this._insertMany('categories', DEFAULTS.categories.map((name, i) => ({ name, sortOrder: i + 1, active: true })));
    await this._insertMany('bill_templates', DEFAULTS.bills.map((name, i) => ({ name, defaultAmount: 0, active: true, sortOrder: i + 1 })));
  }

  async list(table) {
    await this.ready();
    return (await this._load())[table].filter((r) => !r.deleted);
  }

  async get(table, id) {
    return (await this.list(table)).find((r) => r.id === id) || null;
  }

  async insertMany(table, objs) {
    await this.ready();
    return this._insertMany(table, objs);
  }

  async insert(table, obj) {
    return (await this.insertMany(table, [obj]))[0];
  }

  async update(table, id, patch) {
    await this.ready();
    const data = await this._load();
    let rec = data[table].find((r) => r.id === id && !r.deleted);
    if (!rec) throw notFound('Record');
    // someone may have inserted/removed rows by hand in the sheet: make sure the row still holds this id
    if (!(await this.backend.rowHasId(table, rec._row, id))) {
      const fresh = await this._load(true);
      rec = fresh[table].find((r) => r.id === id && !r.deleted);
      if (!rec) throw notFound('Record');
    }
    const next = { ...rec, ...patch };
    await this.backend.writeRow(table, rec._row, toRow(table, next));
    Object.assign(rec, patch);
    return rec;
  }

  remove(table, id) {
    return this.update(table, id, { deleted: true });
  }
}

module.exports = { Db, toObj, toRow };
