#!/usr/bin/env python3
"""Carica AAB e materiali della scheda su Google Play tramite Android Publisher API."""
import argparse
import base64
import json
import mimetypes
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

SCOPE = 'https://www.googleapis.com/auth/androidpublisher'
API = 'https://androidpublisher.googleapis.com/androidpublisher/v3'
UPLOAD = 'https://androidpublisher.googleapis.com/upload/androidpublisher/v3'
TOKEN_URL = 'https://oauth2.googleapis.com/token'
ROOT = Path(__file__).resolve().parents[1]


def b64url(data):
    return base64.urlsafe_b64encode(data).rstrip(b'=').decode()


def service_token(account):
    try:
        from cryptography.hazmat.primitives import hashes, serialization
        from cryptography.hazmat.primitives.asymmetric import padding
    except ImportError as error:
        raise SystemExit('Manca il pacchetto Python cryptography') from error
    now = int(time.time())
    header = {'alg': 'RS256', 'typ': 'JWT'}
    if account.get('private_key_id'):
        header['kid'] = account['private_key_id']
    payload = {
        'iss': account['client_email'],
        'scope': SCOPE,
        'aud': TOKEN_URL,
        'iat': now,
        'exp': now + 3600,
    }
    head = b64url(json.dumps(header, separators=(',', ':')).encode())
    body = b64url(json.dumps(payload, separators=(',', ':')).encode())
    key = serialization.load_pem_private_key(account['private_key'].encode(), password=None)
    signature = key.sign((head + '.' + body).encode(), padding.PKCS1v15(), hashes.SHA256())
    assertion = head + '.' + body + '.' + b64url(signature)
    data = urllib.parse.urlencode({
        'grant_type': 'urn:ietf:params:oauth:grant-type-jwt-bearer',
        'assertion': assertion,
    }).encode()
    response = http('POST', TOKEN_URL, data=data,
                    content_type='application/x-www-form-urlencoded', timeout=30)
    return response['access_token']


def http(method, url, token=None, data=None, json_body=None, content_type=None, timeout=120):
    if json_body is not None:
        data = json.dumps(json_body).encode()
        content_type = 'application/json; charset=utf-8'
    request = urllib.request.Request(url, data=data, method=method)
    if token:
        request.add_header('Authorization', 'Bearer ' + token)
    if content_type:
        request.add_header('Content-Type', content_type)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            body = response.read()
            return json.loads(body) if body else {}
    except urllib.error.HTTPError as error:
        detail = error.read().decode(errors='replace')
        raise RuntimeError(f'{method} {url} → HTTP {error.code}: {detail}') from error


def api_path(package, edit_id, suffix=''):
    base = f'{API}/applications/{urllib.parse.quote(package)}/edits/{urllib.parse.quote(edit_id)}'
    return base + suffix


def read_text(path):
    return path.read_text().strip()


def update_listing(token, package, edit_id, language):
    folder = ROOT / 'store' / 'listing' / language
    if not folder.is_dir():
        return False
    body = {
        'language': language,
        'title': read_text(folder / 'title.txt'),
        'shortDescription': read_text(folder / 'short-description.txt'),
        'fullDescription': read_text(folder / 'full-description.txt'),
    }
    url = api_path(package, edit_id, '/listings/' + urllib.parse.quote(language))
    http('PUT', url, token=token, json_body=body)
    print(f'Scheda {language} aggiornata')
    return True


def upload_image(token, package, edit_id, language, image_type, path):
    suffix = '/listings/' + urllib.parse.quote(language) + '/' + image_type
    try:
        http('DELETE', api_path(package, edit_id, suffix), token=token, timeout=30)
    except RuntimeError as error:
        if 'HTTP 404' not in str(error):
            raise
    data = path.read_bytes()
    upload_url = f'{UPLOAD}/applications/{urllib.parse.quote(package)}/edits/{urllib.parse.quote(edit_id)}' + suffix
    upload_url += '?uploadType=media'
    http('POST', upload_url, token=token, data=data,
         content_type=mimetypes.guess_type(path.name)[0] or 'application/octet-stream', timeout=120)
    print(f'Immagine {image_type} caricata per {language}: {path.name}')


def update_storefront(token, package, edit_id):
    listing_root = ROOT / 'store' / 'listing'
    languages = sorted(path.name for path in listing_root.iterdir() if path.is_dir())
    assets = ROOT / 'store' / 'assets'
    for language in languages:
        if not update_listing(token, package, edit_id, language):
            continue
        images = [
            ('icon', assets / 'icon-512.png'),
            ('featureGraphic', assets / 'feature-graphic-1024x500.png'),
            ('tvBanner', assets / 'tv-banner-320x180.png'),
        ]
        images += [('phoneScreenshots', path) for path in sorted(assets.glob('phone-*.png'))]
        for image_type, path in images:
            if path.is_file():
                upload_image(token, package, edit_id, language, image_type, path)


def upload_bundle(token, package, edit_id, aab):
    url = f'{UPLOAD}/applications/{urllib.parse.quote(package)}/edits/{urllib.parse.quote(edit_id)}/bundles?uploadType=media'
    response = http('POST', url, token=token, data=aab.read_bytes(),
                    content_type='application/octet-stream', timeout=300)
    version = response.get('versionCode')
    print(f'AAB caricato: versionCode {version}, sha256 {response.get("sha256", "n/d")}')
    return str(version)


def update_track(token, package, edit_id, track, status, version, notes_by_language):
    release = {
        'versionCodes': [version],
        'status': status,
    }
    notes = []
    for language, path in sorted(notes_by_language.items()):
        text = read_text(path)
        if text:
            notes.append({'language': language, 'text': text})
    if notes:
        release['releaseNotes'] = notes
    body = {'track': track, 'releases': [release]}
    url = api_path(package, edit_id, '/tracks/' + urllib.parse.quote(track, safe=''))
    http('PUT', url, token=token, json_body=body)
    print(f'Track {track} aggiornato con versionCode {version} ({status})')


def parse_args():
    parser = argparse.ArgumentParser(description='Pubblica Innesto con Android Publisher API')
    parser.add_argument('--service-account', type=Path, required=True,
                        help='JSON del service account Google Cloud autorizzato in Play Console')
    parser.add_argument('--package', default='it.brusegan.innesto')
    parser.add_argument('--aab', type=Path, default=ROOT / 'android' / 'build' / 'Innesto.aab')
    parser.add_argument('--track', default='internal', help='internal, beta o nome di un track chiuso')
    parser.add_argument('--status', default='draft', choices=('draft', 'completed'),
                        help='stato della release nel track (predefinito: draft)')
    parser.add_argument('--no-storefront', action='store_true', help='non aggiornare testi e immagini della scheda')
    parser.add_argument('--commit', action='store_true', help='committa davvero la modifica su Google Play')
    parser.add_argument('--changes-not-sent-for-review', action='store_true')
    parser.add_argument('--keep-edit', action='store_true', help='non annullare la edit in caso di errore')
    return parser.parse_args()


def main():
    args = parse_args()
    if not args.aab.is_file():
        raise SystemExit(f'AAB non trovato: {args.aab}. Esegui android/build-bundle.sh')
    account = json.loads(args.service_account.read_text())
    token = service_token(account)
    edit_id = None
    committed = False
    try:
        edit = http('POST', f'{API}/applications/{urllib.parse.quote(args.package)}/edits',
                    token=token, json_body={}, timeout=30)
        edit_id = edit['id']
        print('Edit Play creata: ' + edit_id)
        if not args.no_storefront:
            update_storefront(token, args.package, edit_id)
        version = upload_bundle(token, args.package, edit_id, args.aab)
        notes = {}
        for folder in sorted((ROOT / 'store' / 'listing').iterdir()):
            if folder.is_dir() and (folder / 'release-notes.txt').is_file():
                notes[folder.name] = folder / 'release-notes.txt'
        update_track(token, args.package, edit_id, args.track, args.status, version, notes)
        validate_url = api_path(args.package, edit_id, ':validate')
        validation = http('POST', validate_url, token=token, json_body={}, timeout=60)
        print('Validazione Play completata' + (': ' + json.dumps(validation) if validation else ''))
        if args.commit:
            commit_url = api_path(args.package, edit_id, ':commit')
            if args.changes_not_sent_for_review:
                commit_url += '?changesNotSentForReview=true'
            http('POST', commit_url, token=token, json_body={}, timeout=120)
            committed = True
            print('Modifica committata su Google Play')
        else:
            print('Edit preparata ma non committata: aggiungi --commit per pubblicarla')
    except Exception as error:
        if edit_id and not args.keep_edit:
            try:
                http('DELETE', api_path(args.package, edit_id), token=token, timeout=30)
                print('Edit annullata dopo l’errore')
            except Exception:
                pass
        raise SystemExit(str(error)) from error
    finally:
        if edit_id and committed:
            pass
    return 0


if __name__ == '__main__':
    raise SystemExit(main())
