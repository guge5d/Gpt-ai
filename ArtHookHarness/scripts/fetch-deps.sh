#!/usr/bin/env bash
# Fetch the pinned native sources (see docs/DEPENDENCY_LOCK.md).
set -euo pipefail
ext="$(cd "$(dirname "$0")/.." && pwd)/app/src/main/cpp/external"
get() { # dir url commit
  rm -rf "$1"; git init -q "$1"
  git -C "$1" fetch -q --depth 1 "$2" "$3"
  git -C "$1" checkout -q FETCH_HEAD
  echo "OK ${1#"$ext"/} @ $3"
}
mkdir -p "$ext"
get "$ext/LSPlant" https://github.com/LSPosed/LSPlant.git 40cb19489f4bc2fae19907d7f924d6f58869e0a1
get "$ext/Dobby" https://github.com/jmpews/Dobby.git c82d31d5e43f4069edb7a74f4e0665f161673129
git -C "$ext/Dobby" apply "$(cd "$(dirname "$0")" && pwd)/dobby-android.patch"
get "$ext/xDL" https://github.com/hexhacking/xDL.git 1e0b6254165a2ddcbd32f77a371700c69155acf8
dex="$ext/LSPlant/lsplant/src/main/jni/external/dex_builder"
get "$dex" https://github.com/LSPosed/DexBuilder.git ac7fb2230954ee311808bad469b0db501f31bfb8
get "$dex/external/parallel_hashmap" https://github.com/greg7mdp/parallel-hashmap.git 0cd57d29a959256ed66b2afdd1009928fc625d09
