#!/usr/bin/env bash
set -euo pipefail

android_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
ndk="${ANDROID_NDK_HOME:?Set ANDROID_NDK_HOME to the Android NDK directory}"
build_root="${CONCAT_WHISPER_BUILD_DIR:-$android_root/build/whisper-ndk}"
jobs="${CONCAT_WHISPER_JOBS:-2}"
rnnoise_source="${RNNOISE_SOURCE_DIR:-$android_root/app/src/main/cpp/rnnoise/xiph}"
abis=("$@")
if (( ${#abis[@]} == 0 )); then
    abis=(arm64-v8a x86_64)
fi

for abi in "${abis[@]}"; do
    case "$abi" in
        arm64-v8a|x86_64|armeabi-v7a) ;;
        *) printf 'Unsupported Android ABI: %s\n' "$abi" >&2; exit 1 ;;
    esac
    cmake -S "$android_root/app/src/main/cpp" -B "$build_root/$abi" -G Ninja \
        -DCMAKE_BUILD_TYPE=Release \
        -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
        -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DRNNOISE_SOURCE_DIR="$rnnoise_source"
    cmake --build "$build_root/$abi" --target concat_whisper concat_rnnoise --parallel "$jobs"
    install -D -m 644 "$build_root/$abi/libconcat_whisper.so" \
        "$android_root/app/src/main/jniLibs/$abi/libconcat_whisper.so"
    install -D -m 644 "$build_root/$abi/rnnoise/libconcat_rnnoise.so" \
        "$android_root/app/src/main/jniLibs/$abi/libconcat_rnnoise.so"
done
