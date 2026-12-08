#!/bin/sh
# Prints the bin directory of a Java 21 or newer, so callers can put it first on PATH. Looks at the portable
# Java that ./demo may have downloaded (.marshal-jdk), JAVA_HOME,
# the java on PATH, then the usual install locations (Debian/Ubuntu, Fedora, macOS, SDKMAN). Fails with a
# plain message instead of Java's "class file version 65.0" error.
major() { "$1" -version 2>&1 | sed -n 's/.* version "\([0-9][0-9]*\).*/\1/p' | head -1; }
root=$(cd "$(dirname "$0")/.." && pwd)
for j in "$root"/.marshal-jdk/*/bin/java "$root"/.marshal-jdk/*/Contents/Home/bin/java "${JAVA_HOME:+$JAVA_HOME/bin/java}" "$(command -v java 2>/dev/null)" \
         /usr/lib/jvm/*/bin/java /Library/Java/JavaVirtualMachines/*/Contents/Home/bin/java \
         "$HOME"/.sdkman/candidates/java/*/bin/java; do
  [ -n "$j" ] && [ -x "$j" ] || continue
  v=$(major "$j")
  if [ "${v:-0}" -ge 21 ] 2>/dev/null; then dirname "$j"; exit 0; fi
done
found=$(major java 2>/dev/null)
echo "Marshal needs Java 21 or newer; the java on this machine is ${found:-not installed}." >&2
echo "Install a JDK 21 (for example: sudo apt install openjdk-21-jdk, or brew install openjdk@21)," >&2
echo "or set JAVA_HOME to one, or run ./demo once, which offers a portable Java. The scripts find it from there." >&2
exit 1
