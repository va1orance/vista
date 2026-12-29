#!/bin/bash
set -eu
cd "$(dirname "$0")"
umask 077
gradle=${GRADLE:-/tmp/gradle-8.11.1/bin/gradle}
if ! test -x "$gradle"; then gradle=gradle; fi
if [[ ! -e preview.p12 && ! -e .preview-pass ]]; then
 openssl rand -hex 24 > .preview-pass
 keytool -genkeypair -keystore preview.p12 -storepass:file .preview-pass -alias vista -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Valorance Vista'
fi
flags=(--offline)
if [[ ${ONLINE:-0} == 1 ]]; then flags=(); fi
"$gradle" "${flags[@]}" assemblePlayRelease assembleDirectRelease -x lintVitalPlayRelease -x lintVitalDirectRelease --console=plain >build.log 2>&1 || { tail -40 build.log; exit 1; }
bt=${ANDROID_HOME:-$HOME/android-sdk}/build-tools/36.0.0
mkdir -p out
pack_and_sign() {
 local src_apk="$1"
 local out_apk="$2"
 python3 - "$src_apk" <<'PY'
import zipfile, sys
with zipfile.ZipFile(sys.argv[1]) as src, zipfile.ZipFile('out/packed.apk','w') as dest:
 for z in src.infolist():
  data=src.read(z)
  z.extra=b''
  if z.filename.endswith('.dex'):z.compress_type=zipfile.ZIP_DEFLATED
  dest.writestr(z,data)
PY
 "$bt/zipalign" -P 16 -f 4 out/packed.apk out/aligned.apk
 "$bt/apksigner" sign --ks preview.p12 --ks-pass file:.preview-pass --out "$out_apk" out/aligned.apk
}
pack_and_sign "$(ls build/outputs/apk/play/release/*-play-release.apk | head -n1)" Vista-Play.apk
pack_and_sign "$(ls build/outputs/apk/direct/release/*-direct-release.apk | head -n1)" Vista-Preview.apk
bash verify.sh
