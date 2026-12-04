#!/bin/sh
# A built APK of this program held to what the program says of itself (README.md): it asks Android for no
# permission and is one service and nothing else — no screen, no receiver, no provider —, and the native code it
# carries is the recogniser's library and JNA's own, for the three ABIs it is built for. Read from the APK itself, by
# the SDK's aapt2 (the newest of ANDROID_HOME's build tools): what a dependency's manifest merged in is seen here.
#
#   speech/scripts/check-apk.sh APK
set -eu
apk=${1:?usage: check-apk.sh APK}
[ -f "$apk" ] || { echo "check-apk: no $apk" >&2; exit 2; }
sdk=${ANDROID_HOME:?check-apk: ANDROID_HOME names the Android SDK}
aapt2=$(find "$sdk/build-tools" -name aapt2 -type f | LC_ALL=C sort | tail -n 1)
[ -n "$aapt2" ] || { echo "check-apk: no aapt2 under $sdk/build-tools" >&2; exit 2; }
failed=0
fail() { echo "check-apk: $1" >&2; failed=1; }

tree=$("$aapt2" dump xmltree --file AndroidManifest.xml "$apk")
# Every element of the manifest, with how often it stands there.
elements=$(printf '%s\n' "$tree" | sed -n 's/^ *E: \([^ ]*\).*/\1/p' | LC_ALL=C sort | uniq -c | awk '{ printf "%s=%s ", $2, $1 }')
want="action=1 application=1 intent-filter=1 manifest=1 service=1 uses-sdk=1 "
[ "$elements" = "$want" ] || fail "the manifest holds '$elements', not '$want': a permission, a component or a dependency's element came in"
printf '%s\n' "$tree" | grep -q 'android.permission\.' && fail "the manifest names a permission"
printf '%s\n' "$tree" | grep -q '="io.saltix.speech.SpeechService"' || fail "the service is not io.saltix.speech.SpeechService"

libraries=$(unzip -Z1 "$apk" | grep '^lib/' | LC_ALL=C sort | tr '\n' ' ')
want=
for abi in arm64-v8a armeabi-v7a x86_64; do want="${want}lib/$abi/libjnidispatch.so lib/$abi/libtinyasr.so "; done
[ "$libraries" = "$want" ] || fail "the native code is '$libraries', not '$want'"

[ "$failed" = 0 ] || exit 1
echo "check-apk: $(basename "$apk") asks for no permission, is one service, and carries the recogniser's library for three ABIs"
