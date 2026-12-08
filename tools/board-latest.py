#!/usr/bin/env python3
"""Prints the latest ticket-board comment written by Marshal itself (author "marshal") whose text contains one of
the given markers. Agent-written comments are skipped, so an agent cannot forge a "then sign" line, and control and
invisible characters are removed before printing, so no comment can move the cursor or rewrite the terminal.
usage: board-latest.py <runs/RUN dir> <marker> [<marker> ...]"""
import glob
import json
import re
import sys
import unicodedata

UNSAFE = re.compile(r"[\x00-\x08\x0b-\x1f\x7f-\x9f]")


def clean(text):
    text = UNSAFE.sub("", text)
    return "".join(ch for ch in text if unicodedata.category(ch) != "Cf")


run_dir, markers = sys.argv[1], sys.argv[2:]
latest = None
for path in sorted(glob.glob(f"{run_dir}/ticket-*.jsonl")):
    for line in open(path, encoding="utf-8"):
        try:
            c = json.loads(line)
        except ValueError:
            continue
        if c.get("author") == "marshal" and any(m in c.get("text", "") for m in markers):
            if latest is None or c.get("at", "") >= latest.get("at", ""):
                latest = c
if latest:
    print(clean(latest["text"]))
