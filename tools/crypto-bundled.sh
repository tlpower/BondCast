#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .build
cd .build
# BondCast release source bundle. Use in a fresh extraction.
archive=../openssl-3.5.10.tar.gz
if [ -d openssl ]; then
  test -f .bundled-openssl && grep -qx eaf810b6aa3eaf4bd1e61ecc5ccebe3df5fdfdb266b7809b5342cc5c43196f83 .bundled-openssl || exit 1
else
  printf '%s  %s\n' eaf810b6aa3eaf4bd1e61ecc5ccebe3df5fdfdb266b7809b5342cc5c43196f83 "$archive" | shasum -a 256 -c -
  tar -xzf "$archive"
  echo eaf810b6aa3eaf4bd1e61ecc5ccebe3df5fdfdb266b7809b5342cc5c43196f83 > .bundled-openssl
fi
export ANDROID_NDK_ROOT="${ANDROID_HOME:?}/ndk/28.2.13676358"
case "$(uname -s)" in Darwin) host=darwin;; Linux) host=linux;; esac
export PATH="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/$host-x86_64/bin:$PATH"
for abi in arm64-v8a armeabi-v7a; do
  case "$abi" in arm64-v8a) arch=arm64;; *) arch=arm;; esac
  # Separate from the old API 26 Makefiles and compiled objects.
  mkdir -p "android-21/$abi"
  (
    cd "android-21/$abi"
    if [ ! -e Makefile ]; then
      perl ../../openssl/Configure android-$arch -D__ANDROID_API__=21 no-shared no-tests no-apps no-docs no-engine no-module no-legacy no-dso -fPIC -Os
    fi
    make -j8 build_generated
    make -j8 libcrypto.a
  )
done
