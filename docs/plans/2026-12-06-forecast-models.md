# Forecast model picker — plan (2026-12-06)

Goal: the user picks the Final LMP forecast model (⋮ → Forecast model):
**Built-in (weekday-aware)**, **HAP**, **DAP** or **WAP** (IEMOP's Market Projections).
Both apps (Android + desktop) behave the same. Alarms stay on real data only.

## Design
1. **Built-in, weekday-aware** (`forecast.js` / `Forecast.java`)
   - History kept 8 weeks (was 14 days). Backfill still reads 13 days back (older days build up
     from live reads over time).
   - Same-time-of-day moves from earlier days are weighted: same weekday ×3, same day type
     (Mon–Fri vs Sat–Sun) ×1, other ×0.3, times recency 0.97^days. Blend weight uses the
     effective number of days (`(Σw)²/Σw²`), capped at 50% as before.
2. **Projection models** (`projection.js` / `Projection.java`)
   - Read Market Result → Market Projections Displays → LMPs, choose Market Run (HAP/DAP/WAP),
     Apply, filter Price Node (same InLine filter as DIPC), read rows. Value column = the LMP
     column (parser falls back to a header containing "LMP" when there is no "Final" column).
   - Read in the spare time after a live refresh (before history backfill); cache for
     HAP 15 min, DAP 60 min, WAP 6 h. The next live refresh re-opens DIPC LMPs by itself.
   - For each of the next 5 intervals use the projection interval that contains it (works
     for 5-minute or hourly projections, up to 60 min).
   - Every projection read is saved (latest value per interval, 8 weeks). Comparing saved
     projections with the actual Final LMP gives the projection's usual miss for that hour
     (≥5 pairs, else all hours, else none): the forecast adds that bias and the band shows
     its spread.
   - Not available (page/menu missing, no rows, stale) → built-in forecast, and the chart
     title says so. Never an error screen.
3. **Picker + chart**: setting `fcModel` = builtin | HAP | DAP | WAP; chart title
   "dashed = HAP forecast" (or "built-in forecast — HAP not available").

## Tasks
1. forecast.js weekday weights + 8-week history; tests (same weekday dominates; fewer than
   2 effective days → ignored). Port to Forecast.java; check identical numbers.
2. projection.js: `fromProjection(actualHist, projRows, projHist, now)` → points; bias/band;
   tests (hourly and 5-min projections, bias learned, missing → null). Port to Projection.java.
3. parser: LMP column fallback (desktop parser.js, Android LmpParser); DIPC unchanged (test).
4. mpi.js: `isProjPage()`. Fetchers: `readProjection(run)` (desktop + Android).
5. Scheduling in main.js / MainActivity: projection read first in the spare slot, then backfill.
6. Picker UI + chart title (desktop app.js, Android menu + LmpScreen).
7. Verify: unit tests, desktop screenshot, both CI builds.

## Learned from the user's screenshots (Regional Summary page, 12/06)
- Filters: Market Run (HAP/DAP/WAP), Region Name, **Run Time** (starts at today 00:00), Scenario,
  Commodity, Apply. HAP = 5-minute intervals for the hour after its run; DAP/WAP = hourly.
- So the app sets Run Time: HAP tries the newest runs (now−5 min, this hour, last hour) until the
  read reaches 25 minutes ahead; DAP/WAP use today's 00:00 run.

- Projections LMPs page (user screenshots 16:30): crumb "Market Result > Market Projections Displays >
  LMPs"; filters Market Run, Region, Price Node, Run Time, Apply; columns Run Time, Interval End,
  Price Node, LMP [₱]; InLine filter row works for Price Node. HAP run 00:00 = 00:05…01:00.
- Synthetic clicks on the LMPs menu item did nothing, so the app now taps the tab and the item with
  real input events (Android touch, desktop mouse) at the positions `__mpi.whereText` reports.

## Not verified (no access)
The Market Projections LMPs page layout. The first real read writes its grid headers and
first rows to the event log ("projection: …") so it can be corrected from one screenshot.
