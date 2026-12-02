# Wallet

Personal finance tracker for one household (LKR, shown as `Rs 12,500`). Spring Boot 3.3.5 · Java 17 · Maven ·
PostgreSQL (Supabase) · single-file React 18 frontend (no build step).

Tracks income, a reusable fixed-bill list (auto-created each month), budget pots, expenses with categories,
savings, and money lent/borrowed. **Every total is calculated on the server from the entries**, never typed in or stored.

There is **no login**. See [Security](#security) before deploying publicly.

## Run locally

Needs Java 17 and Maven. The `h2` profile uses a local file database in `./data` (git-ignored):

```bash
mvn spring-boot:run -Dspring-boot.run.profiles=h2
```

Open http://localhost:8080. On first start it seeds the pots (Commercial, Peoples, Extra), your 12 categories and a
bill list (Rent, Loan, SLT, Mobitel, Water, Electricity, Netflix, Apple, AI subscription, Sofa/Phone instalments
at Rs 0). Set the real default amounts under **Settings → Fixed bill list**.

Tests (in-memory H2): `mvn test`

## Environment variables

| Variable | Required | Purpose |
|---|---|---|
| `DB_URL` | prod | JDBC URL of the Supabase **session pooler**, e.g. `jdbc:postgresql://aws-0-ap-southeast-1.pooler.supabase.com:5432/postgres?sslmode=require` |
| `DB_USER` | prod | e.g. `postgres.<project-ref>` |
| `DB_PASSWORD` | prod | database password |
| `APP_ACCESS_KEY` | optional | if set, every `/api` call (except `/api/ping`) needs header `X-Access-Key`. The app asks for it once and remembers it on the device |
| `APP_TIME_ZONE` | optional | default `Asia/Colombo` (decides "today" and the month-end job) |
| `PORT` | optional | default 8080 (Render sets it) |

Instead of env vars you can copy `src/main/resources/application-secret.properties.example` to
`application-secret.properties` (git-ignored) and fill it in.

## Deploy: Supabase + Render

1. **Supabase**: create a project → *Project Settings → Database → Connection string → Session pooler*.
   Use the pooler host (port 5432), user `postgres.<ref>`, and your DB password. Tables (prefixed `wallet_`) are
   created on first start (`ddl-auto=update`).
2. **GitHub**: push this folder as its own repository.
3. **Render**: *New → Blueprint*, pick the repo. `render.yaml` creates a Docker web service on the free plan in
   Singapore with health check `/api/ping`. Fill in the secrets it asks for (`DB_URL`, `DB_USER`, `DB_PASSWORD`,
   `APP_ACCESS_KEY`).
4. Open the Render URL on your phone and use *Add to Home screen*.

The free plan sleeps when idle; the first request can take a while and the page shows "Waking up the server…" until it answers.
Because a sleeping app may miss its scheduler, the month-end reminder is also checked whenever notifications are opened
and catches up during the first 5 days of the next month.

## Security

Without `APP_ACCESS_KEY`, anyone who knows the URL can read and change your finances. For a public deployment,
set `APP_ACCESS_KEY` to a long random string. It is a shared key (compared in constant time), not per-user accounts.

## Screens

Add (quick entry + last 10) · Month (money left, bills, pots with progress bars, savings, income) · Bills (tick = paid) ·
Report (any month; hand-drawn SVG charts, vs previous month, top 10, pending bills, open loans, CSV) ·
Year (12-month table + chart, over-budget months, CSV) · Loans · Settings (pots, categories, bill list, CSV import, access key).

## Rules the server enforces

- Amounts are `BigDecimal`, 2 decimals, never negative (validated; CSV import rejects negatives).
- A month is a calendar month. Bill entries for the current/future month are created from the active bill list the
  first time the month is opened; past months are never auto-filled. "Copy last month" copies pot budgets and sets
  pending bill amounts to last month's (paid bills untouched). Running it twice does not duplicate anything.
- Pot budget for a month = that month's explicit budget, otherwise the pot's default budget.
- **Money left** = income − all fixed bills (paid + pending) − day-to-day spending − savings.
- A pot is "over" only when spent is strictly more than its budget.
- Loans: balance = amount − repayments; a repayment can't exceed the balance; fully repaid loans become *settled*.
  Per person, net > 0 means they owe you.
- Pots/categories that already have expenses are hidden instead of deleted.

## API (all under `/api`, JSON)

`GET /ping` · `/income?ym=` · `/savings?ym=` · `/expenses` (`?ym=` or `?recent=10`, `/suggest?q=`) · `/bills?ym=` (PUT `/{id}`
amount/status/paidDate) · `/bill-templates` · `/pots` (`/budgets?ym=`, `PUT /budgets`, `POST /copy-last-month?ym=`) ·
`/categories` · `/loans` (+ `/{id}/repayments`) · `/reports/month?ym=2026-11` · `/reports/year?y=2026` ·
`/export?ym=2026-11` or `?y=2026` (`&kind=expenses` for the import layout) · `POST /import` (multipart `file`) · `/notifications`.

## Export to Google Sheets (one tab per month)

`GET /api/export/xlsx?ym=2026-11` (one tab) or `?y=2026` (a tab for every month with data) downloads an `.xlsx`.
Each tab lists income, fixed bills (paid/pending), Bal 1, the plan (savings + pot budgets vs spent), expenses and money left.
In Google Sheets use **File → Import → Upload → Insert new sheet(s)**. The buttons are on the Report and Year screens.
The database stays the source of truth; the sheet is a copy.

## Live Google Sheet sync (one-way, Wallet → sheet)

`POST /api/sheets/sync?ym=2026-12` (or `?y=2026`) writes each month into a tab named `Wallet YYYY-MM` of your Google Sheet.
Only tabs with the `Wallet ` prefix are created/cleared/written; your own tabs are never touched. Buttons: Settings → Google Sheet,
Report, Year. `GET /api/sheets/status` shows whether it is configured.

One-time setup:
1. Google Cloud Console → create a project → enable the **Google Sheets API**.
2. IAM & Admin → Service accounts → create → Keys → Add key → JSON (downloads a file). Keep it out of git.
3. Open your Google Sheet → Share → add the service account's `client_email` as **Editor**
   (a "anyone with the link can edit" link is not enough for an app).
4. Set env vars: `GOOGLE_SHEET_ID` (the sheet link or id) and, locally, `GOOGLE_SA_FILE` (path to the JSON file);
   on Render set `GOOGLE_SA_JSON` to the whole JSON contents. Restart.

## Importing your 2026 Google Sheet

In Google Sheets: *File → Download → CSV* for the tab with expenses. It needs the columns
`date, description, amount, pot, category` (a header row is optional; order is taken from the header names if present).
Dates may be `2026-03-05` or `5/3/2026` (day first); amounts may look like `Rs 1,250.50`. Upload it in **Settings → Import**.
Unknown pots/categories are created, empty category becomes *Other*, and re-uploading the same file adds nothing.
