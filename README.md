# Innesto

Controllo di una sessione GNOME da Android e via HTTPS. Il pannello desktop usa GSConnect per i dispositivi associati. Il servizio HTTPS controlla direttamente il PC su cui gira, anche a pannello chiuso.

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

## Anteprima schermo

Installa gnome-screenshot e python3-pil sul PC. Sul telefono scegli **Anteprima schermo** e usa **Aggiorna anteprima** per acquisire un nuovo fotogramma. GET /preview restituisce un JPEG di tutti i monitor fino a 1920 × 1200. Chi possiede il token può vedere il desktop sbloccato. Il servizio verifica il blocco prima e dopo la cattura e risponde con HTTP 423 a sessione bloccata. Un'immagine già caricata resta visibile fino all'aggiornamento o alla chiusura. Passando a un'altra app l'anteprima si chiude.

## Android

Con SDK 37.0, build-tools 35.0.0, JDK, zip e ANDROID_HOME configurati, esegui `bash android/build.sh SERIAL_ADB` con un dispositivo autorizzato. Il certificato pubblico del PC viene incluso nell'APK. Al primo avvio ADB configura indirizzo e token. Dopo una rotazione cancella i dati dell'app e ripeti l'installazione. Se cambia IP rigenera il certificato con il nuovo indirizzo prima di ricompilare. Il certificato dura 730 giorni.

Il passaggio automatico richiede Android API 37 o superiore, Bluetooth attivo e una periferica già abbinata a entrambi i dispositivi. Autorizza una volta ogni periferica per Innesto tramite Companion Device Manager. Sul Poco F7 in debug wireless, sostituisci MAC con l'indirizzo restituito da GET /bluetooth e SERIAL con il dispositivo ADB.

```sh
adb -s SERIAL shell cmd companiondevice associate 0 it.brusegan.innesto MAC
```

Aggiorna il pannello e premi Usa sul PC o Usa sul telefono. Innesto rilascia la periferica sulla sorgente, la collega alla destinazione e controlla lo stato dei due dispositivi. In caso di errore tenta il ripristino. La verifica Android riguarda il collegamento Bluetooth, non la riproduzione audio. Dopo la configurazione ADB non serve più.

Test locali con `python3 -m unittest`.
