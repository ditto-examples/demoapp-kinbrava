#!/usr/bin/env bash
# Make every skill in .agents/skills/ (read by Codex, Gemini CLI, Cursor, …) visible to
# Claude Code, which reads .claude/skills/. Creates one relative symlink per skill:
#   .claude/skills/<name> -> ../../.agents/skills/<name>
# Safe to re-run. Run after adding, exporting or updating skills.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .agents/skills .claude/skills
linked=0
for dir in .agents/skills/*/; do
  [ -f "${dir}SKILL.md" ] || continue
  name="$(basename "$dir")"
  target="../../.agents/skills/$name"
  if [ -e ".claude/skills/$name" ] && [ ! -L ".claude/skills/$name" ]; then
    echo "skip $name: .claude/skills/$name is a real directory (move it into .agents/skills/ first)" >&2
    continue
  fi
  ln -sfn "$target" ".claude/skills/$name"
  linked=$((linked + 1))
done
# Report links whose skill no longer exists (delete them yourself).
for link in .claude/skills/*; do
  [ -L "$link" ] && [ ! -e "$link" ] && echo "stale link: $link" >&2
done
echo "Linked $linked skill(s) into .claude/skills/"
