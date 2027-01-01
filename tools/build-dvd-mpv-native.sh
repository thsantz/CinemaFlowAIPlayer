#!/usr/bin/env bash
set -euo pipefail

ROOT="$(git rev-parse --show-toplevel)"
WORK="${RUNNER_TEMP:-$ROOT/.work}/cinemaflow-mpv-native"
MPV_ANDROID_COMMIT="fdf74f6830c47dbaa8a22ac79726e8303f1db5af"
MPV_COMMIT="b0841e8c4d156b8403dc1876c4cbd9011eb583f3"
DAV1D_COMMIT="362bc1138228390a0a521ecf3af18b23c6afeb9e"
LIBASS_COMMIT="b2fe9d8770678a7b5271387d38c20657ebf3429a"
LIBPLACEBO_COMMIT="v7.387.0"
LIBMPV_ANDROID_COMMIT="d36e3ce544d43d109941bccb61ba1b132676baf2"
BASE_AAR_URL="https://raw.githubusercontent.com/Pek-Industries/PEK-TV/0e668c18cd4f52910aa232086e7c075a30fb5b4f/android/app/libs/libmpv-release.aar"
BASE_AAR_SHA1="5f7188cbbe87f0819e5087c8c935315734f8134c"
OUT="$ROOT/app/build/generated/dvd-mpv/libmpv-custom.aar"

rm -rf "$WORK"
mkdir -p "$WORK"
git clone --filter=blob:none https://github.com/mpv-android/mpv-android.git "$WORK/mpv-android"
git -C "$WORK/mpv-android" checkout --detach "$MPV_ANDROID_COMMIT"

MPV_ROOT="$WORK/mpv-android"
cd "$MPV_ROOT/buildscripts"

# GitLab's archive endpoint intermittently serves a non-gzip challenge/error
# page to CI. Use the matching immutable GitHub tag archive for Fontconfig.
python3 - <<'PY'
from pathlib import Path
p = Path("include/download-deps.sh")
s = p.read_text()
old = "https://gitlab.freedesktop.org/fontconfig/fontconfig/-/archive/${v_fontconfig}/fontconfig-${v_fontconfig}.tar.gz"
new = "https://github.com/fontconfig/fontconfig/archive/refs/tags/${v_fontconfig}.tar.gz"
if old not in s:
    raise SystemExit("Could not locate pinned Fontconfig archive URL")
p.write_text(s.replace(old, new, 1))
PY

IN_CI=1 ./download.sh

# Pin the native stack to the upstream mpv-android 2026-09 release set.
git -C deps/mpv fetch --depth=1 https://github.com/mpv-player/mpv.git "$MPV_COMMIT"
git -C deps/mpv checkout --detach "$MPV_COMMIT"

# Fail closed if the pinned MPV source has reverted to the removed-menu path.
MPV_DVDNAV_SOURCE="$MPV_ROOT/buildscripts/deps/mpv/stream/stream_dvdnav.c"
grep -q 'dvdnav_menu_call(priv->dvdnav, DVD_MENU_Root)' "$MPV_DVDNAV_SOURCE" || {
  echo "Pinned MPV source does not contain DVD root-menu navigation" >&2
  exit 1
}
if grep -Fq "DVD menu support has been removed" "$MPV_DVDNAV_SOURCE"; then
  echo "Pinned MPV source still contains the removed DVD-menu implementation" >&2
  exit 1
fi
git -C deps/dav1d fetch --depth=1 origin "$DAV1D_COMMIT"
git -C deps/dav1d checkout --detach "$DAV1D_COMMIT"
git -C deps/libass fetch --depth=1 origin "$LIBASS_COMMIT"
git -C deps/libass checkout --detach "$LIBASS_COMMIT"
git -C deps/libplacebo fetch --depth=1 origin "$LIBPLACEBO_COMMIT"
git -C deps/libplacebo checkout --detach "$LIBPLACEBO_COMMIT"
git -C deps/libplacebo submodule update --init --recursive

# Add VideoLAN's DVD navigation stack to the upstream cross-build.
fetch_tar() {
  local url="$1" dest="$2"
  mkdir -p "$dest"
  curl -fsSL --retry 3 "$url" | tar -xJ --strip-components=1 -C "$dest"
}
fetch_tar "https://download.videolan.org/videolan/libdvdcss/1.6.0/libdvdcss-1.6.0.tar.xz" deps/dvdcss
fetch_tar "https://download.videolan.org/videolan/libdvdread/7.1.1/libdvdread-7.1.1.tar.xz" deps/dvdread
fetch_tar "https://download.videolan.org/videolan/libdvdnav/7.0.0/libdvdnav-7.0.0.tar.xz" deps/dvdnav

python3 - <<'PY'
from pathlib import Path
p = Path("include/depinfo.sh")
s = p.read_text()
old = "dep_mpv=(ffmpeg libass lua libplacebo curl)"
new = "dep_dvdcss=()\ndep_dvdread=(dvdcss)\ndep_dvdnav=(dvdread)\ndep_mpv=(ffmpeg libass lua libplacebo curl dvdnav)"
if old not in s:
    raise SystemExit("Could not patch mpv dependency graph")
p.write_text(s.replace(old, new, 1))

p = Path("scripts/ffmpeg.sh")
s = p.read_text()
needle = "\t--enable-muxer=mov,matroska,mpegts"
if needle not in s:
    raise SystemExit("Could not locate FFmpeg configure options")
s = s.replace(needle, needle, 1)
p.write_text(s)

p = Path("scripts/mpv.sh")
s = p.read_text()
needle = "\t-Dlibmpv=true -Dcplayer=false \\"
if needle not in s:
    raise SystemExit("Could not locate mpv Meson options")
s = s.replace(needle, "\t-Dlibmpv=true -Dcplayer=false -Ddvdnav=enabled \\", 1)
p.write_text(s)

# mbedTLS is linked statically into libcurl, which is then linked into
# shared libmpv.so. Force PIC for the mbedTLS archive in this Android build.
p = Path("scripts/mbedtls.sh")
s = p.read_text()
needle = "make -j$cores no_test"
if needle not in s:
    raise SystemExit("Could not locate mbedTLS build command")
s = s.replace(needle, 'CFLAGS="${CFLAGS:+$CFLAGS }-fPIC" make -j$cores no_test', 1)
p.write_text(s)
PY

write_meson_builder() {
  local name="$1"
  cat > "scripts/$name.sh" <<'EOF'
#!/bin/bash -e
. ../../include/path.sh
# Ensure dependent Meson builds resolve the staged cross-compiled libraries
# and their normalized pkg-config metadata, rather than host/stale .pc files.
export PKG_CONFIG_PATH="$prefix_dir/usr/local/lib/pkgconfig${PKG_CONFIG_PATH:+:$PKG_CONFIG_PATH}"
if [ "$component" = "dvdnav" ]; then
  echo "=== dvdnav pkg-config resolution ==="
  pkg-config --variable=pcfiledir dvdread
  pkg-config --libs dvdread
  # Meson emits the absolute libdvdread.so path as an rpath argument in this
  # Android cross build. Supply libdvdread as an explicit linker input.
  export LDFLAGS="${LDFLAGS:+$LDFLAGS }-Wl,--no-as-needed -L$prefix_dir/usr/local/lib -ldvdread"
  echo "=== explicit dvdread linker flags ==="
  echo "$LDFLAGS"
fi
if [ "$component" = "dvdread" ]; then
  echo "=== dvdread pkg-config resolution ==="
  pkg-config --variable=pcfiledir libdvdcss
  pkg-config --libs libdvdcss
  # Meson 1.13 resolves libdvdcss but emits its absolute .so path as the
  # argument to -Wl,-rpath, so lld consumes the path as rpath instead of
  # linking it. Add an explicit linker input after Meson dependency args.
  export LDFLAGS="${LDFLAGS:+$LDFLAGS }-Wl,--no-as-needed -L$prefix_dir/usr/local/lib -ldvdcss"
  echo "=== explicit dvdcss linker flags ==="
  printf "%s\n" "$LDFLAGS"
fi
build=_build$ndk_suffix
if [ "$1" = "clean" ]; then rm -rf "$build"; exit 0; fi
if [ "$1" != "build" ]; then exit 255; fi
meson_args=(--default-library=shared --libdir=lib --prefix=/usr/local)
if [ "$component" = "dvdread" ]; then
  # Avoid Meson's broken direct-link handling for libdvdcss in this Android
  # cross build. libdvdread supports loading libdvdcss with dlopen(); the
  # library is still packaged beside libdvdread in the final AAR.
  meson_args+=(-Dlibdvdcss=disabled)
fi
meson setup "$build" --cross-file "$prefix_dir/crossfile.txt" "${meson_args[@]}"
# libdvdcss is intentionally disabled as a Meson dependency for dvdread;
# the explicit -L/-ldvdcss input is supplied through LDFLAGS above. Do not
# rewrite Meson's generated Ninja file: with the dependency disabled, the
# old absolute-path rpath fragment may not exist at all.
ninja -C "$build" -j"$cores"
DESTDIR="$prefix_dir" ninja -C "$build" install
if [ "$component" = "dvdcss" ]; then
  # libdvdcss' generated pkg-config metadata is being interpreted by Meson as
  # an rpath argument, so the .so path is consumed as the rpath value instead
  # of being passed to ld.lld as an input library. Normalize Libs to -L/-l.
  cat > "$prefix_dir/usr/local/lib/pkgconfig/libdvdcss.pc" <<'PC'
prefix=/usr/local
exec_prefix=${prefix}
libdir=${prefix}/lib
includedir=${prefix}/include

Name: libdvdcss
Description: VideoLAN DVD CSS access library
Version: 1.6.0
Libs: -L${libdir} -ldvdcss
Cflags: -I${includedir}
PC
  echo "=== normalized libdvdcss pkg-config flags ==="
  PKG_CONFIG_PATH="$prefix_dir/usr/local/lib/pkgconfig" pkg-config --libs libdvdcss
  PKG_CONFIG_PATH="$prefix_dir/usr/local/lib/pkgconfig" pkg-config --cflags libdvdcss
fi
if [ "$component" = "dvdcss" ]; then
  echo "=== libdvdcss exported dynamic symbols ==="
  llvm-nm -D --defined-only "$prefix_dir/usr/local/lib/libdvdcss.so" | sort || true
  echo "=== libdvdcss ELF dynamic section ==="
  llvm-readelf -d "$prefix_dir/usr/local/lib/libdvdcss.so" | grep -E "SONAME|SYMBOLIC|FLAGS" || true
fi
EOF
  sed -i "2i component='$name'" "scripts/$name.sh"
  chmod +x "scripts/$name.sh"
}
write_meson_builder "dvdcss"
write_meson_builder "dvdread"
write_meson_builder "dvdnav"

./buildall.sh --arch arm64 mpv

# Use the exact Meson output as the source of truth. The install prefix can
# contain stale versioned symlinks from dependency staging; never package a
# similarly named library without proving it is byte-identical to this build.
PREFIX="$MPV_ROOT/buildscripts/prefix/arm64/usr/local"
MPV_BUILD="$MPV_ROOT/buildscripts/deps/mpv/_build_arm64"
BUILT_LIBMPV="$MPV_BUILD/libmpv.so"
FFMPEG_CONFIG="$MPV_ROOT/buildscripts/deps/ffmpeg/_build_arm64/config_components.h"
MPV_LOG="$MPV_BUILD/meson-logs/meson-log.txt"
test -s "$BUILT_LIBMPV" || { echo "Fresh Meson libmpv output is missing" >&2; exit 1; }
grep -q "Run-time dependency dvdnav found: YES" "$MPV_LOG" || {
  echo "MPV was built without libdvdnav" >&2
  exit 1
}
test -f "$PREFIX/lib/libmpv.so"
strings "$BUILT_LIBMPV" | grep -Fq "mpv v0.42.0" || {
  echo "Installed libmpv is not MPV 0.42.0" >&2
  strings "$BUILT_LIBMPV" | grep -E "mpv v0\\.[0-9]+" | head -5 || true
  exit 1
}
if strings "$BUILT_LIBMPV" | grep -Fq "mpv v0.41.0"; then
  echo "Installed libmpv is stale MPV 0.41.0" >&2
  exit 1
fi
test -f "$PREFIX/lib/libdvdnav.so"
test -f "$PREFIX/lib/libdvdread.so"
test -f "$PREFIX/lib/libdvdcss.so"
test -f "$PREFIX/lib/libavfilter.so"

if strings "$BUILT_LIBMPV" | grep -Fq "DVD menu support has been removed"; then
  echo "Built libmpv still contains the disabled DVD-menu path; refusing to package it" >&2
  exit 1
fi
strings "$BUILT_LIBMPV" | grep -Fq "DVD ISO image detected" || {
  echo "Built libmpv is missing the expected DVD ISO stream handler" >&2
  exit 1
}

readelf -Ws "$BUILT_LIBMPV" | grep -Eq '[[:space:]]cmd_discnav([[:space:]]|$)' || {
  echo "MPV discnav command implementation is not linked into libmpv.so" >&2
  exit 1
}

# Rebuild the JNI bridge against this exact MPV/FFmpeg ABI instead of reusing
# an older bridge that may have stale FFmpeg SONAME dependencies.
LIBMPV_ANDROID="$WORK/libmpv-android"
git clone --filter=blob:none https://github.com/jarnedemeulemeester/libmpv-android.git "$LIBMPV_ANDROID"
git -C "$LIBMPV_ANDROID" checkout --detach "$LIBMPV_ANDROID_COMMIT"

# Instrument the JNI create boundary with a cache-persisted trace. Android's
# Java uncaught-exception handler cannot see SIGSEGV/abort/native process death.
JNI_MAIN="$LIBMPV_ANDROID/libmpv/src/main/cpp/main.cpp"
python3 - "$JNI_MAIN" <<'PY'
from pathlib import Path
import sys
p = Path(sys.argv[1])
s = p.read_text()
anchor = "static void prepare_environment(JNIEnv *env, MPVInstance* instance) {"
helper = r"""
// Persist native startup checkpoints before mpv's Java log observer exists.
static void mpv_startup_trace(JNIEnv *env, jobject appctx, const char *step) {
    if (!env || !appctx) return;
    jclass contextClass = env->GetObjectClass(appctx);
    if (!contextClass) return;
    jmethodID getCacheDir = env->GetMethodID(contextClass, "getCacheDir", "()Ljava/io/File;");
    if (!getCacheDir) { env->DeleteLocalRef(contextClass); return; }
    jobject cacheDir = env->CallObjectMethod(appctx, getCacheDir);
    env->DeleteLocalRef(contextClass);
    if (env->ExceptionCheck()) { env->ExceptionClear(); return; }
    if (!cacheDir) return;
    jclass fileClass = env->GetObjectClass(cacheDir);
    jmethodID getAbsolutePath = env->GetMethodID(fileClass, "getAbsolutePath", "()Ljava/lang/String;");
    jstring pathString = getAbsolutePath ? (jstring)env->CallObjectMethod(cacheDir, getAbsolutePath) : nullptr;
    env->DeleteLocalRef(fileClass);
    env->DeleteLocalRef(cacheDir);
    if (env->ExceptionCheck()) { env->ExceptionClear(); return; }
    if (!pathString) return;
    const char *directory = env->GetStringUTFChars(pathString, nullptr);
    if (directory) {
        char path[1024];
        snprintf(path, sizeof(path), "%s/cinemaflow-mpv-startup.log", directory);
        FILE *file = fopen(path, "a");
        if (file) {
            time_t now = time(nullptr);
            fprintf(file, "%lld [MPV_JNI] %s\n", (long long)now, step ? step : "unknown");
            fflush(file);
            fclose(file);
        }
        env->ReleaseStringUTFChars(pathString, directory);
    }
    env->DeleteLocalRef(pathString);
}

"""
if anchor not in s: raise SystemExit("prepare_environment anchor missing")
s = s.replace(anchor, helper + anchor, 1)
prepare_old = """static void prepare_environment(JNIEnv *env, MPVInstance* instance) {
    setlocale(LC_NUMERIC, "C");

    if (env->GetJavaVM(&instance->vm) == JNI_OK && instance->vm)
        av_jni_set_java_vm(instance->vm, nullptr);

    if (instance->appCtx)
        av_jni_set_android_app_ctx(instance->appCtx, nullptr);

    init_methods_cache(env);
}"""
prepare_new = """static bool prepare_environment(JNIEnv *env, MPVInstance* instance) {
    mpv_startup_trace(env, instance->appCtx, "prepare_environment_enter");
    setlocale(LC_NUMERIC, "C");
    mpv_startup_trace(env, instance->appCtx, "locale_set");

    jint vm_result = env->GetJavaVM(&instance->vm);
    mpv_startup_trace(env, instance->appCtx, vm_result == JNI_OK ? "get_java_vm_ok" : "get_java_vm_failed");
    if (vm_result == JNI_OK && instance->vm) {
        mpv_startup_trace(env, instance->appCtx, "av_jni_set_java_vm_begin");
        av_jni_set_java_vm(instance->vm, nullptr);
        mpv_startup_trace(env, instance->appCtx, "av_jni_set_java_vm_complete");
    }

    if (instance->appCtx) {
        mpv_startup_trace(env, instance->appCtx, "av_jni_set_android_app_ctx_begin");
        av_jni_set_android_app_ctx(instance->appCtx, nullptr);
        mpv_startup_trace(env, instance->appCtx, "av_jni_set_android_app_ctx_complete");
    }

    mpv_startup_trace(env, instance->appCtx, "init_methods_cache_begin");
    const bool cache_ok = init_methods_cache(env, instance->appCtx);
    mpv_startup_trace(env, instance->appCtx, cache_ok ? "init_methods_cache_complete" : "init_methods_cache_failed");
    return cache_ok;
}"""
if prepare_old not in s: raise SystemExit("prepare_environment body patch point missing")
s = s.replace(prepare_old, prepare_new, 1)
s = s.replace('''jni_func(jlong, nativeCreate, jobject thiz, jobject appctx) {
    auto instance = new MPVInstance();''','''jni_func(jlong, nativeCreate, jobject thiz, jobject appctx) {
    mpv_startup_trace(env, appctx, "nativeCreate_enter");
    auto instance = new MPVInstance();
    mpv_startup_trace(env, appctx, "instance_allocated");''',1)
s = s.replace('''    instance->appCtx = env->NewGlobalRef(appctx);
    prepare_environment(env, instance);

    instance->mpv = mpv_create();''','''    instance->appCtx = env->NewGlobalRef(appctx);
    mpv_startup_trace(env, appctx, "global_refs_created");
    if (!prepare_environment(env, instance)) {
        mpv_startup_trace(env, appctx, "nativeCreate_abort_jni_cache");
        if (instance->appCtx) env->DeleteGlobalRef(instance->appCtx);
        if (instance->javaObject) env->DeleteGlobalRef(instance->javaObject);
        delete instance;
        return 0;
    }
    mpv_startup_trace(env, appctx, "prepare_environment_complete");

    mpv_startup_trace(env, appctx, "mpv_create_begin");
    instance->mpv = mpv_create();
    mpv_startup_trace(env, appctx, instance->mpv ? "mpv_create_complete" : "mpv_create_returned_null");''',1)
s = s.replace('''    mpv_request_log_messages(instance->mpv, "v");
    return reinterpret_cast<jlong>(instance);''','''    mpv_startup_trace(env, appctx, "request_log_messages_begin");
    mpv_request_log_messages(instance->mpv, "v");
    mpv_startup_trace(env, appctx, "nativeCreate_return");
    return reinterpret_cast<jlong>(instance);''',1)
s = s.replace('''jni_func(void, nativeInit, jlong instance) {
    auto mpv_instance''','''jni_func(void, nativeInit, jlong instance) {
    mpv_startup_trace(env, nullptr, "nativeInit_enter");
    auto mpv_instance''',1)
p.write_text(s)
PY

# Instrument the actual JNI method cache: the previous trace stopped here.
JNI_UTILS="$LIBMPV_ANDROID/libmpv/src/main/cpp/jni_utils.cpp"
JNI_UTILS_H="$LIBMPV_ANDROID/libmpv/src/main/cpp/jni_utils.h"
python3 - "$JNI_MAIN" "$JNI_UTILS" "$JNI_UTILS_H" <<'PY'
from pathlib import Path
import sys
main, utils, header = map(Path, sys.argv[1:])
s = main.read_text().replace("static void mpv_startup_trace(JNIEnv *env, jobject appctx, const char *step)", "void mpv_startup_trace(JNIEnv *env, jobject appctx, const char *step)", 1)
s = s.replace("init_methods_cache(env);", "init_methods_cache(env, instance->appCtx);", 1)
main.write_text(s)

h = header.read_text()
h = h.replace("void init_methods_cache(JNIEnv *env);", "bool init_methods_cache(JNIEnv *env, jobject appctx);\nvoid mpv_startup_trace(JNIEnv *env, jobject appctx, const char *step);", 1)
header.write_text(h)

s = utils.read_text()
s = s.replace("void init_methods_cache(JNIEnv *env) {", """bool init_methods_cache(JNIEnv *env, jobject appctx) {\n    static bool cache_complete = false;
    mpv_startup_trace(env, appctx, "jni_cache_enter");""", 1)
s = s.replace("std::call_once(init_flag, [env]() {", "std::call_once(init_flag, [env, appctx]() {", 1)
s = s.replace("""        auto find_and_ref = [&](const char* name) -> jclass {
            jclass localClass = env->FindClass(name);
            auto globalRef = reinterpret_cast<jclass>(env->NewGlobalRef(localClass));
            env->DeleteLocalRef(localClass);
            return globalRef;
        };""", """        auto find_and_ref = [&](const char* name) -> jclass {
            mpv_startup_trace(env, appctx, name);
            jclass localClass = env->FindClass(name);
            if (env->ExceptionCheck() || !localClass) {
                if (env->ExceptionCheck()) env->ExceptionClear();
                mpv_startup_trace(env, appctx, "jni_find_class_failed");
                return nullptr;
            }
            auto globalRef = reinterpret_cast<jclass>(env->NewGlobalRef(localClass));
            env->DeleteLocalRef(localClass);
            if (env->ExceptionCheck() || !globalRef) {
                if (env->ExceptionCheck()) env->ExceptionClear();
                mpv_startup_trace(env, appctx, "jni_global_ref_failed");
                return nullptr;
            }
            return globalRef;
        };
        auto get_method = [&](jclass cls, const char* name, const char* signature) -> jmethodID {
            if (!cls || env->ExceptionCheck()) {
                mpv_startup_trace(env, appctx, "jni_method_lookup_skipped");
                return nullptr;
            }
            mpv_startup_trace(env, appctx, name);
            jmethodID method = env->GetMethodID(cls, name, signature);
            if (env->ExceptionCheck() || !method) {
                if (env->ExceptionCheck()) env->ExceptionClear();
                mpv_startup_trace(env, appctx, "jni_method_lookup_failed");
                return nullptr;
            }
            return method;
        };""", 1)
repls = {
'env->GetMethodID(java_Integer, "<init>", "(I)V")':'get_method(java_Integer, "<init>", "(I)V")',
'env->GetMethodID(java_Double, "<init>", "(D)V")':'get_method(java_Double, "<init>", "(D)V")',
'env->GetMethodID(java_Boolean, "<init>", "(Z)V")':'get_method(java_Boolean, "<init>", "(Z)V")',
'env->GetMethodID(mpv_MPVLib, "event", "(I)V")':'get_method(mpv_MPVLib, "event", "(I)V")',
'env->GetMethodID(mpv_MPVLib, "eventEndFile", "(II)V")':'get_method(mpv_MPVLib, "eventEndFile", "(II)V")',
'env->GetMethodID(mpv_MPVLib, "eventProperty", "(Ljava/lang/String;)V")':'get_method(mpv_MPVLib, "eventProperty", "(Ljava/lang/String;)V")',
'env->GetMethodID(mpv_MPVLib, "eventProperty", "(Ljava/lang/String;Z)V")':'get_method(mpv_MPVLib, "eventProperty", "(Ljava/lang/String;Z)V")',
'env->GetMethodID(mpv_MPVLib, "eventProperty", "(Ljava/lang/String;J)V")':'get_method(mpv_MPVLib, "eventProperty", "(Ljava/lang/String;J)V")',
'env->GetMethodID(mpv_MPVLib, "eventProperty", "(Ljava/lang/String;D)V")':'get_method(mpv_MPVLib, "eventProperty", "(Ljava/lang/String;D)V")',
'env->GetMethodID(mpv_MPVLib, "eventProperty", "(Ljava/lang/String;Ljava/lang/String;)V")':'get_method(mpv_MPVLib, "eventProperty", "(Ljava/lang/String;Ljava/lang/String;)V")',
'env->GetMethodID(mpv_MPVLib, "logMessage", "(Ljava/lang/String;ILjava/lang/String;)V")':'get_method(mpv_MPVLib, "logMessage", "(Ljava/lang/String;ILjava/lang/String;)V")',
}
for old, new in repls.items():
    if old not in s: raise SystemExit("Missing JNI lookup: " + old)
    s = s.replace(old, new, 1)
s = s.replace("""        mpv_MPVLib_logMessage_SiS = get_method(mpv_MPVLib, "logMessage", "(Ljava/lang/String;ILjava/lang/String;)V"); // logMessage(String, int, String)
    });""", """        mpv_MPVLib_logMessage_SiS = get_method(mpv_MPVLib, "logMessage", "(Ljava/lang/String;ILjava/lang/String;)V"); // logMessage(String, int, String)
        cache_complete = java_Integer && java_Integer_init && java_Double && java_Double_init &&
            java_Boolean && java_Boolean_init && mpv_MPVLib && mpv_MPVLib_event &&
            mpv_MPVLib_eventProperty_S && mpv_MPVLib_eventProperty_Sb &&
            mpv_MPVLib_eventProperty_Sl && mpv_MPVLib_eventProperty_Sd &&
            mpv_MPVLib_eventProperty_SS && mpv_MPVLib_logMessage_SiS;
        mpv_startup_trace(env, appctx, cache_complete ? "jni_cache_complete" : "jni_cache_incomplete");
    });
    return cache_complete;
""", 1)
utils.write_text(s)
 
# Some pinned base AARs expose the legacy MPVLib API without eventEndFile().
# Treat this callback as optional and fall back to event(int), avoiding a
# startup abort when the optional detailed callback is absent.
event_cpp = utils.parent / "event.cpp"
event_src = event_cpp.read_text()
old_event = 'env->CallVoidMethod(instance->javaObject, mpv_MPVLib_eventEndFile, end_file->reason, end_file->error);'
new_event = '''if (mpv_MPVLib_eventEndFile) {
        env->CallVoidMethod(instance->javaObject, mpv_MPVLib_eventEndFile, end_file->reason, end_file->error);
    } else {
        env->CallVoidMethod(instance->javaObject, mpv_MPVLib_event, MPV_EVENT_END_FILE);
    }'''
if old_event not in event_src:
    raise SystemExit("Could not locate optional end-file JNI callback")
event_cpp.write_text(event_src.replace(old_event, new_event, 1))
PY
mkdir -p "$LIBMPV_ANDROID/libmpv/src/main/jniLibs/arm64-v8a"
cp -f "$BUILT_LIBMPV" "$LIBMPV_ANDROID/libmpv/src/main/jniLibs/arm64-v8a/libmpv.so"
mkdir -p "$LIBMPV_ANDROID/buildscripts/prefix/arm64-v8a"
cp -a "$PREFIX/." "$LIBMPV_ANDROID/buildscripts/prefix/arm64-v8a/"
NDK="$MPV_ROOT/buildscripts/sdk/android-ndk-r30"
cmake -S "$LIBMPV_ANDROID/libmpv/src/main/cpp" -B "$WORK/player-build" \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=26 -DANDROID_STL=c++_shared \
  -DCMAKE_BUILD_TYPE=Release
cmake --build "$WORK/player-build" --target player --parallel "$(nproc)"
PLAYER_SO="$WORK/player-build/libplayer.so"
test -s "$PLAYER_SO" || { echo "JNI bridge build did not produce libplayer.so" >&2; exit 1; }

# Reuse only the proven Kotlin API/classes from the DVD-enabled AAR.
mkdir -p "$WORK/base" "$WORK/aar"
curl -fsSL --retry 3 "$BASE_AAR_URL" -o "$WORK/base/libmpv-release.aar"
python3 - "$WORK/base/libmpv-release.aar" "$BASE_AAR_SHA1" <<'PY'
import hashlib, pathlib, sys
data = pathlib.Path(sys.argv[1]).read_bytes()
actual = hashlib.sha1(b"blob " + str(len(data)).encode() + b"\0" + data).hexdigest()
if actual != sys.argv[2]:
    raise SystemExit(f"Base AAR Git blob SHA-1 mismatch: {actual}")
print(f"Base AAR Git blob SHA-1 verified: {actual}")
PY
unzip -q "$WORK/base/libmpv-release.aar" -d "$WORK/aar"
JNI="$WORK/aar/jni/arm64-v8a"
test -f "$JNI/libplayer.so" || { echo "Base AAR is missing libplayer.so" >&2; exit 1; }
# Remove all native payloads from the base AAR and copy dependencies from
# the staged prefix, but copy libmpv directly from the fresh Meson build.
find "$JNI" -maxdepth 1 -name '*.so' -delete
for so in "$PREFIX"/lib/*.so; do
  [ -e "$so" ] || [ -L "$so" ] || continue
  [ "$(basename "$so")" = "libmpv.so" ] && continue
  cp -fL "$so" "$JNI/$(basename "$so")"
done
cp -f "$BUILT_LIBMPV" "$JNI/libmpv.so"
cmp -s "$BUILT_LIBMPV" "$JNI/libmpv.so" || {
  echo "AAR libmpv is not byte-identical to the fresh Meson output" >&2
  exit 1
}
# Validate the actual AAR staging directory, not only the build prefix.
strings "$JNI/libmpv.so" | grep -Fq "mpv v0.42.0" || {
  echo "AAR staging contains the wrong libmpv version" >&2
  strings "$JNI/libmpv.so" | grep -E "mpv v0\\.[0-9]+" | head -5 || true
  exit 1
}
if strings "$JNI/libmpv.so" | grep -Fq "DVD menu support has been removed" ||
   strings "$JNI/libmpv.so" | grep -Fq "mpv v0.41.0"; then
  echo "AAR staging still contains a stale or disabled DVD-menu implementation" >&2
  exit 1
fi
cp "$PLAYER_SO" "$JNI/libplayer.so"
cp "$NDK/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/aarch64-linux-android/libc++_shared.so" "$JNI/"

# Android packages expose unversioned .so names; normalize ELF SONAMEs and
# every internal DT_NEEDED reference so no dependency expects a .so.N file.
for so in "$JNI"/*.so; do
  old_soname="$(patchelf --print-soname "$so" 2>/dev/null || true)"
  case "$old_soname" in
    *.so.*)
      new_soname="\${old_soname%%.so.*}.so"
      patchelf --set-soname "$new_soname" "$so"
      for consumer in "$JNI"/*.so; do
        patchelf --replace-needed "$old_soname" "$new_soname" "$consumer" 2>/dev/null || true
      done
      ;;
  esac
done

for lib in libmpv.so libavfilter.so libavcodec.so libavformat.so libavutil.so libswscale.so libswresample.so libdvdnav.so libdvdread.so libdvdcss.so libplayer.so libc++_shared.so; do
  test -s "$JNI/$lib" || { echo "AAR is missing $lib" >&2; exit 1; }
done

mkdir -p "$(dirname "$OUT")"
rm -f "$OUT"
(cd "$WORK/aar" && zip -qr "$OUT" .)
sha256sum "$OUT" | awk '{print $1}' > "$OUT.sha256"
unzip -t "$OUT" >/dev/null
echo "Built MPV 0.42.0 + DVD menu navigation (no optional picture filters)."
echo "AAR: $OUT"
echo "SHA256: $(cat "$OUT.sha256")"
