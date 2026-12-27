#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}}"
ndk="${ANDROID_NDK_HOME:-$sdk/ndk/27.1.12297006}"
cmake="${CMAKE_BIN:-$sdk/cmake/4.1.2/bin/cmake}"
ninja="${NINJA_BIN:-$sdk/cmake/4.1.2/bin/ninja}"
revision=fe1886e0d4a32b2570d7546c27cf47fb2b58973a
# OpenSSL 和 OpenH264 的 Makefile 无法处理带空格的绝对路径。
work="$PWD/.third-party"
if [[ "$work" == *" "* ]]; then
  work=$(mktemp -d /tmp/sremote-native.XXXXXXXX)
  trap 'rm -rf -- "$work"' EXIT
fi
source="$work/FreeRDP"
if [[ ! -d "$source/.git" ]]; then
  mkdir -p "$work"
  git clone --depth 1 --branch 3.34.1 "${SREMOTE_FREERDP_URL:-https://github.com/FreeRDP/FreeRDP.git}" "$source"
fi
[[ "$(git -C "$source" rev-parse HEAD)" == "$revision" ]] || { echo "Unexpected FreeRDP revision" >&2; exit 1; }
# 复用构建目录时跳过已应用的补丁。
for patch_file in "$PWD/scripts/audin-dictation.patch" "$PWD/scripts/remote-scale.patch" "$PWD/scripts/session-media.patch"; do
  if ! git -C "$source" apply --reverse --check "$patch_file" 2>/dev/null; then
    git -C "$source" apply "$patch_file"
  fi
done
# 固定 OpenSSL 版本，构建前校验源码压缩包。
openssl_version=openssl-4.0.4
openssl_sha256=88224ea8adb1e1802465e2c9095decc7ab8b44b55b9bcf734745bfc2acfa4cd2
deps_versions="$source/cmake/DepVersions.cmake"
# 交叉编译时排除本机库，并让子项目也使用 16 KB 页面对齐。
export PKG_CONFIG_LIBDIR=/dev/null
unset PKG_CONFIG_PATH
sed -i.bak 's/-DANDROID_STL:STRING=c++_shared$/-DANDROID_STL:STRING=c++_shared -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON/' "$source/client/Android/cmake/ExternalDeps.cmake"
sed -i.bak 's/LDFLAGS=-static-libstdc++ OS=android/"LDFLAGS=-static-libstdc++ -Wl,-z,max-page-size=16384" OS=android/' "$source/client/Android/cmake/ExternalOpenH264.cmake"
# 限制第三方库并发编译数，避免耗尽内存。
export MAKEFLAGS="${MAKEFLAGS:--j${NATIVE_JOBS:-4}}"
sed -i.bak 's/ -j libraries/ libraries/g;s/ -j install/ install/g' "$source/client/Android/cmake/ExternalOpenH264.cmake"
sed -i.bak 's/make -j SHLIB_EXT=/make SHLIB_EXT=/g' "$source/client/Android/cmake/ExternalOpenSSL.cmake"
sed -i.bak -E \
  -e "s|^set\(OPENSSL_VERSION .*|set(OPENSSL_VERSION \"$openssl_version\")|" \
  -e "s|^set\(OPENSSL_HASH .*|set(OPENSSL_HASH \"SHA256=$openssl_sha256\")|" \
  "$deps_versions"
grep -Fxq "set(OPENSSL_VERSION \"$openssl_version\")" "$deps_versions"
grep -Fxq "set(OPENSSL_HASH \"SHA256=$openssl_sha256\")" "$deps_versions"
if [[ -n "${SREMOTE_OPENSSL_ARCHIVE:-}" ]]; then
  printf '%s  %s\n' "$openssl_sha256" "$SREMOTE_OPENSSL_ARCHIVE" | shasum -a 256 -c
fi
for abi in "${@:-arm64-v8a}"; do
  case "$abi" in arm64-v8a|x86_64) ;; *) exit 2;; esac
  build="$work/build-$abi"
  if [[ -n "${SREMOTE_OPENSSL_ARCHIVE:-}" ]]; then
    mkdir -p "$build/openssl-prefix/src"
    cp "$SREMOTE_OPENSSL_ARCHIVE" "$build/openssl-prefix/src/$openssl_version.tar.gz"
  fi
  h264=ON; if [[ "$abi" == x86_64 ]] && ! command -v nasm >/dev/null; then h264=OFF; fi
  out="$PWD/native-libs/$abi"
  mkdir -p "$out"
  "$cmake" -S "$source/client/Android/Studio/freeRDPCore/src/main/cpp" -B "$build" -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$ninja" -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_shared \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_LIBRARY_OUTPUT_DIRECTORY="$out" \
    -DWITH_OPENSSL=ON -DWITH_OPENH264="$h264" -DWITH_OPUS=OFF -DWITH_CJSON=OFF \
    -DWITH_FFMPEG=OFF -DWITH_PNG=OFF -DWITH_WEBP=OFF -DWITH_JPEG=OFF
  "$cmake" --build "$build" --parallel "${NATIVE_JOBS:-4}"
  deps="$source/client/Android/Studio/freeRDPCore/src/main/jniLibs/$abi"
  find "$deps/lib" -maxdepth 1 -name '*.so' -exec cp -L {} "$out/" \;
  [[ -s "$out/libfreerdp-android.so" && -s "$out/libfreerdp3.so" && -s "$out/libwinpr3.so" ]]
  grep -aFq "OpenSSL ${openssl_version#openssl-} " "$out/libcrypto.so" ||
    { echo "Unexpected OpenSSL version in $abi output" >&2; exit 1; }
done
