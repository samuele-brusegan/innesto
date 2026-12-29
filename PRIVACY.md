# Privacy di Innesto

Ultimo aggiornamento: 29 dicembre 2026

Innesto è un'applicazione di collegamento diretto tra un telefono Android e uno o più PC controllati dall'utente. Non richiede un account Innesto, non usa server cloud gestiti dallo sviluppatore, non contiene pubblicità e non include strumenti di analisi o tracciamento di terze parti.

## Dati trattati

A seconda delle funzioni attivate dall'utente, Innesto può trattare localmente o trasmettere ai dispositivi associati:

- file selezionati o ricevuti dall'utente;
- indirizzi di rete, nomi dei dispositivi e identificatori Bluetooth necessari al collegamento;
- stato del PC, applicazioni aperte, volume, riproduzione multimediale e informazioni di sistema;
- testo degli appunti, solo quando la sincronizzazione viene attivata e per il periodo indicato nell'app;
- audio del PC e microfono delle cuffie o del telefono, solo durante il ponte audio richiesto dall'utente;
- immagini della fotocamera, solo durante la visualizzazione esplicitamente avviata dall'utente;
- immagini dello schermo e input di mouse/tastiera, solo durante una sessione di controllo desktop attiva;
- notifiche del telefono, solo se l'utente concede manualmente l'accesso alle notifiche e abilita l'inoltro;
- password di sblocco del PC, inviata solo nel canale cifrato verso il PC associato e non registrata dal server Innesto.

## Come avviene la comunicazione

La comunicazione avviene direttamente tra i dispositivi associati, nella rete locale oppure tramite Bluetooth. L'accesso è protetto da un token segreto e da un certificato TLS generato sul PC durante l'associazione. Il telefono conserva il profilo di associazione per riconoscere il PC.

La password di sblocco può essere salvata facoltativamente sul telefono; in tal caso è protetta con cifratura e richiede l'autenticazione biometrica per l'uso. Se non viene salvata, deve essere digitata a ogni richiesta.

## Conservazione

I profili, i certificati e le impostazioni restano sui dispositivi dell'utente fino alla loro eliminazione. I file trasferiti restano nelle cartelle scelte o gestite dai dispositivi mittente e destinatario. Lo sviluppatore non riceve né conserva copie dei contenuti.

## Condivisione con terze parti

Innesto non vende né condivide dati personali con terze parti. Eventuali dati presenti nel flusso di rete restano tra i dispositivi associati dell'utente, salvo diversa configurazione della rete o del sistema operativo effettuata dall'utente stesso.

## Controllo ed eliminazione

L'utente può interrompere le singole funzioni dall'app, revocare i permessi Android, eliminare un profilo di associazione o disinstallare l'applicazione. Sul PC è possibile rimuovere configurazione, token e certificati eliminando la cartella di configurazione di Innesto. Dopo la rimozione del profilo sarà necessaria una nuova associazione.

## Sicurezza

Il token del proprietario consente azioni sensibili come controllo desktop, trasferimento file, input, audio e sblocco. Deve quindi essere trattato come una password amministrativa. Si consiglia di usare Innesto solo su reti e dispositivi fidati e di mantenere aggiornati Android e il sistema operativo del PC.

## Contatti

Per domande sulla privacy o sul funzionamento dell'app: samuele.brusegan@gmail.com
