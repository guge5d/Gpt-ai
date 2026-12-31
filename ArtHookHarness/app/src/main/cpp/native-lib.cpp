#include <dobby.h>
#include <jni.h>
#include <lsplant.hpp>

#include <atomic>
#include <string_view>

#include "xdl.h"

namespace {
std::atomic_bool g_initialized{false};
void* g_art_handle = nullptr;  // Process-lifetime handle: LSPlant retains the resolver callbacks.

// LSPlant's InitInfo contract defines the unhook callback argument as the
// original target address. DobbyDestroy also expects that target address.
// Do not pass the backup trampoline returned by DobbyHook.
void* InlineHooker(void* target, void* replacement) {
    if (target == nullptr || replacement == nullptr) return nullptr;
    void* trampoline = nullptr;
    if (DobbyHook(target, replacement, &trampoline) != 0 || trampoline == nullptr) {
        return nullptr;
    }
    return trampoline;
}

bool InlineUnhooker(void* target) {
    if (target == nullptr) return false;
    return DobbyDestroy(target) == 0;
}
}

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK || env == nullptr) return JNI_ERR;
    g_art_handle = xdl_open("libart.so", XDL_DEFAULT);
    if (g_art_handle == nullptr) return JNI_ERR;

    lsplant::InitInfo info{
        .inline_hooker = InlineHooker,
        .inline_unhooker = InlineUnhooker,
        .art_symbol_resolver = [](auto symbol) {
            return xdl_sym(g_art_handle, symbol.data(), nullptr) ?: xdl_dsym(g_art_handle, symbol.data(), nullptr);
        },
        .art_symbol_prefix_resolver = [](auto prefix) {
            return xdl_sym(g_art_handle, prefix.data(), nullptr) ?: xdl_dsym_prefix(g_art_handle, prefix.data(), nullptr);
        },
    };
    g_initialized.store(lsplant::Init(env, info), std::memory_order_release);
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_apkworkbench_runtime_systemapi_LsPlantArtHookBackend_nativeIsInitialized(JNIEnv*, jobject) {
    return g_initialized.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jobject JNICALL
Java_dev_apkworkbench_runtime_systemapi_LsPlantArtHookBackend_nativeHook(
    JNIEnv* env, jobject, jobject target, jobject hooker, jobject callback) {
    if (!g_initialized.load(std::memory_order_acquire) || !target || !hooker || !callback) return nullptr;
    return lsplant::Hook(env, target, hooker, callback);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_dev_apkworkbench_runtime_systemapi_LsPlantArtHookBackend_nativeUnhook(
    JNIEnv* env, jobject, jobject target) {
    if (!g_initialized.load(std::memory_order_acquire) || !target) return JNI_FALSE;
    return lsplant::UnHook(env, target) ? JNI_TRUE : JNI_FALSE;
}
