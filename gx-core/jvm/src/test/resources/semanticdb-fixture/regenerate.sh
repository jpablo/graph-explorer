#!/usr/bin/env bash
# Compile the fixture sources with -Xsemanticdb, and replace meta/ with the output.
# Requires scala-cli. The Scala version is the one of the build, so the fixture
# has the output of the compiler that the extractor meets in this repository.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SCALA_VERSION="${SCALA_VERSION:-3.7.1}"
OUT="$(mktemp -d)"
trap 'rm -rf "${OUT}"' EXIT

# Compile a copy: scala-cli writes .bsp/ and .scala-build/ next to its inputs,
# and sbt copies each file of the test resources to the classpath.
cp -R "${HERE}/src" "${OUT}/src"
scala-cli compile "${OUT}/src" --scala "${SCALA_VERSION}" --server=false \
  -O -Xsemanticdb -O -sourceroot -O "${OUT}/src" -O -semanticdb-target -O "${OUT}" \
  -d "${OUT}/classes"

rm -rf "${HERE}/meta"
mkdir -p "${HERE}/meta"
cp -R "${OUT}/META-INF" "${HERE}/meta/"
find "${HERE}/meta" -name '*.semanticdb' | sed "s|${HERE}/||" | sort
