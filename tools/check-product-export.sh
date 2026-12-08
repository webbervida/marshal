#!/bin/sh
# Fails if product/url-shortener differs from the final commit in goldens/chain-c1-final.bundle.
set -eu
root=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
git clone -q -b main "$root/goldens/chain-c1-final.bundle" "$tmp/repo"
mkdir "$tmp/tree" && git -C "$tmp/repo" archive HEAD | tar -x -C "$tmp/tree"
diff -r "$tmp/tree" "$root/product/url-shortener" && echo "product/url-shortener matches $(git -C "$tmp/repo" rev-parse --short=12 HEAD)"
