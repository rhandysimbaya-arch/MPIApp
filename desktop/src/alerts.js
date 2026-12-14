'use strict';
// Price alert rules (port of PriceAlerts): ring when the chosen LMP is above the price cap, or the
// SEC Flag is Y. Each interval is checked once its value is published.
const store = require('./store');
const { num } = require('./parser');
const { parseKey } = require('./forecast');

// Only current data rings: an interval older than this (or not yet due) is history, never an alarm.
const FRESH_MS = 90 * 60000, AHEAD_MS = 35 * 60000;

const LMP_COLUMNS = ['Final LMP', 'RTD LMP', 'AP LMP', 'SEC LMP', 'PSM LMP'];
const money = (v) => Number(v).toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });

function cfg() {
  return Object.assign({ priceOn: false, secOn: false, column: 'Final LMP', cap: '', seen: [], seenNode: '' },
    store.get('alerts', {}));
}

function save(c) { store.set('alerts', c); }

function anyOn() { const c = cfg(); return c.priceOn || c.secOn; }

/** Returns { title, text } when an alarm should ring, otherwise null. rows are newest first. */
function check(node, rows, now = Date.now()) {
  const c = cfg();
  if (!(c.priceOn || c.secOn) || !rows || !rows.length) return null;
  const first = !c.seen.length || c.seenNode !== node;
  const seen = new Set(first ? [] : c.seen);
  const cap = parseFloat(c.cap);
  const lines = [];
  let title = null;
  // Each check (price, SEC flag) counts as done for an interval only once its value is published,
  // so a value that fills in a minute later is still checked.
  rows.forEach((it, i) => {
    const pKey = node + '|' + it.time + '|price', sKey = node + '|' + it.time + '|sec';
    if (first && i > 0) { seen.add(pKey); seen.add(sKey); return; } // first check: newest interval only
    const t = parseKey(it.time);
    if (isNaN(t) || t < now - FRESH_MS || t > now + AHEAD_MS) { seen.add(pKey); seen.add(sKey); return; } // not current data
    const clock = it.time.split(' ').pop();
    if (c.priceOn && !isNaN(cap) && !seen.has(pKey)) {
      const v = num(it.cols[c.column]);
      if (!isNaN(v)) {
        seen.add(pKey);
        if (v > cap) {
          lines.push(clock + '  ' + c.column + ' ₱' + money(v) + '  (cap ₱' + money(cap) + ')');
          title = title || c.column + ' above your cap';
        }
      }
    }
    if (c.secOn && !seen.has(sKey)) {
      const f = String(it.cols['SEC Flag'] || '').trim().toUpperCase();
      if (f) {
        seen.add(sKey);
        if (f === 'Y' || f === 'YES') {
          lines.push(clock + '  SEC Flag is Y');
          title = title ? 'Price alert + SEC Flag' : 'SEC Flag is Y';
        }
      }
    }
  });
  c.seen = Array.from(seen).slice(-600);
  c.seenNode = node;
  save(c);
  return lines.length ? { title, text: node + '\n' + lines.join('\n') } : null;
}

module.exports = { LMP_COLUMNS, cfg, save, anyOn, check };
