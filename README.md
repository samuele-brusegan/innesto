# Innesto

Controllo di una sessione GNOME da Android e via HTTPS. Il pannello desktop usa GSConnect per i dispositivi associati. Il servizio HTTPS controlla direttamente il PC su cui gira, anche a pannello chiuso.

## Associa un PC

Sul computer, avvia l'agente e poi esegui `python3 access.py pair` (oppure `python access.py pair` su Windows). Il comando stampa il percorso del file di associazione. Trasferisci il file in privato sul telefono e, nella scheda PC, scegli **Cambia PC → Associa PC da file**. L'app seleziona il nuovo computer appena importato. Usa lo stesso menu per tornare agli altri PC.

Il file contiene il certificato del server e il token del proprietario. Elimina le copie dopo l'importazione. Per un accesso familiare limitato usa i profili qui sotto.

## Computer e familiari

Ogni server usa il proprio indirizzo IPv4, certificato e token. Dalla cartella del progetto sul computer da collegare genera il file adatto.

- `python3 access.py owner` esporta il profilo completo del proprietario, solo per il tuo telefono personale.
- `python3 access.py grant cucina --role media` concede stato ridotto e controlli multimediali per 30 giorni. Con `--role status` concede solo la lettura. Sono visibili i metadati dei lettori anche a PC bloccato. Niente desktop, password, elenco app, camera, Bluetooth o blocco. Usa nomi distinti per ciascuna persona e dispositivo.
- `python3 access.py list` mostra le autorizzazioni e `python3 access.py revoke cucina` revoca quella specifica. Riemettere un profilo con lo stesso nome invalida il precedente.

Il JSON contiene un segreto in chiaro. Trasferiscilo via USB privata o un canale cifrato, importalo da **Automazioni → Cambia PC** e cancella le copie. Non condividere il profilo owner. Sul telefono i token sono cifrati con Android Keystore. Un solo profilo per IPv4. Il cambio ferma l'audio automatico. Usa utenti Android separati se lo stesso telefono è condiviso. La pausa sospende i comandi Innesto del telefono per 15, 30, 60 o 120 minuti. Non disassocia GSConnect o il Bluetooth di sistema. Riavvia l'audio manualmente alla fine della pausa.

## Schermi, sicurezza e videocamera

Apri Controlla il desktop e scegli il monitor GNOME. Per cambiarlo chiudi e riapri la vista. L'API usa X-Monitor con un connettore elencato in GET /status. Spegni e riaccendi restano globali.

Lo sblocco richiede il token owner e la password dell'utente Linux attivo. Richiede python3-pam e logind. La password transita nel canale TLS, viene verificata da PAM sul computer e non viene registrata dal server. Massimo un tentativo ogni 10 secondi. Il salvataggio facoltativo sul telefono usa AES-GCM e biometria forte per ogni operazione. La biometria può essere diversa dall'impronta. Usa solo profili di PC fidati.

Apri **Videocamera per il PC**, concedi il permesso e riapri la funzione. Sul PC esegui `python3 video.py --view` per vedere il flusso o cattura la finestra con OBS. Se esiste già un dispositivo v4l2loopback dedicato, sostituisci VIDEO con il suo percorso in `python3 video.py | ffmpeg -f mjpeg -framerate 8 -i pipe:0 -vf format=yuv420p -f v4l2 VIDEO`. La fotocamera posteriore trasmette solo in primo piano. È un ingresso video MJPEG, non un driver di sistema. Nessuna registrazione su disco. La modalità multipoint va abilitata solo sugli accessori compatibili. Il firmware decide quale sorgente riprodurre.

## Agente portabile sperimentale

Su una macchina diversa, con Python 3, psutil e cryptography, copia portable.py e access.py. Avvia `python portable.py IP_DEL_PC` una volta e poi `python portable.py`. Usa il profilo owner generato da access.py. Richiede una rete privata. Supporta stato e blocco su Windows e Linux con logind. Monitor via Win32 o X11 con xset. Nessun supporto universale per compositor Wayland, desktop live, audio o sblocco in questo agente. Android TV ha una voce launcher sperimentale. Usa profili limitati sulle TV condivise.

## Installazione su GNOME

Servono Python 3 con PyGObject, GTK 4, Mutter, GSConnect, OpenSSL, BlueZ e systemd utente. Il servizio presuppone il checkout in ~/agent/innesto. Sostituisci l'indirizzo con quello del PC e riservalo sul router.

```bash
cd ~/agent/innesto
install -d -m 700 ~/.config/innesto
echo INNESTO_IP=192.168.1.2 > ~/.config/innesto/network
systemctl --user enable --now "$PWD/innesto.service"
python3 innesto.py
```

Per autorizzare comandi via GSConnect spunta il dispositivo nel pannello. Revocali prima di spostare il file. I comandi preesistenti di GSConnect restano indipendenti.

## API

```bash
innesto_api() {
  local dir="$HOME/.config/innesto"
  source "$dir/network"
  printf 'Authorization: Bearer %s\n' "$(< "$dir/token")" |
    curl --fail-with-body --cacert "$dir/cert.pem" -H @- -X "$1" "https://$INNESTO_IP:8743/$2"
}
innesto_api GET status
innesto_api GET computers
innesto_api GET devices
innesto_api GET bluetooth
innesto_api POST screen/on
```

Altri POST disponibili su /lock, /screen/off, /bluetooth/MAC/connect e /bluetooth/MAC/disconnect. Usa il MAC restituito da GET /bluetooth. Solo periferiche già associate. Lo schermo si riattiva con l'input. Spegnerlo non blocca la sessione. Accenderlo non sblocca il PC. Il campo screensaver indica l'attività del salvaschermo.

Il token concede tutti i comandi. Custodiscilo come una password. Per revocarlo arresta il servizio, elimina ~/.config/innesto/token e riavvia il servizio. Per disattivare l'API usa systemctl --user disable --now innesto.service. Non inoltrare la porta dal router.

## Stato e multimedialità

`innesto_api GET status` restituisce un oggetto JSON. Richiede python3-psutil e gir1.2-atspi-2.0. Il token dà accesso anche ai metadati a PC bloccato. La schermata PC aggiorna lo stato ogni dieci secondi quando visibile.

- `locked` da logind, `screen_off` e `screen_active` da Mutter, `screensaver` da GNOME.
- `open_apps` elenca le applicazioni con elementi di primo livello visibili ad AT-SPI. Può includere processi ausiliari o omettere applicazioni prive di accessibilità.
- `now_playing` contiene player, stato, titolo, artisti, album e durata in secondi se pubblicati via MPRIS. `players` include anche i lettori in pausa. `audio_apps` indica flussi aperti e non silenziati, anche senza metadati.
- `audio_output`, `bluetooth_receiver`, `relay`, `hostname`, `idle_s`, `uptime_s`, `cpu_percent`, `ram_percent`, `battery_percent`, `charging`. Valori non disponibili sono null.
- POST /media/toggle, /media/previous e /media/next agiscono sul primo lettore in riproduzione, altrimenti sul primo disponibile.

Il servizio usa TLS 1.3. La pubblicazione mDNS in chiaro è disattivata. Il rilevamento dei profili si basa su computer importati esplicitamente.

Per usare il PC tra le uscite Android scegli Audio → Uscita audio Bluetooth del PC e conferma il codice su entrambi i dispositivi. Richiede il profilo ricevitore A2DP del PC. Se già associato, selezionalo nel pannello audio Android. Per esportare i lettori AVRCP a GNOME installa mpris-export.conf in ~/.config/systemd/user/mpris-proxy.service.d/innesto.conf ed esegui systemctl --user daemon-reload e systemctl --user restart mpris-proxy.

## Uso quotidiano senza aprire l'app

- In **Automazioni** aggiungi alla Home il widget con blocco PC, accensione o spegnimento del monitor e accesso diretto al desktop live. Tocca l'intestazione per aggiornare lo stato. Il launcher richiede conferma.
- Nel pannello rapido Android usa **Blocca PC**, **Schermo PC** e **Audio PC**. I primi due inviano il comando direttamente al PC. Audio avvia o ferma lo switch stereo per le cuffie preferite. Se hai una sola cuffia compatibile viene selezionata automaticamente. Con più cuffie scegli prima Auto nella scheda Audio.
- In **Audio** abilita l'avvio automatico per riprendere lo switch stereo al riavvio e alla connessione delle cuffie. Ferma sospende l'automazione fino all'avvio manuale o al riavvio del telefono. Disattiva la casella per disabilitarla stabilmente. Android può limitare i servizi in background. L'automazione non accende mai il microfono.
- Il PC e il telefono devono essere raggiungibili sulla rete configurata. Per usare i comandi diretti basta tenere installata l'app.

## Audio automatico

Installa pulseaudio-utils e usa PipeWire con pipewire-pulse oppure PulseAudio. Con le cuffie associate a entrambi i dispositivi e collegate al telefono, premi **Auto** sotto Audio automatico. La notifica indica lo stato e permette di fermare il servizio. Il controllo va riattivato dopo un riavvio. I pulsanti Bluetooth manuali lo fermano.

- Il telefono controlla ogni due secondi se il PC ha flussi audio attivi, non sospesi e non silenziati. Un'app che mantiene aperto un flusso silenzioso può attivare lo switch.
- Innesto prova a spostare le cuffie sul PC e seleziona l'uscita Bluetooth. Se il tentativo fallisce, ripristina le cuffie sul telefono e inoltra l'audio del PC via TLS. La distanza non viene misurata.
- **Relay Wi-Fi** salta il tentativo diretto e rimane attivo fino allo stop. In modalità Auto il relay si ferma dopo circa 12 secondi senza flussi attivi. Una connessione diretta riuscita rimane sul PC.
- Per la voce seleziona **Microfono cuffie nel relay**, concedi il permesso Android e premi di nuovo Auto o Relay Wi-Fi. Seleziona **InnestoMic** come ingresso nell'app del PC. Il profilo voce usa PCM mono 16 kHz in entrambe le direzioni, quello stereo 48 kHz solo in ascolto. Il microfono può trasmettere per tutta la sessione voce anche senza app in ascolto. Ferma il servizio dalla notifica a fine utilizzo.
- Il relay trasferisce l'audio dell'uscita predefinita, anche con desktop bloccato. Usa solo su rete fidata. Chi possiede il token HTTPS può richiedere il flusso audio del PC. Il servizio non salva registrazioni.

## Desktop live e comandi rapidi

Su GNOME Wayland il pulsante Desktop live apre il monitor principale a 1280 × 720, fino a 8 fps. Servono Mutter, python3-gi, gir1.2-gstreamer-1.0, gstreamer1.0-pipewire, gstreamer1.0-plugins-base e gstreamer1.0-plugins-good. Trascina sul video per muovere il puntatore. Usa i tasti per clic, invio e cancellazione o invia fino a 120 caratteri alla finestra attiva. Chiudendo la vista o bloccando GNOME termina la sessione. Il token del PC permette di aprire la sessione e controllare il desktop sbloccato. Non condividerlo.

Dal fondo della schermata Android scegli **Aggiungi ai comandi rapidi** e conferma nel sistema. Il riquadro apre i comandi di blocco, schermo, desktop e arresto audio.

## Ritorno, chiamate e microfono del telefono

In Auto, dopo 12 secondi senza flussi attivi le cuffie passate al PC tornano al telefono. Se Android segnala una chiamata, Innesto dà precedenza al telefono. Al termine riprende il controllo dei flussi. Il PC può continuare a riprodurre sulle casse. Il relay stereo comprime i blocchi con zlib e passa da 48 a 24 kHz sopra 75 ms di latenza TCP, tornando a 48 kHz sotto 35 ms. Il buffer richiesto ad Android varia tra 40 e 120 ms.

**Microfono del telefono → PC** usa il microfono integrato del telefono anche senza cuffie. Autorizza Android e ripremi il pulsante. Seleziona InnestoMic sul PC. Il flusso termina con Ferma o quando inizia una chiamata. Le modalità audio sono alternative.

## Blocco di prossimità

Attivalo dal telefono con Bluetooth e notifiche autorizzati. Se richiesto, ripremi dopo i permessi. Il PC cerca un identificativo BLE casuale e si arma solo dopo averlo rilevato con segnale almeno pari a -82 dBm. Senza segnale sufficiente per 35 secondi blocca la sessione una volta. Se non trova il telefono entro 45 secondi si disattiva. Per annullare usa Disattiva nella notifica mentre il PC è raggiungibile. Anche interferenze, risparmio energetico e arresto dell'app possono causare un blocco. La distanza è indicativa e non viene mai usata per sbloccare il PC.

## Anteprima schermo

Installa gnome-screenshot e python3-pil sul PC. Sul telefono scegli **Anteprima schermo** e usa **Aggiorna anteprima** per acquisire un nuovo fotogramma. GET /preview restituisce un JPEG di tutti i monitor fino a 1920 × 1200. Chi possiede il token può vedere il desktop sbloccato. Il servizio verifica il blocco prima e dopo la cattura e risponde con HTTP 423 a sessione bloccata. Un'immagine già caricata resta visibile fino all'aggiornamento o alla chiusura. Passando a un'altra app l'anteprima si chiude.

## Android

Con SDK 37.0, build-tools 35.0.0, JDK, zip e ANDROID_HOME esegui `bash android/build.sh SERIAL_ADB`. La build non invia più il token tramite intent. Usa il profilo privato al primo avvio. Il certificato del server GNOME dura 730 giorni.

Il passaggio automatico richiede Android API 37 o superiore, Bluetooth attivo e una periferica già abbinata a entrambi i dispositivi. Autorizza una volta ogni periferica per Innesto tramite Companion Device Manager. Sul Poco F7 in debug wireless, sostituisci MAC con l'indirizzo restituito da GET /bluetooth e SERIAL con il dispositivo ADB.

```sh
adb -s SERIAL shell cmd companiondevice associate 0 it.brusegan.innesto MAC
```

Aggiorna il pannello e premi Usa sul PC o Usa sul telefono. Innesto rilascia la periferica sulla sorgente, la collega alla destinazione e controlla lo stato dei due dispositivi. In caso di errore tenta il ripristino. La verifica Android riguarda il collegamento Bluetooth, non la riproduzione audio. Dopo la configurazione ADB non serve più.

Test locali con `python3 -m unittest`.
