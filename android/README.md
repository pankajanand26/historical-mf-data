# MF Explorer (Android)

Native Android app built with **Kotlin + Jetpack Compose (Material 3)** using a clean minimalist **Pure White & Slate/Cobalt** design (with in-app Light / Dark / System theme toggle).

## Features
- **Home Overview Dashboard**: Market snapshot KPIs (total funds, AMCs, advancing vs declining), portfolio summary card, quick action pills, watchlist preview, and Top Gainers / Top Losers (1D · Growth).
- **Explore All Funds**: All **9,240+ active scheme plans** across 56 AMCs bundled offline (`assets/catalog_latest.csv`, with 40 popular funds seeded back to **April 2006**), **official SEBI 2026 category taxonomy** (Equity, Debt, Hybrid, Life Cycle, Other, Solution Oriented, Close Ended/Interval — merging all 100 raw AMFI strings), dense hairline rows, **fuzzy search**, filters (Plan, Option, AMC, SEBI Group, SEBI Category), sort sheet, and infinite-scroll pagination.
- **Scheme Details & Deeper Analytics**: Touch-scrubbable **NAV, Drawdown, Rolling, Compare & SIP charts** with horizontal + vertical **dotted crosshair lines** and floating value tooltips (epoch-day X axis), **Category Average** overlay (peers aligned to common month-end NAVs with one consistent window base date and a constant whole-window peer set — no look-ahead base, stale forward-fill, or per-date subset changes; requires ≥3 month-ends, hidden otherwise, and labels the surviving peer count e.g. `Cat Avg (12 peers)`; fund series trims to the overlay start while visible), **SEBI Category Peer Ranking** (`#rank/N`, `Top X%`), **Direct vs Regular Cost Impact**, trailing returns, **Risk Ratios** (Sharpe, Sortino, Calmar, Ulcer Index, Volatility, Downside Dev, Recovery Time), **Underwater Drawdown chart** (`1Y`/`3Y`/`5Y`/`10Y`/`MAX`, default `MAX`, `Peak in Range` vs `From All-Time High`, Fall/Recovery/Total durations), **freefincal Capture & Consistency** (consecutive aligned months only, exact requested-period coverage — no silent full-history fallback — `N/M` capture ratio when downside capture ≤ 0, with 90d Ulcer Score), **Rolling Returns** (`1M`–`5Y`), and **Calendar Year + Monthly Return Heatmap**. All return/risk analytics are restricted to **Growth** plans; IDCW/Bonus/Other plans show the NAV chart and a **NAV price return only** badge/warning, with returns explicitly labelled as NAV price return and the analytics cards hidden.
- **Watchlist & Compare**: Bookmark favorite funds and compare up to 4 **Growth** funds side-by-side with **Common Overlapping Date Alignment** (Base-100 on the exact same start date), history-aware `SchemePickerDialog` (`With History ≥12 pts` chip + point count badges; Growth-only in compare/benchmark/backtest contexts), low-history sync warning banner, Watchlist quick-add chips, touch-scrubbable **Normalized Growth & Rolling Return Comparison charts**, **freefincal Capture Ratio & 90d Ulcer Score comparison table** (periods require full overlapping coverage; capture ratio `N/M` when downside capture ≤ 0), and range-/`Rf`-aware metrics matrix. IDCW/Bonus plans cannot be added to compare or used as analytics benchmarks (with an explanatory message).
- **Tools & Calculators**: SIP & Lumpsum historical backtests (annual step-up %, XIRR/CAGR, units, Invested vs Value chart) restricted to **Growth** plans (IDCW/Bonus/Other show a NAV price return warning instead of a distorted backtest), and future compound projections (which do not use NAV history).
- **Portfolio Tracker**: BUY/SELL transactions with auto-NAV lookup by date, unrealized/realized P&L, day's change, holding & portfolio XIRR, category/AMC allocation bars, and CSV share export.
- **Data Sync (GitHub Releases Primary)**:
  - Primary full-history sync from `pankajanand26/historical-mf-data` GitHub Releases (`funds.db.tar.gz`) with streaming extraction, Wi-Fi toggle, and free-storage readout
  - Lightweight daily CSV sync & 7/30-day backfill from GitHub repo (`data/YYYY/MM/DD.csv`)
  - Local SAF file import (`.db`, `.tar.gz`, `.csv`) and reset to bundled catalog

### Return basis & IDCW/Bonus handling
- Only **Growth**-option NAVs approximate total return (before exit loads/taxes) because income remains in the NAV.
- **IDCW** NAVs fall when distributions are paid and **Bonus** NAVs fall on bonus-unit issues; AMFI NAV history contains no payout/bonus-unit amounts, so their NAV changes are **NAV price returns**, not total returns.
- Category peer rankings/average overlay, Direct vs Regular comparisons, risk/capture/rolling/heatmap metrics, comparison analytics, and historical SIP/lumpsum backtests are therefore restricted to Growth plans. Non-Growth plans remain fully searchable, watchlistable, and shown with their NAV price history plus prominent NAV-price-return warnings; computing true total-return series for them would require distribution/bonus data not present in the bundled AMFI NAV dataset.

## Build & Run
```bash
cd android
gradle testDebugUnitTest assembleDebug
```
Or open the `android/` directory directly in Android Studio.
