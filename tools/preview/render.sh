#!/bin/bash
# Renders screenshots from the app's real drawing code on a desktop JVM. Needs kotlinc and a JDK.
# Usage: tools/preview/render.sh [output-dir]
set -e
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
OUT="${1:-$ROOT/docs/screens}"
KOTLINC="${KOTLINC:-kotlinc}"
BUILD="$(mktemp -d)"
SRC="$ROOT/app/src/main/kotlin/io/github/sytaylor/monocal"

javac -d "$BUILD" "$HERE"/shim/android/graphics/*.java
"$KOTLINC" -no-reflect -jvm-target 17 -cp "$BUILD" -d "$BUILD" "$SRC"/core/*.kt "$SRC"/render/*.kt "$HERE/Preview.kt"
# The standard library sits beside the compiler: in lib/ for a plain install, libexec/lib/ under Homebrew.
KROOT="$(dirname "$(dirname "$(readlink -f "$(command -v "$KOTLINC")")")")"
STDLIB=""
for c in "$KROOT/lib/kotlin-stdlib.jar" "$KROOT/libexec/lib/kotlin-stdlib.jar"; do [ -f "$c" ] && STDLIB="$c"; done
[ -n "$STDLIB" ] || { echo "cannot find kotlin-stdlib.jar near $KROOT" >&2; exit 1; }
mkdir -p "$OUT" && cd "$OUT"
java -Djava.awt.headless=true -cp "$BUILD:$STDLIB" PreviewKt
rm -rf "$BUILD"
