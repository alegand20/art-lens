# Google Cloud · guida per il primo deploy

**Stato attuale · solo locale.** Non eseguire le operazioni di pubblicazione finché il gruppo non autorizza una prova reale e la copertura non è confermata di nuovo. Oggi non è necessario installare Docker o Google Cloud CLI per provare le API.

## 1. Controllare i crediti

1. Apri la [fatturazione collegata al progetto](https://console.cloud.google.com/billing/linkedaccount?project=project-mobile-1) con l’account del corso. Controlla che il selettore indichi `project-mobile-1`.
2. Nel menu Fatturazione scegli **Crediti**. Il controllo del 27 dicembre 2026 ha mostrato «Mobile Edge and cloud computing pt2», disponibile, 50,00 USD su 50,00 USD, ambito «Qualsiasi servizio su questo account di fatturazione», dal 23 novembre 2026 al 19 novembre 2027. Il saldo è condiviso. Non inserire una carta personale e non cambiare account di fatturazione.
3. I [crediti didattici Google](https://docs.cloud.google.com/billing/docs/how-to/edu-grants) si applicano ai servizi proprietari idonei. Sono esclusi prodotti Marketplace e modelli partner. La schermata del coupon non evidenzia restrizioni specifiche. Cloud Run, Artifact Registry, Firestore, Cloud Storage, Logging, Monitoring e Gemini di Google tramite `aiplatform.googleapis.com` sono la selezione proposta. Verifica prima di usarli eventuali condizioni particolari del corso, tariffe degli SKU e che l’account non comporti addebiti personali oltre il credito. Per Firebase Auth usa email e password, senza SMS. Evita sottoscrizioni, throughput prenotato e prodotti partner. Se la copertura di un servizio è dubbia, chiedi conferma al referente del corso e conserva la demo locale.
4. Con il gruppo concorda una quota per le prove. Da **Budget e avvisi** crea un budget per il progetto, includendo tutte le voci e misurando la spesa lorda prima dei crediti promozionali. Verifica chi riceve gli avvisi. Soglie suggerite 25%, 50%, 80% e 100%. I [budget Google](https://docs.cloud.google.com/docs/get-started/learn-about-billing) inviano avvisi e non fermano le risorse. Un costo netto zero può nascondere credito già consumato.
5. Il backend imposta inizialmente zero chiamate. Il limite è cumulativo, registrato in Firestore in `system/gemini.used` prima di ogni tentativo, anche se fallisce. Include l’eventuale confronto visivo, fino a due tentativi per richiesta senza retry automatico del modello. Non limita i costi per storage, rete, istanze, accessi Firebase o altre applicazioni. Non garantisce una soglia in dollari. Niente load balancer esterno.

## 2. Collegare Firebase al progetto esistente

Passaggi futuri. Non creare un secondo progetto o un altro account di fatturazione.

1. Accedi alla [console Firebase](https://console.firebase.google.com/) con lo stesso account. Se il progetto è già presente, aprilo. Altrimenti scegli [Aggiungi Firebase a un progetto Google Cloud](https://firebase.google.com/docs/projects/use-firebase-with-existing-cloud-project) e seleziona il progetto del corso. Valuta personalmente eventuali termini. Analytics non è necessario.
2. In Authentication, metodo di accesso, attiva [Email/Password](https://firebase.google.com/docs/auth/web/password-auth). Prepara due account di test separati. Concorda con il collega Android il package corretto per la registrazione e la consegna privata della configurazione Firebase. Nel client vanno solo i dati dell’app Firebase. L’edge e il cloud devono verificare token dello stesso project ID.
3. Controlla in Firestore se esiste già il database `(default)`. Se manca, lascialo creare da Terraform. Se esiste già, registra posizione e modalità e importalo nello stato prima di pianificare cambiamenti. Evita ogni piano che lo elimini o lo ricrei. La configurazione proposta usa europe-west1. La scelta della località è da concordare prima della creazione.
4. Verifica che il solo backend debba accedere a Firestore. Per un database dedicato pubblica dalla console Firebase le regole in [firestore.rules](infra/firestore.rules). Controlla eventuali regole già presenti prima di sostituirle. Le [librerie server usano IAM](https://firebase.google.com/docs/firestore/security/rules-structure). Il bucket viene creato privato direttamente su Google Cloud.

## 3. Preflight e infrastruttura

Occorreranno [Google Cloud CLI](https://cloud.google.com/sdk/docs/install), [Docker](https://docs.docker.com/desktop/setup/install/mac-install/) e Terraform 1.7 o successivo. Sul Mac è disponibile una copia locale di Terraform in `cloud/local/terraform`. I comandi seguenti partono sempre da `cloud/`. Le credenziali ADC restano sulla macchina. Non creare chiavi di servizio JSON da condividere.

```sh
source .venv/bin/activate
export PATH="$PWD/local:$PATH"
gcloud auth login
gcloud auth application-default login
gcloud projects describe project-mobile-1
gcloud billing projects describe project-mobile-1
terraform -chdir=infra init
terraform -chdir=infra validate
terraform -chdir=infra test
```

Con `gemini_call_limit = 0` il piano iniziale esclude l’API Vertex AI e il ruolo `roles/aiplatform.user`, anche se pubblichi il backend. Un limite positivo include entrambi nel piano. Se in seguito riporti il limite a zero e applichi il piano, il backend blocca le chiamate e Terraform revoca il ruolo che aveva assegnato. L’API già abilitata resta disponibile per il progetto condiviso perché `disable_on_destroy = false`.

Gli ultimi test usano un provider simulato. Copia `infra/terraform.tfvars.example` in `infra/terraform.tfvars`. Solo a controlli completati cambia `billing_verified` in true. Lascia immagine vuota e limite a zero. Il primo piano prepara API, repository, bucket, Firestore, service account e IAM. Serve accesso adeguato al progetto. Il file di stato locale va protetto e mantenuto da un unico responsabile. Se il database già esiste, dopo aver adattato la regione esegui l’import una sola volta.

```sh
# Solo per database già esistente
terraform -chdir=infra import google_firestore_database.catalog 'projects/project-mobile-1/databases/(default)'
```

Genera il piano e leggi l’elenco. Applica il piano salvato solo dopo aver verificato progetto, autorizzazioni e costo di tutte le creazioni. Fermati se compare una sostituzione inattesa.

```sh
terraform -chdir=infra plan -out=base.tfplan
# Solo dopo la verifica manuale
terraform -chdir=infra apply base.tfplan
```

## 4. Caricare il catalogo e pubblicare il backend

1. Ripeti la generazione del segreto per ciascun nodo con un nome file diverso. Il file locale è escluso da Git. Conserva il segreto in modo sicuro e trasferiscilo al collega edge tramite un canale privato. In Terraform inserisci solo il digest stampato come `node_hashes = { rome = "..." }`. Il token in chiaro è quello senza fine riga.
2. Prepara una voce distinta per ciascun ID nella mappa node_hashes. Aggiungere digest richiede un aggiornamento della configurazione Cloud Run tramite Terraform. La base URL, la posizione, il raggio e compute_level arrivano dal PUT effettuato da ciascun nodo all’avvio. Controlla le 20 schede di Roma e le attribuzioni. Il bootstrap carica il catalogo iniziale conservando il registro.

```sh
mkdir -p local
(umask 077 && python -c 'import secrets,hashlib,pathlib; s=secrets.token_urlsafe(32); pathlib.Path("local/rome.secret").open("x").write(s); print(hashlib.sha256(s.encode()).hexdigest())')
export ASSET_BUCKET=$(terraform -chdir=infra output -raw bucket)
python -m lens.seed
python -m lens.bootstrap --publish-reviewed-catalog
```

3. Compila in locale per Linux amd64 dalla cartella cloud. Il contesto è la radice della repo. `Dockerfile.dockerignore` esclude credenziali, local, mobile, edge e fixture. Il comando push carica l’immagine su Artifact Registry e può consumare credito.

```sh
gcloud auth configure-docker europe-west1-docker.pkg.dev
IMG=europe-west1-docker.pkg.dev/project-mobile-1/art-lens/backend
docker buildx build --platform linux/amd64 -f Dockerfile -t "$IMG:v1" --load ..
docker push "$IMG:v1"
docker inspect --format='{{index .RepoDigests 0}}' "$IMG:v1"
```

4. Copia il valore completo con `@sha256:` nella variabile `image`. Cloud Run consente invocazione pubblica a livello HTTP per accettare token Firebase o del nodo. Solo health è anonimo nell’app. Le richieste non valide possono comunque consumare risorse. Verifica con l’università le [policy di accesso](https://docs.cloud.google.com/run/docs/authenticating/public) prima di applicare. Se l’organizzazione blocca allUsers, interrompi la pubblicazione e concorda il percorso con l’amministratore.

```sh
terraform -chdir=infra plan -out=run.tfplan
# Solo dopo la verifica manuale
terraform -chdir=infra apply run.tfplan
BASE=$(terraform -chdir=infra output -raw base_url)
curl -i "$BASE/v1/health"
curl -i "$BASE/v1/nodes"
```

Attendi 200 e poi 401. Verifica quindi con veri token di test che discovery e sync funzionino, che un nodo non legga asset altrui e che un utente non veda la cronologia dell’altro. Condividi il solo URL con i colleghi. A limite zero il riconoscimento reale restituisce 503.

### Registrazione e popolamento

Dopo la pubblicazione ogni edge usa il proprio token per PUT /v1/nodes/{node_id} e poi per il sync. Controlla che il primo PUT restituisca 204, che il nodo compaia in discovery e che due nodi sovrapposti possano scaricare le stesse foto. L’ordine usa compute_level, senza interrogare l’hardware del nodo. La scelta del nodo è distinta dal bilanciamento delle istanze Cloud Run.

Con `auto_populate = true` (predefinito) e un’immagine configurata, Terraform assegna al service account del backend il ruolo `roles/run.invoker` sul solo job `art-lens-populate`. Il servizio inoltra una richiesta [jobs.run](https://docs.cloud.google.com/run/docs/reference/rest/v2/projects.locations.jobs/run) senza override. L’API aspetta la conferma di avvio e restituisce il catalogo disponibile senza attendere la ricerca su Wikimedia. Il job può consumare credito anche con Gemini disattivato. Per un primo deploy esclusivamente manuale imposta `auto_populate = false` prima del piano. In questo caso il job rimane disponibile per l’esecuzione manuale.

1. Carica le schede iniziali prima di collegare i nodi. Se ogni nodo abilitato ha almeno `min_artworks` opere e tutte le schede Wikidata hanno tre immagini, la registrazione e i sync non avviano il job.
2. Quando manca una zona o una scheda ha poche viste, la prima registrazione o sincronizzazione valida prenota un avvio in `system/population` su Firestore. Ogni esecuzione considera tutti i nodi abilitati. Due nodi con identici centro e raggio condividono la ricerca. Un nodo registrato mentre il job è già in corso potrà innescare un secondo passaggio al prossimo sync se resta scoperto.
3. Il job carica e verifica le schede progressivamente. Solo le schede con tre foto entrano come nuove opere del popolamento ordinario. La scoperta interattiva tramite Gemini può iniziare da una foto documentata e riceverne altre dopo il sync. Se le fonti non bastano, il log `population_incomplete` segnala quante zone o schede restano incomplete. Un passaggio terminato senza errori non si ripete a ogni sync per gli stessi elementi.
4. Se la partenza fallisce, il registro resta valido. Un sync successivo può riprovare dopo cinque minuti. Per la stessa richiesta sono previsti al massimo due tentativi automatici. Un blocco di 35 minuti protegge da esecuzioni simultanee e scade in caso di arresto improvviso del worker, il cui timeout è di 30 minuti. Il job stesso ha una sola attività e zero retry di Cloud Run.

Per ripetere una ricerca rimasta incompleta controlla prima i log, la disponibilità delle fonti e il budget. Dopo autorizzazione, puoi avviare manualmente il job.

```sh
gcloud run jobs execute art-lens-populate --region europe-west1 --project project-mobile-1 --wait
```

Per ricostruire una prova cerca in Logs Explorer gli eventi `api_request` con `operation=register_node` oppure `operation=sync`, `node_id`, versione, numero di schede, durata in ms e stato HTTP. Confronta `population_requested`, `catalog_add` e `population_finished`. In caso di problemi cerca `population_start_failed`, `population_already_running` e `population_incomplete`. I log applicativi riportano i request ID validati per riconoscimento e cronologia. Evita di condividere URL completi e log di piattaforma contenenti query string. Ricontrolla immagini, licenze e posizione prima della presentazione.

## 5. Prima inferenza autorizzata e spegnimento

Verifica nel progetto la disponibilità e la tariffa di [Gemini 3.8 Flash](https://docs.cloud.google.com/gemini/platform/models/gemini/3-8-flash) su endpoint globale e le condizioni per l’invio delle foto. L’endpoint globale non impone elaborazione solo in Europa. Il codice usa [REST con ADC](https://docs.cloud.google.com/gemini/platform/models/guides/gemini-3-8-flash). Non usa chiavi AI Studio. Se il modello è indisponibile o richiede un altro piano, sospendi la prova.

Con autorizzazione esplicita e saldo verificato imposta il limite cumulativo al valore già usato più due. Ripeti piano, revisione e applicazione. Prova una foto autorizzata distinta dalle viste del seed. In Logs Explorer filtra `resource.type="cloud_run_revision" AND jsonPayload.request_id="UUID"`. Controlla gemini_attempt, gemini_usage e recognition. Confronta con Billing per SKU e consumo credito una volta aggiornati i dati. Una prenotazione fallita non dimostra consumo fatturato.

Dopo il test riporta il limite a zero. Dopo la demo arresta i pull dell’edge, svuota `image` e riesamina il piano per eliminare il servizio e la relativa autorizzazione pubblica. Il bucket, le immagini del registro, i dati Firestore e i log possono continuare a occupare spazio. Concorda con il gruppo backup e rimozione mirata, incluse eventuali copie conservate. Firestore ha protezione contro la cancellazione. Non lanciare una distruzione indiscriminata del progetto condiviso.
