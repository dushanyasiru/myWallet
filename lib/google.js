'use strict';
const crypto = require('crypto');
const fs = require('fs');
const { ApiError } = require('./util');

const SCOPE = 'https://www.googleapis.com/auth/spreadsheets';
const b64 = (buf) => Buffer.from(buf).toString('base64url');

function extractId(raw) {
  const s = String(raw || '').trim();
  const m = s.match(/\/d\/([a-zA-Z0-9_-]+)/);
  return m ? m[1] : s;
}

function loadCreds(env) {
  let json = String(env.GOOGLE_SA_JSON || '').trim();
  try {
    if (!json && env.GOOGLE_SA_FILE) json = fs.readFileSync(String(env.GOOGLE_SA_FILE).trim(), 'utf8');
  } catch {
    return { problem: 'Cannot read the service account file' };
  }
  if (!json) return { problem: 'GOOGLE_SA_JSON (or GOOGLE_SA_FILE) is not set' };
  try {
    const j = JSON.parse(json);
    const key = String(j.private_key || '').replace(/\\n/g, '\n');
    if (!j.client_email || !key) return { problem: 'The service account JSON has no client_email / private_key' };
    crypto.createPrivateKey(key); // throws if unusable
    return { email: j.client_email, key, tokenUri: j.token_uri || 'https://oauth2.googleapis.com/token' };
  } catch {
    return { problem: 'The service account JSON is not valid' };
  }
}

/** Signs in with a service account and calls the Google Sheets REST API. `fetchImpl` is injectable for tests. */
class GoogleClient {
  constructor({ env = process.env, fetchImpl = (...a) => fetch(...a), now = Date.now } = {}) {
    this.fetch = fetchImpl;
    this.now = now;
    this.creds = loadCreds(env);
    this.sheetId = extractId(env.GOOGLE_SHEET_ID);
    this.token = null;
    this.expiry = 0;
  }

  get base() {
    return `https://sheets.googleapis.com/v4/spreadsheets/${this.sheetId}`;
  }

  status() {
    if (!this.creds.email) return { configured: false, sheetUrl: null, serviceAccountEmail: null, problem: this.creds.problem };
    if (!this.sheetId) return { configured: false, sheetUrl: null, serviceAccountEmail: this.creds.email, problem: 'GOOGLE_SHEET_ID is not set' };
    return { configured: true, sheetUrl: `https://docs.google.com/spreadsheets/d/${this.sheetId}`, serviceAccountEmail: this.creds.email, problem: null };
  }

  requireConfigured() {
    const s = this.status();
    if (!s.configured) throw new ApiError(503, `Google Sheet storage is not set up: ${s.problem || 'missing settings'}`);
  }

  jwt(nowSec) {
    const c = this.creds;
    const input = `${b64(JSON.stringify({ alg: 'RS256', typ: 'JWT' }))}.${b64(JSON.stringify({
      iss: c.email, scope: SCOPE, aud: c.tokenUri, iat: nowSec, exp: nowSec + 3600,
    }))}`;
    const sig = crypto.createSign('RSA-SHA256').update(input).sign(c.key);
    return `${input}.${b64(sig)}`;
  }

  async accessToken() {
    if (this.token && this.now() < this.expiry - 60000) return this.token;
    this.requireConfigured();
    const body = 'grant_type=' + encodeURIComponent('urn:ietf:params:oauth:grant-type:jwt-bearer')
      + '&assertion=' + this.jwt(Math.floor(this.now() / 1000));
    let res;
    try {
      res = await this.fetch(this.creds.tokenUri, { method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body });
    } catch (e) {
      throw new ApiError(502, `Could not reach Google: ${e.message}`);
    }
    if (res.status !== 200) throw new ApiError(502, `Could not sign in to Google (${res.status}). Check the service account key.`);
    const j = await res.json();
    this.token = j.access_token;
    this.expiry = this.now() + (j.expires_in || 3600) * 1000;
    return this.token;
  }

  async call(method, url, body) {
    const token = await this.accessToken();
    let res;
    try {
      res = await this.fetch(url, {
        method,
        headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
        body: body === undefined ? undefined : JSON.stringify(body),
      });
    } catch (e) {
      throw new ApiError(502, `Could not reach Google Sheets: ${e.message}`);
    }
    const text = await res.text();
    let json = {};
    try { json = text ? JSON.parse(text) : {}; } catch { json = {}; }
    if (res.status >= 300) throw this.error(res.status, json);
    return json;
  }

  error(status, json) {
    const msg = (json && json.error && json.error.message) || '';
    if (status === 403) {
      return new ApiError(502, `Google refused access. Share the sheet with ${this.creds.email} as an Editor, and make sure the Google Sheets API is enabled. ${msg}`.trim());
    }
    if (status === 404) return new ApiError(502, 'Sheet not found. Check GOOGLE_SHEET_ID.');
    if (status === 429) return new ApiError(503, 'Google Sheets is busy (too many requests). Try again in a minute.');
    return new ApiError(502, `Google Sheets error (${status}): ${msg}`);
  }
}

module.exports = { GoogleClient, extractId };
