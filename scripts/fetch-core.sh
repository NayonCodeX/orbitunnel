#!/usr/bin/env bash
# Fetches native cores (not committed): Xray libv2ray.aar + builds hev-socks5-tunnel JNI lib.
# BUILD_HEV: 1 = must build hev (fail if no NDK), 0 = skip hev, unset = build if NDK found.
set -euo pipefail
XRAY_TAG="v26.12.22"
HEV_VER="2.21.0"
ABIS="armeabi-v7a arm64-v8a x86 x86_64"

mkdir -p app/libs
if [ ! -s app/libs/libv2ray.aar ]; then
  curl -fL --retry 3 --connect-timeout 30 -o app/libs/libv2ray.aar \
    "https://github.com/2dust/AndroidLibXrayLite/releases/download/${XRAY_TAG}/libv2ray.aar"
fi
ls -lh app/libs/libv2ray.aar

if [ "${BUILD_HEV:-}" = "0" ]; then
  echo "BUILD_HEV=0: skipping hev TUN lib (compile-only job)"
  exit 0
fi

# Already built?
if [ -f app/src/main/jniLibs/arm64-v8a/libhev-socks5-tunnel.so ]; then
  find app/src/main/jniLibs -name "*.so" -exec ls -lh {} \;
  exit 0
fi

# Locate ndk-build without ls-glob/pipefail traps.
# ANDROID_NDK_HOME may point at the version dir itself (.../ndk/26.3.x)
# or at a parent containing version dirs.
find_ndk_build() {
  local cand
  if [ -n "${ANDROID_NDK_HOME:-}" ]; then
    [ -x "$ANDROID_NDK_HOME/ndk-build" ] && { echo "$ANDROID_NDK_HOME/ndk-build"; return 0; }
    for cand in "$ANDROID_NDK_HOME"/*/ndk-build; do
      [ -x "$cand" ] && echo "$cand"
    done | sort -V | tail -1
    return 0
  fi
  local sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  if [ -n "$sdk" ]; then
    for cand in "$sdk"/ndk/*/ndk-build; do
      [ -x "$cand" ] && echo "$cand"
    done | sort -V | tail -1
  fi
}
NDK_BUILD="$(find_ndk_build || true)"

if [ -z "$NDK_BUILD" ] || [ ! -x "$NDK_BUILD" ]; then
  if [ "${BUILD_HEV:-}" = "1" ]; then
    echo "ERROR: BUILD_HEV=1 but no ndk-build found (ANDROID_NDK_HOME=${ANDROID_NDK_HOME:-unset} ANDROID_HOME=${ANDROID_HOME:-unset})" >&2
    exit 1
  fi
  echo "WARN: NDK not found, hev TUN lib not built (compile-only job)"
  exit 0
fi
echo "Using ndk-build: $NDK_BUILD"

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
curl -fL --retry 3 --connect-timeout 30 -o "$tmp/hev.tar.xz" \
  "https://github.com/heiher/hev-socks5-tunnel/releases/download/${HEV_VER}/hev-socks5-tunnel-${HEV_VER}.tar.xz"
tar -xf "$tmp/hev.tar.xz" -C "$tmp"
# ndk-build expects the project as <project>/jni/Android.mk and writes
# <project>/libs/<abi>/*.so. Running it inside the extracted source root
# fails with "Could not find application project directory" (exit 2),
# so place the source under a jni/ directory first (upstream README layout).
mkdir -p "$tmp/project"
mv "$tmp/hev-socks5-tunnel-${HEV_VER}" "$tmp/project/jni"
[ -f "$tmp/project/jni/Android.mk" ] || { echo "ERROR: jni/Android.mk missing after extract" >&2; exit 1; }
(cd "$tmp/project" && "$NDK_BUILD" -j"$(nproc)" APP_ABI="$ABIS")
for abi in $ABIS; do
  src="$tmp/project/libs/$abi/libhev-socks5-tunnel.so"
  [ -f "$src" ] || { echo "ERROR: built lib missing: $src" >&2; exit 1; }
  mkdir -p "app/src/main/jniLibs/$abi"
  cp "$src" "app/src/main/jniLibs/$abi/"
done
find app/src/main/jniLibs -name "*.so" -exec ls -lh {} \;
