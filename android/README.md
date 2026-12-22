# MF Explorer (Android)

Native Android app built with **Kotlin + Jetpack Compose (Material 3)** for exploring historical Indian mutual fund NAV data from `pankajanand26/historical-mf-data` and AMFI.

## Features
- **Explore & Search**: Search by scheme name, scheme code, ISIN, AMC, or category with filters (Direct/Regular, Growth/IDCW, AMC, Category) and sorting (Name, Highest NAV, 1D Gainers/Losers, Code).
- **Scheme Details & Interactive Chart**: Scrubbable NAV history chart (`1M`, `3M`, `6M`, `1Y`, `3Y`, `5Y`, `MAX`), trailing returns (`1M/3M/6M/1Y` abs, `3Y/5Y/MAX` CAGR), annualized volatility, max drawdown, scheme metadata & ISINs, and one-tap full history fetch from `api.mfapi.in`.
- **Watchlist & Compare**: Star favorite funds and compare up to 4 funds side-by-side with a Base-100 normalized growth chart and full metrics table.
- **SIP & Lumpsum Calculators**: Historical backtests using real SQLite NAV data (with annual step-up %, XIRR/CAGR, units accumulated, and Invested vs Value chart) plus future compound projections.
- **Portfolio Tracker**: Record BUY/SELL transactions with auto-NAV lookup by date, compute unrealized/realized P&L, day's change, holding & portfolio XIRR, category/AMC allocation bars, and export transactions to CSV.
- **Data Sync Manager (Offline-first SQLite)**:
  - Preloaded compact seed (`app/src/main/assets/seed_nav.csv`: 38 popular funds, 2019–2026)
  - Fast daily CSV sync & 7/30-day backfill from GitHub raw (`data/YYYY/MM/DD.csv`)
  - Live AMFI `NAVAll.txt` sync
  - Per-fund full daily history from `api.mfapi.in/mf/{schemeCode}`
  - GitHub Release checker & optional streaming `funds.db.tar.gz` importer (with Wi-Fi guard & large-file warning since releases are ~1.5 GB compressed)
  - Local SAF file import (`.csv`, `.txt`, `.db`, `.tar.gz`)

## Build & Run
```bash
cd android
gradle testDebugUnitTest
gradle assembleDebug
```
Or open the `android/` directory directly in Android Studio.

## Notes
- Handles both legacy (pre-2026) and 2026 AMFI CSV schemas dynamically via header detection.
- `funds.db` imports validate numeric NAVs & ISO dates safely to skip malformed rows.
