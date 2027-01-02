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

mkdir -p build
cat > build/runtime-name-conflicts.hua <<'HUA'
定义 __huaFinite = 1
定义 __huaAdd = 2
定义 __huaDiv = 3
定义 __huaMod = 4
定义 __huaCompare = 5
定义 __hua_runtime_finite = 6
定义 __hua_runtime_add = 7
定义 __hua_runtime_div = 8
定义 __hua_runtime_mod = 9
定义 __hua_runtime_compare = 10
定义 Number = 11
定义 Error = 12
定义 Array = 13
定义 Math = 14
定义 console = 15
定义 数值 = 4 * 2
定义 拼接结果 = 「甲」 + 「乙」
定义 除法 = 8 / 2
定义 余数 = 8 % 3
定义 比较 为 布尔 = 「😀a」 大于 「😀」
显示(拼接结果)
显示(除法)
显示(余数)
显示(比较)
HUA

gradle run --args="build/runtime-name-conflicts.hua build/runtime-name-conflicts.js"
actual="$(node build/runtime-name-conflicts.js)"
expected=$'甲乙\n4\n2\ntrue'
if [[ "$actual" != "$expected" ]]; then
  printf 'Runtime name isolation test failed. Expected:\n%s\nActual:\n%s\n' "$expected" "$actual" >&2
  exit 1
fi
printf 'Runtime helper/global-name collision regression passed.\n'
