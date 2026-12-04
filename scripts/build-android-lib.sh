#!/bin/bash
# The recogniser's library for Android: `libtinyasr.so` for each ABI asked, built from the source this program carries
# (vendor/tinyasr, the pinned commit's) with the NDK of ANDROID_NDK_HOME — its clang the linker —, for the API level
# the program runs from, linked for 16 KiB pages as Android 15 loads them, and written to OUT/<abi>/, where the
# program's build takes its native libraries from.
#
#   ANDROID_NDK_HOME=… speech/scripts/build-android-lib.sh OUT ABI…      # ABI: arm64-v8a, armeabi-v7a, x86_64
#
# The library exports the functions of its header, `tinyasr_*`, and nothing else; every segment of it is aligned for
# 16 KiB pages; and it names no path of the machine that built it (scripts/build-paths.sh): each is checked here on
# every build, by the NDK's own readers.
set -euo pipefail
usage="usage: build-android-lib.sh OUT ABI…"
out=${1:?$usage}
shift
[ "$#" -gt 0 ] || { echo "$usage" >&2; exit 2; }
ndk=${ANDROID_NDK_HOME:?build-android-lib: ANDROID_NDK_HOME names the NDK}
# The lowest Android the program runs on: 9, as the wallet it serves.
api=28
case "$(uname -s)" in
    Linux) host=linux-x86_64 ;;
    Darwin) host=darwin-x86_64 ;;
    *) echo "build-android-lib: no NDK toolchain for $(uname -s)" >&2; exit 1 ;;
esac
bin=$ndk/toolchains/llvm/prebuilt/$host/bin
[ -x "$bin/llvm-ar" ] || { echo "build-android-lib: no NDK toolchain at $bin" >&2; exit 1; }
cd "$(dirname "$0")/.."
sh scripts/sync-tinyasr.sh --check > /dev/null
# shellcheck source=speech/scripts/build-paths.sh
. scripts/build-paths.sh
paths_remapped "$PWD"
# Beside the source, never inside the copy of it.
target=${CARGO_TARGET_DIR:-$PWD/target}
mkdir -p "$out"
out=$(cd "$out" && pwd)
# The functions the header declares, sorted: what the library may export.
allowed=$(grep -oE '\btinyasr_[a-z_]+\(' vendor/tinyasr/include/tinyasr.h | tr -d '(' | sort -u | tr '\n' ' ')
for abi in "$@"; do
    case "$abi" in
        arm64-v8a) triple=aarch64-linux-android; clang=aarch64-linux-android$api-clang ;;
        # The library's kernels for 32-bit ARM are NEON's, with all thirty-two of its registers, and ask nothing of the
        # processor before they run: the target is the one that has NEON on. Every phone of this ABI that runs
        # Android 6 or later has it.
        armeabi-v7a) triple=thumbv7neon-linux-androideabi; clang=armv7a-linux-androideabi$api-clang ;;
        x86_64) triple=x86_64-linux-android; clang=x86_64-linux-android$api-clang ;;
        *) echo "build-android-lib: no ABI $abi: arm64-v8a, armeabi-v7a, x86_64" >&2; exit 2 ;;
    esac
    rustup target add "$triple" > /dev/null 2>&1 || true
    upper=$(printf '%s' "$triple" | tr 'a-z-' 'A-Z_')
    under=$(printf '%s' "$triple" | tr '-' '_')
    env "CARGO_TARGET_${upper}_LINKER=$bin/$clang" "CC_$under=$bin/$clang" "AR_$under=$bin/llvm-ar" "CARGO_TARGET_DIR=$target" \
        cargo rustc --manifest-path vendor/tinyasr/Cargo.toml --locked --release --features c-api --crate-type cdylib --target "$triple" \
        -- -C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,-soname,libtinyasr.so
    built=$target/$triple/release/libtinyasr.so
    exports=$("$bin/llvm-nm" --dynamic --defined-only --format=just-symbols "$built" | sort | tr '\n' ' ')
    if [ "$exports" != "$allowed" ]; then
        echo "build-android-lib: $abi exports '$exports', not '$allowed'" >&2
        exit 1
    fi
    if "$bin/llvm-readelf" --program-headers --wide "$built" | awk '$1 == "LOAD" && $NF != "0x4000" { bad = 1 } END { exit !bad }'; then
        echo "build-android-lib: $abi is not aligned for 16 KiB pages" >&2
        exit 1
    fi
    paths_absent "$built" "$PWD"
    mkdir -p "$out/$abi"
    install -m 0644 "$built" "$out/$abi/libtinyasr.so"
    echo "build-android-lib: $abi, $(wc -c < "$out/$abi/libtinyasr.so" | tr -d ' ') bytes"
done
