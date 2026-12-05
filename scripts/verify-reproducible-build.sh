#!/usr/bin/env bash
# Reproducible-build verification (issue 34): build the project twice from a clean
# state with the same toolchain and require byte-identical JAR checksums.
#
# Usage:
#   scripts/verify-reproducible-build.sh
#
# Environment:
#   MVN  - Maven launcher to use (default: ./mvnw if present and executable, else mvn).
#
# The script exits non-zero and prints both checksums when the builds differ, so it
# can be used as a CI gate.
set -euo pipefail

cd "$(dirname "$0")/.."

if [ -z "${MVN:-}" ]; then
    if [ -x ./mvnw ]; then
        MVN=./mvnw
    else
        MVN=mvn
    fi
fi

build_once() {
    "$MVN" -B -q -DskipTests clean package
    sha256sum target/annotate4j-core-*.jar | awk '{print $1}'
}

echo "Building (first pass) with: $MVN"
first=$(build_once)
echo "first:  $first"

echo "Building (second pass) with: $MVN"
second=$(build_once)
echo "second: $second"

if [ "$first" != "$second" ]; then
    echo "ERROR: clean builds of the same commit produced different JAR checksums" >&2
    exit 1
fi

echo "OK: both clean builds produced the identical JAR checksum"
