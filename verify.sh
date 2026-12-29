#!/bin/bash
set -eu
cd "$(dirname "$0")"
bt=${ANDROID_HOME:-$HOME/android-sdk}/build-tools/36.0.0

verify_apk() {
 local apk="$1"
 local expected_perms="$2"
 local allow_edges="$3"
 "$bt/apksigner" verify --verbose "$apk"
 "$bt/zipalign" -c 4 "$apk"
 "$bt/aapt" dump xmltree "$apk" AndroidManifest.xml > "out/manifest-${apk%.apk}.txt"
 for name in android.intent.category.HOME android.intent.category.DEFAULT android.intent.category.LAUNCHER app.valorance.vista; do
  grep -Fq "$name" "out/manifest-${apk%.apk}.txt"
 done
 test "$("$bt/aapt" dump permissions "$apk" | grep uses-permission | grep -vc DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION)" = "$expected_perms"
 "$bt/aapt" dump permissions "$apk" | grep ACCESS_NETWORK_STATE
 if [[ "$allow_edges" == "no" ]]; then
  ! grep -Eq "BIND_ACCESSIBILITY_SERVICE|PACKAGE_USAGE_STATS|WRITE_SECURE_SETTINGS|app\.valorance\.vista\.Edges" "out/manifest-${apk%.apk}.txt"
 fi
 unzip -tq "$apk"
}

verify_apk Vista-Play.apk 1 no
verify_apk Vista-Preview.apk 3 yes
