# Saltix Speech

Speech recognised on the phone itself, for any program that asks: audio in, words out.

Saltix Speech is a small Android program with one service and nothing else — no screen, no icon, no account. A
program binds the service, hands it a language model's two files and the audio, and is told the words: as they are
said, for live audio, or piece by piece, for a recording. The text comes with its capitals and punctuation and each
word's time.

- **It asks Android for no permission.** It reaches no network and no storage, starts nothing and shows nothing; the
  only audio it hears is what a caller hands it, and the only model it reads is the one a caller opens for it. Android
  shows this in the program's page: *No permissions requested*.
- **It keeps nothing and logs nothing** of what it hears or tells.
- **It is a program of its own.** Whoever uses it speaks to it across Android's binder, by the five small interface
  files in `android/app/src/main/aidl/`, and links none of its code.

The recogniser is [tinyasr](https://github.com/dkaraush/tinyasr) by Danil Karaush — streaming Zipformer2 models with
punctuation, word times, voice detection and an end-of-turn head, in Rust with no dependencies — carried here as
source at one pinned commit (`vendor/tinyasr/`, `scripts/sync-tinyasr.sh`). Its models are not in this repository:
`models.tsv` names each as that commit publishes it, with its size and SHA-256, and a caller brings the file.

## The interface

`ISpeech` (version 1) → `open(model, vad)` → `ISpeechModel` → `live(languages, listener)` or
`read(audio, languages, listener)`; the listener is `ISpeechListener`.

- A **model** is a language group's file (`en-ru-uk.tzf`, `tr-az.tzf`, …, not compressed) with the voice detector's
  (`silero_vad.onnx`), each handed over as a file descriptor, read whole and closed. A caller holds one recogniser:
  opening another lets the one before go. Three are open at the most, each some fifty megabytes in memory.
- **Audio** is 16 kHz mono PCM, 16 bits little-endian. Live audio is pushed as it is recorded, a second at the most
  a call; a recording is a file descriptor, sixteen minutes at the most.
- **Words** come as pieces of the text: a piece carries the space before it where one belongs, so the pieces told,
  one after another, are the text as it is written. `said` — final words with their times, which never change;
  `saying` — live audio's words that are not final yet, in the place of those told so before; `language`, `paused`,
  `heard` (how far it is), and one last word: `done`, or `failed` with why — `behind` (live audio came faster than it
  is heard for longer than twenty seconds are kept), `idle` (live audio stopped coming for a minute), `audio`,
  `closed`, `engine`.
- A recogniser does one thing at a time, in the order asked, on a thread of its own kept to the processor's fast
  cores. After live audio that took more than half its own length to hear, the next is heard the library's sparing
  way.

The service is exported and asks no permission of a caller: what it does for one caller is hidden from every other,
and it holds nothing a caller could take. A caller that hands it private audio should check whose program it is
binding — its signing certificate — before it does.

## Build

JDK 17, the Android SDK (35), Rust (edition 2024: 1.85 or later) with the three Android targets, and an NDK:

```sh
ANDROID_NDK_HOME=<an NDK> ./android/gradlew -p android :app:assembleDebug     # or :app:assembleRelease
```

The build makes `libtinyasr.so` for `arm64-v8a`, `armeabi-v7a` and `x86_64` from the carried source
(`scripts/build-android-lib.sh`): each exports the library's own functions and nothing else, is aligned for 16 KiB
pages, and names no path of the machine that built it (`scripts/build-paths.sh`) — checked on every build. The
program binds the library by JNA's direct mapping and holds no native code of its own. A release is signed by the
key `SALTIX_KEYSTORE`, `SALTIX_KEYSTORE_PASSWORD` and `SALTIX_KEY_ALIAS` name, or `android/keystore.properties`;
without them the release APK is left unsigned.

A newer library is one change: the pin in `scripts/sync-tinyasr.sh`, a sync from a clone at it — which writes
`vendor/tinyasr/` and `models.tsv` anew —, and whatever its interface changed here. `scripts/sync-tinyasr.sh --check`
holds the copy to its record, byte for byte: the library's source is never edited here.

## Tests

```sh
scripts/fetch-models.sh <dir>                                      # en-ru-uk.tzf and silero_vad.onnx, some 40 MB
./android/gradlew -p android :app:testDebugUnitTest -Pspeech.models=<dir>
```

The tests run on the JVM against the library as this machine builds it, loaded as a phone loads it: the events and
the pieces of a text, the processor's cores, and — with the model files a run names — recognition itself over two
short recordings (`android/app/src/test/resources/fleurs/`, from Google's FLEURS, CC BY 4.0), live and read whole,
with every way a hearing ends. Without `-Pspeech.models` the tests of recognition are skipped and say so.

## A release

```sh
scripts/release-android.sh          # from a commit: a tree with changes is refused
```

One APK for the three ABIs, under the repository's `release/` (ignored by git), **signed by the key the app's own
releases are signed by**: the app speaks only to a recogniser signed as it is, so a build signed by any other key is
one no released app binds. The keystore's password is read from the macOS Keychain and stays in the process's
environment. Before the file leaves it is held to what the program says of itself — no permission, one service, the
two libraries for three ABIs (`scripts/check-apk.sh`), every binding of the library there — and to the release key's
certificate, the one the app's releases are held to.

Beside the APK it writes the release's **manifest**, `speech.json`, with its signature `speech.json.sig`: the
program's package, its version, the file by its size and SHA-256, the oldest Android it runs on — the form of the
app's own release's manifest, signed by the key every installed app holds (the update key, read from the Keychain
too). It is what a release server offers the program by: the app asks for it, fetches the file, holds it to the
manifest and hands it to Android's installer at its person's word (the repository's `docs/app/release.md`, *The
recogniser*).

Nothing is published by it. Publishing is `deploy/release/publish-speech.sh` of the app's repository — the models
with `--models`, each taken packed from the library's repository at the pinned commit and held to `models.tsv` —,
and **with every release this tree is published as its source**, at
[corvise/saltix-speech](https://github.com/corvise/saltix-speech) (`scripts/publish-speech-mirror.sh` of the app's
repository; `SOURCE` there names the commit): the licence owes it to whoever is handed the program.

## Licences

Saltix Speech is free software: you can redistribute it and/or modify it under the terms of the GNU General Public
License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later
version. It is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY; without even the implied
warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See `LICENSE`. Copyright (C) 2026 Corvise.

- **The interface** — the five files of `android/app/src/main/aidl/` — is under the MIT licence beside them, so that
  any program may speak to this one.
- **tinyasr** (`vendor/tinyasr/`) and **its model files** are Danil Karaush's, under the GNU General Public License,
  version 3 or later (`vendor/tinyasr/LICENSE`). The models were trained mainly on
  [YODAS v3](https://huggingface.co/datasets/espnet/yodas3) (ESPnet, CC BY 3.0); voice detection is
  [Silero VAD](https://github.com/snakers4/silero-vad) (MIT).
- **JNA** (`net.java.dev.jna`), which the program is built with, is under the Apache License 2.0 (or, at one's
  option, the LGPL 2.1 or later).
