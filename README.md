# Innesto

**Controlla una sessione GNOME dal telefono Android, in rete locale o via Bluetooth.**

Innesto collega PC e telefono senza passare da un cloud: un servizio HTTPS TLS 1.3 sul PC, un'app Android e un companion desktop per controllare il telefono dal computer. Il progetto è pensato per GNOME/Wayland, con trasporto Bluetooth RFCOMM come alternativa alla rete locale.

<p align="center">
  <img src="docs/screenshots/android-home.png" width="210" alt="Schermata Android con l'elenco dei PC">
  <img src="docs/screenshots/android-pc.png" width="210" alt="Controllo del PC da Android">
  <img src="docs/screenshots/android-scambio.png" width="210" alt="Scambio file tra Android e PC">
</p>

<p align="center">
  <img src="docs/screenshots/desktop-panoramica.png" width="760" alt="Applicazione desktop Innesto">
</p>

## Indice

- [Funzioni principali](#funzioni-principali)
- [Installazione rapida](#installazione-rapida)
- [Prima associazione](#prima-associazione)
- [Come funziona](#come-funziona)
- [Uso](#uso)
- [Sicurezza](#sicurezza)
- [API locale](#api-locale)
- [Sviluppo](#sviluppo)
- [Risoluzione dei problemi](#risoluzione-dei-problemi)

## Funzioni principali

| Area | Cosa puoi fare |
| --- | --- |
| **Controllo PC** | Bloccare e sbloccare la sessione, spegnere o riaccendere i monitor, vedere stato, app aperte, CPU, RAM e riproduzione multimediale. |
| **Desktop remoto** | Controllare un monitor GNOME/Wayland oppure creare un monitor virtuale da usare come secondo schermo orizzontale sul telefono. |
| **File e testo** | Inviare file fino a 256 MiB nelle due direzioni, ricevere testo, link, appunti, immagini, foto e scansioni PDF. |
| **Audio** | Spostare cuffie Bluetooth tra telefono e PC, inoltrare l'audio del PC, usare il microfono del telefono o delle cuffie e usare il PC come vivavoce. |
| **Telefono dal PC** | Aprire e controllare lo schermo Android con scrcpy, far squillare il telefono, aprire notifiche, messaggi, tastierino e hotspot. |
| **Automazioni** | Widget Android, comandi rapidi, sincronizzazione Non disturbare, copia periodica di una cartella e blocco di prossimità BLE. |
| **Multi-PC** | Associare più computer, scegliere quello attivo e usare Wi-Fi con fallback Bluetooth oppure solo Bluetooth. |

Alcune funzioni avanzate richiedono componenti specifici: Mutter/GNOME Wayland per desktop live e monitor virtuale, BlueZ per RFCOMM e periferiche Bluetooth, PipeWire/PulseAudio per l'audio, ADB autorizzato per controllare Android dal PC.

## Installazione rapida

L'installer è un singolo file autoestraente per Linux x86-64, simile nell'uso a un AppImage ma orientato all'installazione di un servizio utente. Non richiede root per l'installazione di Innesto; l'eventuale installazione dei pacchetti di sistema usa `sudo` solo dopo conferma.

### Scarica o costruisci il pacchetto

Se è disponibile una release, scarica `Innesto-linux-x86_64-vX.Y.Z.run` e il relativo file `.sha256`. Per costruirlo dal repository:

```bash
git clone https://github.com/samuele-brusegan/innesto.git
cd innesto
bash packaging/build-release.sh
```

L'artifact viene creato in `dist/`, ad esempio `dist/Innesto-linux-x86_64-v0.2.0.run`.

### Installa sul PC

```bash
chmod +x Innesto-linux-x86_64-v*.run
./Innesto-linux-x86_64-v*.run
```

L'installer:

1. verifica le dipendenze e, su Debian/Ubuntu, propone di installarle con `apt`;
2. copia il programma in `~/.local/share/innesto/app`;
3. installa il client desktop nel menu applicazioni e lo script **Invia con Innesto** per Nautilus;
4. crea certificato e token in `~/.config/innesto`;
5. scrive e avvia il servizio utente `innesto.service`;
6. genera un profilo privato di associazione;
7. copia `Innesto.apk` nella cartella Scaricati oppure, se è collegato un solo telefono ADB autorizzato, propone installazione e associazione automatiche.

Opzioni utili:

| Opzione | Effetto |
| --- | --- |
| `--ip 192.168.1.20` | usa un IPv4 specifico nel certificato TLS |
| `--yes` | accetta le risposte predefinite |
| `--skip-deps` | non verificare né installare le dipendenze |
| `--no-adb` | non proporre l'installazione Android via ADB |
| `--adb SERIALE` | sceglie il dispositivo quando più telefoni sono collegati |
| `--no-service` | installa senza avviare systemd utente |
| `--regenerate-cert` | rigenera il certificato se l'indirizzo IP è cambiato |

L'indirizzo IP è incluso nel certificato TLS. È consigliabile riservare l'IP del PC nel router.

### Dipendenze su Debian/Ubuntu

L'installer propone questi pacchetti quando mancano:

```bash
sudo apt install python3-gi gir1.2-gtk-3.0 gir1.2-gstreamer-1.0 \
  python3-psutil python3-pil bluez openssl curl tar ca-certificates \
  gstreamer1.0-pipewire gstreamer1.0-plugins-base gstreamer1.0-plugins-good \
  pulseaudio-utils zenity wl-clipboard gnome-screenshot \
  gnome-shell-extension-gsconnect
```

Su altre distribuzioni installa i pacchetti equivalenti. Rust, Cargo e Android SDK servono solo per compilare il pacchetto, non per installare un artifact già pronto.

## Prima associazione

### Procedura guidata via USB

È la procedura più semplice se il debug Android è già autorizzato:

1. collega il telefono via USB o debug wireless;
2. lascia un solo dispositivo ADB collegato e autorizza il PC sul telefono;
3. esegui l'installer e conferma l'installazione Android;
4. l'APK viene installato, il profilo viene copiato nella cartella privata dell'app e importato al primo avvio.

Al termine la copia locale del profilo viene eliminata automaticamente se l'importazione risulta completata.

### Procedura manuale

1. Installa `Innesto.apk` sul telefono.
2. Sul PC apri **Innesto → Scambio → Associa telefono**. In alternativa usa il profilo già generato dall'installer in `~/.config/innesto/profile-*.json`.
3. Trasferisci il file JSON solo con un canale privato: USB, condivisione cifrata o altro supporto fidato.
4. Sul telefono apri **Innesto → Associa un PC** e seleziona il file.
5. Elimina le copie del profilo dopo l'importazione.

Il profilo contiene token e certificato del proprietario: chi lo possiede può controllare il PC. Non pubblicarlo e non inviarlo su chat o cloud non fidati.

Per usare il trasporto Bluetooth, il multipoint delle cuffie o il vivavoce, associa telefono e PC anche dalle normali impostazioni Bluetooth dei due sistemi. In Android il tipo di collegamento si sceglie dalla scheda del PC: **Wi-Fi o Bluetooth** oppure **Solo Bluetooth**.

## Come funziona

```text
App Android
   │
   ├─ HTTPS TLS 1.3, porta 8743
   └─ Bluetooth RFCOMM, stesso protocollo applicativo
            │
            ▼
      server.py sul PC
            │
            ├─ GNOME Shell, Mutter, logind e AT-SPI
            ├─ BlueZ e PipeWire/PulseAudio
            └─ cartelle di scambio in ~/.local/share/innesto

Companion desktop Rust/eframe
   └─ ADB + scrcpy verso Android
```

- Il servizio usa TLS 1.3 con certificato autofirmato e SAN uguale all'IPv4 configurato.
- Il token proprietario è casuale, salvato solo nell'utente Linux e cifrato sul telefono con Android Keystore.
- Le richieste Bluetooth usano lo stesso certificato e le stesse autorizzazioni di quelle TCP/IP.
- La pubblicazione mDNS in chiaro è disattivata: i PC vengono aggiunti solo importando esplicitamente un profilo.
- La porta 8743 non va esposta su Internet né inoltrata dal router.

## Uso

### File, testo e continuità

- **Android → PC:** **Scambio → Invia file al PC** oppure condivisione di un singolo file con Innesto. I file arrivano in `~/.local/share/innesto/Ricevuti`; i duplicati ricevono un prefisso numerico.
- **PC → Android:** trascina i file nel client desktop oppure usa **Invia con Innesto** in Nautilus. Sul telefono scegli **Scambio → Ricevi file dal PC**.
- Il limite è 256 MiB per file. I download interrotti possono riprendere se il file sorgente non è cambiato.
- **Copia una cartella** invia al PC i file nuovi o modificati al primo livello della cartella scelta, su rete non a consumo. Android pianifica il controllo circa ogni 30 minuti; le eliminazioni non vengono propagate.
- Link, testo e immagini possono passare da una parte all'altra. I link inviati al PC richiedono conferma prima dell'apertura.
- Foto e scansioni restano nella galleria Android; il PC riceve la foto oppure un PDF in scala di grigi a pagina singola.

### Desktop live e secondo schermo

**Controlla il desktop** mostra un monitor GNOME esistente fino a circa 8 fps e include controlli per puntatore, clic, Invio, Backspace e testo. La sessione termina chiudendo la vista o bloccando il PC.

**Secondo schermo** crea invece un monitor virtuale Mutter adattato alle proporzioni orizzontali del telefono. La vista è solo video a schermo intero: non invia input, perché tastiera e mouse restano quelli del PC. La **X** in alto a destra chiude la vista e rimuove il monitor virtuale.

Queste funzioni richiedono GNOME/Wayland, Mutter, PyGObject e i plugin GStreamer PipeWire. La banda Bluetooth può rendere il video lento o scattoso; la rete locale è preferibile.

### Audio e chiamate

- Con cuffie associate a entrambi i dispositivi, **Audio automatico** osserva i flussi del PC e prova a spostare le cuffie quando il PC produce audio.
- Se lo spostamento diretto non riesce, Innesto può inoltrare l'audio del PC via TLS. Il relay stereo comprime i blocchi e adatta frequenza e buffer alla latenza.
- **Microfono cuffie nel relay** abilita il canale vocale PCM mono 16 kHz. Seleziona `InnestoMic` come ingresso nelle app del PC. Il microfono può trasmettere per tutta la sessione voce: fermalo dalla notifica quando non serve.
- **Microfono del telefono → PC** usa il microfono integrato anche senza cuffie e termina con Ferma o all'inizio di una chiamata.
- Per usare il PC come vivavoce serve il profilo Bluetooth HFP/HSP. Associa il telefono, scegli il PC come uscita durante la chiamata e attiva **Audio sul PC** dal client desktop.
- Per far comparire il PC tra le uscite multimediali Android serve il ricevitore A2DP del PC. `mpris-export.conf` documenta l'integrazione AVRCP/MPRIS per GNOME.

### Controllare Android dal computer

Il client desktop usa un runtime scrcpy verificato tramite SHA-256, scaricato al primo utilizzo. Serve un solo dispositivo ADB autorizzato, via USB o debug wireless.

Puoi aprire lo schermo del telefono, usarlo a display spento, farlo squillare, aprire notifiche, messaggi, tastierino, impostazioni Bluetooth e hotspot, scattare foto o acquisire una scansione. Il debug Android concede privilegi estesi: autorizza solo computer fidati.

La condivisione appunti dura 15 minuti e può includere password o codici. Usala solo su dispositivi fidati e interrompila quando non serve.

### Automazioni Android

- Il widget e i riquadri rapidi possono bloccare il PC, controllare i monitor, aprire il desktop live o fermare l'audio.
- L'inoltro delle notifiche richiede l'accesso alle notifiche Android; titoli e testi delle app selezionate possono comparire nei banner e nella cronologia GNOME.
- La sincronizzazione Non disturbare modifica i banner di GNOME seguendo il telefono.
- Il blocco di prossimità usa un beacon BLE casuale. Il PC si arma solo dopo aver rilevato il telefono e blocca una volta dopo circa 35 secondi senza segnale sufficiente. È una misura opportunistica: interferenze o risparmio energetico possono causare un blocco, e la prossimità non viene mai usata per sbloccare.
- L'hotspot automatico richiede debug autorizzato via USB, NetworkManager e la casella corrispondente su PC e telefono. Il traffico può consumare dati mobili.

### Videocamera e anteprima

**Videocamera per il PC** invia un flusso MJPEG in primo piano. Per visualizzarlo:

```bash
python3 ~/.local/share/innesto/app/video.py --view
```

Se esiste un dispositivo v4l2loopback dedicato, sostituisci `VIDEO` con il suo percorso:

```bash
python3 ~/.local/share/innesto/app/video.py |
  ffmpeg -f mjpeg -framerate 8 -i pipe:0 -vf format=yuv420p -f v4l2 VIDEO
```

Non è un driver di sistema e non registra su disco. Per `--view` serve `ffplay`.

**Anteprima schermo** richiede `gnome-screenshot` e Pillow. Restituisce un JPEG fino a 1920 × 1200 solo a sessione sbloccata; il servizio verifica il blocco prima e dopo la cattura e risponde HTTP 423 se la sessione è bloccata.

### Profili familiari limitati

Il profilo proprietario non va condiviso. Per accessi ridotti:

```bash
python3 ~/.local/share/innesto/app/access.py grant cucina --role media
python3 ~/.local/share/innesto/app/access.py list
python3 ~/.local/share/innesto/app/access.py revoke cucina
```

- `status`: lettura dello stato;
- `media`: stato più controlli multimediali;
- durata: 30 giorni;
- niente desktop, password, file, fotocamera, Bluetooth, sblocco o elenco applicazioni.

Reimmettere un profilo con lo stesso nome invalida il precedente. Usa nomi distinti per persone e dispositivi diversi e utenti Android separati su telefoni condivisi.

### Agente portatile sperimentale

`portable.py` è un agente ridotto per Windows e Linux non GNOME. Supporta stato, blocco e monitor dove disponibili; non supporta in modo universale desktop live, audio, Bluetooth o sblocco. Richiede Python 3, psutil e cryptography. Usalo solo su rete privata e preferisci profili limitati su dispositivi condivisi.

## Sicurezza

- Il token proprietario equivale a una password amministrativa del PC: consente desktop live, file, input, audio e sblocco.
- Il file `profile-*.json` contiene il token in chiaro. Trasferiscilo privatamente ed eliminalo dopo l'importazione.
- La password per lo sblocco transita solo nel canale TLS, viene verificata con PAM e non viene registrata dal server. C'è al massimo un tentativo ogni 10 secondi.
- Il salvataggio facoltativo della password sul telefono usa AES-GCM e richiede biometria forte per ogni operazione.
- L'anteprima e il desktop live sono disponibili solo al proprietario e vengono rifiutati o chiusi quando la sessione è bloccata.
- Le notifiche, gli appunti e il microfono possono contenere dati sensibili: attivali solo quando necessario.
- Il debug Android permette controllo esteso del telefono. Revoca le autorizzazioni ADB dei computer non più usati.
- Per revocare l'accesso proprietario: arresta il servizio, elimina `~/.config/innesto/token`, riavvia il servizio e riassocia i dispositivi legittimi.

## API locale

Esempio di accesso dal PC:

```bash
innesto_api() {
  local dir="$HOME/.config/innesto"
  source "$dir/network"
  printf 'Authorization: Bearer %s\n' "$(< "$dir/token")" |
    curl --fail-with-body --cacert "$dir/cert.pem" -H @- -X "$1" \
      "https://$INNESTO_IP:8743/$2"
}

innesto_api GET status
innesto_api GET bluetooth
innesto_api POST screen/on
innesto_api POST screen/off
innesto_api POST lock
```

Endpoint principali:

| Endpoint | Uso |
| --- | --- |
| `GET /status` | stato sessione, monitor, app, audio, batteria e risorse |
| `GET /bluetooth` | periferiche Bluetooth associate e stato connessione |
| `POST /bluetooth/MAC/connect` / `disconnect` | collega o scollega una periferica già associata |
| `GET/POST /drop/...` | file, testo, link, notifiche e continuità |
| `GET /preview` | anteprima JPEG della sessione sbloccata |
| `GET /live` | desktop live o monitor virtuale |
| `POST /input` | input per una sessione desktop live attiva |
| `POST /media/toggle` / `previous` / `next` | controlli MPRIS |
| `POST /unlock` | sblocco PAM con password, solo proprietario |
| `GET/POST /audio/...` | relay e microfono |
| `GET/POST /proximity` | stato e configurazione del blocco di prossimità |

Le risposte sono JSON salvo stream audio/video e anteprime. Gli endpoint sensibili richiedono il token proprietario; i profili familiari sono limitati come descritto sopra.

## Sviluppo

### Struttura

| Percorso | Contenuto |
| --- | --- |
| `server.py`, `access.py`, `exchange.py`, `radio.py` | servizio HTTPS, autorizzazioni, trasferimenti e trasporto Bluetooth |
| `desktop.py`, `pcstate.py`, `soundbridge.py`, `proximity.py` | integrazione GNOME, stato, audio e prossimità |
| `hub.py` | launcher GTK e integrazione Nautilus |
| `client/` | companion desktop Rust/eframe e backend CLI |
| `android/` | app Android scritta in Java senza dipendenze esterne di build |
| `packaging/` | build dell'installer, bundle Play e pubblicazione API |
| `store/` | testi e immagini della scheda Play Store |
| `docs/screenshots/` | immagini usate nel README |

### Verifica

```bash
python3 -m unittest
cargo check --locked --manifest-path client/Cargo.toml
bash android/build.sh
bash android/build-bundle.sh
bash packaging/build-release.sh
```

Per compilare Android servono `ANDROID_HOME`, platform `android-37.0`, build-tools 35.0.0, JDK, zip e `apksigner`. Con un solo dispositivo collegato si può passare il seriale:

```bash
bash android/build.sh SERIALE_ADB
```

### Installer

`packaging/build-release.sh` compila il client Rust e l'APK, raccoglie i moduli Python e produce:

- `dist/Innesto-linux-x86_64-vX.Y.Z.run`
- `dist/Innesto-linux-x86_64-vX.Y.Z.run.sha256`

Il file `.run` contiene un archivio tar.gz incorporato e avvia `packaging/install.py`. L'installazione resta interamente nella home dell'utente.

La chiave di firma Android viene generata in `~/.config/innesto/android.jks` alla prima build. Conservala al sicuro se pubblichi release: gli aggiornamenti APK e gli upload key di Play devono mantenere la stessa firma.

### Android App Bundle e Play Store

Per la distribuzione sul Play Store usa:

```bash
bash android/build-bundle.sh
```

Lo script crea e verifica `android/build/Innesto.aab`, firmato con la stessa chiave usata dagli APK, più `Innesto.apks` per le verifiche locali con `bundletool`. La versione pubblica deve avere `versionCode` crescente e almeno `targetSdkVersion` 36.

I materiali della scheda sono versionati in `store/`:

- `store/listing/it-IT/` e `store/listing/en-US/` per titolo, descrizioni e note di rilascio;
- `store/assets/` per icona 512 × 512, feature graphic 1024 × 500, banner TV e screenshot;
- `packaging/generate-store-assets.py` rigenera le immagini derivate.

La privacy è pubblicata in [`PRIVACY.md`](PRIVACY.md). Per caricare una release tramite Android Publisher API serve un service account Google Cloud collegato alla Play Console con permesso di gestione release, poi:

```bash
python3 packaging/play_publish.py \
  --service-account /percorso/service-account.json \
  --track internal \
  --status draft
```

Senza `--commit` lo script prepara e valida una edit senza pubblicarla. Per inviarla davvero aggiungi `--commit`; usa `--status completed` solo quando tester, privacy, classificazione e dichiarazioni obbligatorie sono stati configurati nella Play Console. L'API non crea la prima applicazione né gestisce tutti i questionari: la prima creazione, l'elenco tester e alcune dichiarazioni sensibili restano passaggi manuali nella console.

## Risoluzione dei problemi

### Il servizio non risponde

```bash
systemctl --user status innesto.service
journalctl --user -u innesto.service -f
```

Verifica che l'IP in `~/.config/innesto/network` sia quello attuale e che nessun altro processo usi la porta 8743.

### Il telefono non raggiunge il PC dopo un cambio di rete

Il certificato contiene l'IPv4 originale. Riserva l'IP nel router oppure reinstalla/riconfigura con:

```bash
./Innesto-linux-x86_64-v*.run --ip NUOVO_IP --regenerate-cert
```

Poi importa di nuovo il profilo sul telefono. Se il token è invariato, l'app aggiorna il certificato del profilo esistente; se il token è diverso, il profilo non viene sovrascritto per sicurezza.

### Bluetooth non disponibile

Controlla che il telefono sia associato al PC nelle impostazioni Bluetooth di entrambi i sistemi, che BlueZ sia attivo e che il profilo importato includa gli indirizzi degli adattatori. I profili creati prima dell'introduzione del trasporto Bluetooth vanno aggiornati aprendo una volta il PC sulla rete locale oppure reimportando il profilo.

### Il client desktop non trova il telefono

Serve esattamente un dispositivo `adb devices` nello stato `device`. Scollega emulatori o altri telefoni, autorizza il debug e riprova. Per il primo controllo via USB il telefono mostra una richiesta di autorizzazione.

### Desktop live o secondo schermo assenti

Sono supportati solo GNOME/Wayland con Mutter e sessione sbloccata. Verifica `gstreamer1.0-pipewire`, `gstreamer1.0-plugins-base`, `gstreamer1.0-plugins-good` e che il servizio sia avviato dentro la sessione grafica.

---

Progetto personale in sviluppo attivo. Le integrazioni GNOME, Android e Bluetooth dipendono dal comportamento delle singole distribuzioni, versioni Android e firmware delle periferiche.
