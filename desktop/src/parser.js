'use strict';
// Turns rows read from the site's DIPC LMP grid into intervals for one price node (port of LmpParser).

const DT = /\d{1,2}\/\d{1,2}\/\d{4}\s+\d{1,2}:\d{2}/;

/** "6,114.80", "(1.05)" or "₱5,000" to a number; NaN when it isn't one. */
function num(v) {
  if (v === null || v === undefined) return NaN;
  let t = String(v).replace(/,/g, '').replace(/₱/g, '').replace(/'/g, '').trim();
  if (t.startsWith('(') && t.endsWith(')')) t = '-' + t.slice(1, -1);
  if (!t || !/^[-+]?\d*\.?\d+(e[-+]?\d+)?$/i.test(t)) return NaN;
  return parseFloat(t);
}

function mentions(grid, node) {
  const n = node.toLowerCase();
  return !!(grid && grid.rows || []).some((r) => JSON.stringify(r).toLowerCase().includes(n));
}

function parseTime(s) {
  const m = /(\d{1,2})\/(\d{1,2})\/(\d{4})\s+(\d{1,2}):(\d{2})/.exec(s || '');
  return m ? new Date(+m[3], +m[1] - 1, +m[2], +m[4], +m[5]).getTime() : NaN;
}

/** Intervals for the node, newest first: { time, fin, rtd, cols: {name: value} }. */
function parse(o, node) {
  const out = [];
  const rows = (o && o.rows) || [];
  if (!rows.length) return out;
  const heads = (o.heads || []).map((h) => String(h || '').trim());
  const width = Math.max(...rows.map((r) => r.length));
  const off = Math.max(0, width - heads.length);
  const hd = [];
  for (let j = 0; j < width; j++) hd[j] = (j - off >= 0 && j - off < heads.length) ? heads[j - off] : '';

  let tI = -1, nI = -1, fI = -1, rI = -1;
  hd.forEach((h, j) => {
    const l = h.toLowerCase();
    if (tI < 0 && l.includes('interval')) tI = j;
    else if (nI < 0 && l.includes('node')) nI = j;
    else if (fI < 0 && l.includes('final')) fI = j;
    else if (rI < 0 && l.includes('rtd')) rI = j;
  });
  // no "Final" column (Market Projections): the plain LMP column holds the value
  if (fI < 0) fI = hd.findIndex((h) => /\blmp\b/i.test(h) && !/rtd|\bap\b|sec|psm/i.test(h));
  const lowNode = node.toLowerCase();
  const sample = rows.find((r) => JSON.stringify(r).toLowerCase().includes(lowNode)) || rows[0];
  if (sample) {
    const numeric = [];
    sample.forEach((v, j) => {
      v = String(v || '');
      if (tI < 0 && DT.test(v)) tI = j;
      else if (nI < 0 && v.toLowerCase() === lowNode) nI = j;
      else if (!isNaN(num(v)) && j !== tI && j !== nI) numeric.push(j);
    });
    if (fI < 0 && numeric.length) fI = numeric[0];
    if (rI < 0 && numeric.length > 1) rI = numeric[1];
  }

  for (const r of rows) {
    if (nI >= 0) { if (String(r[nI] || '').trim().toLowerCase() !== lowNode) continue; }
    else if (!JSON.stringify(r).toLowerCase().includes(lowNode)) continue;
    const it = {
      time: tI >= 0 ? String(r[tI] || '').trim() : '',
      fin: fI >= 0 ? num(r[fI]) : NaN,
      rtd: rI >= 0 ? num(r[rI]) : NaN,
      cols: {}
    };
    r.forEach((v, j) => {
      if (j === tI || j === nI) return;
      const name = hd[j] || (j === fI ? 'Final LMP' : j === rI ? 'RTD LMP' : 'Col ' + (j + 1));
      it.cols[name] = String(v || '').trim().replace(/'/g, '');
    });
    out.push(it);
  }
  if (out.length > 1 && parseTime(out[0].time) < parseTime(out[out.length - 1].time)) out.reverse();
  return out;
}

module.exports = { num, mentions, parse, parseTime };
