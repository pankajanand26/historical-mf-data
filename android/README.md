# MF Explorer (Android)

Native Android app built with **Kotlin + Jetpack Compose (Material 3)** using a clean minimalist **Pure White & Slate/Cobalt** design (with in-app Light / Dark / System theme toggle).

## Features
- **Home Overview Dashboard**: Market snapshot KPIs (total funds, AMCs, advancing vs declining), portfolio summary card, quick action pills, watchlist preview, and Top Gainers / Top Losers (1D · Growth).
- **Explore All Funds**: All **8,242+ active Indian mutual funds** across 55 AMCs and 95 categories bundled offline (`assets/catalog_latest.csv`), with dense hairline rows, **fuzzy search** (ignores hyphens, `&`, parentheses, spacing, aliases like `absl`/`ppfas`, word order, and typos), filters (Direct/Regular, Growth/IDCW, AMC, Category), sort sheet, and infinite-scroll pagination.
- **Scheme Details & Interactive Chart**: Touch-scrubbable NAV history chart (`1M`–`MAX`), trailing returns (`1M/3M/6M/1Y` abs, `3Y/5Y/MAX` CAGR), **interactive Rolling Returns** (`1M`, `3M`, `6M`, `1Y`, `3Y`, `5Y`) with average/median/best/worst/positive % and return distribution bars, volatility, max drawdown, ISIN/metadata, and quick links to calculators & portfolio.
- **Watchlist & Compare**: Bookmark favorite funds and compare up to 4 funds side-by-side with a Base-100 normalized growth chart and metrics matrix including 1Y/3Y/5Y rolling averages.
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
