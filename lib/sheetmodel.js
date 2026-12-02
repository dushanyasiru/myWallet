'use strict';
const zlib = require('zlib');
const U = require('./util');

/** Cell styles shared by the .xlsx export and the Google Sheet report tabs. */
const S = { NORMAL: 0, BOLD: 1, HEADER: 2, MONEY: 3, MONEY_BOLD: 4, TITLE: 5 };
const text = (v) => ({ v, s: S.NORMAL });
const bold = (v) => ({ v, s: S.BOLD });
const header = (v) => ({ v, s: S.HEADER });
const title = (v) => ({ v, s: S.TITLE });
const money = (v) => ({ v: Number(v || 0), s: S.MONEY });
const moneyBold = (v) => ({ v: Number(v || 0), s: S.MONEY_BOLD });

class Sheet {
  constructor(name, widths) {
    this.name = name;
    this.widths = widths;
    this.rows = [];
  }
  row(...cells) { this.rows.push(cells); return this; }
  blank() { this.rows.push([]); return this; }
}

/** A month laid out like the household's own sheet: income, bills, Bal 1, plan, expenses, money left. */
function monthSheet(name, ym, { report: r, incomes, bills, expenses }) {
  const s = new Sheet(name, [28, 30, 16, 16, 16]);
  const label = U.monthLabel(ym) + (r.from && r.from.slice(8) !== '01' ? `  (${r.from} to ${r.to})` : '');
  s.row(title(label), title(''), title(''), title(''), title(''));
  s.blank();
  s.row(header('INCOME'), header('Source'), header('Type'), header('Amount'));
  for (const i of incomes) s.row(text(i.date), text(i.source || ''), text(i.type), money(i.amount));
  s.row(bold('Total income'), null, null, moneyBold(r.income));
  s.row(text('  Salary'), null, null, money(r.salary));
  s.row(text('  Other income'), null, null, money(r.otherIncome));
  s.blank();
  s.row(header('FIXED BILLS'), header('Amount'), header('Status'), header('Paid date'));
  for (const b of bills) s.row(text(b.name), money(b.amount), text(b.status === 'PAID' ? 'Paid' : 'Pending'), text(b.paidDate || ''));
  s.row(bold('Perm bill total'), moneyBold(r.billsTotal));
  s.row(text('  Paid'), money(r.billsPaid));
  s.row(text('  Pending'), money(r.billsPending));
  s.blank();
  s.row(bold('Bal 1 (income - bills)'), moneyBold(r.balanceAfterBills));
  s.blank();
  s.row(header('PLAN'), header('Planned'), header('Spent'), header('Remaining'));
  s.row(text('Savings'), money(r.savings));
  for (const p of r.pots) s.row(text(p.name), money(p.budget), money(p.spent), money(p.remaining));
  s.row(bold('Not planned yet'), moneyBold(r.unallocated));
  s.blank();
  s.row(header('EXPENSES'), header('Description'), header('Pot'), header('Category'), header('Amount'));
  for (const e of expenses) s.row(text(e.date), text(e.description), text(e.potName), text(e.categoryName), money(e.amount));
  s.row(bold('Total spending'), null, null, null, moneyBold(r.spending));
  s.blank();
  s.row(bold('Money left'), moneyBold(r.moneyLeft));
  return s;
}

/* ================================================================ .xlsx (zip of XML parts, no dependencies) */
const NS = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main';
const REL = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships';
const HEAD = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n';

const esc = (s) => String(s).replace(/[\u0000-\u0008\u000b\u000c\u000e-\u001f]/g, '')
  .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

function colName(i) {
  let s = '';
  for (let n = i + 1; n > 0; n = Math.floor((n - 1) / 26)) s = String.fromCharCode(65 + ((n - 1) % 26)) + s;
  return s;
}

function sheetXml(sh) {
  let x = `${HEAD}<worksheet xmlns="${NS}">`;
  if (sh.widths.length) x += '<cols>' + sh.widths.map((w, i) => `<col min="${i + 1}" max="${i + 1}" width="${w}" customWidth="1"/>`).join('') + '</cols>';
  x += '<sheetData>';
  sh.rows.forEach((row, r) => {
    if (!row.length) return;
    x += `<row r="${r + 1}">`;
    row.forEach((c, i) => {
      if (!c || c.v === null || c.v === undefined) return;
      const ref = colName(i) + (r + 1);
      x += typeof c.v === 'number'
        ? `<c r="${ref}" s="${c.s}"><v>${c.v}</v></c>`
        : `<c r="${ref}" s="${c.s}" t="inlineStr"><is><t xml:space="preserve">${esc(c.v)}</t></is></c>`;
    });
    x += '</row>';
  });
  return `${x}</sheetData></worksheet>`;
}

const STYLES = `${HEAD}<styleSheet xmlns="${NS}"><numFmts count="1"><numFmt numFmtId="164" formatCode="#,##0.00"/></numFmts>`
  + '<fonts count="3"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="14"/><name val="Calibri"/></font></fonts>'
  + '<fills count="4"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill>'
  + '<fill><patternFill patternType="solid"><fgColor rgb="FFB6D7A8"/><bgColor indexed="64"/></patternFill></fill>'
  + '<fill><patternFill patternType="solid"><fgColor rgb="FFFFD966"/><bgColor indexed="64"/></patternFill></fill></fills>'
  + '<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>'
  + '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="6">'
  + '<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>'
  + '<xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>'
  + '<xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/>'
  + '<xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>'
  + '<xf numFmtId="164" fontId="1" fillId="0" borderId="0" xfId="0" applyNumberFormat="1" applyFont="1"/>'
  + '<xf numFmtId="0" fontId="2" fillId="3" borderId="0" xfId="0" applyFont="1" applyFill="1"/>'
  + '</cellXfs><cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>';

/** Excel tab names: max 31 chars, none of []:*?/\, unique. */
function uniqueName(raw, used) {
  let base = String(raw).replace(/[\[\]:*?/\\]/g, ' ').trim() || 'Sheet';
  if (base.length > 31) base = base.slice(0, 31);
  let name = base;
  for (let i = 2; used.has(name.toLowerCase()); i++) {
    const suffix = ` (${i})`;
    name = base.slice(0, 31 - suffix.length) + suffix;
  }
  used.add(name.toLowerCase());
  return name;
}

const CRC = (() => {
  const t = new Uint32Array(256);
  for (let n = 0; n < 256; n++) { let c = n; for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1; t[n] = c >>> 0; }
  return t;
})();
function crc32(buf) {
  if (zlib.crc32) return zlib.crc32(buf) >>> 0;
  let c = 0xffffffff;
  for (const b of buf) c = CRC[(c ^ b) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function zip(files) {
  const parts = [], central = [];
  let offset = 0;
  for (const f of files) {
    const name = Buffer.from(f.name, 'utf8');
    const data = Buffer.from(f.data, 'utf8');
    const crc = crc32(data);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0); local.writeUInt16LE(20, 4); local.writeUInt16LE(0x0800, 6); local.writeUInt16LE(0, 8);
    local.writeUInt16LE(0, 10); local.writeUInt16LE(0x21, 12); local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(data.length, 18); local.writeUInt32LE(data.length, 22); local.writeUInt16LE(name.length, 26); local.writeUInt16LE(0, 28);
    parts.push(local, name, data);
    const c = Buffer.alloc(46);
    c.writeUInt32LE(0x02014b50, 0); c.writeUInt16LE(20, 4); c.writeUInt16LE(20, 6); c.writeUInt16LE(0x0800, 8); c.writeUInt16LE(0, 10);
    c.writeUInt16LE(0, 12); c.writeUInt16LE(0x21, 14); c.writeUInt32LE(crc, 16); c.writeUInt32LE(data.length, 20); c.writeUInt32LE(data.length, 24);
    c.writeUInt16LE(name.length, 28); c.writeUInt32LE(offset, 42);
    central.push(c, name);
    offset += 30 + name.length + data.length;
  }
  const cd = Buffer.concat(central);
  const end = Buffer.alloc(22);
  end.writeUInt32LE(0x06054b50, 0); end.writeUInt16LE(files.length, 8); end.writeUInt16LE(files.length, 10);
  end.writeUInt32LE(cd.length, 12); end.writeUInt32LE(offset, 16);
  return Buffer.concat([...parts, cd, end]);
}

function buildXlsx(sheets) {
  if (!sheets.length) throw new Error('no sheets');
  const used = new Set();
  const files = [];
  let types = `${HEAD}<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>`;
  let wb = `${HEAD}<workbook xmlns="${NS}" xmlns:r="${REL}"><sheets>`;
  let rels = `${HEAD}<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">`;
  const sheetFiles = [];
  sheets.forEach((sh, i) => {
    const n = i + 1;
    types += `<Override PartName="/xl/worksheets/sheet${n}.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>`;
    wb += `<sheet name="${esc(uniqueName(sh.name, used))}" sheetId="${n}" r:id="rId${n}"/>`;
    rels += `<Relationship Id="rId${n}" Type="${REL}/worksheet" Target="worksheets/sheet${n}.xml"/>`;
    sheetFiles.push({ name: `xl/worksheets/sheet${n}.xml`, data: sheetXml(sh) });
  });
  rels += `<Relationship Id="rId${sheets.length + 1}" Type="${REL}/styles" Target="styles.xml"/></Relationships>`;
  files.push({ name: '[Content_Types].xml', data: `${types}</Types>` });
  files.push({ name: '_rels/.rels', data: `${HEAD}<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="${REL}/officeDocument" Target="xl/workbook.xml"/></Relationships>` });
  files.push({ name: 'xl/workbook.xml', data: `${wb}</sheets></workbook>` });
  files.push({ name: 'xl/_rels/workbook.xml.rels', data: rels });
  files.push({ name: 'xl/styles.xml', data: STYLES });
  return zip(files.concat(sheetFiles));
}

module.exports = { S, Sheet, monthSheet, buildXlsx, zip, esc, colName };
