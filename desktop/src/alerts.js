'use strict';
// Price alert rules (port of PriceAlerts): ring when the chosen LMP is above the price cap, or the
// SEC Flag is Y. Each interval is checked once, when it first appears in the data.
const store = require('./store');
const { num } = require('./parser');

const LMP_COLUMNS = ['Final LMP', 'RTD LMP', 'AP LMP', 'SEC LMP', 'PSM LMP'];
const money = (v) => Number(v).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

function cfg() {
  return Object.assign({ priceOn: false, secOn: false, column: 'Final LMP', cap: '', seen: [], seenNode: '' },
    store.get('alerts', {}));
}

function save(c) { store.set('alerts', c); }

function anyOn() { const c = cfg(); return c.priceOn || c.secOn; }

/** Returns { title, text } when an alarm should ring, otherwise null. rows are newest first. */
function check(node, rows) {
  const c = cfg();
  if (!(c.priceOn || c.secOn) || !rows || !rows.length) return null;
  const first = !c.seen.length || c.seenNode !== node;
  const seen = new Set(first ? [] : c.seen);
  const cap = parseFloat(c.cap);
  const lines = [];
  let title = null;
  rows.forEach((it, i) => {
    const key = node + '|' + it.time;
    if (seen.has(key)) return;
    seen.add(key);
    if (first && i > 0) return; // first check after switching on: only the newest interval counts
    const clock = it.time.split(' ').pop();
    if (c.priceOn && !isNaN(cap)) {
      const v = num(it.cols[c.column]);
      if (!isNaN(v) && v > cap) {
        lines.push(clock + '  ' + c.column + ' ₱' + money(v) + '  (cap ₱' + money(cap) + ')');
        title = title || c.column + ' above your cap';
      }
    }
    if (c.secOn) {
      const f = String(it.cols['SEC Flag'] || '').trim().toUpperCase();
      if (f === 'Y' || f === 'YES') {
        lines.push(clock + '  SEC Flag is Y');
        title = title ? 'Price alert + SEC Flag' : 'SEC Flag is Y';
      }
    }
  });
  c.seen = Array.from(seen).slice(-300);
  c.seenNode = node;
  save(c);
  return lines.length ? { title, text: node + '\n' + lines.join('\n') } : null;
}

module.exports = { LMP_COLUMNS, cfg, save, anyOn, check };
