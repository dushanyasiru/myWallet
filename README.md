# Wallet

Personal finance tracker for one household (LKR, shown as `Rs 12,500`). Plain Node.js backend (no dependencies) +
a single-file React 18 page. **All data is stored in a Google Sheet**; there is no database.

Tracks income, a reusable fixed-bill list (auto-created each month), budget pots, expenses with categories, savings
and money lent/borrowed. **Every total is calculated on the server from the entries**, never typed in or stored.
There is no login; see [Security](#security).

## Where the data lives

In your Google Sheet, one tab per table, named `db_expenses`, `db_income`, `db_bill_entries`, `db_pots`, … (created on first start).
Please don't rename, reorder or delete those tabs or their columns. Rows are never removed: a delete only sets `deleted` to TRUE,
so row numbers stay stable. You can read them (and fix a typo by hand), but let the app do the writing.

The pretty month reports are copied one-way into tabs named `Wallet YYYY-MM` (Settings → Google Sheet, or the Report/Year screens).
The app only ever writes to `db_*` and `Wallet *` tabs; your own tabs are never touched.

## One-time Google setup

1. Google Cloud Console → create a project → enable the **Google Sheets API**.
2. IAM & Admin → Service accounts → create one → Keys → Add key → JSON (a file downloads). Keep it out of git.
3. Open your Google Sheet → Share → add the service account's `client_email` as **Editor**
   (an "anyone with the link" setting is not enough for an app).

## Run locally

Needs Node 20+.

```bash
cp .env.local.example .env.local      # fill GOOGLE_SHEET_ID and GOOGLE_SA_FILE (path to the JSON key)
node dev-server.js                    # http://localhost:8080
node --test "test/*.test.js"          # tests (use an in-memory fake of the Google Sheet)
```

## Deploy on Vercel

1. Push the repo to GitHub and import it in Vercel. Framework preset **Other**, root `./`, no build command
   (`vercel.json` sets the output folder to `public` and routes `/api/*` to `api/handler.js`).
2. Environment variables:

| Variable | Value |
|---|---|
| `GOOGLE_SHEET_ID` | the sheet link or its id |
| `GOOGLE_SA_JSON` | the **whole contents** of the service-account JSON key |
| `APP_ACCESS_KEY` | a long random string. **Set this**: there is no login, so without it anyone with the URL can use the app |
| `APP_TIME_ZONE` | `Asia/Colombo` (decides "today" and the month-end job) |
| `CRON_SECRET` | optional; if set, only Vercel's cron can call `/api/cron/month-end` |

3. A daily cron (20:00 Colombo) creates the "Month-end report ready" notification on the last day of the month.
   The notification is also checked whenever notifications are opened, so a missed run is made up in the first 5 days of the next month.

### What to expect from a sheet as the database

- Each add/edit takes about half a second; cached reads are instant. Reads are cached for 8 seconds per server instance.
  On Vercel, two devices may be served by different instances, so a change made on your phone can show up on your laptop
  up to a few seconds later.
- Google allows about 60 reads per minute for the service account. Wallet reads all tables in **one** request and caches it,
  so normal use stays far below that. If Google says "busy", the app keeps showing the last data it has and retries.
- Requests are handled one at a time per instance, so "create this month's bills" can't race itself.
- A hand edit that inserts rows into a `db_` tab is tolerated (every edit re-checks the row's id), but deleting the tab's header or columns will break the app.

## Security

Without `APP_ACCESS_KEY`, anyone who knows the URL can read and change your finances. It is a shared key (compared in constant time),
not per-user accounts. The app asks for it once and remembers it on the device. Never commit the service-account key; it can edit every sheet shared with it.

## Rules the server enforces

- Amounts are never negative and have at most 2 decimals (validated; CSV import rejects bad rows). Money is calculated in whole cents.
- A month is a calendar month. Bill entries for the current/future month are created from the active bill list the first time the month
  is opened; past months are never auto-filled. "Copy last month" copies pot budgets and sets pending bill amounts to last month's
  (paid bills untouched); running it twice does not duplicate anything.
- Pot budget for a month = that month's own budget, otherwise the pot's default budget. A pot is "over" only when spent is strictly more.
- **Money left** = income − all fixed bills (paid + pending) − day-to-day spending − savings. **Bal 1** = income − bills;
  **Not planned yet** = Bal 1 − savings − pot budgets.
- Loans: balance = amount − repayments; a repayment can't exceed the balance; fully repaid loans become *settled*.
- Pots/categories that already have expenses are hidden instead of deleted.

## API (all under `/api`, JSON)

`GET /ping` · `/income?ym=` · `/savings?ym=` · `/expenses` (`?ym=` or `?recent=10`, `/suggest?q=`) · `/bills?ym=` ·
`/bill-templates` (`/total`) · `/pots` (`/budgets?ym=`, `PUT /budgets`, `POST /copy-last-month?ym=`) · `/categories` ·
`/loans` (+ `/{id}/repayments`) · `/reports/month?ym=2026-11` · `/reports/year?y=2026` ·
`/export?ym=` or `?y=` (`&kind=expenses` for the import layout) · `/export/xlsx?ym=` or `?y=` · `POST /import` (multipart `file`) ·
`/notifications` · `/sheets/status` · `POST /sheets/sync?ym=` or `?y=` · `/cron/month-end`.

## Importing an old sheet

Export the expenses tab as CSV with the columns `date, description, amount, pot, category` (header row optional). Dates may be
`2026-03-05` or `5/3/2026` (day first); amounts may look like `Rs 1,250.50`. Upload it in **Settings → Import**.
Unknown pots/categories are created, an empty category becomes *Other*, and re-uploading the same file adds nothing.

## Old Java version

`src/`, `pom.xml`, `Dockerfile` and `render.yaml` are the first version (Spring Boot + a SQL database). They are not used by the Vercel
deploy (see `.vercelignore`) and can be deleted once you no longer need them.
