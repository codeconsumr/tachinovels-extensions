#!/bin/sh
# Copies the source API from a TachiNovels checkout next to this one (or the path given).
# Run it after the app's source-api changes, then bump the lib version in common.gradle if the change isn't compatible.
set -e
APP="${1:-$(dirname "$0")/../../TachiNovels}"
rm -rf "$(dirname "$0")/../lib/source-api/src/main/kotlin/app"
cp -r "$APP/source-api/src/main/kotlin/app" "$(dirname "$0")/../lib/source-api/src/main/kotlin/"
echo "Copied source-api from $APP"
