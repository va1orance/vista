#!/bin/bash
set -eu
cd "$(dirname "$0")"
bt=${ANDROID_HOME:-$HOME/android-sdk}/build-tools/36.0.0
"$bt/apksigner" verify --verbose Vista-Preview.apk
"$bt/zipalign" -c 4 Vista-Preview.apk
"$bt/aapt" dump xmltree Vista-Preview.apk AndroidManifest.xml > out/manifest.txt
for name in android.intent.category.HOME android.intent.category.DEFAULT android.intent.category.LAUNCHER app.valorance.vista; do grep -Fq "$name" out/manifest.txt; done
test "$("$bt/aapt" dump permissions Vista-Preview.apk | grep uses-permission | grep -vc app.valorance.vista.preview.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION)" = 3
"$bt/aapt" dump permissions Vista-Preview.apk | grep ACCESS_NETWORK_STATE
unzip -tq Vista-Preview.apk
