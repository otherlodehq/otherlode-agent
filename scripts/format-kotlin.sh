#!/usr/bin/env bash
# Formats the Kotlin files changed since a commit, HEAD by default, then
# checks them again and fails on what ktlint cannot fix.
#
#   scripts/format-kotlin.sh [COMMIT]
set -euo pipefail

version=1.5.0
sha256=a16be01dcc480aab2f55f444b620142152f66e31564b3b9376506d624c28a2ad

cd "$(git rev-parse --show-toplevel)"
base=${1:-HEAD}
git rev-parse --verify --quiet "$base^{commit}" >/dev/null || { echo "format-kotlin: $base is not a commit" >&2; exit 2; }

list=$(mktemp)
trap 'rm -f "$list"' EXIT
git diff -z --name-only --no-renames --diff-filter=d "$base" -- '*.kt' >"$list"
git ls-files -z --others --exclude-standard -- '*.kt' >>"$list"
files=()
while IFS= read -r -d '' file; do files+=("./$file"); done <"$list"
if [ ${#files[@]} -eq 0 ]; then
  echo "format-kotlin: no Kotlin file changed since $base"
  exit 0
fi

ktlint=${XDG_CACHE_HOME:-$HOME/.cache}/otherlode/ktlint-$version
if [ ! -f "$ktlint" ]; then
  mkdir -p "$(dirname "$ktlint")"
  curl -fsSL --retry 3 -o "$ktlint.$$" "https://github.com/pinterest/ktlint/releases/download/$version/ktlint"
  mv "$ktlint.$$" "$ktlint"
fi
if command -v sha256sum >/dev/null; then sum=$(sha256sum "$ktlint"); else sum=$(shasum -a 256 "$ktlint"); fi
if [ "${sum%% *}" != "$sha256" ]; then
  rm -f "$ktlint"
  echo "format-kotlin: the download of ktlint $version has the wrong checksum" >&2
  exit 1
fi

chmod +x "$ktlint"
run() { "$ktlint" --relative "$@" "${files[@]}"; }
run -F >/dev/null 2>&1 || true
out=$(run 2>&1) && status=0 || status=$?
if [ "$status" -ne 0 ] || grep -q 'No files matched' <<<"$out"; then
  printf '%s\n' "$out"
  echo "format-kotlin: ktlint failed on the files above" >&2
  exit 1
fi
echo "format-kotlin: ${#files[@]} files pass ktlint $version"
