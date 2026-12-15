#!/usr/bin/env bash
# PostToolUse (Edit|Write): typecheck the Worker after a backend TypeScript edit.
# Exit 2 sends the compiler errors back to Claude so it fixes them right away.
file=$(jq -r '.tool_input.file_path // .tool_response.filePath // ""')
case "$file" in
  */backend/src/*.ts|*/backend/test/*.ts) ;;
  *) exit 0 ;;
esac
backend="${file%%/backend/*}/backend"
[ -d "$backend/node_modules" ] || exit 0
if ! out=$(cd "$backend" && npx --no-install tsc --noEmit 2>&1); then
  echo "Backend typecheck failed after editing $file:" >&2
  echo "$out" | head -40 >&2
  exit 2
fi
exit 0
