#!/usr/bin/env bash
# Install the Ditto agent skills used by this repo into .agents/skills/ at a pinned ref,
# then link them for Claude Code. The pin is part of the skills test: every finding in
# docs/skill-findings/ names the ref it was seen in. Update REF and record it in
# docs/skill-findings/README.md when you move to a newer version.
set -euo pipefail
REF="${1:-75f83fed81ae7124f8b0fd9843b67f036440cfda}"
SKILLS=(swift-sdk kotlin-sdk data-streams native-app-config ditto-mesh-networking sync-subscriptions write-dql data-modeling)

root="$(cd "$(dirname "$0")/.." && pwd)"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

git -C "$tmp" init -q
git -C "$tmp" remote add origin https://github.com/getditto/agent-skills.git
git -C "$tmp" fetch -q --depth 1 origin "$REF"
git -C "$tmp" checkout -q FETCH_HEAD

mkdir -p "$root/.agents/skills"
for s in "${SKILLS[@]}"; do
  [ -f "$tmp/skills/$s/SKILL.md" ] || { echo "missing skill: $s" >&2; exit 1; }
  rm -rf "$root/.agents/skills/$s"
  cp -R "$tmp/skills/$s" "$root/.agents/skills/$s"
done
printf '%s\n' "getditto/agent-skills@$REF" "${SKILLS[@]}" > "$root/.agents/skills/DITTO_SKILLS_VERSION"
echo "Installed ${#SKILLS[@]} Ditto skills at $REF"
"$root/tools/link-skills.sh"
