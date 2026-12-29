#!/bin/bash
# Costruisce l'installer autoestraente Linux x86-64 in dist/.
set -euo pipefail
cd "$(dirname "$0")/.."

version="${1:-$(sed -n 's/^version = "\(.*\)"/\1/p' client/Cargo.toml | head -1)}"
if [ -z "$version" ]; then
    echo "Versione non trovata" >&2
    exit 1
fi

for module in access.py calls.py desktop.py exchange.py hub.py icons.py innesto.py pcstate.py portable.py proximity.py radio.py server.py soundbridge.py video.py; do
    python3 -m py_compile "$module"
done

echo "Build client Rust…"
cargo build --release --locked --manifest-path client/Cargo.toml

if [ "${INNESTO_SKIP_APK:-0}" != 1 ]; then
    echo "Build APK Android…"
    bash android/build.sh
fi
if [ ! -f android/build/Innesto.apk ]; then
    echo "APK assente: esegui android/build.sh oppure compila senza INNESTO_SKIP_APK=1" >&2
    exit 1
fi

stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
payload="$stage/payload"
mkdir -p "$payload/app/bin" "$payload/app/assets" "$payload/app/android"

for module in access.py calls.py desktop.py exchange.py hub.py icons.py innesto.py pcstate.py portable.py proximity.py radio.py server.py soundbridge.py video.py; do
    cp "$module" "$payload/app/"
done
cp client/target/release/innesto "$payload/app/bin/innesto"
cp client/innesto.svg "$payload/app/assets/innesto.svg"
cp android/build/Innesto.apk "$payload/app/android/Innesto.apk"
cp packaging/install.py "$payload/install.py"
printf 'Innesto %s\nlinux-x86_64\n' "$version" > "$payload/VERSION"
chmod 755 "$payload/app/bin/innesto" "$payload/install.py"

mkdir -p dist
artifact="dist/Innesto-linux-x86_64-v${version}.run"
tar -C "$stage" -czf "$stage/payload.tar.gz" payload
cat packaging/self-extract.sh "$stage/payload.tar.gz" > "$artifact"
chmod 755 "$artifact"
sha256sum "$artifact" > "$artifact.sha256"

echo "Creato: $artifact"
echo "Checksum: $artifact.sha256"
