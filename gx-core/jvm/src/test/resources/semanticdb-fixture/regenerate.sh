#!/usr/bin/env bash
# Compile the fixture sources with -Xsemanticdb, and replace meta/ with the output.
# Requires scala-cli. The Scala version is the one of the build, so the fixture
# has the output of the compiler that the extractor meets in this repository.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SCALA_VERSION="${SCALA_VERSION:-3.7.1}"
OUT="$(mktemp -d)"
STAGE="${HERE}/meta.new"
trap 'rm -rf "${OUT}" "${STAGE}"' EXIT

# Compile a copy: scala-cli writes .bsp/ and .scala-build/ next to its inputs,
# and sbt copies each file of the test resources to the classpath.
cp -R "${HERE}/src" "${OUT}/src"
scala-cli compile "${OUT}/src" --scala "${SCALA_VERSION}" --server=false \
  -O -Xsemanticdb -O -sourceroot -O "${OUT}/src" -O -semanticdb-target -O "${OUT}" \
  -d "${OUT}/classes"

# Check the output before meta/ changes. A compile that writes no SemanticDB
# file must not make the fixture empty.
NEW="${OUT}/META-INF/semanticdb"
if [[ ! -d "${NEW}" ]] || [[ -z "$(find "${NEW}" -name '*.semanticdb' -type f -print -quit)" ]]; then
  echo "regenerate.sh: the compiler wrote no .semanticdb file in ${NEW}." >&2
  echo "regenerate.sh: meta/ did not change. Read the output of scala-cli above." >&2
  exit 1
fi

# Copy the output next to meta/ first. Then replace meta/ with one move.
rm -rf "${STAGE}"
mkdir -p "${STAGE}"
cp -R "${OUT}/META-INF" "${STAGE}/"
rm -rf "${HERE}/meta"
mv "${STAGE}" "${HERE}/meta"
find "${HERE}/meta" -name '*.semanticdb' | sed "s|${HERE}/||" | sort
