#!/bin/sh
# The recogniser's model files, where a build's tests or a developer need them: a language group's and the voice
# detector's, each downloaded from the library's own repository at the commit this program pins, held to the size and
# SHA-256 the table beside this program gives it (models.tsv, written by scripts/sync-tinyasr.sh) as it is published —
# packed —, unpacked, and held to the table again as the library reads it. None of them is in this repository: a
# language group is some thirty megabytes.
#
#   speech/scripts/fetch-models.sh DIR [FILE…]     # FILE: a name of the table; en-ru-uk.tzf and silero_vad.onnx where none
#
# A file DIR holds whole already is not downloaded again.
set -eu
dir=${1:?usage: fetch-models.sh DIR [FILE…]}
shift
[ "$#" -gt 0 ] || set -- en-ru-uk.tzf silero_vad.onnx
here=$(cd "$(dirname "$0")/.." && pwd)
table="$here/models.tsv"
pin=$(sed -n 's/^# commit //p' "$table")
[ -n "$pin" ] || { echo "fetch-models: $table names no commit" >&2; exit 1; }
sum() { if command -v sha256sum > /dev/null; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d ' ' -f 1; }
is() { [ -f "$1" ] && [ "$(wc -c < "$1" | tr -d ' ')" = "$2" ] && [ "$(sum "$1")" = "$3" ]; }
mkdir -p "$dir"
work=$(mktemp -d "$dir/.fetch.XXXXXX")
trap 'rm -rf -- "$work"' EXIT
tab=$(printf '\t')
for file in "$@"; do
    row=$(grep -v '^#' "$table" | awk -F "$tab" -v file="$file" '$1 == file')
    [ -n "$row" ] || { echo "fetch-models: the table names no $file" >&2; exit 2; }
    IFS="$tab" read -r _ bytes sha packed_bytes packed_sha <<ROW
$row
ROW
    if is "$dir/$file" "$bytes" "$sha"; then
        echo "fetch-models: $file is there"
        continue
    fi
    echo "fetch-models: downloading $file, $packed_bytes bytes" >&2
    curl -fsSL --proto '=https' --retry 3 -o "$work/$file.gz" "https://raw.githubusercontent.com/dkaraush/tinyasr/$pin/models/$file.gz"
    is "$work/$file.gz" "$packed_bytes" "$packed_sha" || { echo "fetch-models: $file.gz is not the pinned commit's" >&2; exit 1; }
    gzip -dc "$work/$file.gz" > "$work/$file"
    is "$work/$file" "$bytes" "$sha" || { echo "fetch-models: $file does not unpack to what the table says" >&2; exit 1; }
    mv "$work/$file" "$dir/$file"
    rm -f "$work/$file.gz"
    echo "fetch-models: $file, $bytes bytes"
done
