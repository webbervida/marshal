#!/bin/sh
# Makes a brownfield base with no history: one commit holding exactly the tree of <in.bundle>'s main branch.
# The brownfield scenarios need "an existing codebase"; its own history is not part of the scenario. The commit
# is made now, by marshal-golden, and its message says where the tree came from.
# usage: flatten-base.sh <in.bundle> <out.bundle> "<where the tree came from>"
set -eu
in=$1 out=$2 origin=$3
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
git clone -q -b main "$in" "$tmp/src"
tree=$(git -C "$tmp/src" rev-parse 'HEAD^{tree}')
git init -q -b main "$tmp/flat"
git -C "$tmp/flat" fetch -q "$tmp/src" main
commit=$(GIT_AUTHOR_NAME=marshal-golden GIT_AUTHOR_EMAIL=golden@marshal.invalid \
  GIT_COMMITTER_NAME=marshal-golden GIT_COMMITTER_EMAIL=golden@marshal.invalid \
  git -C "$tmp/flat" commit-tree "$tree" -m "brownfield base: $origin")
git -C "$tmp/flat" update-ref refs/heads/main "$commit"
git -C "$tmp/flat" bundle create -q "$tmp/out.bundle" main
mv "$tmp/out.bundle" "$out"
echo "flattened base $out: tree $(git -C "$tmp/flat" rev-parse --short=12 'HEAD^{tree}'), commit $(git -C "$tmp/flat" rev-parse --short=12 HEAD)"
