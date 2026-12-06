'use strict';
// Gets DIPC LMP rows out of the MPI website, step by step (port of LmpFetcher):
// menu (Market Result > DIPC Output Displays > DIPC LMPs) -> check the right page opened ->
// set Interval End and Apply -> filter Price Node with the grid's InLine filter -> read the rows.
// Each run has a token; starting a new run cancels the old one.
const settings = require('./settings');
const { runTimes, coversAhead } = require('./projection');
const parser = require('./parser');

const LMP_PATH = ['Market Result', 'DIPC Output Displays', 'DIPC LMPs'];
const PROJ_PATH = ['Market Result', 'Market Projections Displays', 'LMPs'];
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
class Cancelled extends Error {}

class Fetcher {
  /** host: { site, log, progress(msg), rows(node, rows), failed(msg, silent) } */
  constructor(host) {
    this.h = host;
    this.token = 0;
    this.busy = false;
    this.silent = false;
    this.target = '';
  }

  cancel() { this.token++; this.busy = false; }

  open() { this._run(false); }      // visible run
  refresh() { this._run(true); }    // background refresh every minute

  /**
   * History backfill: reads one past Interval End on the DIPC LMPs page that is already open and
   * returns its rows (or null). Never shown on screen; the next live refresh sets the page back.
   */
  async backfill(intervalEnd) {
    this.busy = true;
    this.busySince = Date.now();
    this.silent = true;
    this.kind = 'backfill';
    const t = ++this.token;
    const site = this.h.site;
    try {
      await site.inject();
      const here = await site.js('__mpi.isLmpPage()');
      this._check(t);
      if (!(here && here.ok)) return null; // only from the LMP page; never navigates for backfill
      await this._intervalEnd(t, intervalEnd);
      const node = settings.priceNode();
      await this._filterNode(node, t);
      return await this._readRows(node, t);
    } catch (e) {
      return e instanceof Cancelled ? undefined : null; // undefined = stopped for the live refresh, not a failure
    } finally {
      if (t === this.token) { this.busy = false; this.silent = false; this.kind = ''; }
    }
  }

  /**
   * Reads IEMOP's projection (run = 'HAP' | 'DAP' | 'WAP') for the price node from
   * Market Projections Displays > LMPs. Returns parsed rows (value in .fin), null on failure,
   * undefined when cancelled. The next live refresh opens DIPC LMPs again by itself.
   */
  async readProjection(run) {
    this.busy = true;
    this.busySince = Date.now();
    this.silent = true;
    this.kind = 'projection';
    const t = ++this.token;
    const site = this.h.site;
    try {
      // "Market Projections Displays" opens its Regional Summary page; its LMPs item shows in a
      // drop-down when the tab is pointed at, so hover the tab and click LMPs (a few tries)
      await this._walk(PROJ_PATH.slice(0, 2), t, 1500);
      await sleep(2500);
      let here = await site.js('__mpi.isProjPage()');
      for (let i = 0; i < 6 && !(here && here.ok); i++) {
        this._check(t);
        site.focusPage();
        // click the tab like a person would (its drop-down lists LMPs), then click LMPs
        const tab = await site.js('__mpi.whereText(' + JSON.stringify(PROJ_PATH[1]) + ')');
        if (tab && tab.ok) await site.tap(tab.items[0].x, tab.items[0].y);
        await sleep(1200);
        const it = await site.js('__mpi.whereText(' + JSON.stringify(PROJ_PATH[2]) + ')');
        this.h.log('projection: LMPs on screen ' + JSON.stringify(it));
        if (it && it.ok) await site.tap(it.items[0].x, it.items[0].y);
        else await site.js('__mpi.clickText(' + JSON.stringify(PROJ_PATH[2]) + ')');
        await sleep(3000);
        here = await site.js('__mpi.isProjPage()');
      }
      this.h.site.focusApp();
      if (!(here && here.ok)) { this.h.log('projection: page not found ' + JSON.stringify(here)); return null; }
      // the Run Time box starts at today 00:00: try the newest runs that reach 25 minutes ahead
      const node = settings.priceNode();
      let best = null;
      for (const rt of runTimes(run)) {
        const f = await site.js('__mpi.setField("Run Time",' + JSON.stringify(rt) + ')');
        const sel = await site.js('__mpi.selectAndApply("Market Run",' + JSON.stringify(run) + ')');
        this.h.log('projection: ' + run + ' run ' + rt + ' ' + JSON.stringify(f && f.ok) + ' ' + JSON.stringify(sel));
        this._check(t);
        if (!(sel && sel.ok)) return null;
        await sleep(3500);
        await this._filterNode(node, t);
        const g = await site.js('__mpi.grid(' + JSON.stringify(node) + ')');
        if (g && g.rows) this.h.log('projection: columns ' + JSON.stringify(g.heads) + ' first ' + JSON.stringify(g.rows[0] || []).slice(0, 200));
        let rows = null;
        try { rows = await this._readRows(node, t); } catch (e) { if (e instanceof Cancelled) throw e; }
        if (rows && rows.length) best = rows;
        if (coversAhead(rows)) return rows;
      }
      return best;
    } catch (e) {
      if (e instanceof Cancelled) return undefined;
      this.h.log('projection: ' + e.message);
      return null;
    } finally {
      if (t === this.token) { this.busy = false; this.silent = false; this.kind = ''; }
    }
  }

  /** Plain menu navigation for other pages (e.g. Status). Cancels any LMP run. */
  async navigate(path) {
    this.busy = false;
    const t = ++this.token;
    try { await this._walk(path, t, 1500); return null; } catch (e) { return e instanceof Cancelled ? null : e.message; }
  }

  _check(t) { if (t !== this.token) throw new Cancelled(); }
  _progress(msg) { if (!this.silent) this.h.progress(msg); }

  async _run(quiet) {
    this.kind = 'live';
    this.busy = true;
    this.busySince = Date.now();
    this.silent = quiet;
    const t = ++this.token;
    const site = this.h.site;
    try {
      await site.inject();
      const here = await site.js('__mpi.isLmpPage()');
      this._check(t);
      if (here && here.ok) {
        if (!quiet) this.h.log('already on DIPC LMPs');
      } else {
        await this._openPage(t);
      }
      await this._intervalEnd(t);
      const node = settings.priceNode();
      await this._filterNode(node, t);
      const rows = await this._readRows(node, t);
      this.busy = false;
      this.silent = false;
      this.h.rows(node, rows);
    } catch (e) {
      if (e instanceof Cancelled) return;
      const wasSilent = this.silent;
      this.busy = false;
      this.silent = false;
      this.h.failed(e.message, wasSilent);
    }
  }

  /** Opens DIPC LMPs through the menu and checks it really opened; retries slower if not. */
  async _openPage(t) {
    for (let attempt = 0; attempt < 4; attempt++) {
      const delay = 1500 + attempt * 1000;
      if (attempt > 0) {
        this.h.log('not on DIPC LMPs - opening the menu again, attempt ' + (attempt + 1));
        this._progress('Reopening DIPC LMPs (try ' + (attempt + 1) + ')...');
      }
      try { await this._walk(LMP_PATH, t, delay); } catch (e) {
        // e.g. the site's menu closed because the app window was clicked meanwhile: try again
        if (e instanceof Cancelled || attempt === 3) throw e;
        this.h.log('menu walk failed (' + e.message + ') - retrying');
        continue;
      }
      await sleep(2000);
      for (let i = 0; i < 5; i++) {
        this._check(t);
        await this.h.site.inject();
        const o = await this.h.site.js('__mpi.isLmpPage()');
        if (o && o.ok) return;
        await sleep(1500);
      }
    }
    throw new Error("Couldn't open the DIPC LMPs page. The site opened a different display.");
  }

  /** Clicks one menu label at a time, retrying while the site builds its menus. */
  async _walk(path, t, delay) {
    // the site's drop-down menus close when their window loses focus, so give it focus meanwhile
    this.h.site.focusPage();
    try { await this._walkPath(path, t, delay); } finally { this.h.site.focusApp(); }
  }

  async _walkPath(path, t, delay) {
    for (let idx = 0; idx < path.length; idx++) {
      const label = path[idx];
      let ok = false;
      for (let tries = 0; tries <= 15 && !ok; tries++) {
        this._check(t);
        this.h.site.focusPage(); // keep the site's menu open even if the app window was clicked
        // a sub-menu item still missing: its menu probably closed, so open the parent menu again
        if (idx > 0 && tries > 0 && tries % 4 === 0) {
          await this.h.site.js('__mpi.clickText(' + JSON.stringify(path[idx - 1]) + ')');
          this.h.log('reopening menu: ' + path[idx - 1]);
          await sleep(1200);
        }
        await this.h.site.inject();
        // a retry (slower delay) taps like a person would: the site sometimes ignores script clicks
        if (tries === 0 && delay > 1500) {
          const w = await this.h.site.js('__mpi.whereText(' + JSON.stringify(label) + ')');
          if (w && w.ok) { await this.h.site.tap(w.items[0].x, w.items[0].y); ok = true; this.h.log('menu: ' + label + ' (click)'); continue; }
        }
        const o = await this.h.site.js('__mpi.clickText(' + JSON.stringify(label) + ')');
        this._check(t);
        if (o && o.ok) ok = true;
        else await sleep(1000);
      }
      if (!ok) {
        this.h.log('menu item not found: ' + label);
        throw new Error('Couldn\'t find "' + label + '" on the MPI site.');
      }
      this.h.log('menu: ' + label);
      this._progress('Opening ' + label + '...');
      await sleep(delay);
    }
    this.h.log('opened ' + path[path.length - 1]);
  }

  async _intervalEnd(t, override) {
    const want = override || settings.targetIntervalEnd();
    if (!override) this.target = want;
    this._progress('Setting Interval End to ' + want + '...');
    for (let tries = 0; tries <= 5; tries++) {
      this._check(t);
      await this.h.site.inject();
      const o = await this.h.site.js('__mpi.setIntervalEnd(' + JSON.stringify(want) + ')');
      this._check(t);
      if (o && o.ok) {
        this.h.log('interval end ' + o.before + ' -> ' + o.now + (o.applied ? ' (applied)' : ' (no Apply button)'));
        await sleep(3500); // the page reloads its grid after Apply
        return;
      }
      await sleep(1000);
    }
    this.h.log('Interval End box not found');
  }

  /** Price Node filter through the grid's InLine filter row (opens it if it is closed). */
  async _filterNode(node, t) {
    this._progress('Filtering to ' + node + '...');
    const site = this.h.site;
    for (let tries = 0; tries < 8; tries++) {
      this._check(t);
      await site.inject();
      const l = await site.js('__mpi.filterButtons()');
      if (l && l.items && l.items.length) break;
      await sleep(1000);
    }
    // The grid redraws after Apply (closing the InLine filter row), so open the row and fill it in
    // rounds: if the box vanished before it could be filled, open the row again.
    for (let round = 0; round < 4; round++) {
      let open = await site.js('__mpi.inlineOpen()');
      for (let clicks = 0; clicks < 3 && !(open && open.ok); clicks++) {
        this._check(t);
        const f = await site.js('__mpi.clickFunnel()');
        this.h.log('funnel: ' + JSON.stringify(f));
        for (let w = 0; w < 4 && !(open && open.ok); w++) { await sleep(1000); open = await site.js('__mpi.inlineOpen()'); }
      }
      for (let tries = 0; tries <= 3; tries++) {
        this._check(t);
        const o = await site.js('__mpi.fillColumnFilter("Price Node",' + JSON.stringify(node) + ')');
        if (o && o.ok) {
          this.h.log('price node filter set to ' + node + ' via ' + o.how);
          await sleep(2000);
          return;
        }
        await sleep(800);
      }
      this.h.log('filter box not ready (round ' + (round + 1) + ') - opening the filter row again');
      await sleep(1500);
    }
    this.h.log('funnel filter box not found - trying the Price Node dropdown');
    const r = await site.js('__mpi.selectAndApply("Price Node",' + JSON.stringify(node) + ')');
    this.h.log('dropdown: ' + JSON.stringify(r));
    await sleep(2000);
  }

  /** Waits until the grid shows the node's rows. */
  async _readRows(node, t) {
    for (let tries = 0; tries <= 20; tries++) {
      this._check(t);
      await this.h.site.inject();
      const o = await this.h.site.js('__mpi.grid(' + JSON.stringify(node) + ')');
      this._check(t);
      const has = parser.mentions(o, node);
      if (o && o.rows && o.rows.length && (has || tries >= 12)) {
        const rows = parser.parse(o, node);
        if (!rows.length) throw new Error('No LMP rows for ' + node + " were found on the page. The Price Node filter didn't apply.");
        return rows;
      }
      await sleep(1000);
    }
    throw new Error("The LMP page opened but its data didn't load.");
  }
}

module.exports = { Fetcher, LMP_PATH, PROJ_PATH };
