#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p .build
cd .build
if [ ! -d openssl ]; then
  git clone --depth 1 --branch openssl-3.5.10 https://github.com/openssl/openssl.git openssl
fi
test "$(git -C openssl rev-parse HEAD)" = 938b2b47eb2a7c2d12fd0f23aa14b560249883ca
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
