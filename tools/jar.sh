#!/bin/sh
# Prints the orchestrator jar to use: a local build if there is one, otherwise the prebuilt jar in dist/.
root=$(cd "$(dirname "$0")/.." && pwd)
if [ -f "$root/orchestrator/target/marshal.jar" ]; then echo "$root/orchestrator/target/marshal.jar"; else echo "$root/dist/marshal.jar"; fi
