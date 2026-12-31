# Native dependency lock (source build)

All native dependencies are pinned to immutable Git commits. Do not replace these with floating branches or `+` Maven versions in a release build.

| Dependency | Repository | Pinned revision | Notes |
|---|---|---|---|
| LSPlant | `https://github.com/LSPosed/LSPlant.git` | `40cb19489f4bc2fae19907d7f924d6f58869e0a1` | Upstream revision whose README advertises Android API 21–37; LGPL-3.0 |
| DexBuilder (LSPlant nested submodule) | `https://github.com/LSPosed/DexBuilder.git` | `ac7fb2230954ee311808bad469b0db501f31bfb8` | Required by LSPlant CMake |
| parallel-hashmap (DexBuilder nested submodule) | `https://github.com/greg7mdp/parallel-hashmap.git` | `0cd57d29a959256ed66b2afdd1009928fc625d09` | Required by DexBuilder CMake |
| Dobby | `https://github.com/jmpews/Dobby.git` | `c82d31d5e43f4069edb7a74f4e0665f161673129`(dev 分支;原锁定的 `5dfc854` 无法编译) | Apache-2.0; upstream source commit; Android/API 37 and 16 KiB page behavior still require device validation |
| xDL | `https://github.com/hexhacking/xDL.git` | `1e0b6254165a2ddcbd32f77a371700c69155acf8` | MIT; provides ELF dynsym/symtab lookup for ART |

## Build requirements

- CMake 3.31.6 (the pinned upstream Gradle build uses 3.31.6+; LSPlant CMake itself requires 3.28).
- C++23 and a recent Android NDK toolchain. The upstream LSPlant revision's version catalog uses NDK `30.0.16248370` and libcxx package `org.lsposed.libcxx:libcxx-full:30.0.16248370` (upstream uses it as a compile-only Prefab dependency for non-standalone builds)..
- Initialize submodules recursively. LSPlant contains DexBuilder as a nested gitlink; DexBuilder contains parallel-hashmap as a nested gitlink.
- Enable Android Prefab and add the pinned `libcxx-full` artifact as a compile-only dependency so LSPlant's `find_package(cxx REQUIRED CONFIG)` resolves.
- Pass `-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON` to the Android CMake configure step.
- Build LSPlant from source (`lsplant_static`) and Dobby from source (`dobby_static`). Do not silently fall back to Maven LSPlant 6.4.

## Important compatibility boundary

The LSPlant README is an upstream support statement, not a guarantee for a specific OEM ART build. The Dobby revision is pinned for reproducibility, not certified for Android 17 or 16 KiB page-size devices. The complete stack remains experimental until built with the exact NDK and exercised on the target Honor Android 17 device.

## License checklist

- LSPlant: LGPL-3.0; ship its license and comply with source/relinking requirements.
- Dobby: Apache-2.0; retain copyright, license, and NOTICE material if present.
- xDL: MIT; retain copyright and permission notice.
- DexBuilder and parallel-hashmap: retain their upstream license files in the nested source checkouts; re-check notices before distribution.
