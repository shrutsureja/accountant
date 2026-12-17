# Accountant

Private, offline-first household expense tracker.

- `android/`: Kotlin, Jetpack Compose, Room, WorkManager, Hilt. The UI reads only from Room, and sync runs separately through WorkManager.
- `backend/`: Cloudflare Worker (Hono) with D1. `src/app.ts` is the app API, and `src/index.ts` wraps it in the OAuth provider that protects the Claude connector at `/mcp` (`src/mcp/`).
- `docs/`: API, deployment, and the [widget and Claude connector](docs/claude-connector.md) notes.

## Git workflow

- **Never commit or push directly to `main`.** Every change, including small version bumps, goes on its own branch with a pull request. A project hook enforces this (see below).
- Merge a PR only after CI (`.github/workflows/ci.yml`) passes on it.
- Deploy the Worker and dispatch release workflows only from `main`, after the PR is merged.

## Release steps

1. Merge the feature PR into `main` once CI passes.
2. Run **Publish internal Play release** (`play-internal.yml`) from `main` with the next version name and a version code higher than every uploaded one. `APP_LATEST_VERSION_CODE` in `backend/wrangler.production.toml` is the last one.
3. Deploy the Worker: `cd backend && npx wrangler deploy --config wrangler.production.toml`.
4. When the Play upload succeeds, open a PR titled "Advertise Play internal update X" that sets `APP_LATEST_VERSION_CODE` and `APP_LATEST_VERSION_NAME` in `backend/wrangler.production.toml`. Merge it, then redeploy the Worker.

## Rules

- Money is always integer paise. Timestamps are ISO 8601 with an offset. Period bounds use the household offset (`+05:30`) in the form the app stores (`2026-12-01T00:00+05:30`).
- Raw SMS and notification bodies are never stored, synced, or returned. Only the structured fields are.
- The Claude connector (`/mcp`) only reads, except `add_expense`, which saves expenses with `created_via = 'AI'` so the app can mark them. Adding any other write tool is a product decision: ask first.
- Never run `scripts/provision_local_pins.py` or local test data against production D1. Production D1 and KV changes (`--remote`) need explicit approval.
- Do not read or print secrets: keystores (`*.p12`, `*.jks`), `backend/.dev.vars`, `android/app/google-services.json`, `android/local.properties`.
- Production config is `backend/wrangler.production.toml`. Always pass `--config wrangler.production.toml` for production commands.

## Checks

- Backend: `cd backend && npm run typecheck && npm test`
- Android: `cd android && ./gradlew testDebugUnitTest assembleDebug`

## Claude Code setup

`.claude/settings.json` (committed) configures:

- **Allowed without asking:** git and `gh` read commands, and the backend and Android checks above.
- **Always asks:** Worker deploys, remote D1 and KV commands, Worker secrets, `gh workflow run`, `gh pr merge`, force pushes, and the PIN reset script.
- **Denied:** reading the secret files listed above.
- **Hooks** in `.claude/hooks/`:
  - `guard-main.sh` (before Bash) blocks `git commit` on `main` and any `git push` to `main`. It inspects only real git commands, not text in messages.
  - `backend-typecheck.sh` (after edits) runs `tsc --noEmit` when a backend `.ts` file changes and reports errors straight back.

Personal overrides go in `.claude/settings.local.json`, which git ignores.
