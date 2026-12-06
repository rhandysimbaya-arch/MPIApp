'use strict';
// Final LMP forecast for the next 5 intervals (port: Forecast.java - keep the two in step).
//  1. Recent trend: damped Holt smoothing over today's last ~2 hours.
//  2. History: how the price usually moved from this time of day over the next 25 minutes on
//     earlier days (up to 8 weeks, saved on this device, see history.js). Days are weighted:
//     same weekday x3, same day type (Mon-Fri / Sat-Sun) x1, other x0.3, times 0.97^days ago.
//  3. Blend: history counts more as more (effective) days are known (none below 2, half at 5+).
// The likely range (shaded band) comes from the trend's own one-step errors and the spread of
// the historical moves.

const STEP = 5 * 60000;
const DAY = 24 * 3600000;
const AHEAD = 5;
const HIST_DAYS = 56;
const pad = (n) => String(n).padStart(2, '0');

/** How much an earlier day says about today: same weekday, same day type, recency. */
function dayWeight(T, d) {
  const a = new Date(T).getDay(), b = new Date(T - d * DAY).getDay();
  const weekend = (x) => x === 0 || x === 6;
  const like = a === b ? 3 : weekend(a) === weekend(b) ? 1 : 0.3;
  return like * Math.pow(0.97, d);
}

/** ms -> "MM/dd/yyyy HH:mm" (the site's Interval End format, local time). */
function key(ms) {
  const d = new Date(ms);
  return `${pad(d.getMonth() + 1)}/${pad(d.getDate())}/${d.getFullYear()} ${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

/** "MM/dd/yyyy HH:mm" -> ms (NaN if it isn't one). */
function parseKey(s) {
  const m = /(\d{1,2})\/(\d{1,2})\/(\d{4})\s+(\d{1,2}):(\d{2})/.exec(s || '');
  return m ? new Date(+m[3], +m[1] - 1, +m[2], +m[4], +m[5]).getTime() : NaN;
}

const mean = (a) => a.reduce((s, x) => s + x, 0) / a.length;

/**
 * hist: { "MM/dd/yyyy HH:mm": Final LMP } for one node, including today's rows.
 * Returns null when there isn't enough data (fewer than 6 intervals in the last 2 hours),
 * otherwise { points: [{ time, v, lo, hi }] } for the next 5 intervals.
 */
function forecast(hist) {
  const all = Object.keys(hist).map((k) => ({ t: parseKey(k), v: hist[k] }))
    .filter((p) => !isNaN(p.t) && typeof p.v === 'number' && isFinite(p.v))
    .sort((a, b) => a.t - b.t);
  if (!all.length) return null;
  const T = all[all.length - 1].t;
  const recent = all.filter((p) => p.t > T - 2 * 3600000);
  if (recent.length < 6) return null;

  // damped Holt over the recent intervals
  const a = 0.7, b = 0.15, phi = 0.8;
  let lvl = recent[0].v, tr = 0; // no assumed direction at the start
  const errs = [];
  for (let i = 1; i < recent.length; i++) {
    const y = recent[i].v, f = lvl + phi * tr;
    errs.push(y - f);
    const prev = lvl;
    lvl = a * y + (1 - a) * f;
    tr = b * (lvl - prev) + (1 - b) * phi * tr;
  }
  // typical one-step miss; the median keeps one price spike from blowing up the range
  const absErr = errs.map(Math.abs).sort((x, y) => x - y);
  let sigma = 1.4826 * absErr[Math.floor(absErr.length / 2)];
  if (!(sigma > 0)) sigma = Math.max(1, Math.abs(lvl) * 0.01);

  const last = recent[recent.length - 1].v;
  const points = [];
  let damp = 0;
  for (let k = 1; k <= AHEAD; k++) {
    damp += Math.pow(phi, k);
    const holt = lvl + damp * tr;
    // same time of day on earlier days: the move from T to T + k intervals
    let sw = 0, sw2 = 0, sm = 0;
    const moves = [];
    for (let d = 1; d <= HIST_DAYS; d++) {
      const v0 = hist[key(T - d * DAY)], vk = hist[key(T + k * STEP - d * DAY)];
      if (typeof v0 !== 'number' || typeof vk !== 'number') continue;
      const wd = dayWeight(T, d);
      moves.push([vk - v0, wd]);
      sw += wd; sw2 += wd * wd; sm += wd * (vk - v0);
    }
    const nEff = sw2 ? (sw * sw) / sw2 : 0; // effective number of days
    const w = nEff >= 2 ? Math.min(0.5, 0.1 * nEff) : 0;
    const mv = sw ? sm / sw : 0;
    const v = w ? (1 - w) * holt + w * (last + mv) : holt;
    const spread = w ? Math.sqrt(moves.reduce((s2, [m, wd]) => s2 + wd * (m - mv) * (m - mv), 0) / sw) : 0;
    const s = Math.sqrt((1 - w) * sigma * sigma * k + w * spread * spread);
    points.push({ time: key(T + k * STEP), v, lo: v - 1.28 * s, hi: v + 1.28 * s }); // ~80% range
  }
  return { points };
}

/** The live Interval End rule: minute <= 30 -> HH:30, otherwise the next hour :00. */
function intervalEndFor(ms) {
  const d = new Date(ms);
  d.setSeconds(0, 0);
  if (d.getMinutes() === 0) return key(d.getTime()); // already a boundary (covers the interval ending at HH:00)
  if (d.getMinutes() <= 30) d.setMinutes(30);
  else { d.setMinutes(0); d.setHours(d.getHours() + 1); }
  return key(d.getTime());
}

/**
 * Interval End values worth reading to fill history, most useful first:
 *  1. for the forecast: today's last 2 hours, then the next 30 minutes' window on each of the last 7 days;
 *  2. then every other missing interval: today since 00:05, then each earlier day (newest first, 13 days).
 * Only intervals already in the past and not yet saved count.
 */
function backfillTargets(hist, now = Date.now()) {
  const latest = Math.floor(now / STEP) * STEP; // newest interval end so far
  const missing = [];
  const want = (t) => { if (t <= latest && !(key(t) in hist)) missing.push(t); };
  for (let t = latest - 2 * 3600000 + STEP; t <= latest; t += STEP) want(t);
  for (let d = 1; d <= 7; d++) for (let t = latest - d * DAY; t <= latest - d * DAY + AHEAD * STEP; t += STEP) want(t);
  const midnight = new Date(now).setHours(0, 0, 0, 0);
  for (let d = 0; d <= 13; d++) {
    const start = midnight - d * DAY; // a day's intervals end 00:05 ... 24:00
    for (let t = start + STEP; t <= start + DAY; t += STEP) want(t);
  }
  const out = [];
  for (const t of missing) { const ie = intervalEndFor(t); if (!out.includes(ie)) out.push(ie); }
  return out;
}

module.exports = { forecast, backfillTargets, intervalEndFor, key, parseKey, STEP, HIST_DAYS };
