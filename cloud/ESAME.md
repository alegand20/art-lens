# Cosa mostrare all’esame

## Risultati locali della versione 1.3.0

| Prova | Risultato osservato | Interpretazione |
|---|---|---|
| `./verifica-emulatore.sh` | 78 test superati | API, errori, autenticazione simulata, cronologia, isolamento, retry, discovery simulata, quote, trasporto Gemini simulato e Firestore locale |
| `./prova.sh` | 19 → 20 schede per entrambi i nodi romani, versione 1 → 2, 60 checksum corretti, 21.902.112 byte di JPEG | HTTP su loopback, nessun telefono o modello. Il download misura il contenuto dell’intero catalogo |
| Emulator Firestore | Su 4 tentativi concorrenti, 2 prenotazioni e 2 rifiuti con limite 2 | Controllo transazionale del contatore, nessuna inferenza |
| `local/terraform -chdir=infra validate` e `local/terraform -chdir=infra test` | Configurazione valida e 6 test passati con provider simulato | Blocco iniziale, bucket privato, limite Gemini a zero, autoscaling e job con avvio automatico o manuale |
| Popolamento in memoria con fonti Wikimedia | Due nodi di Roma vuoti, obiettivo di una sola opera, stessa scheda di Santa Maria Maggiore e tre immagini | Prova di recupero reale delle fonti. Invocazione Cloud Run simulata nei test separati |
| Risorse a pagamento | 0 chiamate Gemini e nessun deploy | Nessuna stima sperimentale di costo o accuratezza di Gemini |

Per ripetere sul Mac usa la cartella cloud. Lo script dell’emulatore usa la copia locale di Java 25 e Firestore Emulator 1.23.0, disponibili solo sulla macchina di sviluppo. Altrove imposta JAVA_BIN e FIRESTORE_JAR con i percorsi dei binari ufficiali. Il progetto fittizio è demo-art-lens sulla porta 18373. Lo script avvia e spegne il processo. La suite base `.venv/bin/python -m pytest -q` esegue 77 prove e salta quella dell’emulatore. Gli script usano le porte locali 8137 e 18373, che devono essere libere.

## Benchmark HTTP locale

Esegui `./prova.sh --benchmark` dalla cartella cloud. Il test usa FastAPI su localhost, catalogo in memoria e credenziali demo. Ogni cella indica **media / p95 in millisecondi** di 40 richieste dopo un riscaldamento escluso. I byte sono la somma dei corpi di richiesta e risposta per 40 operazioni, uguale per ciascun livello di concorrenza. Intestazioni, query string e traffico di trasporto sono esclusi.

| Operazione | 1 client | 4 client | 8 client | Byte per serie |
|---|---:|---:|---:|---:|
| Elenco nodi con posizione | 0,79 / 0,88 | 2,19 / 3,03 | 4,07 / 5,37 | 7.000 |
| Sync invariato | 1,08 / 1,16 | 2,62 / 2,92 | 4,87 / 5,73 | 3.600 |
| POST con risposta simulata | 6,64 / 6,90 | 14,15 / 16,29 | 26,71 / 31,45 | 17.331.920 |

Tutte le 360 richieste misurate sono riuscite. Il JPEG di prova pesa 432.582 byte. La risposta di sincronizzazione completa pesa 46.634 byte prima di scaricare le immagini. Il cronometro parte a corpo HTTP preparato e si ferma dopo la ricezione della risposta. I risultati riguardano il Mac di sviluppo, escludono inferenza, rete fra dispositivi e servizi Google. La prova non misura autoscaling o accuratezza.

La [raccolta Postman](ArtLens.local.postman_collection.json) copre tutte le dieci operazioni cloud in 18 richieste verificate con Newman. I [test di guasto](tests/test_v13.py) usano nodi simulati per disconnessione, 429, 503, esaurimento degli edge, cloud indisponibile e timeout dopo l’invio. Controllano il riuso dell’ID e il numero di invocazioni del motore fittizio.

## Dimostrazione in tre minuti

1. Mostra il contratto 1.3.0. Avvia la [demo locale](README.md#integrazione-locale). Prima del PUT il sync dà 404. Registra due nodi sovrapposti a Roma e uno a Singapore. Con il GPS di Roma la discovery mette prima il livello 2, poi il livello 1 e infine Singapore. I due nodi romani partono con 19 opere. Singapore parte a versione 0 e con catalogo vuoto.
2. Invia la foto e osserva lo stesso request_id nel log e nella risposta. Ripeti il POST. Mostra che riusi l’esito. In locale la scoperta di Trevi è programmata. Per la demo finale ripeti con Gemini, una vera opera fuori catalogo e una foto distinta.
3. Esegui il pull di entrambi gli edge romani, ciascuno con la propria versione precedente. Verifica che abbiano 20 opere e che Singapore non riceva Trevi. Controlla immagine, licenza e digest. L’edge dovrà preparare le impronte DINOv2 small e l’indice MegaLoc prima di rendere visibile la nuova versione. Prova un altro scatto senza chiamare di nuovo il cloud.
4. Scrivi la cronologia dal client, mostra l’isolamento tra utenti, elimina la voce. Riprova con UUID nuovo ed excluded_ids. La scheda rimane nel catalogo.
5. Con i colleghi mostra anche un caso solo mobile, un match solo edge, una foto negativa e un fallback per edge spento. Controlla i log per dimostrare dove si è fermata ogni richiesta.

## Prova multi-nodo sul campo da completare

La demo locale simula tre client HTTP e i livelli di calcolo. Con i colleghi usare una rete Tailscale di progetto e far registrare due computer reali sulla stessa zona. Mostrare la risposta ordinata, poi spegnere quello più potente e provare il passaggio al successivo. Ripetere con 429 busy e 503 unavailable. Tracciare lo stesso request_id e controllare il numero di invii a Gemini. Un eventuale GPS simulato per un’altra città va dichiarato. Il cloud non inoltra foto ai nodi.

Annotare per ciascun test hardware, modello effettivo, soglie, stato di riscaldamento e ritardo artificiale eventualmente applicato. Tenere il ritardo spento nei benchmark. Le differenze di potenza e la scelta mobile dell’edge non dimostrano un load balancer esterno. Mostrare anche il job separato per una zona nuova e il progressivo aggiornamento delle repliche.

## Checklist del form

Sono le 22 voci trascritte nell’architettura. Il form originale e le implementazioni dei colleghi restano da verificare. Spunta soltanto le funzionalità dimostrate.

| Voce | Evidenza da raccogliere |
|---|---|
| GPS | Mobile invia coordinate e accuratezza. Backend gestisce location assente |
| MEMS sensors | Mobile misura la direzione. Cloud la usa per ordinare i candidati |
| 2D graphics | Radar reale su Android, se implementato |
| CameraX | Scatto su dispositivo e JPEG normalizzato |
| Notifications | Mobile completa una ricerca effettiva in background |
| Coroutines/Flow | Mostrare gestione asincrona e stato sul client |
| REST API | Dieci operazioni cloud verificate sul contratto. Resta l’integrazione fra host |
| OpenCV | Elaborazione su mobile ed edge da dimostrare, confronto SIFT |
| ML Kit | Inviare OCR da targa. Backend accetta ocr_text |
| On-device NN model | DINOv2 small da provare sul telefono |
| Local DB | Cache Room e SQLite persistente dei colleghi |
| External cloud storage | Adattatore bucket privato pronto. Verificare su Cloud Storage |
| MVVM | Separazione View, ViewModel e repository Android |
| Unit tests | Mostrare pytest, test di contratto e transazioni in emulazione |
| Firebase | SDK predisposto. Mostrare progetto, autenticazione e Firestore reali |
| Authentication | Verificare token vero, scaduto, utente diverso e token nodo |
| VM/Container | Immagine linux/amd64 costruita e avviata senza rete. Health 200, nodes senza token 401 |
| Serverless | Mostrare servizio Cloud Run effettivamente pubblicato |
| Autoscaling | Configurati 0–2 per revisione e concorrenza 4. Misurare istanze e latenza |
| Load Balancer | Nessun bilanciatore esterno. Chiedere al docente se accetta il routing gestito |
| Database | Transazioni Firestore provate in locale. Dimostrare dati persistenti nel progetto |
| Terraform | Configurazione e test offline presenti. Conservare piano e output del deploy oscurando dati riservati |

Per i cinque campi Other si possono scegliere offloading gerarchico, deep learning su GPU, replica geografica, selezione del nodo per copertura e potenza, recupero da guasti con cache offline. Il monitoraggio dei benchmark è una possibile alternativa. Mostra per ciascuno una misura o una prova osservabile.

## Esperimenti ripetibili

Copia `measurements.csv` in `local/risultati.csv`. Per ogni configurazione usa gli stessi identificativi sample e le stesse etichette truth. Usa i nomi `cloud-only` per il solo cloud, `gps-compass-sift-cloud` per GPS e bussola con SIFT sull’edge e ripiego sul cloud, `dinov2-megaloc-cloud` per DINOv2 small sul telefono, MegaLoc sull’edge e ripiego sul cloud. I test sintetici verificano il calcolo delle metriche. Le misure dei tre sistemi richiedono i client e il modello reali. Tieni separati test e taratura, immagini di riferimento e scatti di valutazione. Obiettivo del gruppo, se il credito lo permette, 50 scatti di opere e 20 negativi. Non scambiare foto fuori dal catalogo locale ma identificabili nel cloud per veri negativi.

Ogni riga rappresenta un esito finale. Usa ID opera in truth e prediction, campo vuoto per assenza di opera, tier finale, total_ms end-to-end, byte per singola tratta e chiamate effettive. Conteggia sync_bytes una sola volta per trasferimento. Per ogni prova conserva a parte i tempi dei singoli livelli, eventuali cold start, request_id e costi di fatturazione, senza foto o credenziali. Separare esiti HTTP di errore e processing dai risultati finali.

```sh
.venv/bin/python -m lens.metrics --compare local/risultati.csv
```

Lo script usa il p95 per rango più vicino. Conta come corretti i riconoscimenti esatti e i negativi rifiutati. I falsi positivi comprendono ogni recognized errato. Il tasso di rifiuto comprende uncertain e unknown. Per misurare l’autoscaling dopo autorizzazione, usa brevi serie di GET health con 1, 4 e 8 client e controlla in Monitoring istanze, latenza e codici HTTP. Etichetta il carico come sintetico. Se le istanze non aumentano, riporta il dato osservato. Non aumentare il carico senza ricontrollare il budget.
