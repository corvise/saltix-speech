#!/bin/sh
# The recogniser's library as this program carries it: the source of dkaraush/tinyasr at one pinned commit — its
# Rust sources, its C header, its manifest, its licence and its README — copied into speech/vendor/tinyasr/ with the
# commit it came from and each file's SHA-256 (SOURCE). Never its models: they are tens of megabytes a language
# group and are fetched where they are used — but what each of them is, is written beside the copy (models.tsv: a
# model's file as the repository publishes it, packed, and as the library reads it, with the size and SHA-256 of
# each), so that whoever fetches one holds it to the commit this program pins. And one file that is not the
# repository's: `Cargo.lock`, which it tracks none of — cargo's own for that manifest, made here, so that a build is
# `--locked` to what was synced and writes nothing into the copy.
#
#   speech/scripts/sync-tinyasr.sh CLONE      # CLONE: a clone of github.com/dkaraush/tinyasr, checked out at the pin
#   speech/scripts/sync-tinyasr.sh --check    # the copy is what SOURCE says, byte for byte: nothing edited by hand
#
# A newer library is one change: the pin below, a sync from a clone at it, and what its interface changed here.
set -eu
pin=074a32767c4e9a1088355399156372b38ee09354
here=$(cd "$(dirname "$0")/.." && pwd)
vendor="$here/vendor/tinyasr"
refuse() { echo "sync-tinyasr: $1" >&2; exit 1; }
sum() { shasum -a 256 | cut -d ' ' -f 1; }
sums() { (cd "$1" && find . -type f ! -name SOURCE | LC_ALL=C sort | while read -r f; do printf '%s  %s\n' "$(sum < "$f")" "${f#./}"; done); }

if [ "${1:-}" = --check ]; then
    [ -f "$vendor/SOURCE" ] || refuse "no $vendor/SOURCE"
    [ "$(sed -n 's/^commit //p' "$vendor/SOURCE")" = "$pin" ] || refuse "SOURCE is not of the pinned commit $pin"
    want=$(sed -n '/^files$/,$p' "$vendor/SOURCE" | sed 1d)
    [ "$(sums "$vendor")" = "$want" ] || refuse "speech/vendor/tinyasr is not what its SOURCE says: sync it, do not edit it"
    [ "$(sed -n 's/^# commit //p' "$here/models.tsv" 2>/dev/null)" = "$pin" ] || refuse "speech/models.tsv is not of the pinned commit $pin"
    echo "sync-tinyasr: the copy is the pinned commit's, $(printf '%s\n' "$want" | wc -l | tr -d ' ') files"
    exit 0
fi

clone=${1:?usage: sync-tinyasr.sh CLONE | --check}
[ "$(git -C "$clone" rev-parse HEAD 2>/dev/null)" = "$pin" ] || refuse "$clone is not a clone of tinyasr at $pin"
[ -z "$(git -C "$clone" status --porcelain -- src include models Cargo.toml LICENSE README.md)" ] || refuse "$clone holds changes of its own"
next="$vendor.next"
rm -rf "$next"
trap 'rm -rf "$next" "$here/models.tsv.next"' EXIT
mkdir -p "$next/include"
cp -R "$clone/src" "$next/src"
cp "$clone/include/tinyasr.h" "$next/include/tinyasr.h"
cp "$clone/Cargo.toml" "$clone/LICENSE" "$clone/README.md" "$next/"
cargo generate-lockfile --manifest-path "$next/Cargo.toml"
{
    echo "The library of dkaraush/tinyasr (GPL-3.0-or-later), copied by speech/scripts/sync-tinyasr.sh. Not edited here."
    echo "Cargo.lock is cargo's own for the manifest, made by the sync: the repository tracks none."
    echo "from https://github.com/dkaraush/tinyasr"
    echo "commit $pin"
    echo "files"
    sums "$next"
} > "$next/SOURCE"
# The models the repository publishes at that commit: the recognisers' and the voice detector's. Not `tinylid`, the
# language detector's, which this program does not use.
{
    echo "# The model files of dkaraush/tinyasr (GPL-3.0-or-later), by speech/scripts/sync-tinyasr.sh: each as the library"
    echo "# reads it and as the repository publishes it, packed with gzip, at models/<file>.gz of"
    echo "# commit $pin"
    printf '# file\tbytes\tsha256\tpacked bytes\tpacked sha256\n'
    for packed in "$clone"/models/*.tzf.gz "$clone"/models/silero_vad.onnx.gz; do
        printf '%s\t%s\t%s\t%s\t%s\n' "$(basename "$packed" .gz)" "$(gzip -dc "$packed" | wc -c | tr -d ' ')" "$(gzip -dc "$packed" | sum)" \
            "$(wc -c < "$packed" | tr -d ' ')" "$(sum < "$packed")"
    done
} > "$here/models.tsv.next"
mv "$here/models.tsv.next" "$here/models.tsv"
rm -rf "$vendor"
mv "$next" "$vendor"
echo "sync-tinyasr: $(sed -n '/^files$/,$p' "$vendor/SOURCE" | sed 1d | wc -l | tr -d ' ') files of $pin"
