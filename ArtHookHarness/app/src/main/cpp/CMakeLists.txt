cmake_minimum_required(VERSION 3.28)
project(arttrace LANGUAGES C CXX ASM)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 17)

# Source-pinned native dependencies. These directories are git submodules;
# initialize recursively so LSPlant's DexBuilder and its hash-map dependency
# are checked out at the gitlinks recorded by the upstream revisions.
set(LSPLANT_ROOT ${CMAKE_CURRENT_SOURCE_DIR}/external/LSPlant/lsplant/src/main/jni)
set(DOBBY_ROOT ${CMAKE_CURRENT_SOURCE_DIR}/external/Dobby)
set(XDL_ROOT ${CMAKE_CURRENT_SOURCE_DIR}/external/xDL/xdl/src/main/cpp)

if (NOT EXISTS "${LSPLANT_ROOT}/CMakeLists.txt")
    message(FATAL_ERROR "Missing pinned LSPlant source. Initialize git submodules recursively.")
endif()
if (NOT EXISTS "${LSPLANT_ROOT}/external/dex_builder/CMakeLists.txt")
    message(FATAL_ERROR "Missing LSPlant DexBuilder submodule. Initialize git submodules recursively.")
endif()
if (NOT EXISTS "${LSPLANT_ROOT}/external/dex_builder/external/parallel_hashmap/CMakeLists.txt")
    message(FATAL_ERROR "Missing DexBuilder parallel-hashmap submodule. Initialize git submodules recursively.")
endif()
if (NOT EXISTS "${DOBBY_ROOT}/include/dobby.h")
    message(FATAL_ERROR "Missing pinned Dobby source. Initialize git submodules recursively.")
endif()
if (NOT EXISTS "${XDL_ROOT}/include/xdl.h")
    message(FATAL_ERROR "Missing pinned xDL source. Initialize git submodules recursively.")
endif()

# LSPlant's upstream CMake consumes the libc++ CMake package supplied by
# org.lsposed.libcxx:libcxx. Keep the NDK shared C++ runtime (non-standalone).
find_package(cxx REQUIRED CONFIG)

set(LSPLANT_BUILD_SHARED OFF CACHE BOOL "Build LSPlant static for app integration" FORCE)
set(DEX_BUILDER_BUILD_SHARED OFF CACHE BOOL "Build DexBuilder static for app integration" FORCE)
add_subdirectory(${LSPLANT_ROOT} ${CMAKE_CURRENT_BINARY_DIR}/lsplant)

if (NOT TARGET lsplant_static)
    message(FATAL_ERROR "LSPlant did not define the expected lsplant_static target")
endif()

set(DOBBY_DEBUG OFF CACHE BOOL "Disable Dobby debug logging" FORCE)
set(DOBBY_BUILD_EXAMPLE OFF CACHE BOOL "Disable Dobby examples" FORCE)
set(DOBBY_BUILD_TEST OFF CACHE BOOL "Disable Dobby tests" FORCE)
# Dobby's own symbol resolver is unused; ART symbols are resolved by xDL.
set(Plugin.SymbolResolver OFF CACHE BOOL "Disable unused Dobby symbol resolver" FORCE)
# Dobby only asks for C preprocessing of its .asm files on ARM. Without this the
# x86_64 build assembles the arm64-guarded sources verbatim and fails.
if (ANDROID_ABI STREQUAL "x86_64")
    set(CMAKE_ASM_FLAGS "${CMAKE_ASM_FLAGS} -x assembler-with-cpp")
endif ()
add_subdirectory(${DOBBY_ROOT} ${CMAKE_CURRENT_BINARY_DIR}/dobby EXCLUDE_FROM_ALL)
if (NOT TARGET dobby_static)
    message(FATAL_ERROR "Dobby did not define the expected dobby_static target")
endif()

# Dobby's upstream CMake links log to its shared target but not its static
# target. Our integration links the static target, so state this dependency
# explicitly rather than relying on another consumer to pull it in.
if (ANDROID)
    target_link_libraries(dobby_static PUBLIC log)
endif()

set(XDL_SOURCES
    xdl.c
    ${XDL_ROOT}/xdl_iterate.c
    ${XDL_ROOT}/xdl_linker.c
    ${XDL_ROOT}/xdl_lzma.c
    ${XDL_ROOT}/xdl_util.c)

add_library(arttrace SHARED native-lib.cpp ${XDL_SOURCES})
target_include_directories(arttrace PRIVATE . ${XDL_ROOT}/include ${LSPLANT_ROOT}/include)
set_target_properties(arttrace PROPERTIES CXX_SCAN_FOR_MODULES OFF)

target_link_libraries(arttrace PRIVATE
    log
    lsplant_static
    dobby_static
    dl
)

# Dobby's arm64 assembly addresses common_closure_bridge_handler directly, and that
# symbol has default visibility, so it must bind inside this library.
target_link_options(arttrace PRIVATE "-Wl,-Bsymbolic")

# Match xDL's upstream 16 KiB maximum-page-size link setting on 64-bit ABIs.
if (ANDROID_ABI STREQUAL "arm64-v8a" OR ANDROID_ABI STREQUAL "x86_64")
    target_link_options(arttrace PRIVATE "-Wl,-z,max-page-size=16384")
endif()
