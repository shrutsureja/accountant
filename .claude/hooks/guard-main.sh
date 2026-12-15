#!/usr/bin/env bash
# PreToolUse (Bash): refuse `git commit` on main and `git push` to main.
# Every change goes through a branch and a pull request (see CLAUDE.md).
# Only real git commands are inspected, one shell segment at a time, so text in
# commit messages or PR bodies (e.g. "pushes to main") never triggers it.
input=$(cat)
exec python3 -c '
import json, re, shlex, subprocess, sys

data = json.loads(sys.argv[1])
cmd = data.get("tool_input", {}).get("command", "") or ""
cwd = data.get("cwd") or "."

def deny(reason):
    print(json.dumps({"hookSpecificOutput": {"hookEventName": "PreToolUse",
        "permissionDecision": "deny", "permissionDecisionReason": reason}}))
    sys.exit(0)

try:
    branch = subprocess.run(["git", "-C", cwd, "symbolic-ref", "--short", "-q", "HEAD"],
        capture_output=True, text=True).stdout.strip()
except Exception:
    branch = ""

# Drop heredoc bodies, then split into simple commands.
cmd = re.sub(r"<<-?\s*([\x27\"]?)(\w+)\1.*?\n\2\s*$", "", cmd, flags=re.S | re.M)
for segment in re.split(r"\n|&&|\|\||;|\|", cmd):
    try:
        words = shlex.split(segment, comments=True)
    except ValueError:
        words = segment.split()
    while words and re.fullmatch(r"\w+=.*", words[0]):
        words.pop(0)  # VAR=value prefixes
    if not words or words[0] != "git":
        continue
    i = 1
    while i < len(words) and words[i].startswith("-"):
        i += 2 if words[i] in ("-C", "-c") else 1
    if i >= len(words):
        continue
    sub, args = words[i], words[i + 1:]
    # Options end at "--"; anything after it is a path, e.g. `git checkout -- -budget.csv`.
    options = args[:args.index("--")] if "--" in args else args
    create_letters = {"switch": "cC", "checkout": "bB"}.get(sub, "")
    # Short flags may be combined, e.g. `git switch -qc topic` or `git checkout -qb topic`.
    if create_letters and any(
        a in ("--create", "--force-create") or
        (a.startswith("-") and not a.startswith("--") and any(ch in a[1:] for ch in create_letters))
        for a in options
    ):
        branch = "(new branch)"
    elif sub == "commit" and branch == "main":
        deny("Do not commit on main. Create a branch first (git switch -c <topic>), commit there, and open a pull request.")
    elif sub == "push":
        positional = [a for a in args if not a.startswith("-")]
        refspecs = positional[1:]
        if any(re.search(r"(^|:)(refs/heads/)?main$", r.lstrip("+")) for r in refspecs):
            deny("Do not push to main. Push a branch and open a pull request instead.")
        if not refspecs and branch == "main":
            deny("You are on main: a plain git push would update main. Push a branch and open a pull request instead.")
' "$input"
