# Ledger: AED + INR expense tracker for Android

Reads bank SMS (Emirates NBD, ADCB, FAB, Mashreq, RAKBANK, HDFC, ICICI, SBI, Axis, Kotak and more)
the moment they arrive and records each one as a transaction. Every entry keeps its own currency
(AED or INR) and all totals show in both. No account, no cloud: data stays on the phone.

## Features
- Automatic: new bank SMS → transaction + notification (tap to fix the category)
- First launch reads the last 90 days of bank SMS from the inbox (12 months via Settings)
- Skips OTPs, promotions and messages from personal numbers; ignores balance / limit amounts
- Auto categories (Carrefour → Groceries, Talabat → Food, DEWA → Bills, Salik → Transport…)
- Monthly view: spent, income, net, budget meter, daily chart, category breakdown, search
- AED→INR rate updated daily from open.er-api.com (or set it yourself)
- CSV export through the share sheet

## Build
Push to `main` → GitHub Actions builds `Ledger.apk` and attaches it to a Release.
Locally: open in Android Studio, or `gradle :app:assembleRelease` (JDK 17, Android SDK 34).

## Install (sideload)
1. Download `Ledger.apk` from the latest Release on the phone and open it; allow "Install unknown apps" for your browser.
2. Open Ledger → **Allow SMS access**.
3. If Android 13+ says *Restricted setting*: Settings › Apps › Ledger › ⋮ › **Allow restricted settings**, then allow SMS again.
