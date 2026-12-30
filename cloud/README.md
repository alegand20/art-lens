# Art Lens · backend cloud

**Inizia qui.** Sul Mac usato per lo sviluppo, dal Terminale esegui questi due comandi.

```sh
cd "$HOME/Desktop/art-lens/cloud"
./prova.sh
```

La prova avvia FastAPI su 127.0.0.1:8137, usa solo dati locali e chiude il processo. Non richiede un account Google. Cerca `initial_cards=19`, `final_cards=20`, `verified_checksums=60` e `gemini_calls=0` nel JSON. La risposta su Trevi è **simulata**. La richiesta HTTP, i file, la cronologia e il cambio di versione sono reali. Puoi ripetere la prova a ogni modifica.

| Per fare cosa | Dove andare |
|---|---|
| Collegare i client e capire gli errori | [Esempi di integrazione](#integrazione-locale) e [contratto v1.4.0](../contracts/openapi.yaml) |
| Ripetere i test e presentare i risultati | [Prova d’esame e checklist](ESAME.md) |
| Configurare il progetto in futuro | [Guida Google Cloud](GOOGLE_CLOUD.md) |
| Verificare le immagini | [Selezione dei 60 file](lens/rome.json) e, dopo aver eseguito `python -m lens.seed`, [attribuzioni](local/roma/ATTRIBUZIONI.md) |

## Itinerari su localhost

Il file [itineraries.json](lens/itineraries.json) contiene tre percorsi di Roma. Chiese romaniche ha tre tappe, I luoghi di Caravaggio ha quattro dipinti in tre sedi e Roma antica riutilizza cinque opere del catalogo iniziale. Le schede hanno fonti Wikidata e Wikipedia italiana. Per le sedi vedi anche [Turismo Roma](https://www.turismoroma.it/it/itinerari/caravaggio).

Dalla cartella `cloud`, con il catalogo iniziale pronto in `local/roma`, usa un database SQLite dedicato. Il primo comando funziona offline. Il secondo scarica da Wikimedia Commons solo i riferimenti mancanti. Puoi ripeterlo in caso di interruzione. I JPEG rimangono nel database locale con autore, licenza e fonte. I file della demo iniziale restano invariati.

```sh
.venv/bin/python -m lens.itinerary_seed --local-db local/itineraries.db
.venv/bin/python -m lens.itinerary_seed --local-db local/itineraries.db --photos
DEMO_NODES='{"rome":"demo-node","rome-mac":"demo-mac"}' DEMO_DB=local/itineraries.db .venv/bin/python -m uvicorn lens.demo:demo --factory --host 127.0.0.1 --port 8137 --no-access-log
```

Da un secondo terminale puoi vedere i tre percorsi e copiare un identificativo per il dettaglio. Le credenziali di esempio funzionano solo con la demo.

```sh
base=http://127.0.0.1:8137/v1
curl -fsS -H 'Authorization: Bearer demo-user' "$base/itineraries"
curl -fsS -H 'Authorization: Bearer demo-user' "$base/itineraries/a75826d3-83d7-4aa2-b473-a9b4f2396023"
curl -fsS -X PUT -H 'Authorization: Bearer demo-node' -H 'Content-Type: application/json' -d '{"center":{"lat":41.8902,"lon":12.4922},"radius_m":10000,"base_url":"https://rome.example.org","compute_level":2}' "$base/nodes/rome"
curl -fsS -H 'Authorization: Bearer demo-node' -H 'Content-Type: application/json' -d '{"applied_version":null}' "$base/nodes/rome/itineraries/sync"
```

- L’elenco accetta `lat` e `lon` insieme. L’applicazione li usa solo per ordinare i risultati. Prima di aprire il servizio online verifica anche la gestione delle query nei log HTTP della piattaforma.
- Ogni nodo riceve solo i percorsi interamente coperti. La versione degli itinerari è indipendente dal catalogo. Con replica vuota il contratto indica versione zero. Il contatore interno conserva il massimo per evitare di riutilizzare versioni positive. Con `unchanged: true` il nodo conserva la replica.
- Una scheda senza foto è già consultabile. Dopo il caricamento completo il catalogo di prova comprende 27 opere e 81 JPEG. Le immagini di riferimento si scaricano tramite la sincronizzazione del catalogo. Le schede degli itinerari contengono sempre `references: []`.
- Durante le misure mantieni fermo il catalogo iniziale. Registra `catalog_version` e `origin` nel CSV. Le righe con `origin=itinerary` sono visite manuali e vengono escluse da `lens.metrics`. Le vecchie righe senza origine restano valide.
- L’avvio del backend non installa i percorsi. L’importazione online richiederà un’operazione esplicita dopo la chiusura delle misure della 1.0.

## Verifiche locali della versione 1.4.0

- `./verifica-emulatore.sh` esegue i test con Firestore sul Mac. Per gli altri ambienti vedi [i prerequisiti](ESAME.md).
- `./prova.sh --benchmark` avvia una demo separata, misura le richieste su localhost con 1, 4 e 8 client e termina il server. [Metodo e risultati](ESAME.md#benchmark-http-locale).
- Per [Postman](ArtLens.local.postman_collection.json) usa il server descritto in [Integrazione locale](#integrazione-locale) appena avviato con `MOCK_RESULT=discovery`. Importa la raccolta, imposta la cartella di lavoro su `cloud` ed esegui le 18 richieste in ordine. Il file `local/postman.jpg` viene preparato da `python -m lens.seed`. Se Postman chiede di ricollegarlo, selezionalo nei due POST di riconoscimento. In alternativa, con Newman installato, esegui `newman run ArtLens.local.postman_collection.json --no-insecure-file-read`. Riavvia il server prima di ripetere la raccolta.
- Il backend riceve JPEG fino a 5.000.000 byte. Mantiene al massimo 1920 px sul lato lungo, corregge l’orientamento ed elimina i metadati EXIF. La leggibilità di targhe piccole con Gemini va misurata con scatti distinti dal catalogo.
- Il catalogo iniziale ha 20 opere e tre viste per opera. Per aggiornare una copia precedente esegui `python -m lens.seed` prima della demo. Il comando riusa i JPEG integri e scarica le viste mancanti. Il seed verifica tutte le schede e i JPEG prima del primo upload. Il backend controlla identificativi, percorsi, digest e schema della replica prima di cambiare versione. Le stesse immagini possono comparire nelle repliche di più nodi che coprono la stessa opera.

### Aggiornamento per la fase di integrazione

Se hai già una copia delle foto, esegui `.venv/bin/python -m lens.seed` prima di riavviare la demo. Aggiorna i nomi e le descrizioni delle 20 opere nella cartella locale e riutilizza le immagini integre. Un vecchio catalogo SQLite di prova conserva i dati già importati. Per ripartire con le schede aggiornate usa un nuovo percorso `DEMO_DB`.

Le descrizioni del catalogo sono in inglese. Le schede di Roma usano i nomi italiani del catalogo con iniziale maiuscola. Identificativi e URL delle fonti restano invariati. Il campo facoltativo `language` del contratto 1.4.0 conserva il valore predefinito `it`. Il catalogo è condiviso fra i nodi e non viene tradotto per singola richiesta.

In produzione la registrazione e la sincronizzazione dei nodi abilitano il [popolamento su richiesta](GOOGLE_CLOUD.md#registrazione-e-popolamento) se configurato. La demo locale e i test non avviano job Google. I [test di integrazione del backend](tests/test_phase1.py) simulano l’invio al job, la ricerca e la replica, inclusi errori di avvio e richieste concorrenti.

## Installazione su un altro computer

Apri il terminale nella cartella `cloud` di un checkout che contenga anche `../contracts`. Usa Python 3.11. Su Windows usa WSL per gli script shell.

```sh
python3.11 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements-dev.txt
python -m lens.seed
python -m pytest -q
./prova.sh
```

Le immagini in `cloud/local/roma` sono escluse da Git. Se mancano, `lens.seed` le scarica da Wikimedia e recupera le schede da Wikidata. In caso di timeout rilancialo. Prima di pubblicare ricontrolla i file e i diritti, perché le fonti pubbliche possono cambiare. Il test Firestore resta escluso senza emulatore.

## Integrazione locale

Il registro parte vuoto. Un nodo entra nell’elenco dopo il primo PUT riuscito. Per tenere acceso il server, avvia dalla cartella cloud e termina con Ctrl+C.

```sh
source .venv/bin/activate
MOCK_RESULT=discovery python -m uvicorn lens.demo:demo --factory --host 127.0.0.1 --port 8137 --no-access-log
```

Apri un secondo terminale nella stessa cartella. Per un giro automatico su una nuova istanza esegui `.venv/bin/python -m lens.smoke`. In alternativa segui la procedura manuale.

### 1. Registrare i nodi

La demo locale riconosce tre credenziali fittizie, personalizzabili con la variabile JSON `DEMO_NODES` indicata in [.env.example](.env.example). Per esempio, un nodo GPU e uno CPU sulla stessa area usano ID e token distinti. I valori hardware qui servono a verificare l’API. Gli URL locali sono esempi, da sostituire con quelli raggiungibili dal dispositivo.

```sh
BASE=http://127.0.0.1:8137
curl -sS "$BASE/v1/health"
curl -i -X PUT -H 'Authorization: Bearer demo-node' -H 'Content-Type: application/json' \
  -d '{"center":{"lat":41.9,"lon":12.5},"radius_m":10000,"base_url":"http://127.0.0.1:8001","compute_level":1}' "$BASE/v1/nodes/rome"
curl -i -X PUT -H 'Authorization: Bearer demo-backup' -H 'Content-Type: application/json' \
  -d '{"center":{"lat":41.9,"lon":12.5},"radius_m":10000,"base_url":"http://127.0.0.1:8002","compute_level":2}' "$BASE/v1/nodes/rome-2"
curl -i -X PUT -H 'Authorization: Bearer demo-asia' -H 'Content-Type: application/json' \
  --data-binary @../contracts/fixtures/node_registration.json "$BASE/v1/nodes/singapore"
```

Attendi 204 per ogni PUT. Ripetere la registrazione aggiorna area, livello di calcolo e indirizzo, preservando abilitazione, heartbeat e opere globali. Il token è valido soltanto per il suo nodo. Prima della registrazione un sync con credenziale valida restituisce 404. L’edge ripete il PUT e poi il sync.

### 2. Scoprire i nodi e sincronizzare

```sh
curl -sS -H 'Authorization: Bearer demo-user' "$BASE/v1/nodes?lat=41.900&lon=12.500"
curl -sS -H 'Authorization: Bearer demo-node' -H 'Content-Type: application/json' \
  -d '{"applied_version":null}' "$BASE/v1/nodes/rome/sync" > local/snapshot.json
.venv/bin/python -m json.tool local/snapshot.json | head -40
```

**Mobile.** L’ordine atteso è `rome-2`, `rome`, `singapore`. Con entrambe le coordinate il cloud esclude i nodi disabilitati. Tra quelli che coprono il punto ordina per potenza decrescente, poi per distanza dal centro. Per gli altri usa la distanza. Il client può arrotondare a tre decimali. L’applicazione server non persiste la posizione di discovery. Prima del deploy verificare le policy di logging degli URL del servizio gestito. Senza coordinate si ottiene il registro completo, senza preferenza. Una coordinata sola produce 400. Fuori copertura il client prova solo il nodo più vicino e poi il cloud. Con un elenco vuoto chiama direttamente il cloud. Il campo compute_level appartiene alla registrazione. Il contratto pubblico Node restituisce l’ordine senza esporre il livello.

Il mobile contatta direttamente gli edge in copertura. Dopo 2 s senza connessione, 429 busy, 502 o 503 unavailable di un nodo prova il successivo con lo stesso UUID e la stessa foto. Esauriti gli edge chiama il cloud. Per cloud_timeout usa il polling, per cloud_unavailable prova direttamente il cloud una sola volta. Per l’utente di prova usa `demo-user`, per il secondo utente `demo-other`. Concordare rete e HTTPS con i colleghi. Non esporre credenziali demo su Internet.

**Edge.** Usa il token di nodo per PUT, sync e asset. Inoltra il token dell’utente per il riconoscimento. Ogni 30 s circa invia la versione effettivamente applicata. Quando unchanged è vero conserva la replica. Altrimenti prepara e sostituisci tutto lo snapshot, rimuovendo opere assenti. Se il nuovo snapshot è vuoto e unchanged è falso, la replica diventa vuota. Con applied_version nullo ricevi sempre lo snapshot, anche a versione 0. Le versioni si confrontano solo per lo stesso nodo.

Tutti i nodi che coprono un’opera ricevono scheda e accesso ai JPEG, anche se il campo node_id indica un altro nodo. Il campo indica il centro abilitato più vicino all’opera, con spareggio alfabetico. Per i download aggiungi asset_path alla base senza duplicare /v1. Verifica checksum e prepara le feature prima di applicare la versione.

### 3. Simulare una scoperta

```sh
PHOTO=$(find local/roma -name '*.jpg' | head -1)
curl -sS -H 'Authorization: Bearer demo-user' \
  -F "image=@$PHOTO;type=image/jpeg" \
  -F 'metadata=<../contracts/fixtures/recognize_metadata_on_site.json;type=application/json' \
  "$BASE/v1/recognize"
```

Con `discovery` il server parte con 19 opere e aggiunge Trevi alla prima richiesta valida che non la escluda. Ripeti il sync di entrambi i nodi di Roma con la rispettiva versione precedente. Riceverai 20 schede per nodo. Con `recognized`, `uncertain` o `unknown` il server usa le fixture del contratto. L’esito predefinito è unknown. Il contenuto della foto non determina l’esito di queste simulazioni. Il container di produzione esclude la demo.

### 4. Popolare una nuova zona in locale

Per provare una città diversa, avvia il server con il seguente comando al posto di discovery. Solo il registro, il catalogo e i JPEG rimangono nel database locale di prova. Utenti, cronologia ed esiti sono in memoria. Scegli un nuovo nome file per un registro pulito.

```sh
mkdir -p local
DEMO_DB=local/nodi.db .venv/bin/python -m uvicorn lens.demo:demo --factory --host 127.0.0.1 --port 8137 --no-access-log
```

Registra i nodi come al punto 1. Poi esegui in un secondo terminale il processo separato. Richiede Internet per Wikimedia. Per un test breve usa `MIN_ARTWORKS=2` invece del valore iniziale proposto di 20.

```sh
MIN_ARTWORKS=20 .venv/bin/python -m lens.populate --local-db local/nodi.db --export local/revisione
```

Il processo controlla i nodi abilitati sotto la soglia e cerca le opere mancanti. Le pubblica una per volta nel catalogo globale. La soglia è comune e non limita le nuove scoperte. In questa demo locale l’avvio è manuale. Il PUT non attende la ricerca. Il comando è ripetibile. Esamina i risultati esportati prima della demo.

Per ora la ricerca considera al massimo 250 pagine geolocalizzate della Wikipedia italiana entro 10 km dal centro, con al massimo 40 candidati da verificare per nodo a ogni esecuzione. Conta le edizioni linguistiche Wikipedia come indicatore di importanza. Richiede posizione Wikidata con precisione dichiarata entro 0,001°, descrizione, categoria compatibile, descrizione inglese e tre immagini distinte con attribuzione per ogni opera nuova selezionata dal job. Una nuova scoperta verificata da Gemini può partire con una sola vista. A ogni esecuzione il processo cerca di completare fino a 40 schede con meno di tre viste anche nelle zone già piene. Le modifiche concorrenti hanno la precedenza. Scarta conflitti di identità, fonti e immagini. Il numero di opere reperibili può rimanere sotto soglia, soprattutto per aree poco documentate in italiano. Per integrare le immagini di una scheda esistente il job cerca anche le immagini principali in nove edizioni di Wikipedia e scarta quelle di un’altra entità Wikidata. La selezione delle foto va controllata da una persona. Il catalogo iniziale di Roma è già stato rivisto.

## Le 10 operazioni cloud

| Operazione | Comportamento |
|---|---|
| GET /v1/health | 200 pubblico, nessuna dipendenza esterna |
| PUT /v1/nodes/{node_id} | Registra o aggiorna il nodo e restituisce 204 |
| GET /v1/nodes | Registro con heartbeat e ordinamento opzionale per lat e lon |
| POST /v1/recognize | Multipart JPEG fino a 5.000.000 byte e JSON metadata. Stesso UUID e foto per retry. Nuovo UUID dopo rifiuto |
| GET /v1/recognitions/{request_id} | POST concorrente 202, GET 200 processing. Attendere con backoff. Dopo 120 s una prenotazione scaduta è recuperabile con lo stesso POST |
| PUT e DELETE /v1/history/{request_id} | 204 idempotente. Il client scrive la scheda con references vuoto. Il rifiuto non modifica il catalogo |
| GET /v1/history | Ordine decrescente. Usare next_cursor fino a null. Una foto image_only non prova una visita |
| POST /v1/nodes/{node_id}/sync | Aggiorna last_seen. Snapshot completo del solo nodo |
| GET /v1/assets/{image_id} | JPEG del nodo autorizzato, digest verificato |

Gli errori seguono il corpo JSON del contratto. 400 indica formato errato, 401 credenziale invalida, 403 nodo non autorizzato, 404 risorsa assente, 413 foto eccessiva, 429 saturazione o plafond, 503 dipendenza indisponibile. Un 200 unknown è una ricerca senza risultato.

## Come funziona il percorso reale predisposto

1. Il runtime verifica Firebase ID token email/password e digest dei segreti dei nodi. La validazione usa gli schemi del file OpenAPI versionato. Nessun token o JPEG nei log applicativi.
2. Una transazione prenota `users/{uid}/recognitions/{request_id}`. Un secondo invio dello stesso utente legge l’esito o lo stato. Per un errore temporaneo di connessione a Gemini, ogni fase può riprovare una volta entro il tempo residuo. Un timeout di lettura o un certificato non valido escludono il nuovo tentativo. Se la comunicazione fallisce definitivamente, il backend restituisce 503 e blocca altri tentativi con lo stesso ID fino alla scadenza della prenotazione di 120 secondi. Dopo tale scadenza è possibile un nuovo tentativo esplicito. Se invece l’edge segnala `cloud_timeout`, il client interroga solo lo stato, con attese crescenti. La cronologia usa documenti distinti in `users/{uid}/history`. Le foto sono decodificate in memoria, normalizzate e ricodificate senza EXIF. Per contenere memoria e abusi il backend rifiuta foto oltre 32 megapixel, metadati sopra 128 kB e multipart sopra 5,25 MB. Concordare tali limiti aggiuntivi prima dell’integrazione.
3. Per on_site il backend cerca pagine geolocalizzate tramite Wikipedia e ID Wikidata, inviando coordinate arrotondate a due decimali. L’orientamento modifica l’ordine. In image_only ignora il GPS. Il prompt include foto, suggerimenti, OCR e possibilità di non dare un nome. Il modello propone un titolo della Wikipedia italiana per risalire al codice Wikidata.
4. Il modello indica anche l’autore quando lo conosce. Se il titolo manca in Wikipedia o rimanda a una disambiguazione, il backend prova le varianti con nome completo e cognome dell’autore tra parentesi. Prosegue solo con un unico ID Wikidata, scartando le pagine di disambiguazione. Per le nuove opere la descrizione inglese e la posizione provengono da Wikidata. Il catalogo di Roma ha descrizioni inglesi curate in `lens/rome.json`. Una seconda chiamata confronta la foto con una vista di riferimento. Le due valutazioni usano lo stesso modello e possono sbagliare. Senza riscontro sufficiente si mantiene uncertain o unknown. Una pagina italiana o un'immagine riutilizzabile mancante può impedire il confronto. L’assenza di coordinate da sola non riduce la certezza del riconoscimento. Non c’è una ricerca web generica.
5. Le nuove immagini Commons vanno nel bucket privato, mai lo scatto dell’utente. Il backend aggiorna tutte le zone che coprono la posizione dell’opera e pubblica il manifest prima della risposta. Se l’upload fallisce può restituire la scheda verificata senza replicarla. Il manifest `system/catalog` è un documento unico per la demo, con guardia a 750.000 byte di JSON. Per crescere serviranno documenti per opera. Heartbeat e contatore Gemini sono separati.

La verifica applicativa non assicura cancellazione immediata presso il fornitore del modello. Per le prove future usare immagini autorizzate senza dati personali e controllare la [politica Google sul monitoraggio degli abusi](https://docs.cloud.google.com/gemini/platform/models/safety/abuse-monitoring).

### Opere in una sede e opere senza posizione

Per una scoperta verificata, il backend usa le coordinate terrestri dell’opera (Wikidata P625). Accetta precisione dichiarata positiva fino a 0,001°. Se la precisione manca, considera la posizione approssimativa solo se entrambe le componenti hanno cifre significative oltre il terzo decimale. È una stima della risoluzione, senza garanzia sull'accuratezza reale.

Dopo il confronto visivo, se serve, il cloud segue la collocazione P276 e al massimo un altro collegamento verso l’edificio (P276 o P361 della sala). Valuta rango, date e tipo o nome della sede. Ignora la proprietà della collezione P195, le dichiarazioni scadute e quelle future. Non usa il GPS della foto come sede. Per le posizioni stimate aggiunge la provenienza a `sources`. Più opere possono condividere una sede.

Se i dati sono ambigui o la sede è irraggiungibile, un risultato visivamente confermato rimane `recognized` con `location: null` e `node_id: null`. La scheda è disponibile nel cloud e in cronologia. Una nuova ricerca confermata con un altro `request_id` può completare la posizione e aggiornare le repliche interessate. Lo stesso ID restituisce sempre l’esito originale. Nessuna chiamata Gemini aggiuntiva. Per ritestare in locale usa `.venv/bin/python -m pytest -q tests/test_location.py`.
