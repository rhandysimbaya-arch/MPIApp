package com.rb.mpiapp;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/**
 * Gets DIPC LMP rows out of the MPI website, step by step:
 * menu (Market Result > DIPC Output Displays > DIPC LMPs) -> check the right page opened ->
 * set Interval End and Apply -> filter Price Node with the grid's InLine filter -> read the rows.
 * Each run has a token; starting a new run cancels the old one.
 */
final class LmpFetcher {

    interface Listener {
        /** A status line for the loading screen (only sent for visible, non-silent runs). */
        void progress(String msg);

        void rows(String node, List<LmpScreen.Interval> rows);

        /** silent = it was a background refresh, so older data can stay on screen. */
        void failed(String msg, boolean silent);
    }

    /** Result of a history backfill read: the rows, or null when it didn't work. */
    interface BackfillDone {
        void done(List<LmpScreen.Interval> rows);
    }

    /** Result of plain menu navigation (no data reading). */
    interface NavDone {
        void done(boolean ok, String missingItem);
    }

    static final String[] LMP_PATH = {"Market Result", "DIPC Output Displays", "DIPC LMPs"};
    static final String[] PROJ_PATH = {"Market Result", "Market Projections Displays", "LMPs"};
    private boolean projecting = false; // a Market Projections read (the minute ticker lets it finish)
    private String projRun = null;
    private List<String> projRuns = null; // Run Time values to try, newest first
    private int projIdx = 0;
    private List<LmpScreen.Interval> projBest = null;

    private final Context ctx;
    private final SiteBridge site;
    private final Listener out;

    private int token = 0;
    private int navDelay = 1500, navAttempt = 0;
    private boolean busy = false, silent = false;
    // set while a history backfill read runs (a past Interval End; nothing is shown on screen)
    private String backfillIe = null;
    private BackfillDone backfillDone = null;
    private String target = "";

    LmpFetcher(Context ctx, SiteBridge site, Listener out) {
        this.ctx = ctx;
        this.site = site;
        this.out = out;
    }

    boolean busy() {
        return busy;
    }

    private long busySince = 0;

    /** How long the current run has been going. */
    long busyMs() {
        return busy ? System.currentTimeMillis() - busySince : 0;
    }

    /** The Interval End used by the last run. */
    String target() {
        return target;
    }

    void cancel() {
        token++;
        busy = false;
        projecting = false;
        backfillIe = null; // a cancelled backfill just stops (no result)
        backfillDone = null;
    }

    boolean backfilling() {
        return busy && backfillIe != null && !projecting;
    }

    /**
     * Reads IEMOP's projection (run = "HAP" | "DAP" | "WAP") for the price node from Market
     * Projections Displays > LMPs; done gets the rows (value in .fin) or null. The next live
     * refresh opens DIPC LMPs again by itself.
     */
    void readProjection(String run, BackfillDone done) {
        busy = true;
        busySince = System.currentTimeMillis();
        silent = true;
        projecting = true;
        backfillIe = "projection";
        backfillDone = done;
        final int t = ++token;
        openProjection(run, 0, t);
    }

    private void openProjection(String run, int attempt, int t) {
        // "Market Projections Displays" opens its Regional Summary page; its LMPs item shows in a
        // drop-down when the tab is pointed at, so hover the tab and click LMPs (a few tries)
        walk(new String[]{PROJ_PATH[0], PROJ_PATH[1]}, 0, 0, t, (ok, missing) -> {
            if (t != token) return;
            if (!ok) {
                fail("projection menu not found: " + missing);
                return;
            }
            site.handler().postDelayed(() -> findProjLmps(run, 0, t), 2500);
        });
    }

    private void findProjLmps(String run, int tries, int t) {
        site.js("__mpi.isProjPage()", here -> {
            if (t != token) return;
            if (here != null && here.optBoolean("ok")) {
                projRun = run;
                projRuns = Projection.runTimes(run, System.currentTimeMillis());
                projIdx = 0;
                projBest = null;
                tryRunTime(t);
                return;
            }
            if (tries >= 6) {
                fail("projection page not found " + here);
                return;
            }
            // tap the tab like a finger would (its drop-down lists LMPs), then tap LMPs
            site.js("__mpi.whereText(" + JSONObject.quote(PROJ_PATH[1]) + ")", tab -> {
                if (t != token) return;
                JSONObject ti = firstItem(tab);
                if (ti != null) site.tap((float) ti.optDouble("x"), (float) ti.optDouble("y"));
                site.handler().postDelayed(() -> site.js("__mpi.whereText(" + JSONObject.quote(PROJ_PATH[2]) + ")", it -> {
                    if (t != token) return;
                    site.log("projection: LMPs on screen " + it);
                    JSONObject li = firstItem(it);
                    if (li != null) site.tap((float) li.optDouble("x"), (float) li.optDouble("y"));
                    else site.js("__mpi.clickText(" + JSONObject.quote(PROJ_PATH[2]) + ")", c -> { });
                    site.handler().postDelayed(() -> findProjLmps(run, tries + 1, t), 3000);
                }), 1200);
            });
        });
    }

    private static JSONObject firstItem(JSONObject o) {
        org.json.JSONArray a = o == null ? null : o.optJSONArray("items");
        return a == null || a.length() == 0 ? null : a.optJSONObject(0);
    }

    /** The Run Time box starts at today 00:00: set it, choose the Market Run, Apply, then filter and read. */
    private void tryRunTime(int t) {
        final String rt = projRuns.get(projIdx);
        site.js("__mpi.setField(\"Run Time\"," + JSONObject.quote(rt) + ")", f ->
                site.js("__mpi.selectAndApply(\"Market Run\"," + JSONObject.quote(projRun) + ")", sel -> {
                    if (t != token) return;
                    site.log("projection: " + projRun + " run " + rt + " " + (f != null && f.optBoolean("ok")) + " " + sel);
                    if (sel == null || !sel.optBoolean("ok")) fail("no Market Run " + projRun);
                    else site.handler().postDelayed(() -> filterNode(0, t), 3500);
                }));
    }

    /** A projection read finished (rows or null): keep the best, stop when it reaches far enough ahead. */
    private boolean projectionStep(List<LmpScreen.Interval> rows) {
        if (rows != null && !rows.isEmpty()) projBest = rows;
        if (Projection.coversAhead(rows, System.currentTimeMillis()) || projIdx + 1 >= projRuns.size()) return false;
        projIdx++;
        busy = true;
        silent = true;
        tryRunTime(token);
        return true; // still going
    }

    /**
     * History backfill: reads one past Interval End on the DIPC LMPs page that is already open
     * (never navigates for it). The next live refresh sets the page back to the current time.
     */
    void backfill(String intervalEnd, BackfillDone done) {
        busy = true;
        busySince = System.currentTimeMillis();
        silent = true;
        backfillIe = intervalEnd;
        backfillDone = done;
        final int t = ++token;
        site.inject();
        site.js("__mpi.isLmpPage()", o -> {
            if (t != token) return;
            if (o != null && o.optBoolean("ok")) applyIntervalEnd(0, t);
            else fail("not on DIPC LMPs");
        });
    }

    private void endBackfill(List<LmpScreen.Interval> rows) {
        BackfillDone d = backfillDone;
        projecting = false;
        projRuns = null;
        backfillIe = null;
        backfillDone = null;
        if (d != null) d.done(rows);
    }

    // ------------------------------------------------------------------ entry points

    /** Visible run: open DIPC LMPs if needed, then filter and read. */
    void open() {
        start(false);
    }

    /** Background refresh every minute: same steps, but keeps the current screen. */
    void refresh() {
        start(true);
    }

    private void start(boolean quiet) {
        projecting = false;
        backfillIe = null;
        backfillDone = null;
        busy = true;
        busySince = System.currentTimeMillis();
        silent = quiet;
        navAttempt = 0;
        navDelay = 1500;
        final int t = ++token;
        site.inject();
        site.js("__mpi.isLmpPage()", o -> {
            if (t != token) return;
            if (o != null && o.optBoolean("ok")) {
                if (!quiet) site.log("already on DIPC LMPs");
                applyIntervalEnd(0, t);
            } else {
                walkLmp(0, t);
            }
        });
    }

    /** Walks Market Result > DIPC Output Displays > DIPC LMPs; a failed walk is retried up to 4 times. */
    private void walkLmp(int attempt, int t) {
        walk(LMP_PATH, 0, 0, t, (ok, missing) -> {
            if (t != token) return;
            if (ok) site.handler().postDelayed(() -> verifyPage(0, t), 2000);
            else if (attempt < 3) {
                site.log("menu walk failed (" + missing + ") - retrying");
                site.handler().postDelayed(() -> walkLmp(attempt + 1, t), 1500);
            } else fail("Couldn't find \"" + missing + "\" on the MPI site.");
        });
    }

    /** Plain menu navigation for other pages (e.g. Status). Cancels any LMP run. */
    void navigate(String[] path, NavDone done) {
        busy = false;
        final int t = ++token;
        site.inject();
        walk(path, 0, 0, t, done);
    }

    // ------------------------------------------------------------------ steps

    /** Taps one menu label at a time, retrying while the site builds its menus. */
    private void walk(String[] path, int i, int tries, int t, NavDone done) {
        if (t != token) return;
        if (i >= path.length) {
            site.log("opened " + path[path.length - 1]);
            done.done(true, null);
            return;
        }
        // after a walk that didn't land (navAttempt > 0), tap the items like a finger would:
        // the site sometimes ignores script clicks on its menus
        if (navAttempt > 0 && tries == 0) {
            site.js("__mpi.whereText(" + JSONObject.quote(path[i]) + ")", w -> {
                if (t != token) return;
                JSONObject it = firstItem(w);
                if (it == null) {
                    walk(path, i, 1, t, done); // not on screen: fall back to the script click
                    return;
                }
                site.tap((float) it.optDouble("x"), (float) it.optDouble("y"));
                site.log("menu: " + path[i] + " (tap)");
                progress("Opening " + path[i] + "...");
                site.handler().postDelayed(() -> walk(path, i + 1, 0, t, done), navDelay);
            });
            return;
        }
        site.js("__mpi.clickText(" + JSONObject.quote(path[i]) + ")", o -> {
            if (t != token) return;
            if (o != null && o.optBoolean("ok")) {
                site.log("menu: " + path[i]);
                progress("Opening " + path[i] + "...");
                site.handler().postDelayed(() -> walk(path, i + 1, 0, t, done), navDelay);
            } else if (tries < 15) {
                if (i > 0 && tries > 0 && tries % 4 == 0) {
                    // the parent menu probably closed: open it again, then look for the item
                    site.log("reopening menu: " + path[i - 1]);
                    site.js("__mpi.clickText(" + JSONObject.quote(path[i - 1]) + ")", r ->
                            site.handler().postDelayed(() -> walk(path, i, tries + 1, t, done), 1200));
                } else {
                    site.handler().postDelayed(() -> walk(path, i, tries + 1, t, done), 1000);
                }
            } else {
                site.log("menu item not found: " + path[i]);
                done.done(false, path[i]);
            }
        });
    }

    /** Make sure DIPC LMPs really opened; otherwise walk the menu again, slower. */
    private void verifyPage(int tries, int t) {
        if (t != token) return;
        site.inject();
        site.js("__mpi.isLmpPage()", o -> {
            if (t != token) return;
            if (o != null && o.optBoolean("ok")) {
                navAttempt = 0;
                navDelay = 1500;
                applyIntervalEnd(0, t);
            } else if (tries < 4) {
                site.handler().postDelayed(() -> verifyPage(tries + 1, t), 1500);
            } else if (navAttempt < 3) {
                navAttempt++;
                navDelay = 1500 + navAttempt * 1000;
                site.log("not on DIPC LMPs (" + (o == null ? "?" : o.toString()) + ") - opening the menu again, attempt " + (navAttempt + 1));
                progress("Reopening DIPC LMPs (try " + (navAttempt + 1) + ")...");
                walkLmp(0, t);
            } else {
                navAttempt = 0;
                navDelay = 1500;
                fail("Couldn't open the DIPC LMPs page. The site opened a different display.");
            }
        });
    }

    private void applyIntervalEnd(int tries, int t) {
        if (t != token) return;
        final String want = backfillIe != null ? backfillIe : LmpSettings.targetIntervalEnd();
        if (backfillIe == null) target = want;
        progress("Setting Interval End to " + want + "...");
        site.inject();
        site.js("__mpi.setIntervalEnd(" + JSONObject.quote(want) + ")", o -> {
            if (t != token) return;
            if (o != null && o.optBoolean("ok")) {
                site.log("interval end " + o.optString("before") + " -> " + o.optString("now")
                        + (o.optBoolean("applied") ? " (applied)" : " (no Apply button)"));
                // the page reloads its grid after Apply
                site.handler().postDelayed(() -> filterNode(0, t), 3500);
            } else if (tries < 5) {
                site.handler().postDelayed(() -> applyIntervalEnd(tries + 1, t), 1000);
            } else {
                site.log("Interval End box not found (" + (o == null ? "?" : o.optString("why")) + ")");
                filterNode(0, t);
            }
        });
    }

    /** Price Node filter through the grid's InLine filter row (opens it if it is closed). */
    private void filterNode(int tries, int t) { filterNode(tries, t, 0); }

    /** round: how many times the filter row has been reopened because it closed (the grid redraws after Apply). */
    private void filterNode(int tries, int t, int round) {
        if (t != token) return;
        final String node = LmpSettings.priceNode(ctx);
        if (tries == 0) progress("Filtering to " + node + "...");
        site.inject();
        site.js("__mpi.filterButtons()", list -> {
            if (t != token) return;
            JSONArray items = list == null ? null : list.optJSONArray("items");
            if ((items == null || items.length() == 0) && tries < 8) {
                site.handler().postDelayed(() -> filterNode(tries + 1, t, round), 1000);
                return;
            }
            site.js("__mpi.inlineOpen()", open -> {
                if (t != token) return;
                if (open != null && open.optBoolean("ok")) {
                    fillFilter(node, 0, t, round); // already showing; clicking the funnel would close it
                    return;
                }
                site.log("grid filter buttons: " + (items == null ? "none" : items.toString()));
                site.js("__mpi.clickFunnel()", o -> {
                    if (t != token) return;
                    site.log("funnel: " + (o == null ? "error" : o.toString()));
                    site.handler().postDelayed(() -> fillFilter(node, 0, t, round), 1500);
                });
            });
        });
    }

    private void fillFilter(String node, int tries, int t, int round) {
        if (t != token) return;
        site.js("__mpi.fillColumnFilter(\"Price Node\"," + JSONObject.quote(node) + ")", o -> {
            if (t != token) return;
            if (o != null && o.optBoolean("ok")) {
                site.log("price node filter set to " + node + " via " + o.optString("how")
                        + (o.optString("pressed").isEmpty() ? "" : " (" + o.optString("pressed") + ")"));
                site.handler().postDelayed(() -> readRows(node, 0, t), 2000);
            } else if (tries < 3) {
                site.handler().postDelayed(() -> fillFilter(node, tries + 1, t, round), 800);
            } else if (round < 3) {
                site.log("filter box not ready (round " + (round + 1) + ") - opening the filter row again");
                site.handler().postDelayed(() -> filterNode(0, t, round + 1), 1500);
            } else {
                site.log("funnel filter box not found - trying the Price Node dropdown");
                site.js("__mpi.selectAndApply(\"Price Node\"," + JSONObject.quote(node) + ")", r -> {
                    site.log("dropdown: " + (r == null ? "error" : r.toString()));
                    site.handler().postDelayed(() -> readRows(node, 0, t), 2000);
                });
            }
        });
    }

    /** Waits until the grid shows the node's rows, then hands them over. */
    private void readRows(String node, int tries, int t) {
        if (t != token) return;
        site.inject();
        site.js("__mpi.grid(" + JSONObject.quote(node) + ")", o -> {
            if (t != token) return;
            JSONArray rows = o == null ? null : o.optJSONArray("rows");
            boolean hasNode = LmpParser.mentions(o, node);
            if (rows != null && rows.length() > 0 && (hasNode || tries >= 12)) {
                if (!hasNode) site.log("filtered rows for " + node + " not visible yet");
                if (projecting) {
                    String first = String.valueOf(rows.opt(0));
                    site.log("projection: columns " + o.optJSONArray("heads") + " first " + first.substring(0, Math.min(200, first.length())));
                }
                List<LmpScreen.Interval> fresh = LmpParser.parse(o, node);
                if (fresh.isEmpty()) {
                    fail("No LMP rows for " + node + " were found on the page. The Price Node filter didn't apply.");
                } else {
                    busy = false;
                    silent = false;
                    if (projecting && projRuns != null) {
                        if (!projectionStep(fresh)) endBackfill(projBest);
                    } else if (backfillIe != null) endBackfill(fresh);
                    else out.rows(node, fresh);
                }
            } else if (tries < 20) {
                site.handler().postDelayed(() -> readRows(node, tries + 1, t), 1000);
            } else {
                fail("The LMP page opened but its data didn't load.");
            }
        });
    }

    // ------------------------------------------------------------------ helpers

    private void progress(String msg) {
        if (!silent) out.progress(msg);
    }

    private void fail(String msg) {
        boolean wasSilent = silent;
        busy = false;
        silent = false;
        if (backfillIe != null) {
            if (projecting) {
                site.log("projection: " + msg);
                if (projRuns != null && projectionStep(null)) return; // try the next Run Time
                List<LmpScreen.Interval> best = projBest;
                projRuns = null;
                endBackfill(best);
                return;
            }
            endBackfill(null); // backfill problems are never shown
            return;
        }
        out.failed(msg, wasSilent);
    }
}
