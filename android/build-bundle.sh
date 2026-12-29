#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"

bash ./build.sh
cd build

export PATH="$ANDROID_HOME/build-tools/35.0.0:$ANDROID_HOME/platform-tools:$PATH"
jar="$ANDROID_HOME/platforms/android-37.0/android.jar"
conf="$HOME/.config/innesto"
version=1.18.3
sha=a099cfa1543f55593bc2ed16a70a7c67fe54b1747bb7301f37fdfd6d91028e29
bundletool="${INNESTO_BUNDLETOOL:-$HOME/.cache/innesto/bundletool-all-$version.jar}"

if [ ! -f "$bundletool" ]; then
 mkdir -p "$(dirname "$bundletool")"
 curl -fL --retry 2 -o "$bundletool.tmp" "https://github.com/google/bundletool/releases/download/$version/bundletool-all-$version.jar"
 mv "$bundletool.tmp" "$bundletool"
fi
actual=$(sha256sum "$bundletool" | awk '{print $1}')
if [ "$actual" != "$sha" ]; then
 echo "Checksum bundletool non valido: $actual" >&2
 exit 1
fi

aapt2 link --proto-format -I "$jar" --manifest ../AndroidManifest.xml --java src -o proto.zip resources.zip
python3 - <<'PY'
import zipfile
from pathlib import Path

with zipfile.ZipFile('proto.zip') as source, zipfile.ZipFile('base-module.zip', 'w', zipfile.ZIP_DEFLATED) as module:
    for info in source.infolist():
        name = info.filename
        data = source.read(name)
        if name == 'AndroidManifest.xml':
            name = 'manifest/AndroidManifest.xml'
        module.writestr(name, data)
    module.writestr('dex/classes.dex', Path('classes.dex').read_bytes())
PY

java -jar "$bundletool" build-bundle --modules=base-module.zip --output=Innesto-unsigned.aab --overwrite
password=$(cat "$conf/pass")
jarsigner -keystore "$conf/android.jks" -storepass "$password" -keypass "$password" -signedjar Innesto.aab Innesto-unsigned.aab innesto
java -jar "$bundletool" validate --bundle=Innesto.aab >/dev/null
java -jar "$bundletool" build-apks --bundle=Innesto.aab --output=Innesto.apks --overwrite \
 --ks="$conf/android.jks" --ks-pass=file:"$conf/pass" --ks-key-alias=innesto --key-pass=file:"$conf/pass" >/dev/null

sha256sum Innesto.aab Innesto.apk
printf 'Creato: %s\n' "$(pwd)/Innesto.aab"
