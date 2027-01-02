#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
gradle run --args="samples/hello.hua build/hello.js"
actual="$(node build/hello.js)"
expected="你已经成年"
if [[ "$actual" != "$expected" ]]; then
  printf 'Smoke test failed. Expected: %s\nActual: %s\n' "$expected" "$actual" >&2
  exit 1
fi
printf 'Hua -> JavaScript -> Node smoke test passed.\n'
