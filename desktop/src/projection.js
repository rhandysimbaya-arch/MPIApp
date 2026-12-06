'use strict';
// Forecast from IEMOP's own Market Projections (HAP / DAP / WAP) for the next 5 intervals
// (port: Projection.java - keep the two in step).
// Each 5-minute interval takes the projection interval that contains it (projections may be
// every 5 minutes or hourly). The projection's usual miss - learned by comparing saved past
// projections with the actual Final LMP - is added as a bias, and its spread sizes the band.
const { key, parseKey, STEP } = require('./forecast');

const AHEAD = 5;
const HOUR = 3600000;

function sortedTimes(map) {
  return Object.keys(map).map(parseKey).filter((t) => !isNaN(t)).sort((a, b) => a - b);
}

/** The projection interval containing t: the first projection time >= t, at most an hour later. */
function containing(times, t) {
  let lo = 0, hi = times.length;
  while (lo < hi) { const m = (lo + hi) >> 1; if (times[m] < t) lo = m + 1; else hi = m; }
  return lo < times.length && times[lo] - t < HOUR ? times[lo] : NaN;
}

const mean = (a) => a.reduce((s, x) => s + x, 0) / a.length;
const sd = (a) => { const m = mean(a); return Math.sqrt(mean(a.map((x) => (x - m) * (x - m)))); };

/**
 * actual: saved Final LMP { key: value }; proj: the latest projection read { key: value };
 * projHist: saved earlier projections { key: value }. Null when the projection doesn't cover
 * the next 5 intervals.
 */
function fromProjection(actual, proj, projHist) {
  const at = sortedTimes(actual);
  if (!at.length) return null;
  const T = at[at.length - 1];
  const pt = sortedTimes(proj);
  const targets = [];
  for (let k = 1; k <= AHEAD; k++) {
    const p = containing(pt, T + k * STEP);
    if (isNaN(p)) return null;
    targets.push([T + k * STEP, proj[key(p)]]);
  }
  // past misses: actual minus the projection interval that contained it (last 14 days)
  const ht = sortedTimes(projHist);
  const misses = [];
  for (const t of at) {
    if (t > T || t < T - 14 * 24 * HOUR) continue;
    const p = containing(ht, t);
    if (!isNaN(p)) misses.push([new Date(t).getHours(), actual[key(t)] - projHist[key(p)]]);
  }
  return {
    points: targets.map(([t, p]) => {
      const hour = new Date(t).getHours();
      let errs = misses.filter((m) => m[0] === hour).map((m) => m[1]);
      if (errs.length < 5) errs = misses.map((m) => m[1]);
      const bias = errs.length >= 5 ? mean(errs) : 0;
      const spread = errs.length >= 5 ? sd(errs) : Math.max(1, Math.abs(p) * 0.05);
      const v = p + bias;
      return { time: key(t), v, lo: v - 1.28 * spread, hi: v + 1.28 * spread };
    })
  };
}

/**
 * Run Time values to try on the Market Projections page (its box starts at today 00:00).
 * HAP covers the hour after its run in 5-minute steps, so the newest run is wanted;
 * DAP / WAP are hourly and today's 00:00 run covers the whole day.
 */
function runTimes(model, now = Date.now()) {
  const d = new Date(now);
  if (model !== 'HAP') { d.setHours(0, 0, 0, 0); return [key(d.getTime())]; }
  const five = Math.floor(now / STEP) * STEP;
  d.setMinutes(0, 0, 0);
  const out = [key(five - STEP), key(d.getTime()), key(d.getTime() - HOUR)];
  return out.filter((x, i) => out.indexOf(x) === i);
}

/** Does a projection read reach far enough ahead (25 minutes after now)? */
function coversAhead(rows, now = Date.now()) {
  return (rows || []).some((r) => parseKey(r.time) >= now + AHEAD * STEP);
}

module.exports = { fromProjection, runTimes, coversAhead };
