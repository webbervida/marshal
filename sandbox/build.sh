#!/bin/sh
# Build the sandbox image from the current seeded scaffold. The image tag carries the scaffold hash,
# so a dependency change (approved) produces a new, traceable image.
set -eu
here=$(cd "$(dirname "$0")" && pwd)
ctx=$(mktemp -d)
trap 'rm -rf "$ctx"' EXIT
cp "$here/Dockerfile" "$here/pg-up.sh" "$here/sandbox-entry.sh" "$ctx/"
cp -r "$here/../app-scaffold" "$ctx/warm"
rm -rf "$ctx/warm/target"
hash=$(cd "$here/../app-scaffold" && find . -type f -not -path './target/*' | sort | xargs sha256sum | sha256sum | cut -c1-12)
docker build -t "marshal-sandbox:$hash" -t marshal-sandbox:latest "$ctx"
echo "marshal-sandbox:$hash"
