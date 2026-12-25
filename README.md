# NanoVoice

*English, in short:* an Android voice assistant, in Italian, for a self-hosted [NanoClaw](https://github.com/nanocoai/nanoclaw) agent. Simple requests (time, date, timers, alarms, apps, calls, music, notes) are handled on the phone, offline; the rest goes to your NanoClaw instance over a token-protected WebSocket. Speech recognition and synthesis run on the phone. The server side is the `add-voice` skill of [skills-for-nanoclaw](https://github.com/olac-acul/skills-for-nanoclaw). Apache-2.0. The rest of this document is in Italian.

Assistente vocale Android per [NanoClaw](https://github.com/nanocoai/nanoclaw). Le richieste semplici (ora, data, timer, sveglia, aprire un'app,
preparare una chiamata) sono gestite sul telefono, anche offline; le altre vanno a un'istanza NanoClaw self-hosted.

Stato: **Fasi 1-5 complete** (chat, router locale, NanoClaw via WebSocket, voce offline, assistente di sistema, azioni
locali, risveglio push). Sono presenti anche parola di attivazione, classificatore sul telefono, Parakeet opzionale,
musica, foto e scanner di codici a barre. Il modello linguistico locale resta da valutare.
Modifica e cancellazione di singoli eventi del calendario sono implementate; manca la prova su un dispositivo.

## Installare l'app

Serve un telefono Android 8 o successivo (arm64) e un server NanoClaw con la skill `add-voice` di
[skills-for-nanoclaw](https://github.com/olac-acul/skills-for-nanoclaw), raggiungibile dal telefono (rete di casa o VPN).

1. Scarica l'APK dalla pagina [Releases](https://github.com/olac-acul/nanovoice/releases) e, se puoi, controllane lo
   SHA-256 (è nelle note della release e nel file `.sha256` accanto). Il certificato di firma deve avere lo SHA-256
   scritto in [`tools/release-cert.sha256`](tools/release-cert.sha256): `apksigner verify --print-certs nanovoice-<versione>.apk`.
2. Aprilo sul telefono e consenti l'installazione da questa fonte quando Android lo chiede.
3. Al primo avvio l'app chiede i permessi e scarica i modelli per la voce (riconoscimento e sintesi, circa 165 MB;
   il riconoscimento più preciso, Parakeet, è facoltativo e più grande).
4. Abbina l'app al server: nel pannello di NanoClaw, pagina *Phone*, "Pair the app with a QR code"; nell'app,
   Impostazioni → Collegamento → "Scansiona il QR del pannello" (vedi **Collegamento a NanoClaw**).

Le versioni successive si installano sopra quella presente, senza perdere impostazioni e abbinamento. Se un giorno il
server e l'app non parlano più la stessa versione del collegamento, l'app dice quale dei due aggiornare.

## Moduli

| Modulo | Contenuto |
|---|---|
| `app` | UI Compose (chat, impostazioni, foglio dell'assistente), `ChatEngine`, `ChatViewModel`, `AppContainer` (DI manuale) |
| `core` | `PhoneAction`, `ActionResult`, `ActionExecutor`, eventi e modifiche del calendario (Kotlin puro) |
| `local-router` | normalizzazione, parser di numeri, durate e orari, matcher, `LocalRouter` (Kotlin puro) |
| `actions` | `AndroidActionExecutor`, `AndroidCalendarEditor`, frasi (`SpokenPhrases`) per lingua |
| `voice` | Vosk (riconoscimento), Piper/sherpa-onnx (sintesi), gestione dei modelli scaricabili |
| `agent-client` | client WebSocket per NanoClaw (`OkHttpAgentClient`), protocollo, validazione dell'URL (Kotlin puro) |
| `link-preview` | anteprime dei link: lettura dei metadati e download prudente (Kotlin puro) |

Aggiungere una lingua: implementare `LocaleRules` (matcher + parser della risposta) in `local-router`
e `SpokenPhrases` in `actions`, poi registrarle in `LocalRouter.forLocale` e `AppContainer`.

## Build

Richiede JDK 17+ (testato con 21; JDK 25 non è supportato da AGP) e Android SDK (`local.properties` con `sdk.dir`).

```
export JAVA_HOME=/percorso/jdk-21
./gradlew build
```

Per usare l'app sul telefono servono la build release e la compilazione anticipata (vedi **Voce → Velocità**):
`tools/install-phone.sh` fa entrambe le cose, installando sopra l'app già presente (i dati restano se la chiave di firma è la stessa).
Le impostazioni personali (JDK, SDK, telefono) stanno in un file non tracciato, `.dev-env`.

Due chiavi di firma, entrambe fuori dal repository:
- **chiave di sviluppo**: firma le build che lo sviluppatore installa sul proprio telefono con `tools/install-phone.sh`
  (la versione mostra `-dev`, per esempio `0.1.0-dev`);
- **chiave di rilascio**: firma ogni APK dato ad altri, solo con `tools/release.sh`, che controlla il certificato in
  `tools/release-cert.sha256`. Si crea una volta con `tools/new-release-key.sh`; va conservata con la sua password,
  perché senza la stessa chiave Android non accetta gli aggiornamenti.

Le due versioni hanno lo stesso identificativo ma firme diverse: sullo stesso telefono non si aggiornano a vicenda.

## Collegamento a NanoClaw

**Abbinamento con un QR:** nel pannello di NanoClaw, pagina *Phone*, "Pair the app with a QR code"; nell'app, Impostazioni → Collegamento → "Scansiona il QR del pannello". Il QR contiene un codice che vale una volta sola e per cinque minuti, non il token: l'app lo scambia con il token dopo aver mostrato il server e chiesto conferma (formato e regole in `docs/PROTOCOL.md`).

A mano: Impostazioni → Collegamento → Dettagli avanzati: indirizzo (`ws://host:8767` in rete locale/VPN, `wss://` su internet) e token.
Il token è cifrato con una chiave dell'Android Keystore. `ws://` è accettato solo per host privati
(loopback, reti private, Tailscale/`.ts.net`, nomi `.local`, nomi senza punto) e con una VPN attiva; altrimenti l'app chiede la VPN o `wss://`.
Lato server serve la skill `add-voice` di [skills-for-nanoclaw](https://github.com/olac-acul/skills-for-nanoclaw) (canale WebSocket per NanoClaw, con uno script che lo attiva e mostra indirizzo e token da inserire nell'app). Protocollo: `docs/PROTOCOL.md`.

- **Quando va al server:** quando il router locale non riconosce la richiesta o resta sotto la soglia di confidenza.
  Se il server non è raggiungibile l'app lo dice e le funzioni locali continuano a funzionare.
- **Stato del collegamento:** da collegata l'app non mostra nulla; mentre si collega, una linea sottile sotto la
  testata; se il server non risponde, una scheda con "Controlla". Se il server si raggiunge solo con la VPN (Tailscale,
  o una rete privata fuori casa) e la VPN è spenta, la scheda lo dice e la apre. A ogni cambio di rete l'app riprova
  subito, senza aspettare l'attesa tra un tentativo e l'altro.
- **Stesso agente di un altro canale:** il canale dell'app può essere collegato allo stesso gruppo di agenti di un
  altro canale (per esempio Telegram). Conversazioni separate, memoria e strumenti condivisi. Le regole di stile per la
  voce stanno in una sezione delle istruzioni del gruppo che vale solo per il canale `voice`.
- **Lavori lunghi:** prima di una ricerca l'agente chiama `voice_working`; l'app legge subito "Cerco sul Web..." e mostra
  una riga animata finché non arriva la risposta, nella stessa conversazione.
- **Interrompere:** mentre una richiesta è in corso accanto al campo c'è "stop" (e "invia" accanto, se si scrive altro). L'app smette di aspettare,
  scarta quello che arriva dopo e rifiuta le azioni di quella richiesta. Sul server l'agente finisce comunque il lavoro:
  NanoClaw non ha un modo per fermarlo senza farlo ripetere.
- **Nuova conversazione** (seconda voce delle impostazioni, dopo "Aiuto"): chiede al server di ripartire e chiude i
  messaggi di prima dietro la linea "Mostra messaggi precedenti", come la ripartenza dopo una pausa. L'utente dell'app non è
  amministratore, quindi è l'adattatore a scrivere `/clear` nella sessione dell'app. La memoria resta.
- **Esporta i messaggi** e **Cancella i messaggi** (in fondo alle impostazioni): la chat intera, anche i messaggi
  precedenti, diventa un file JSON da salvare o condividere; con la spunta "Includi le immagini" uno ZIP con
  `messaggi.json` e la cartella `immagini/` (delle foto più vecchie c'è solo la miniatura). "Cancella", dopo una
  conferma, svuota la chat e fa ripartire anche il server. Gli avvisi restano.
- **Ripartenza dopo una pausa:** dopo 30 minuti senza messaggi (`VOICE_IDLE_RESET_MINUTES` sul server) il server
  ricomincia la conversazione e lo dice all'app, che riparte subito, all'apertura o mentre è aperta, sotto una frase
  di benvenuto; i messaggi di prima restano, chiusi dietro la linea "Mostra messaggi precedenti" che li riapre (senza le
  loro frasi di benvenuto, che servono solo alla ripartenza). La chat è salvata
  nei file privati dell'app (al massimo 200 messaggi; delle foto solo la miniatura), esclusa dai backup di Android.
- **Avvisi:** i messaggi che l'agente manda da solo (riepiloghi programmati, promemoria) stanno in una sezione a parte,
  aperta dalla campanella in alto, con il numero dei non letti; in chat resta solo la riga "Nuovo avviso", che lo apre.
  Ogni avviso si legge, si ascolta, si elimina o, con "Rispondi", torna in chat come citazione. Una risposta arrivata in
  ritardo (entro 15 minuti da una richiesta rimasta senza risposta) va invece in chat. Gli avvisi restano nei file
  privati dell'app, anche se arrivano ad app chiusa: al massimo 100, per 30 giorni.
- **Notifiche:** gli avvisi arrivano come notifica di sistema quando l'app non è in primo piano; un tocco apre
  quell'avviso. Con UnifiedPush (per esempio ntfy) il server sveglia il telefono anche ad app chiusa; la push non
  contiene testo, che arriva poi dal server.

## Azioni sul telefono

Ora, data, timer, sveglia, apertura di un'app e chiamata, sia dal router locale sia richieste dall'agente con gli
strumenti MCP `phone_*`. La chiamata apre solo il tastierino con il numero: non telefona mai da sola.
Le sveglie e i timer impostati sono nuovi. Si possono fermare ("ferma il timer", "spegni la sveglia"), saltare ("disattiva la sveglia delle 7") e posticipare ("posticipa la sveglia di dieci minuti"); un timer ancora in corso non si può fermare da un'altra app, quindi si apre la schermata dei timer dell'Orologio.

Sono disponibili anche musica (Navidrome e Tempo), volume, torcia, navigazione, link, note Nextcloud,
bozze SMS/Signal ed eventi, batteria e letture facoltative di calendario, posizione e notifiche.
Le letture private si abilitano nelle impostazioni. Le azioni dell'agente devono appartenere a una richiesta ancora
aperta; con il telefono bloccato sono disponibili solo ora, data, timer e sveglie.

### Modificare il calendario

In **Impostazioni → Cosa può fare sul telefono → Letture per l'assistente → Modifiche al calendario** si abilitano le modifiche e si concedono lettura e scrittura.
L'interruttore è spento per impostazione predefinita e abilita anche la lettura. L'agente legge prima gli eventi con
`phone_calendar_read`, che restituisce gli `event_id`, poi usa `phone_calendar_update` o `phone_calendar_delete`.
Il telefono mostra i dati reali e i nuovi valori in una scheda Approva / Non approvare, letta anche a voce dopo una
richiesta parlata. Si può rispondere con i pulsanti, a voce o scrivendo. Non serve una chiamata separata a `phone_confirm`.

L'approvazione vale solo per quell'evento e quella modifica: un rifiuto, 90 secondi senza risposta, l'interruzione,
il blocco del telefono, la revoca del permesso o un evento cambiato durante l'attesa impediscono la scrittura.
Gli eventi ricorrenti e i calendari non modificabili si gestiscono nell'app Calendario. Spostare solo l'inizio conserva
la durata; per eventi di tutto il giorno la fine è una data esclusa. Gli orari inesistenti o ambigui al cambio d'ora
sono rifiutati. Le modifiche passano dal [provider calendario Android](https://developer.android.com/identity/providers/calendar-provider);
la sincronizzazione configurata sul telefono (per esempio DAVx5) le porta al server.

Il lato NanoClaw richiede gli strumenti aggiornati della skill `add-voice`. Aggiornamento e verifica sul dispositivo:
[docs/CALENDAR.md](docs/CALENDAR.md).

## Voce

Tutto offline, senza servizi Google: **riconoscimento** con Vosk (modello italiano piccolo, ZIP da 48 MB) e **sintesi**
con Piper tramite sherpa-onnx. Al primo avvio una schermata scarica i due modelli (con hash SHA-256 fissati nel codice).
Vosk è necessario; Parakeet (circa 670 MB) può rifare la trascrizione per maggiore accuratezza ed è scaricabile e rimovibile
dalle impostazioni. Le voci Piper si gestiscono dalla libreria delle voci. Il riconoscitore di sistema è stato escluso:
su GrapheneOS è spesso solo inglese (Transcribro include `whisper tiny.en`).

- **Voce:** Serena (Piper high, dataset sintetico CC BY 4.0 `committa/serena-synthetic-it-27h`). Provate anche Paola, Dii,
  Riccardo e Miro: Serena è la più pulita (30-48 dB tra voce e rumore, senza guadagno); Miro risultava gracchiante.
  Il file è quello originale di Piper (114 MB, fp32): l'app aggiunge i metadati ONNX che sherpa-onnx richiede e costruisce
  `tokens.txt` dal JSON, togliendo i cinque dittonghi a due caratteri (`RawPiperInstaller`, `PiperFiles`).
  "Serena leggera" è la stessa voce nel modello medium di Piper (63 MB): circa metà del lavoro per ogni secondo di
  parlato, per un telefono che scalda.
- **Lettura a pezzi:** la risposta si legge mentre arriva, in pezzi preparati mentre suonano i precedenti (fino a
  quattro in anticipo). Si taglia alle virgole, poi prima di una congiunzione ("ma", "e", "perché"…) e, se il pezzo è
  ancora lungo, prima di una preposizione o di un articolo; il silenzio ai bordi è accorciato. La voce misura quanto
  le serve per ogni secondo di parlato e i pezzi si allungano solo quanto lo permette: su un telefono caldo o in
  carica, quando la sintesi è più lenta della voce, restano corti, così le pause che restano sono brevi.
- **Cosa non viene letto:** gli indirizzi, anche senza `https://` o `www.` ("example.it/articolo"), che restano nel
  testo e diventano link, e le fonti, nome del sito compreso: tra parentesi alla fine di un elemento di un elenco, una
  frase che comincia con "Fonte:" o "(fonte: …)" dentro una frase. Le cifre sì, perché `espeak-ng` le legge bene;
  prima della lettura l'app riscrive solo le date con le barre ("21/10/2026") e gli ordinali col simbolo ("il 3° piano").
- **Audio:** flusso multimediale (`USAGE_MEDIA`), non "assistente": quest'ultimo ha un volume separato, di solito basso.
- **Libreria nativa:** l'AAR di sherpa-onnx non è su Maven Central; la build lo scarica e ne verifica l'hash (`downloadSherpa`).
  Solo arm64.
- **Velocità:** le build di debug sono `debuggable`, quindi Android non le compila in AOT e decomprimere i modelli è lento.
  Per usare l'app: `./gradlew :app:installRelease` (firmata con la chiave di debug) e poi
  `adb shell cmd package compile -m speed -f dev.nanovoice`.
- **Dettatura ovunque:** "NanoVoice voce" è una tastiera solo vocale. Abilitata fra le tastiere di Android, il tasto del
  microfono di un'altra tastiera (HeliBoard, per esempio) passa a lei: ascolta, scrive la frase nel campo e torna alla
  tastiera di prima. Se sono abilitate più tastiere vocali, la tastiera ne usa una sola. Le app che chiedono ad Android
  il riconoscimento vocale (`RECOGNIZE_SPEECH`) ricevono lo stesso pannello.
- **Lingua:** Parakeet riconosce la lingua da solo e su frasi brevi a volte sceglie un alfabeto non latino; in quel caso
  l'app tiene il testo di Vosk, che conosce solo l'italiano.
- **Attivazione:** “Zanzibar”, facoltativa. Il servizio mostra una notifica permanente, si ferma mentre l'app ascolta
  o parla e richiede che NanoVoice sia l'assistente predefinito.

## Interfaccia

- **Temi:** chiaro, scuro o automatico, con palette ricavata dall'icona; in alternativa i colori di sistema
  (Material You, Android 12+), che valgono anche per l'orb del microfono.
- **Microfono:** un orb con quattro stati (pronto, ascolto, penso, parlo); si tocca per parlare e la richiesta parte da
  sola alla pausa. Il microfono dentro il campo di testo invece detta nella bozza, che si invia quando si è pronti.
- **Aiuto:** "Cosa puoi chiedermi" ha tre schede: richieste da provare sul telefono, foto e codici, e cosa va al server.
  Un tocco su un esempio lo mette nel campo.
- **Correggere:** sotto l'ultima richiesta "Correggi" la riporta nel campo con foto e codice; la bozza che sostituisce
  si recupera con "Ripristina". La correzione prende il posto della richiesta e della sua risposta, e l'agente sa che
  deve dimenticarle. Sotto una risposta fallita ci sono "Riprova" e "Controlla il collegamento".
- **Impostazioni** divise per obiettivo: Come risponde, Ascolto, Collegamento, Cosa può fare sul telefono, Foto e codici,
  Musica, Notifiche, Aspetto, Aggiornamenti; i dettagli tecnici stanno in "Dettagli avanzati".
- **Aggiornamenti:** una volta al giorno (si può spegnere) l'app chiede a GitHub l'elenco delle release; una versione
  nuova è segnata da un pallino sull'icona delle impostazioni e su "Aggiornamenti". "Scarica e installa" scarica l'APK e
  lo passa all'installatore di Android solo se il suo SHA-256 è quello pubblicato, il pacchetto è `dev.nanovoice`, la
  versione è più alta e la firma è la chiave di rilascio (fissata nell'app). Una copia firmata con la chiave di sviluppo
  (`tools/install-phone.sh`) non può ricevere le release: si aggiorna dal computer.
- **Immagini dall'agente:** grafici e foto mandati dall'agente compaiono nella chat, interi; un tocco li apre a schermo
  intero con zoom e "Condividi". Un file che l'app non apre resta una riga col suo nome.
- **Anteprime dei link:** sotto un messaggio compare una scheda per il primo link. La pagina viene scaricata dal telefono,
  quindi il sito vede l'indirizzo di rete: si può disattivare in Aspetto. Solo `https`, solo host pubblici (niente reti
  private né Tailscale, controllati anche a ogni reindirizzamento), senza cookie, con limiti di tempo e di dimensione.
  Le anteprime dei link dell'agente si scaricano solo dopo un tocco.
- Il tasto "?" elenca cosa si può chiedere.

## Scelta del client WebSocket

**OkHttp**: già usato da gran parte dell'ecosistema Android, WebSocket integrato con ping/pong e
riconnessione semplice da costruire sopra, nessun vincolo multipiattaforma che giustifichi Ktor.

## Licenza

Apache License 2.0 (vedi `LICENSE`). Componenti di terzi, modelli e voci scaricabili con le loro licenze: vedi `NOTICE`.
Nessun codice è copiato da Dicio (GPL-3.0), usato solo come riferimento architetturale.

Sicurezza: segnalazioni private come descritto in `SECURITY.md`.
