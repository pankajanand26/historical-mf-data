# MF Explorer (Android)

Native Android app built with **Kotlin + Jetpack Compose (Material 3)** using a clean minimalist **Pure White & Slate/Cobalt** design (with in-app Light / Dark / System theme toggle).

## Features
- **Home Overview Dashboard**: Market snapshot KPIs (total funds, AMCs, advancing vs declining), portfolio summary card, quick action pills, watchlist preview, and Top Gainers / Top Losers (1D · Growth).
- **Explore All Funds**: All **9,240+ active scheme plans** across 56 AMCs bundled offline (`assets/catalog_latest.csv`, with 40 popular funds seeded back to **April 2006**), dense hairline rows, **fuzzy search** (ignores hyphens, `&`, parentheses, spacing, aliases like `absl`/`ppfas`, word order, and typos), filters (Direct/Regular, Growth/IDCW, AMC, Category), sort sheet, and infinite-scroll pagination.
- **Category Rankings (freefincal Screener)**: Dedicated rankings page merging AMFI singular/plural category variants, ranking every category using exact freefincal methodology (`1Y`/`3Y`/`5Y` Rolling Return Outperformance Consistency, Upside Performance Consistency, Downside Protection Consistency, 90-day rolling **Ulcer Score**, and monthly CAGR Upside/Downside Capture Ratios), with `≥70% Only` filter and per-category benchmark override.
- **Scheme Details & Deeper Analytics**: Touch-scrubbable **NAV, Drawdown, Rolling, Compare & SIP charts** with horizontal + vertical **dotted crosshair lines** and floating value tooltips (epoch-day X axis), **Category Average** overlay toggle, **Category Peer Ranking** (`#rank/N`, `Top X%`), **Direct vs Regular Cost Impact**, trailing returns, **Risk Ratios** (Sharpe, Sortino, Calmar, Ulcer Index, Volatility, Downside Dev, Recovery Time), **Underwater Drawdown chart** (`1Y`/`3Y`/`5Y`/`10Y`/`MAX`, default `MAX`, `Peak in Range` vs `From All-Time High`, Fall/Recovery/Total durations), **freefincal Capture & Consistency** (with 90d Ulcer Score), **Rolling Returns** (`1M`–`5Y`), and **Calendar Year + Monthly Return Heatmap**.
- **Watchlist & Compare**: Bookmark favorite funds and compare up to 4 funds side-by-side with touch-scrubbable Base-100 normalized growth & **Rolling Return Comparison overlay charts**, **freefincal Capture Ratio & Consistency comparison table**, and metrics matrix (including Ulcer Index).
- **Tools & Calculators**: SIP & Lumpsum historical backtests (annual step-up %, XIRR/CAGR, units, Invested vs Value chart) and future compound projections.
- **Portfolio Tracker**: BUY/SELL transactions with auto-NAV lookup by date, unrealized/realized P&L, day's change, holding & portfolio XIRR, category/AMC allocation bars, and CSV share export.
- **Data Sync (GitHub Releases Primary)**:
  - Primary full-history sync from `pankajanand26/historical-mf-data` GitHub Releases (`funds.db.tar.gz`) with streaming extraction, Wi-Fi toggle, and free-storage readout
  - Lightweight daily CSV sync & 7/30-day backfill from GitHub repo (`data/YYYY/MM/DD.csv`)
  - Local SAF file import (`.db`, `.tar.gz`, `.csv`) and reset to bundled catalog

## Build & Run
```bash
cd android
gradle testDebugUnitTest assembleDebug
```
Or open the `android/` directory directly in Android Studio.
