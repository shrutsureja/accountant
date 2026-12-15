# Accountant

Household expense tracker: `android/` (Kotlin, Compose, Room) and `backend/` (Cloudflare Worker, Hono, D1). See README.md and `docs/`.

## Git workflow

- **Never commit or push directly to `main`.** Every change, including small version bumps, goes on its own branch with a pull request.
- Merge a PR only after CI (`.github/workflows/ci.yml`) passes on it.
- Deploy the Worker and dispatch release workflows only from `main`, after the PR is merged.

## Release steps

1. Merge the feature PR into `main` once CI passes.
2. Run **Publish internal Play release** (`play-internal.yml`) from `main` with the next version name and a version code higher than every uploaded one (`APP_LATEST_VERSION_CODE` in `backend/wrangler.production.toml` is the last one).
3. Deploy the Worker: `cd backend && npx wrangler deploy --config wrangler.production.toml`.
4. When the Play upload succeeds, open a PR titled "Advertise Play internal update X" that sets `APP_LATEST_VERSION_CODE` and `APP_LATEST_VERSION_NAME` in `backend/wrangler.production.toml`. Merge it, then redeploy the Worker.

## Checks

- Backend: `cd backend && npm run typecheck && npm test`
- Android: `cd android && ./gradlew testDebugUnitTest assembleDebug`
