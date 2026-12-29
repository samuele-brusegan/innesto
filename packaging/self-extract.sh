#!/bin/sh
# Installer autoestraente di Innesto per Linux x86-64.
set -eu

if ! command -v python3 >/dev/null 2>&1; then
    echo "Errore: Python 3 è necessario per eseguire l'installer." >&2
    exit 1
fi

work=$(mktemp -d "${TMPDIR:-/tmp}/innesto-installer.XXXXXX")
cleanup() {
    rm -rf "$work"
}
trap cleanup EXIT HUP INT TERM

archive=$(awk '/^__INNESTO_ARCHIVE__$/ { print NR + 1; exit 0 }' "$0")
if [ -z "$archive" ]; then
    echo "Errore: archivio integrato non trovato." >&2
    exit 1
fi

tail -n +"$archive" "$0" | tar -xzf - -C "$work"
python3 "$work/payload/install.py" "$work/payload" "$@"
exit $?
__INNESTO_ARCHIVE__
