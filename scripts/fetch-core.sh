#!/usr/bin/env bash
# Fetches native cores (not committed): Xray libv2ray.aar + builds hev-socks5-tunnel JNI lib.
set -euo pipefail
XRAY_TAG="v26.12.22"
HEV_VER="2.21.0"
mkdir -p app/libs
if [ ! -f app/libs/libv2ray.aar ]; then
  curl -fL -o app/libs/libv2ray.aar \
    "https://github.com/2dust/AndroidLibXrayLite/releases/download/${XRAY_TAG}/libv2ray.aar"
fi
ls -lh app/libs/libv2ray.aar
# hev-socks5-tunnel (TUN -> SOCKS5), built with NDK when available
if [ -n "${ANDROID_NDK_HOME:-}" ] || ls "${ANDROID_HOME:-/nonexistent}"/ndk/*/ndk-build >/dev/null 2>&1; then
  NDK_BUILD="$(ls "${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk}"/*/ndk-build 2>/dev/null | sort -V | tail -1 || true)"
  [ -z "$NDK_BUILD" ] && NDK_BUILD="$ANDROID_NDK_HOME/ndk-build"
  if [ ! -f app/src/main/jniLibs/arm64-v8a/libhev-socks5-tunnel.so ]; then
    tmp="$(mktemp -d)"
    curl -fL -o "$tmp/hev.tar.xz" \
      "https://github.com/heiher/hev-socks5-tunnel/releases/download/${HEV_VER}/hev-socks5-tunnel-${HEV_VER}.tar.xz"
    tar -xf "$tmp/hev.tar.xz" -C "$tmp"
    (cd "$tmp/hev-socks5-tunnel-${HEV_VER}" && "$NDK_BUILD" -j"$(nproc)" APP_ABI="armeabi-v7a arm64-v8a x86 x86_64")
    for abi in armeabi-v7a arm64-v8a x86 x86_64; do
      mkdir -p "app/src/main/jniLibs/$abi"
      cp "$tmp/hev-socks5-tunnel-${HEV_VER}/libs/$abi/libhev-socks5-tunnel.so" "app/src/main/jniLibs/$abi/"
    done
    rm -rf "$tmp"
  fi
  find app/src/main/jniLibs -name "*.so" -exec ls -lh {} \;
else
  echo "WARN: NDK not found, hev TUN lib not built (compile-only job)"
fi
