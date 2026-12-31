#!/usr/bin/env bash
# Fail if any 64-bit library in the APK has a LOAD segment aligned below 16 KB.
# usage: check-16k.sh <apk> <llvm-readelf>
set -euo pipefail
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
unzip -q "$1" 'lib/arm64-v8a/*' 'lib/x86_64/*' -d "$tmp"
bad=0
while IFS= read -r so; do
  headers="$("$2" -lW "$so")"
  aligns="$(awk '$1 == "LOAD" { print $NF }' <<<"$headers")"
  [ -n "$aligns" ] || { echo "FAIL ${so#"$tmp"/}: no LOAD segment read"; bad=1; continue; }
  for a in $aligns; do
    if (( a < 16384 )); then echo "FAIL ${so#"$tmp"/}: align $a"; bad=1; break; fi
  done
  echo "checked ${so#"$tmp"/}: $(echo $aligns)"
done < <(find "$tmp/lib" -name '*.so')
exit $bad
