#!/bin/sh
# Builds a signed release of Saltix Speech, the recogniser beside the app (speech/README.md, *A release*): one APK
# for the three ABIs, signed by the key the app's own releases are signed by — the app speaks only to a recogniser
# signed as it is (the app's speech/SpeechLink.kt) —, and held to what the program says of itself before it leaves;
# and the release's manifest, by which a release server offers it to the app (docs/app/release.md, *The recogniser*):
#   release/speech/saltix-speech-<version>.apk
#   release/speech/speech.json, speech.json.sig
# The keystore's password and the update key come from the macOS Keychain and stay in this process's environment;
# nothing secret is written to disk or printed.
#
# Nothing is published here: deploy/release/publish-speech.sh does that, and scripts/publish-speech-mirror.sh
# publishes the source of the same commit with it — the licence owes it to whoever is handed the program.
#
#   speech/scripts/release-android.sh
set -eu
here=$(cd "$(dirname "$0")/../.." && pwd)
keystore=${SALTIX_KEYSTORE_FILE:-$HOME/.saltix/release.p12}
out="$here/release/speech"

if [ -n "$(git -C "$here" status --porcelain)" ]; then
    echo "release: the working tree has changes; release from a commit" >&2
    exit 1
fi
[ -f "$keystore" ] || { echo "release: no keystore at $keystore" >&2; exit 1; }
# The library built is the pinned commit's, byte for byte.
"$here/speech/scripts/sync-tinyasr.sh" --check

gradle="$here/speech/android/app/build.gradle.kts"
version_name=$(sed -n 's/^ *versionName = "\(.*\)"$/\1/p' "$gradle")
version_code=$(sed -n 's/^ *versionCode = \([0-9]*\)$/\1/p' "$gradle")
package=$(sed -n 's/^ *applicationId = "\(.*\)"$/\1/p' "$gradle")
min_sdk=$(sed -n 's/^ *minSdk = \([0-9]*\)$/\1/p' "$gradle")
[ -n "$version_name" ] && [ -n "$version_code" ] && [ -n "$package" ] && [ -n "$min_sdk" ] || {
    echo "release: cannot read the version, the package or the oldest Android of $gradle" >&2
    exit 1
}

ANDROID_NDK_HOME=${ANDROID_NDK_HOME:-$("$here/scripts/android-ndk.sh")}
SALTIX_KEYSTORE_PASSWORD=$(security find-generic-password -s "saltix release-keystore" -w)
export ANDROID_NDK_HOME SALTIX_KEYSTORE="$keystore" SALTIX_KEYSTORE_PASSWORD SALTIX_KEY_ALIAS=saltix

echo "release: building Saltix Speech $version_name ($version_code)"
(cd "$here/speech/android" && ./gradlew -q --no-configuration-cache :app:assembleRelease)
unset SALTIX_KEYSTORE_PASSWORD
apk="$here/speech/android/app/build/outputs/apk/release/app-release.apk"
[ -f "$apk" ] || { echo "release: no signed APK at $apk" >&2; exit 1; }

# What it is, read from the file that leaves: no permission and one service, every binding of the library there.
"$here/speech/scripts/check-apk.sh" "$apk"
python3 "$here/scripts/check-native-methods.py" --program speech "$apk"

# Signed with the release key every installed copy of the app has (wallet/android/release-cert.sha256): a
# recogniser signed otherwise is one the app does not speak to.
sdk=${ANDROID_HOME:-$HOME/Library/Android/sdk}
apksigner=$(find "$sdk/build-tools" -name apksigner -type f | LC_ALL=C sort | tail -n 1)
[ -n "$apksigner" ] || { echo "release: no apksigner under $sdk/build-tools" >&2; exit 1; }
expected=$(tr -d ' \n' < "$here/wallet/android/release-cert.sha256")
# build-tools before 35 print "Signer #1 certificate SHA-256 digest:", later ones "V2 Signer: certificate SHA-256 digest:"
actual=$("$apksigner" verify --print-certs "$apk" |
    sed -n -E 's/^(Signer #1|V[0-9]+ Signer:) certificate SHA-256 digest: //p' | head -n 1)
if [ "$actual" != "$expected" ]; then
    echo "release: the APK is signed by $actual, not the release key $expected" >&2
    exit 1
fi

rm -rf "$out"
mkdir -p "$out"
name="saltix-speech-$version_name.apk"
cp "$apk" "$out/$name"
sha=$(shasum -a 256 "$out/$name" | cut -d ' ' -f 1)
size=$(wc -c < "$out/$name" | tr -d ' ')

# The release's manifest, as the app reads one (the app's update/UpdateManifest.kt: the form of its own release's):
# the recogniser's package, its version, the file by its size and SHA-256, the oldest Android it runs on, and where
# its files are. Signed by the update key every installed app holds: a phone is offered a recogniser only by a
# manifest that verifies, and holds the file to it before Android is asked to install it.
python3 - "$out/speech.json" <<PY
import json, sys
manifest = {
    "app": "$package",
    "versionCode": $version_code,
    "versionName": "$version_name",
    "apk": "$name",
    "sha256": "$sha",
    "size": $size,
    "minSdk": $min_sdk,
    "mirrors": ["https://download.saltix.io/android/"],
}
with open(sys.argv[1], "w", encoding="utf-8") as f:
    json.dump(manifest, f, ensure_ascii=False, indent=2)
    f.write("\n")
PY
SALTIX_UPDATE_KEY=$(security find-generic-password -s "saltix update-signing" -w)
export SALTIX_UPDATE_KEY
signer="cargo run -q --release --manifest-path $here/tools/update-signer/Cargo.toml --"
$signer sign "$out/speech.json" > "$out/speech.json.sig"
unset SALTIX_UPDATE_KEY
$signer verify "$out/speech.json" "$(cat "$out/speech.json.sig")" "$(tr -d ' \n' < "$here/wallet/android/update-key.pub")" > /dev/null

echo "release: $out/$name"
echo "release: $size bytes, SHA-256 $sha, version $version_name ($version_code), signed by the release key"
echo "release: $out/speech.json, signed by the update key"
echo "next: deploy/release/publish-speech.sh root@<server> --models, and its source: scripts/publish-speech-mirror.sh <clone> --push"
