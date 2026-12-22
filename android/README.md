# MF Explorer (Android)

Native Android app built with **Kotlin + Jetpack Compose (Material 3)** using a clean minimalist **Pure White & Slate/Cobalt** design (with in-app Light / Dark / System theme toggle).

## Features
- **Home Overview Dashboard**: Market snapshot KPIs (total funds, AMCs, advancing vs declining), portfolio summary card, quick action pills, watchlist preview, and Top Gainers / Top Losers (1D · Growth).
- **Explore All Funds**: All **9,240+ active scheme plans** across 56 AMCs bundled offline (`assets/catalog_latest.csv`, with 40 popular funds seeded back to **April 2006**), dense hairline rows, **fuzzy search** (ignores hyphens, `&`, parentheses, spacing, aliases like `absl`/`ppfas`, word order, and typos), filters (Direct/Regular, Growth/IDCW, AMC, Category), sort sheet, and infinite-scroll pagination.
- **Scheme Details & Deeper Analytics**: Touch-scrubbable NAV chart (`1M`–`MAX`, incl. `10Y`) with **Category Average** overlay toggle, **Category Peer Ranking** (`#rank/N`, `Top X%`), **Direct vs Regular Cost Impact** (auto-paired sibling + 5Y ₹1L lumpsum / ₹10k SIP gap), trailing returns, **Risk Ratios** (Sharpe, Sortino, Calmar, Ulcer Index, Volatility, Downside Dev, Recovery Time) with configurable risk-free rate, interactive **Underwater Drawdown chart** with independent range selector (`1Y`/`3Y`/`5Y`/`10Y`/`MAX`, default `MAX`), **freefincal Capture & Consistency** (exact monthly Upside/Downside CAGR Capture Ratios, Capture Ratio, Ulcer Index, and `1Y`/`3Y`/`5Y` Rolling Consistency vs selectable benchmark), **Rolling Returns** (`1M`–`5Y`) with distribution bars, and **Calendar Year + Monthly Return Heatmap**.
- **Watchlist & Compare**: Bookmark favorite funds and compare up to 4 funds side-by-side with a Base-100 normalized growth chart, **Rolling Return Comparison overlay chart (`1M`–`5Y`)**, **freefincal Capture Ratio & Consistency comparison table** against any selectable benchmark, and metrics matrix (including Ulcer Index).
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
