#!/bin/bash
set -eu
cd "$(dirname "$0")"
export PATH="$ANDROID_HOME/build-tools/35.0.0:$ANDROID_HOME/platform-tools:$PATH"
jar="$ANDROID_HOME/platforms/android-37.0/android.jar"
conf="$HOME/.config/innesto"
mkdir -p build/{res/xml,res/raw,classes}
cp network.xml widget.xml build/res/xml/
mkdir -p build/res/layout build/src
cp panel.xml build/res/layout/
mkdir -p build/res/drawable
cp icons/*.xml build/res/drawable/
cp "$conf/cert.pem" build/res/raw/pc.pem
cd build
aapt2 compile --dir res -o resources.zip
aapt2 link -I "$jar" --manifest ../AndroidManifest.xml --java src -o base.apk resources.zip
javac -source 8 -target 8 -classpath "$jar" -d classes ../*.java src/it/brusegan/innesto/R.java
d8 --min-api 29 --lib "$jar" classes/it/brusegan/innesto/*.class
zip -q base.apk classes.dex
zipalign -f 4 base.apk aligned.apk
umask 077
if [ ! -f "$conf/android.jks" ]; then
 openssl rand -hex 24 > "$conf/pass"
 keytool -genkeypair -alias innesto -keystore "$conf/android.jks" -storepass:file "$conf/pass" -keypass:file "$conf/pass" -keyalg RSA -validity 10000 -dname CN=Innesto
fi
apksigner sign --ks "$conf/android.jks" --ks-pass file:"$conf/pass" --out Innesto.apk aligned.apk
if [ "$#" = 1 ]; then
 source "$conf/network"
 adb -s "$1" install -r Innesto.apk
 adb -s "$1" shell pm grant it.brusegan.innesto android.permission.BLUETOOTH_CONNECT
 printf 'am start -n it.brusegan.innesto/.Main --es host %s --es token %s\n' "$INNESTO_IP" "$(< "$conf/token")" | adb -s "$1" shell -T
fi
