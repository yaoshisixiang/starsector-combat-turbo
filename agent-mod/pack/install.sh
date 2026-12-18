#!/bin/sh
set -eu
here=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
j="$here/../../jre/bin/java"
[ -x "$j" ] || j="${JAVA_HOME:-}/bin/java"
[ -x "$j" ] || j=java
exec "$j" -jar "$here/installer/combat-turbo-installer.jar" "$@"
