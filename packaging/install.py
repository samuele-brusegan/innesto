#!/usr/bin/env python3
"""Installatore del pacchetto Linux di Innesto."""
import argparse
import datetime
import ipaddress
import json
import os
from pathlib import Path
import re
import secrets
import shlex
import shutil
import subprocess
import sys
import tempfile
import time

DEBIAN_PACKAGES = [
    'python3-gi', 'gir1.2-gtk-3.0', 'gir1.2-gstreamer-1.0',
    'python3-psutil', 'python3-pil', 'bluez', 'openssl', 'curl', 'tar',
    'ca-certificates', 'gstreamer1.0-pipewire', 'gstreamer1.0-plugins-base',
    'gstreamer1.0-plugins-good', 'pulseaudio-utils', 'zenity', 'wl-clipboard',
    'gnome-screenshot', 'gnome-shell-extension-gsconnect'
]
REQUIRED_COMMANDS = {
    'openssl': 'openssl',
    'bluetoothctl': 'bluez',
    'curl': 'curl',
    'tar': 'tar',
}
REQUIRED_MODULES = {
    'gi': 'python3-gi',
    'psutil': 'python3-psutil',
    'PIL': 'python3-pil',
}
OPTIONAL_COMMANDS = {
    'zenity': 'risposte alle notifiche e conferme',
    'wl-copy': 'appunti Wayland',
    'gnome-screenshot': 'anteprima schermo',
    'pactl': 'audio automatico',
}


def say(message=''):
    print(message, flush=True)


def run(command, **kwargs):
    return subprocess.run(command, text=True, capture_output=True, **kwargs)


def prompt(question, default=True, assume_yes=False):
    if assume_yes or not sys.stdin.isatty():
        return default
    suffix = ' [S/n] ' if default else ' [s/N] '
    try:
        answer = input(question + suffix).strip().lower()
    except EOFError:
        return default
    if not answer:
        return default
    return answer in ('s', 'si', 'sì', 'y', 'yes')


def valid_ipv4(value):
    try:
        addr = ipaddress.IPv4Address(value)
        return not (addr.is_loopback or addr.is_multicast or addr.is_unspecified)
    except ValueError:
        return False


def detect_ipv4():
    try:
        result = run(['ip', 'route', 'get', '1.1.1.1'], timeout=3)
        match = re.search(r'\bsrc\s+([0-9.]+)', result.stdout)
        if match and valid_ipv4(match.group(1)):
            return match.group(1)
    except (OSError, subprocess.SubprocessError):
        pass
    import socket
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.connect(('192.0.2.1', 80))
            value = probe.getsockname()[0]
            if valid_ipv4(value):
                return value
    except OSError:
        pass
    return None


def module_available(name):
    try:
        __import__(name)
        return True
    except Exception:
        return False


def introspection_available():
    try:
        import gi
        gi.require_version('Gtk', '3.0')
        gi.require_version('Gst', '1.0')
        from gi.repository import Gtk, Gst  # noqa: F401
        return True
    except Exception:
        return False


def dependency_report():
    missing = []
    for command, package in REQUIRED_COMMANDS.items():
        if shutil.which(command) is None:
            missing.append((command, package))
    for module, package in REQUIRED_MODULES.items():
        if not module_available(module):
            missing.append(('modulo Python ' + module, package))
    if module_available('gi') and not introspection_available():
        missing.append(('introspezione GTK/GStreamer', 'gir1.2-gtk-3.0 gir1.2-gstreamer-1.0'))
    optional = [(command, why) for command, why in OPTIONAL_COMMANDS.items()
                if shutil.which(command) is None]
    return missing, optional


def print_dependency_help(missing, optional):
    if missing:
        say('\nDipendenze mancanti:')
        for item, package in missing:
            say(f'  - {item} ({package})')
    if optional:
        say('\nDipendenze opzionali mancanti:')
        for command, why in optional:
            say(f'  - {command}: {why}')
    say('\nDebian/Ubuntu:')
    say('  sudo apt install ' + ' '.join(DEBIAN_PACKAGES))
    say('\nDopo averle installate puoi rilanciare questo installer.')


def handle_dependencies(args):
    missing, optional = dependency_report()
    if not missing:
        if optional:
            print_dependency_help([], optional)
        return
    print_dependency_help(missing, optional)
    if args.skip_deps:
        say('\nContinuo perché è stato passato --skip-deps; alcune funzioni potrebbero non avviarsi.')
        return
    if shutil.which('apt-get') and shutil.which('sudo'):
        if prompt('Installare ora le dipendenze Debian/Ubuntu con sudo?', True, args.yes):
            subprocess.run(['sudo', 'apt-get', 'update'], check=True)
            subprocess.run(['sudo', 'apt-get', 'install', '-y', *DEBIAN_PACKAGES], check=True)
            missing, _ = dependency_report()
            if not missing:
                return
            say('\nAlcune dipendenze risultano ancora mancanti.')
    raise SystemExit('Installazione interrotta: risolvi le dipendenze oppure usa --skip-deps.')


def atomic_write_text(path, content, mode=0o644):
    fd, temporary = tempfile.mkstemp(dir=path.parent, prefix='.' + path.name + '-', text=True)
    try:
        with os.fdopen(fd, 'w') as output:
            output.write(content)
        os.chmod(temporary, mode)
        os.replace(temporary, path)
    except Exception:
        try:
            os.unlink(temporary)
        except OSError:
            pass
        raise


def write_private(path, content):
    path.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    flags = os.O_WRONLY | os.O_CREAT | os.O_TRUNC | getattr(os, 'O_NOFOLLOW', 0)
    with os.fdopen(os.open(path, flags, 0o600), 'w') as output:
        output.write(content)


def read_network_ip(config):
    try:
        for line in (config / 'network').read_text().splitlines():
            if line.startswith('INNESTO_IP='):
                value = line.split('=', 1)[1].strip()
                if valid_ipv4(value):
                    return value
    except OSError:
        pass
    return None


def choose_ip(config, args):
    existing = read_network_ip(config)
    value = args.ip or existing or detect_ipv4()
    if not value:
        raise SystemExit('Impossibile rilevare l’indirizzo IPv4. Passa --ip 192.168.x.x.')
    if not args.ip and not existing and sys.stdin.isatty() and not args.yes:
        answer = input(f'Indirizzo IPv4 del PC [{value}]: ').strip()
        if answer:
            value = answer
    if not valid_ipv4(value):
        raise SystemExit(f'Indirizzo IPv4 non valido: {value}')
    write_private(config / 'network', f'INNESTO_IP={value}\n')
    return value


def certificate_ips(cert):
    try:
        result = run(['openssl', 'x509', '-in', str(cert), '-noout', '-ext', 'subjectAltName'],
                     timeout=5)
    except (OSError, subprocess.SubprocessError):
        return set()
    return set(re.findall(r'IP Address:([0-9.]+)', result.stdout + result.stderr))


def ensure_identity(config, ip, args):
    cert = config / 'cert.pem'
    key = config / 'key.pem'
    regenerate = cert.exists() and ip not in certificate_ips(cert)
    if regenerate:
        message = ('Il certificato esistente non contiene l’indirizzo IP configurato. '
                   'Per rigenerarlo i telefoni dovranno importare un nuovo profilo.')
        if not (args.regenerate_cert or prompt(message + ' Rigenerare il certificato?', False, False)):
            raise SystemExit('Certificato incompatibile. Usa --regenerate-cert oppure correggi --ip.')
        backup = config / ('backup-' + datetime.datetime.now().strftime('%Y%m%d-%H%M%S'))
        backup.mkdir(mode=0o700)
        for item in (cert, key):
            if item.exists():
                item.replace(backup / item.name)
    if not cert.exists() or not key.exists():
        subprocess.run(['openssl', 'req', '-x509', '-newkey', 'rsa:3072', '-nodes',
                        '-keyout', str(key), '-out', str(cert), '-days', '730',
                        '-subj', '/CN=Innesto', '-addext', 'subjectAltName=IP:' + ip],
                       check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        cert.chmod(0o600)
        key.chmod(0o600)
    token = config / 'token'
    if not token.exists() or len(token.read_text().strip()) != 64:
        write_private(token, secrets.token_hex(32) + '\n')
    else:
        token.chmod(0o600)


def copy_payload(payload, state):
    source = payload / 'app'
    target = state / 'app'
    if not source.is_dir():
        raise SystemExit('Payload non valido: cartella app assente')
    target.mkdir(mode=0o700, parents=True, exist_ok=True)
    shutil.copytree(source, target, dirs_exist_ok=True)
    backend = target / 'bin' / 'innesto'
    if not backend.is_file():
        raise SystemExit('Payload non valido: backend bin/innesto assente')
    installed = state / 'innesto'
    shutil.copy2(backend, installed)
    installed.chmod(0o755)
    icon = target / 'assets' / 'innesto.svg'
    if icon.is_file():
        shutil.copy2(icon, state / 'innesto.svg')
    return target


def systemd_path(path):
    home = Path.home().resolve()
    resolved = path.resolve()
    try:
        return '%h/' + str(resolved.relative_to(home))
    except ValueError:
        return str(resolved).replace(' ', '\\x20')


def unit_content(state, config):
    server = systemd_path(state / 'app' / 'server.py')
    network = systemd_path(config / 'network')
    return f'''[Unit]
Description=Innesto HTTPS
PartOf=graphical-session.target
After=graphical-session.target

[Service]
EnvironmentFile={network}
ExecStart=/usr/bin/python3 {server}
Restart=on-failure
RestartSec=10
UMask=0077

[Install]
WantedBy=graphical-session.target
'''


def install_user_service(state, config, args):
    units = Path.home() / '.config' / 'systemd' / 'user'
    units.mkdir(parents=True, exist_ok=True)
    atomic_write_text(units / 'innesto.service', unit_content(state, config))
    if args.no_service:
        say('Servizio systemd scritto ma non avviato (--no-service).')
        return False
    commands = [
        ['systemctl', '--user', 'daemon-reload'],
        ['systemctl', '--user', 'enable', 'innesto.service'],
        ['systemctl', '--user', 'restart', 'innesto.service'],
    ]
    try:
        for command in commands:
            subprocess.run(command, check=True, timeout=15, stdout=subprocess.DEVNULL)
        result = run(['systemctl', '--user', 'is-active', 'innesto.service'], timeout=5)
        active = result.stdout.strip() == 'active'
        say('Servizio systemd utente: ' + ('attivo' if active else 'non attivo'))
        return active
    except (OSError, subprocess.SubprocessError) as error:
        say(f'Avviso: impossibile gestire systemd utente ({error}).')
        say('Dentro la sessione GNOME esegui: systemctl --user enable --now innesto.service')
        return False


def install_desktop_entries(state, app):
    applications = Path.home() / '.local' / 'share' / 'applications'
    applications.mkdir(parents=True, exist_ok=True)
    desktop = applications / 'innesto.desktop'
    executable = str(state / 'innesto')
    if any(ch.isspace() for ch in executable):
        executable = '"' + executable.replace('\\', '\\\\').replace('"', '\\"') + '"'
    atomic_write_text(desktop,
        '[Desktop Entry]\n'
        'Type=Application\n'
        'Name=Innesto\n'
        f'Icon={state / "innesto.svg"}\n'
        f'Exec={executable}\n'
        'StartupWMClass=innesto\n'
        'Categories=Utility;Network;\n'
    )
    scripts = Path.home() / '.local' / 'share' / 'nautilus' / 'scripts'
    scripts.mkdir(parents=True, exist_ok=True)
    send = scripts / 'Invia con Innesto'
    atomic_write_text(send, '#!/bin/sh\nexec /usr/bin/python3 ' + shlex.quote(str(app / 'hub.py')) + ' --send "$@"\n', 0o700)


def radio_addresses():
    try:
        result = run(['bluetoothctl', 'list'], timeout=4)
    except (OSError, subprocess.SubprocessError):
        return []
    return re.findall(r'Controller ([0-9A-F:]{17})', result.stdout)


def write_profile(config):
    network = read_network_ip(config)
    if not network:
        raise SystemExit('Configurazione di rete assente')
    profile = {
        'name': os.uname().nodename,
        'host': network,
        'token': (config / 'token').read_text().strip(),
        'certificate': (config / 'cert.pem').read_text(),
    }
    radios = radio_addresses()
    if radios:
        profile['radio'] = radios
    name = 'profile-' + secrets.token_hex(4) + '.json'
    path = config / name
    write_private(path, json.dumps(profile, indent=2) + '\n')
    return path


def download_dir():
    try:
        result = run(['xdg-user-dir', 'DOWNLOAD'], timeout=2)
        value = result.stdout.strip()
        if value and Path(value).is_dir():
            return Path(value)
    except (OSError, subprocess.SubprocessError):
        pass
    for name in ('Scaricati', 'Downloads'):
        candidate = Path.home() / name
        if candidate.is_dir():
            return candidate
    return Path.home()


def adb_binary():
    if shutil.which('adb'):
        return shutil.which('adb')
    home = os.environ.get('ANDROID_HOME')
    if home:
        candidate = Path(home) / 'platform-tools' / 'adb'
        if candidate.is_file():
            return str(candidate)
    return None


def adb_devices(adb):
    result = run([adb, 'devices'], timeout=10)
    devices = []
    for line in result.stdout.splitlines()[1:]:
        parts = line.split()
        if len(parts) == 2 and parts[1] == 'device':
            devices.append(parts[0])
    return devices


def adb_install(adb, serial, apk, profile):
    remote_dir = '/sdcard/Android/data/it.brusegan.innesto/files'
    remote = remote_dir + '/pairing.json'
    steps = [
        [adb, '-s', serial, 'install', '-r', str(apk)],
        [adb, '-s', serial, 'shell', 'mkdir', '-p', remote_dir],
        [adb, '-s', serial, 'push', str(profile), remote],
        [adb, '-s', serial, 'shell', 'am', 'force-stop', 'it.brusegan.innesto'],
        [adb, '-s', serial, 'shell', 'am', 'start', '-n', 'it.brusegan.innesto/.Main'],
    ]
    for step in steps:
        result = run(step, timeout=90)
        if result.returncode:
            raise RuntimeError((result.stderr or result.stdout).strip()[:300])
    # BLUETOOTH_CONNECT non esiste prima di Android 12: il permesso è utile ma non indispensabile all'associazione.
    run([adb, '-s', serial, 'shell', 'pm', 'grant', 'it.brusegan.innesto',
         'android.permission.BLUETOOTH_CONNECT'], timeout=10)
    marker = remote_dir + '/pairing-imported'
    deadline = time.monotonic() + 12
    while time.monotonic() < deadline:
        pairing_gone = run([adb, '-s', serial, 'shell', 'test', '!', '-e', remote], timeout=5).returncode == 0
        imported = run([adb, '-s', serial, 'shell', 'test', '-e', marker], timeout=5).returncode == 0
        if pairing_gone and imported:
            run([adb, '-s', serial, 'shell', 'rm', '-f', marker], timeout=5)
            return True
        time.sleep(0.7)
    return False


def android_setup(payload, profile, args):
    apk = payload / 'app' / 'android' / 'Innesto.apk'
    adb = adb_binary()
    serial = args.adb
    if adb and not args.no_adb:
        try:
            devices = adb_devices(adb)
            if serial is None and len(devices) == 1:
                serial = devices[0]
            elif serial is None and len(devices) > 1:
                say('Più dispositivi ADB rilevati: uso manuale con --adb SERIALE.')
        except (OSError, subprocess.SubprocessError):
            devices = []
        if serial:
            label = 'Installare/aggiornare Innesto sul telefono ' + serial + ' e importare il profilo?'
            if prompt(label, True, args.yes):
                try:
                    imported = adb_install(adb, serial, apk, profile)
                    if imported:
                        profile.unlink(missing_ok=True)
                        say('Android: APK installato e profilo importato. Copia locale del profilo eliminata.')
                        return True
                    say('Android: profilo copiato, ma non risulta ancora importato. Aprilo sul telefono.')
                    return False
                except RuntimeError as error:
                    say('Avviso: installazione Android non riuscita: ' + str(error))
    if not args.no_adb and not adb:
        say('ADB non trovato: installazione Android automatica saltata.')
    destination = download_dir() / 'Innesto.apk'
    try:
        shutil.copy2(apk, destination)
        say(f'APK copiato in: {destination}')
    except OSError as error:
        say(f'Avviso: impossibile copiare l’APK ({error}). Resta nel pacchetto installato.')
    return False


def verify_https(config, ip, active):
    if not active or shutil.which('curl') is None:
        return
    token = (config / 'token').read_text().strip()
    for _ in range(12):
        result = run(['curl', '--max-time', '2', '-fsS', '--cacert', str(config / 'cert.pem'),
                      '-H', 'Authorization: Bearer ' + token, f'https://{ip}:8743/status'], timeout=3)
        if result.returncode == 0:
            say('Verifica HTTPS locale riuscita.')
            return
        time.sleep(0.5)
    say('Avviso: il servizio non risponde ancora su HTTPS. Controlla systemctl --user status innesto.')


def open_config_folder(config, args):
    if args.no_open or args.yes:
        return
    if not (os.environ.get('DISPLAY') or os.environ.get('WAYLAND_DISPLAY')):
        return
    try:
        subprocess.Popen(['xdg-open', str(config)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except OSError:
        pass


def parse_args(argv):
    parser = argparse.ArgumentParser(description='Installa Innesto su GNOME/Linux')
    parser.add_argument('payload', type=Path, help='cartella payload del pacchetto')
    parser.add_argument('--prefix', type=Path, default=Path.home() / '.local' / 'share' / 'innesto',
                        help='cartella dati/applicazione (predefinita: ~/.local/share/innesto)')
    parser.add_argument('--config', type=Path, default=Path.home() / '.config' / 'innesto',
                        help='cartella configurazione (predefinita: ~/.config/innesto)')
    parser.add_argument('--ip', help='IPv4 locale da inserire nel certificato')
    parser.add_argument('--yes', action='store_true', help='accetta le risposte predefinite')
    parser.add_argument('--skip-deps', action='store_true', help='non verificare/installare dipendenze')
    parser.add_argument('--no-service', action='store_true', help='non avviare il servizio systemd utente')
    parser.add_argument('--no-adb', action='store_true', help='non proporre installazione via ADB')
    parser.add_argument('--adb', help='seriale ADB da usare quando ci sono più dispositivi')
    parser.add_argument('--regenerate-cert', action='store_true', help='rigenera un certificato incompatibile con l’IP')
    parser.add_argument('--no-open', action='store_true', help='non aprire la cartella del profilo')
    return parser.parse_args(argv)


def main(argv=None):
    args = parse_args(argv or sys.argv[1:])
    payload = args.payload.resolve()
    state = args.prefix.expanduser().resolve()
    config = args.config.expanduser().resolve()
    if os.geteuid() == 0:
        raise SystemExit('Non eseguire l’installer come root: installa nella sessione dell’utente.')
    say('Innesto · installazione')
    handle_dependencies(args)
    state.mkdir(mode=0o700, parents=True, exist_ok=True)
    config.mkdir(mode=0o700, parents=True, exist_ok=True)
    config.chmod(0o700)
    ip = choose_ip(config, args)
    ensure_identity(config, ip, args)
    app = copy_payload(payload, state)
    install_desktop_entries(state, app)
    active = install_user_service(state, config, args)
    verify_https(config, ip, active)
    profile = write_profile(config)
    android_done = android_setup(payload, profile, args)
    open_config_folder(config, args)

    say('\nInstallazione completata')
    say(f'  Indirizzo del PC: https://{ip}:8743')
    say(f'  Programmi: {state / "app"}')
    say('  Applicazione desktop: cerca “Innesto” nel menu delle applicazioni')
    if not android_done and profile.exists():
        say(f'  Profilo di associazione: {profile}')
        say('\nSul telefono:')
        say('  1. Installa Innesto.apk.')
        say('  2. Trasferisci il profilo JSON con un canale privato.')
        say('  3. Apri Innesto → Associa un PC e seleziona il file.')
        say('  4. Elimina le copie del profilo dopo l’importazione.')
    say('\nPer il trasporto Bluetooth associa il telefono anche dalle impostazioni Bluetooth di Android e GNOME.')
    say('Suggerimento: riserva l’indirizzo IP del PC nel router, perché è incluso nel certificato TLS.')
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
