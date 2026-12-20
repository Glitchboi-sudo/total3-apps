#!/bin/bash
# Write a copy of this repository that is fit to publish: the committed tree at HEAD, without the
# files that only make sense inside the house (agent instructions and settings) and without the
# private history. It publishes nothing: it only fills a directory you can inspect.
#
#   tools/export-public.sh <empty-or-new-dir>
#   tools/export-public.sh --dry-run            list what would be left out and what would go
set -euo pipefail
. "$(dirname "$0")/lib.sh"
INTERNAL=(CLAUDE.md .claude)
ROOT="$(cd "$T3_TOOLS/.." && pwd)"
cd "$ROOT"
[ -z "$(git status --porcelain)" ] || t3_die "the working tree has uncommitted changes. Commit first: the export is taken from HEAD."
if [ "${1:-}" = "--dry-run" ]; then
  echo "left out:"; git ls-files -- "${INTERNAL[@]}" | sed 's/^/  /'
  echo "exported: $(git ls-files | grep -v -E '^(CLAUDE\.md|\.claude/)' | wc -l | tr -d ' ') files from $(git rev-parse --short HEAD)"
  exit 0
fi
[ $# -eq 1 ] || { echo "usage: $0 <dir> | --dry-run" >&2; exit 2; }
DEST="$1"
mkdir -p "$DEST"
[ -z "$(ls -A "$DEST")" ] || t3_die "$DEST is not empty. Give a new or empty directory."
git archive HEAD | tar -x -C "$DEST"
for path in "${INTERNAL[@]}"; do rm -rf "${DEST:?}/$path"; done
# Refuse to hand over anything that looks like a secret or a house path.
if grep -rIl -E '/Users/[a-z]|BEGIN [A-Z ]*PRIVATE KEY' "$DEST" >/dev/null 2>&1; then
  grep -rIl -E '/Users/[a-z]|BEGIN [A-Z ]*PRIVATE KEY' "$DEST" | sed 's/^/suspicious: /' >&2
  t3_die "the export contains a home path or a private key (listed above). Fix the source and export again."
fi
find "$DEST" \( -name '*.jks' -o -name '*.keystore' -o -name '*.apk' -o -name '*.env' \) -print | grep . && \
  t3_die "the export contains a keystore, an APK or an env file (listed above)."
echo "exported $(find "$DEST" -type f | wc -l | tr -d ' ') files from $(git rev-parse --short HEAD) to $DEST"
echo "submodule third_party/knowNFC is not included by git archive: add it in the new repository with"
echo "  git submodule add https://github.com/psyrax/knowNFC.git third_party/knowNFC && git -C third_party/knowNFC checkout $(git rev-parse HEAD:third_party/knowNFC)"
