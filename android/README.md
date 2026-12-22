# MF Explorer (Android)

Native Android app built with **Kotlin + Jetpack Compose (Material 3)** using a clean minimalist **Pure White & Slate/Cobalt** design (with in-app Light / Dark / System theme toggle).

## Features
- **Home Overview Dashboard**: Market snapshot KPIs (total funds, AMCs, advancing vs declining), portfolio summary card, quick action pills, watchlist preview, and Top Gainers / Top Losers (1D · Growth).
- **Explore All Funds**: All **9,240+ active Indian mutual funds** across 55 AMCs and 95 categories bundled offline (`assets/catalog_latest.csv`), with dense hairline rows, **fuzzy search** (ignores hyphens, `&`, parentheses, spacing, aliases like `absl`/`ppfas`, word order, and typos), filters (Direct/Regular, Growth/IDCW, AMC, Category), sort sheet, and infinite-scroll pagination.
- **Scheme Details & Deeper Analytics**: Touch-scrubbable NAV chart (`1M`–`MAX`) with **Category Average** overlay toggle, **Category Peer Ranking** (`#rank/N`, `Top X%`), **Direct vs Regular Cost Impact** (auto-paired sibling + 5Y ₹1L lumpsum / ₹10k SIP gap), trailing returns, **Risk Ratios** (Sharpe, Sortino, Calmar, Volatility, Downside Dev, Recovery Time) with configurable risk-free rate, interactive **Underwater Drawdown chart**, **Rolling Returns** (`1M`–`5Y`) with distribution bars, and **Calendar Year + Monthly Return Heatmap**.
- **Watchlist & Compare**: Bookmark favorite funds and compare up to 4 funds side-by-side with a Base-100 normalized growth chart, **Rolling Return Comparison overlay chart (`1M`–`5Y`)**, and metrics matrix.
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
