# Home-screen widget and Claude connector

## Android home-screen widgets

The app has three native widgets (Jetpack Glance). They are listed under **Accountant** in the launcher's widget picker. Each does one job with large text, and you can add any combination:

| Widget | Default size | Shows |
| --- | --- | --- |
| **Spending** | 4×2 | This month's total and today's, in whole rupees. Wide: also the top category. Tall (4×3+): top 3 categories with bars and the last 4 expenses. Tapping opens the app. |
| **Review expenses** | 4×3 | The review count and a scrolling list of up to 10 detected expenses. ✓ confirms one that has a category, **Pick** opens a category sheet (Confirm or Ignore), ✕ ignores. At 2×2 it shows just the count. |
| **Quick add** | 4×2 | A big **Add** button. Wide: plus 2 shortcuts for your most-used categories. Tall (4×3+): Add plus 6 shortcuts. A shortcut opens the add sheet with that category already chosen. |

**Add** and **Pick** open a sheet over the home screen, not the full app. It has an on-sheet number pad, category, paid-by and payment chips, and an optional "where or what" field. Saving closes the sheet and leaves you on the home screen. Android widgets cannot hold text fields, which is why typing happens in this sheet.

The widget that was on the home screen before this change becomes the **Spending** widget.

Everything reads from and writes to Room first, so the widgets work offline. Changes sync right away when online. Widgets refresh whenever local data changes while the app process is alive (UI, sync, SMS or notification capture), and every 30 minutes otherwise.

The widgets and the sheet skip the app lock: totals, recent expenses and review items are visible on the home screen, and expenses can be added or reviewed without unlocking. Opening the app still asks for the lock.

Code: `android/app/src/main/java/com/sureja/accountant/widget/`.

## Claude connector (MCP)

The Worker serves an [MCP](https://modelcontextprotocol.io) server at `/mcp`, protected by OAuth 2.1 (`@cloudflare/workers-oauth-provider`). With the connector added, Claude can answer questions about household spending and add expenses when asked. The Claude Android app can also build custom home-screen widgets from this data ("make me a widget with this month's spend by category").

### Tools

| Tool | Returns |
| --- | --- |
| `get_spending_dashboard` | Month total, count, change from last month, today, this week, review count, top categories, spend per member |
| `get_category_breakdown` | Every category with total, count and share |
| `get_daily_totals` | Spend per day of a month |
| `list_transactions` | Expenses filtered by dates, text, category, member, status (max 100) |
| `list_categories` | Category and member names for filters |
| `add_expense` | Adds one confirmed expense, marked as added by AI (the only write tool) |

Every tool except `add_expense` only reads. They cover the whole household, matching what the app shows. Periods use `HOUSEHOLD_UTC_OFFSET` (default `+05:30`), so totals match the app. Money is returned as integer paise plus a formatted ₹ string. Fingerprints, source references and raw message data are never returned.

### Adding expenses

`add_expense` requires `amount` in rupees (up to 2 decimals), `merchant` (the shop or item name) and a `category` name. The tool tells the assistant to ask the user for any of the three that is missing instead of guessing. Optional: `paidBy`, `paymentMethod` (default `CASH`, as in the app), `note` and `date` (default today, never in the future).

- **Who paid:** without `paidBy`, the expense is paid by the member who signed in to the connector. That member is always recorded as the creator.
- **Marked as AI:** the row gets `created_via = 'AI'` (migration `0008`). The app shows a purple **✦ AI** chip on the expense row, **✦ Added by AI** in its edit dialog, and "AI" on the Spending widget. Sync keeps the mark when the expense is edited in the app. `list_transactions` returns it as `addedVia`.
- **Duplicates:** if a confirmed expense with the same amount and category, or a detected one with the same amount, already exists on that day, nothing is saved and the match is returned. A detected match means the SMS or notification already captured it, so the user should confirm it in Review instead. The assistant passes `allowDuplicate: true` only after the user says it is a separate expense.
- Bad input (an unknown category or member, a future date, more than 2 decimals) returns a message listing the valid choices, and nothing is saved.

The OAuth scope is still named `accountant:read`, so existing connections keep working without signing in again.

### Sign-in

Claude registers itself through dynamic client registration and opens `/authorize`. The household member signs in there with their **username and PIN**, which the app's IP limit and per-account lockout also protect. Claude then receives a one-hour access token with the `accountant:read` scope, plus a 30-day refresh token. App tokens and connector tokens are separate: neither works on the other's endpoints. A grant stops working when the member's PIN is disabled.

Endpoints: `/.well-known/oauth-protected-resource/mcp`, `/.well-known/oauth-authorization-server`, `/oauth/register`, `/authorize`, `/oauth/token`, `/mcp`.

### Deploying

1. The production KV namespace `accountant-oauth` (id `7ffe4450548a4d5687669323463fc2f3`) already exists and is set in `wrangler.production.toml`. For a new environment, create one with `npx wrangler kv namespace create <name>` and use its id.
2. Check that `PUBLIC_BASE_URL` in `wrangler.production.toml` is the Worker's public origin. It becomes the OAuth issuer and the resource (`<origin>/mcp`).
3. Deploy as usual with `npx wrangler deploy --config wrangler.production.toml`.

### Connecting Claude

1. In Claude, open **Settings → Connectors → Add custom connector**.
2. Name it `Accountant` and enter `https://api.accountant.shrutsureja.com/mcp`.
3. Click **Connect**. Sign in with your Accountant username and PIN, then click **Allow**.
4. The connector syncs to the Claude mobile app on the same account. Ask the Claude Android app for a widget, for example "make me a home screen widget with this month's Accountant spend and top 3 categories".

### Local testing

`wrangler dev` simulates KV locally, and `PUBLIC_BASE_URL` falls back to the request origin. Run the Worker, then point an MCP client (for example `npx @modelcontextprotocol/inspector`) at `http://127.0.0.1:8787/mcp`.
