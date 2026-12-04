#!/bin/sh
# A file people download names no path of the machine that built it (the project's decision of 2026-12-02). A compiler
# writes the places of a crate's sources into the code — a panic's `file:line`, a C library's `__FILE__` —, and a
# dependency's sources lie under the builder's home directory: the account's name of whoever built a release went
# out with it, in every copy of the client's WebAssembly module and of the app's native library.
#
# Sourced by the script that builds what is handed out — the recogniser's library (scripts/build-android-lib.sh);
# the chain's workspace holds the helper this one is a copy of (salarium/scripts/build-paths.sh), for its own builds:
#
#   . scripts/build-paths.sh
#   paths_remapped WORKSPACE     the compilers are told each root under a name of no machine: CARGO_ENCODED_RUSTFLAGS
#                                is exported with rustc's flags after whatever flags were given, and PATHS_CFLAGS
#                                is set to the C compiler's, for the caller's CFLAGS of its target
#   paths_absent FILE WORKSPACE  0 where FILE holds none of the roots; else which kind it holds, on stderr, and 1
#
# The roots, the widest first — rustc applies the last flag that matches —: the builder's home, the toolchain's own
# directory, cargo's, where the dependencies' sources are, and the workspace. A build made with them is the same on
# every machine in what it says of places, and `paths_absent` holds each build to it: a root the flags did not
# reach — a tool that wrote a path by another way — fails the build that would have shipped it.

# The roots as `kind<TAB>path<TAB>name`, the widest first.
paths_roots() {
    printf '%s\t%s\t%s\n' \
        "the builder's home directory" "$HOME" /builder \
        "the toolchain's directory" "$(rustc --print sysroot)" /rust \
        "cargo's directory" "${CARGO_HOME:-$HOME/.cargo}" /cargo \
        "the workspace" "$1" /speech
}

paths_remapped() {
    paths_separator=$(printf '\037')
    paths_flags=${CARGO_ENCODED_RUSTFLAGS:-}
    # Flags given the plain way are kept, as cargo reads them: split at spaces.
    if [ -z "$paths_flags" ] && [ -n "${RUSTFLAGS:-}" ]; then
        paths_flags=$(printf '%s' "$RUSTFLAGS" | tr -s ' ' "$paths_separator")
    fi
    PATHS_CFLAGS=
    paths_tab=$(printf '\t')
    while IFS="$paths_tab" read -r _ paths_from paths_to; do
        paths_flags="${paths_flags:+$paths_flags$paths_separator}--remap-path-prefix=$paths_from=$paths_to"
        PATHS_CFLAGS="$PATHS_CFLAGS -ffile-prefix-map=$paths_from=$paths_to"
    done <<EOF
$(paths_roots "$1")
EOF
    CARGO_ENCODED_RUSTFLAGS=$paths_flags
    export CARGO_ENCODED_RUSTFLAGS
    unset RUSTFLAGS
}

paths_absent() {
    paths_found=0
    paths_tab=$(printf '\t')
    while IFS="$paths_tab" read -r paths_kind paths_from _; do
        # The path itself is not said: a build's log is read by more people than its builder.
        if LC_ALL=C grep -a -q -F -e "$paths_from/" "$1"; then
            echo "build-paths: $(basename "$1") names a path under $paths_kind of the machine that built it" >&2
            paths_found=1
        fi
    done <<EOF
$(paths_roots "$2")
EOF
    return "$paths_found"
}
