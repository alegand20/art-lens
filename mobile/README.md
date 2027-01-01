# Art Lens mobile

Android app, Kotlin and Jetpack Compose. It recognizes the artworks near the user with **DINOv2 Small**, on the phone and
without network. When the phone is not sure, it asks the edge of the area and then the cloud. The group chose this method
after a [benchmark](benchmark/RESULTS.md) against ORB and SIFT.

## Setup

The model, 23 MB, is not in Git and must be created once. The needed Python packages are in the first lines of the
script:

```bash
python3 tools/export_dinov2.py app/src/main/assets/models
rm app/src/main/assets/models/dinov2s_224.onnx
```

The second command removes the full-precision copy, which the app does not use.

The app also needs `google-services.json`, the settings of the Firebase project of the group. It is not in Git: ask the
group for it and put it in `app/`. Without it the build stops. It contains no password.

Then open this folder in Android Studio, choose the phone and press Run. From the terminal, Gradle needs the Java of
Android Studio:

```bash
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew :app:installDebug
```

## Screens

| Screen | Content |
|---|---|
| Map | The streets and the artworks around the user, or a radar without network. Below, "Vicino a te": the closest ones with distance and direction |
| Artwork | Opened from the map or from the list: image, description and sources of one artwork, with "Fotografala" and "Indicazioni" |
| Take photo | Camera, "Dal vivo" switch and one photo of the gallery, then who is searching, then the result |
| Itineraries | The active one, then the sets of artworks to visit, with the number of stops and the distance. See below |
| Itinerary | The stops with their artworks, the closest ones first. The user can leave out the ones that do not interest them, then "Avvia" |
| Active itinerary | The map with the numbered stops, and their list in order. A touch on a stop opens its card, with "L'ho vista". "Concludi" and "Abbandona" are under the list |
| History | Artworks found by the user, day by day, with three filters |
| Profile, on the top right | Account, sources and licences, test tools |
| Sources and licences | Who made the map, the models, the data of the artworks and the libraries, with the texts of the licences |
| Test tools | Fake position, direction, edges, address of an edge by hand, catalogue, more photos of the gallery, numbers of the last photo |

- Map, Take photo, Itineraries and History are in the bar at the bottom, which is hidden only by the camera. The normal
  screens have no technical data: similarities, times and nodes are only in the test tools. The numbers of a photo are
  also under "Dettagli tecnici", in the menu of the result.
- The result shows the web image of the artwork with author and license, or the photo of the user when there is none.
- While waiting, the app shows only what it knows. The edge usually asks the cloud by itself, so "Cloud" appears only
  when the app itself asks the cloud. There are no percentages.
- Title and buttons of every case are in `photo/ResultCase.kt`, without any drawing, so that they can be tested.
- A fake position, invented data and simulated accounts are declared in red **on every screen**, all on one line.
- "Ultima foto", next to "Vicino a te", goes back to the last photo, also while it is still being searched. It is there only
  after a photo, until the app is closed.
- The text follows the size chosen in the phone settings. Only the red line, the credits of the map, the filters of the
  history and the name of the "Dal vivo" switch grow at most 1.2 times (`CompactText.kt`): with a larger text they would
  be cut. The buttons and the names in the bar get smaller only when they do not fit.
- In the camera the words about "Dal vivo" are next to the switch: under the preview they made it smaller.
- The texts are in Italian when the phone is in Italian, otherwise in English. This file uses the Italian ones. The
  descriptions of the artworks are in English. The theme is light or dark, as in the phone settings.
- The open screens are a short list in `Screens.kt`: they are few, so there is no navigation library.
- The direction is updated every second: "davanti" means less than 45 degrees from the camera. The quarters are
  wide because near a monument the compass can be very wrong.

## How the map works

The streets come from [OpenFreeMap](https://openfreemap.org), with the data of OpenStreetMap, and are drawn by
[MapLibre](https://github.com/maplibre/maplibre-native) 13.8.1. Both are free and need no key.

| Case | What the app does |
|---|---|
| Position known | The blue dot is the user. The map follows it, about 300 m on each side |
| Direction of the camera known | A cone of 90 degrees, as wide as "davanti" in the list |
| Direction not reliable, or phone held flat | No cone |
| Map moved by hand | It stops following. The button with the target goes back to the user |
| Position not known | A wide map of Europe. The list says what is missing |
| No network, or map not loaded after 5 seconds | The radar takes its place, see below. Without the position there is only "Mappa non disponibile" |
| Phone turned | Map and list side by side |
| Touch on an artwork, or on its name | Its card opens and the map goes there |
| Artworks almost in the same place, such as San Pietro in Vincoli and the Mosè | The touch shows all of them, then the user chooses one |
| Card closed | The map goes back to the user, or to where it had been moved |

**Card of an artwork.** It opens from the map, from the list and with "Vedi sulla mappa", which is in the result and in the
history. It confirms nothing: opening it does not make the artwork found, and a photo taken from there is recognized like
any other, also when it is of another artwork.

- "Vedi sulla mappa" is there only for a recognized artwork with a position, never for "Forse è…".
- "Indicazioni" opens the map app of the phone with a `geo:` address. That app receives the place and the name of the
  artwork, not the position of the user. Without a map app, a message says so.
- Without the position of the user the card has no distance.

**Radar.** Without network the map cannot be trusted: MapLibre keeps the areas already seen, so it would show some streets
and leave the others empty. The radar needs only the position and the catalogue saved on the phone. It is drawn with the
`Canvas` of Compose, without other libraries.

- The user is in the middle. What is in front of the camera is up, or the north when the direction is not known.
- It has the same artworks of the list below, within 300 m, with the same pins, names and touch of the map. It is wider
  only with the fake position "Tutta Roma".
- With a card open it arrives just beyond that artwork, also when it is far away.
- A name without room is not written. The artwork is still in the list.
- "No network" means that Android has no active network, as in airplane mode. If the network is lost while the app is open,
  the radar waits 5 seconds: a short tunnel must not change the screen. The map comes back by itself.
- With a network that does not give the map, such as a Wi-Fi without Internet, the reason is another one and there is
  "Riprova".
- Taking photos does not change: without network the phone still recognizes the saved artworks.

**Which artworks.** The ones that the edge knows within 2 km (PROVISIONAL), at most the closest 50, and the ones that the
user has found, also far away. If the edge has more than 50, the end of the list says so. They are asked again after a walk
of 500 m (PROVISIONAL).

- It is a second `GET /v1/artworks`, after the one of 300 m that the photos need. The two are kept apart: with a wide area
  the catalogue could be cut at 50 artworks, and then the phone could not recognize a photo alone.
- The artworks of the map are only in memory, and a photo is never compared with them.
- The answer has also the vectors of the images, which the map does not need: the contract has no way to leave them out.
- With the edge off, the map has the artworks of the saved catalogue and the found ones.

**Found or to discover.** A green pin with a tick is an artwork that the user has found, an orange one is still to
discover. The sign is different too, for who does not tell the colours apart. Red is only for warnings.

| In the history | On the map |
|---|---|
| `recognized` and `on_site` | Found |
| `uncertain` ("Forse è…") | To discover: nobody confirmed it |
| `image_only`: a book, a screen, the gallery | To discover: the user was not there |
| Recognized with the fake position | Found only while "Posizione finta" is on, with its red line |
| Invented by a mock | Found only while the red line says "dati finti" |
| Removed, or refused with "Non è quest'opera" | To discover |

Being close to an artwork never makes it found. The rule is in `map/MapArtwork.kt`. The map reads the history saved on the
phone, and asks the cloud for it once for each user, for who signs in on a new phone.

- The names of the map are in the language of the app when OpenStreetMap has them, otherwise in the local one. The styles
  alone would write "Fountain of Neptune".
- The app gives its own position to MapLibre, which never reads the one of the phone: the fake position of the tests works
  here too.
- OpenFreeMap sees which area is on the screen. It never receives photos, account or history. MapLibre keeps the areas
  already seen in `mbgl-offline.db`, only on the phone.
- The credits on the map are wanted by the licences of OpenMapTiles and OpenStreetMap. They are always visible.
- The styles are `positron` and, in the dark theme, `fiord`: in the one called `dark` the streets are hard to see.
- The package is `android-sdk-opengl`. The default one uses Vulkan, and its last versions still fix problems of single
  phones. MapLibre asks for OkHttp 4 and runs here with the 5.5.1 of the app.
- MapLibre adds about 12 MB to the debug app. On an Oppo CPH2067 with Android 11 the start of the debug app takes 3.9
  seconds instead of 3.7, medians of 5 starts.

## Try the app with the mocks

The app asks the cloud which edges exist, then it calls the edges. `tools/mock_cloud.py` is a **mock** of the cloud: it
gives the addresses of the mock edges, answers to the photos with invented artworks and spends no credits. The app shows
"dati finti" when the cloud is on the computer.

`tools/mock_edge.py` is a **mock** too: it answers like the API contract, with the vectors of 20 real artworks in Rome,
but it never looks at the photos. It logs whether a token is there, without checking it. Its answers to the photos are
invented ("Opera inventata 1"). The app shows "dati finti" when it uses it, the test tools say which part is a mock. For
the real edge see "Try the app with the real edge".

1. Start the two mocks on the computer, each in its own terminal:

   ```bash
   python3 tools/mock_cloud.py
   ```

   ```bash
   python3 tools/mock_edge.py
   ```

2. Connect the phone by USB and let it reach the computer, again every time the cable is connected:

   ```bash
   adb reverse tcp:8100 tcp:8100
   adb reverse tcp:8000 tcp:8000
   ```

3. In the app open the profile and "Strumenti di prova", turn on "Posizione finta" and choose a place: it downloads the
   artworks around it. Then touch "Scatta" to take a photo or to choose one from the gallery. If the mock edge is
   stopped, the catalogue stays on the phone and the photos go to the mock cloud. If that is stopped too, they show
   "Riprova".

`--status 503` and `--embedding-version other` make the mock answer with an error or with vectors of another model.
`--photo CASE` changes only the answer to the photos: `recognized` (default), `uncertain`, `unknown`, `processing`,
`unauthorized`, `too_large`, `busy`, `unavailable`, `cloud_unavailable`, `cloud_timeout`, `other_request`, `not_json`.
`--photo-delay 10` waits 10 seconds before it. `--max-artworks 1` sends only the closest artwork: with "Colosseo", where
there are 2, the list is incomplete, as in a big museum.

To try two edges in the same area, start the cloud with `--nodes mock-rome mock-rome-2` and a second edge with
`--node mock-rome-2 --port 8001`, then `adb reverse tcp:8001 tcp:8001`. `mock-rome-2` is the more powerful one, so it comes
first. `--status 503` and `--delay 12` make the mock cloud fail or give the list late.

For the photos the mock cloud has `--photo unknown` (or `uncertain`, `unavailable`...), `--photo-delay 60` for a slow
search and `--busy 2` to refuse the first two photos. To try an edge that did not wait for the cloud, start the edge with
`--photo cloud_timeout` and the cloud with `--edge-photos 10`: the outcome is ready 10 seconds after the first question.

The mock cloud keeps the history of each user only in memory: when it stops, the history is empty. `--history 503` (or
`401`, `400`) makes only the history fail, `--history-page 2` gives it in pages of 2 entries.

Another cloud is chosen when the app is built: `./gradlew :app:installDebug -PcloudUrl=https://...`. Android blocks plain
`http` except towards `localhost` in the debug version.

Both mocks also give three **invented** itineraries, from `tools/mock_itineraries.py`: the example of the contract, one with
five monuments and one with ten stops, the most that the contract allows. The cards are the ones of the mock catalogue.
`--itineraries CASE` changes the answer of the edge or of the cloud:

| Case | Answer |
|---|---|
| `all` (default) | The three itineraries |
| `none` | An empty list |
| `old` | 404, as a server of version 1.3.1. The cloud also forgets who marked an artwork by hand, as the real one did |
| `list-only` | The list, but 404 to every detail |
| `unavailable` | 503 |

A cloud on `localhost` or on a private Tailscale network (`.ts.net`) is always shown as a mock.

## Try the app with the real edge

The node runs on this computer with Docker, together with the mock cloud of the edge: no credits are spent. The guide of
the edge is `edge/README.md`, on the branch `main`.

1. In `edge/.env` set `AUTH_MODE=firebase`, `FIREBASE_PROJECT_ID` with the `project_id` of `google-services.json` and
   `NODE_BASE_URL=http://localhost:8000/`. Then start the node as its guide says.
2. Connect the phone. The app looks for the cloud on the port 8100, the mock cloud of the edge is on the port 9000:

   ```bash
   adb reverse tcp:8000 tcp:8000
   adb reverse tcp:8100 tcp:9000
   ```

3. Sign in with a real account, choose the fake position "Colosseo" and touch "Aggiorna catalogo": 2 artworks arrive.
4. Turn "Dal vivo" off, otherwise the phone may answer alone, and photograph `edge/mock_cloud/sample/arena-01.jpg`.

Tried on 28 December 2026 with an Oppo A72 and a Mac: account accepted, drawing recognized by the edge, another photo
passed on to the mock cloud. The sample catalogue contains only drawings, so this says nothing about real artworks.

The mock cloud of the edge keeps the history only in memory: when it stops, the history is empty.

An answer of the mock cloud shows "Dati finti" also when it comes through the edge.

## Write the address of an edge by hand

"Scrivi l'indirizzo dell'edge", in the test tools, is for an edge that the cloud does not know, for example on a private
Tailscale network. The address stays on the phone until "Togli".

- It must be `https`, because the photo and the token of the user go there. Plain `http` is accepted only for `localhost`,
  that is a computer reached with `adb reverse`. A path, such as `/v1/health`, is removed.
- That edge goes before the ones of the cloud, whatever the position, also when the cloud is off or "Dal vivo" is off.
- If it does not answer, the app goes on as usual: the other edges, then the cloud.

## How the edge is chosen

The cloud advises, the app contacts the edges directly. The photos never pass through the cloud to be sorted.

1. Before downloading the catalogue, the app calls `GET /v1/nodes` with its position rounded to three decimals, about
   100 m. It asks again only after 10 minutes, after 1 km, when an edge was not reachable or with "Aggiorna catalogo".
   These values are provisional.
2. The cloud puts first the most powerful edge that covers the position. The app keeps this order.
3. The list is saved in the Room database. The position is not.

| Case | What the app does |
|---|---|
| The cloud is off, slow (over 10 seconds) or answers with an error | Uses the last saved list. The test tools say it |
| No list was ever received | The phone still uses its saved catalogue. A photo to send asks for the list again |
| An edge is off, busy, slow or answers badly to the catalogue request | Asks the next one that covers the area |
| An edge was not reachable, or a proxy answers 502 for it | For one minute it is tried after the others |
| No edge covers the position | Uses only the closest one |
| An edge has a wrong address, or is disabled | It is skipped |
| "Dal vivo" off or no position | Uses the edge written by hand, if any, then the one of the saved catalogue, then the others that cover its centre |
| The edge refuses the token also after a new one | Stops: the other edges would refuse it too |

For the photos see "How a photo is searched".

## How the catalogue works

- The app calls `GET /v1/artworks` and saves cards and vectors in a Room database.
- Each download replaces the saved catalogue in one transaction, so the artworks removed by the edge disappear. If the
  download fails, the old catalogue stays. Without network only the last downloaded area is available.
- If `embedding_version` is not the one of the app, the vectors are not saved and every photo must go to the edge.
- A wrong vector refuses the whole answer.
- The edge sends at most the 50 closest artworks, but it also says how many there are (`total_in_radius`). When there are
  more, the list is incomplete: see "How the recognition works".

## How the quality of a photo is checked

OpenCV checks if the photo is blurred or too dark, before it is sent. The check can be wrong, so it only gives advice.

| Case | What the app does |
|---|---|
| Good photo | Sent at once, as always |
| Bad photo, but the phone recognizes the artwork | Shows the artwork, no advice |
| Bad photo of the camera, and the phone is not sure | Not sent: "La foto sembra mossa" or "troppo buia", with "Rifai" and "Invia lo stesso" |
| Bad photo of the gallery | Sent, with the advice: it cannot be taken again |
| The artwork is recognized by edge or cloud | The advice disappears |
| Photo without edges, like a wall | It is not called blurred |
| The check fails | The photo is treated as a good one |

- **Sharpness**, from 0 to 1. The photo, reduced to 512 pixels, is blurred again: a sharp one loses many edges, a blurred
  one very few. It is measured in four directions and the worst counts, because a shaken photo keeps the edges along the
  movement. Minimum 0.50.
- **Light**, from 0 to 255: the level reached by the brightest 5% of the photo. The average would refuse the good photos of
  monuments at night, which have a black sky. Minimum 38.

Both limits are **provisional**. On 29 December 2026 they were compared with 38 photos taken indoors with an Oppo A72:

| Photo | How many | Sharpness | Light | Advice |
|---|---|---|---|---|
| Sharp | 7 | 0.553 to 0.676 | 140 to 213 | 0 |
| Shaken a lot | 7 | 0.338 to 0.423 | 147 to 253 | 7, blurred |
| Shaken a little | 5 | 0.432 to 0.544 | 185 to 213 | 3, blurred |
| Dark, but the objects are visible | 6 | 0.655 to 0.755 | 39 to 99 | 0 |
| Dark, the objects are hardly visible | 3 | 0.719 to 0.785 | 15 to 33 | 3, too dark |
| Dark or almost black | 8 | 0.673 to 0.930 | 6 to 36 | 8, too dark |
| Lamp in a dark room | 2 | 0.643 and 0.794 | 65 and 207 | 0 |

The minimum of the sharpness is between the sharp photos and the ones shaken a lot. The minimum of the light was 25
during the first shots, and three dark photos had no advice. 38 is between the lightest black photo (36) and the darkest one
with visible objects (39): they are very close, so a photo near the limit can go either way. The column of the advice was
computed again with the final limits. Few photos, of one phone, also used to
choose the limits: this is not an independent check. The measure takes about 0.1 seconds on this phone.

The other data are 55 real photos of Rome, which all pass (the lowest have 0.575 and 120), and copies of them blurred by a
program in five directions, 1920 pixels wide:

| Movement | Copies called blurred |
|---|---|
| 19 pixels | 15% |
| 39 pixels | 92% |
| 61 pixels | 97% |

Out of focus photos and the effect on the edge were not measured. The usual variance of the Laplacian was discarded: it
also depends on the contrast, so it confuses soft subjects and shaken photos.

On the phone a light blur does not matter: with 19 pixels the similarity to the good photo stays 0.95 (median of 28
photos), with 61 it falls to 0.69. This is why only a strong blur is reported.

## How a photo is searched

The phone tries first. The photo is sent, without asking unless it is bad, only if the phone is not sure, cannot
compare or has an incomplete list. Phone and edge never search at the same time: the phone usually needs less than a
second, so little time would be saved.

1. The photo becomes an upright JPEG, longest side 1920 pixels, at most 5 MB. It is written again from the pixels, so the
   position and the other hidden data of a gallery photo are removed.
2. `POST /v1/recognize` sends it with the position, only for `on_site`, and the 5 best local candidates as a hint.
3. The app waits up to 150 seconds for each server. "Annulla" stops everything and closes the connection, so the edge can
   avoid calling the cloud.
4. If the edge gives no outcome, the photo goes to the other edges of the area and then to the cloud. Photo and
   `request_id` are always the same, so the cloud does not pay Gemini twice.

An outcome is final, also `unknown`: the other edges have the same artworks, and the edge has already asked the cloud.

| Answer | Next step |
|---|---|
| Edge off, busy (429), unavailable (503), error or wrong answer | Next edge of the area, then the cloud |
| Edge silent for 150 seconds | Cloud: the user has already waited for long |
| `cloud_unavailable` from the edge | Cloud, once. The other edges would search the same artworks |
| `cloud_timeout` or `processing` | The cloud has the photo: only `GET /v1/recognitions/{request_id}` |
| Cloud silent for 150 seconds | As above |
| Cloud busy (429) | Two more attempts, after 3 and 6 seconds |
| Cloud off or with an error | The search ends, see below |
| Token refused twice, 400 or 413 | The search stops: it would be the same everywhere |
| No edge known, or without position the last edge does not answer | Cloud |

The outcome is asked with longer and longer pauses, from 2 to 15 seconds, for about two minutes. It ends before if the
cloud does not know the request, has a problem or is not reachable three times in a row. Meanwhile the next photo can start.
These values are provisional. The code is in `search/PhotoSearch.kt`.

| Case | What the app does |
|---|---|
| `recognized` | "Riconosciuta dal telefono", "dall'edge" or "dal cloud", with the card. An answer without a verified card is refused |
| `uncertain` | "Forse è…" and "Non confermata", never as certain. Without a proposal "Risultato incerto" |
| `unknown` | "Opera non trovata" |
| Nobody gives an outcome | "Ricerca non riuscita", the reason and "Riprova" with the same `request_id` |
| As above, incomplete list, nobody searched, similarity over the thresholds | Also "Forse è…" and "Non confermata", never as recognized |
| The cloud is still searching after two minutes | "Riprova" asks again only for the outcome, the photo is not sent |
| 400 or 413 | No "Riprova": the same photo would be refused again |
| "Non è quest'opera" | New request that excludes the artwork, also when the phone recognized it |
| "Era la foto di un'immagine" | New `image_only` request without position |
| New photo while waiting | The old search is closed |

More photos are sent one at a time. A photo is never saved: if the app is closed while waiting, it must be taken again.
For gallery photos `captured_at` is the moment in which they are chosen, because the app does not read their date.

## How the history works

The history contains the artworks found by the user, never the photos nor the position. The phone saves each entry first
in its database, then sends it to the cloud, so nothing is lost without network and the same history is on every phone.
What was not sent is sent again when the app opens, at the next change or when the history is opened. Nothing is sent
while the app is closed.

| Case | What the app does |
|---|---|
| Recognized by phone, edge or cloud | Saves it |
| "Forse è…" with a card | Saves it as `uncertain`, not confirmed |
| Not found, or uncertain without a card | Saves nothing |
| "Riprova" gives the real answer | Replaces the proposal, same `request_id`. Without an artwork the proposal is removed |
| "Non è quest'opera", "Era la foto di un'immagine" | Removes the entry. The new search may save another one |
| Fake position, photo of a picture, or artwork farther than 5 km (provisional) | Saves it as `image_only`: "Non vista dal vivo" |
| Entry removed without network | It disappears at once, the cloud is told later |
| Entry changed while it is being sent | The last change wins |
| The cloud refuses an entry (400) | It stays on this phone and is not sent again |
| Whole history deleted from the menu | It disappears at once, after a confirmation. The cloud removes the entries one at a time, also later |
| Entry removed from another phone | It disappears here too, when the history is updated |
| The history arrives only in part | Nothing changes on the phone |
| Another user signs in | Everybody sees and sends only their own entries |
| Artwork marked by hand in an itinerary | "Vista" instead of who found it. The details say that it was marked by hand, and if the user was far or without a position |
| Answer or catalogue of a mock | "Dati finti". It is never sent to a real cloud |

The database is `history.db`, separate from the one of the catalogue: that one is deleted and downloaded again when its
tables change, the history cannot be. Its tables are described in `app/schemas`; a change needs a Room migration.

The entries are grouped by day, from the most recent, in the time zone of the phone. The filters are in
`history/HistoryList.kt`:

| Filter | Entries |
|---|---|
| "Tutte" | All |
| "Viste dal vivo" | `on_site`, also the ones not confirmed, which say so |
| "In forse" | Not `recognized`: "Forse è…" and "Non confermata" |

Each entry shows a small image, type, time and who found the artwork. A touch shows the large image, the description,
the sources, "Vedi sulla mappa" and "Togli". Author and license are under the large image: in the small one they could
not be read.

| Case | What the app does |
|---|---|
| Image of the artwork | Downloaded from the web, always with author and license. It is never the photo of the user |
| Image already seen | Visible also without network, from the cache of the app |
| Image that does not arrive | "Immagine non disponibile", an icon in the small one. "Aggiorna cronologia", in the menu, asks for it again |
| Card without image or sources, as many proposals | That part is not shown |
| Touch on the credits or on a source | Opens the browser, only for `http` and `https` addresses |
| "Togli" | Asks to confirm, then the entry disappears here and in the cloud |
| Type not known by this version | "Altra opera" |

[Coil](https://github.com/coil-kt/coil) downloads and reduces the images. Wikimedia Commons refuses the default name of
OkHttp (403), so the app introduces itself as `ArtLens`. The version is 3.6.3 because 3.7.0 needs a newer Android SDK.

Tried on the emulator with the mock cloud and with the code of the real cloud running on the computer, not on Cloud Run.

## How the itineraries work

An itinerary is a set of artworks to visit, with a title. The contract 1.4.0 has the formats, the code is in `itinerary`.
Tried on the Oppo A72 and with the code of the edge running on a computer. **Not yet tried** with the real cloud or while
walking: see "Tried with the code of the edge and of the cloud".

1. The app asks the edges for the list, in the same order used for the photos. The first list that is not empty is used.
2. If no edge has itineraries, the app asks the cloud.
3. The whole itinerary comes from who gave the list. If that edge does not give it, the app asks the cloud.

| Case | What the app does |
|---|---|
| 404, the edge has version 1.3.1 and does not know the itineraries | Asks the next edge, then the cloud. The edge is still used first for the photos |
| Edge busy, off, slow or with a wrong answer | The same |
| Empty list, or 404, also from the cloud | There are no itineraries: it is not an error |
| No edge has itineraries and the cloud does not answer | It is an error, because there may be some |
| Token refused | Stops: the other servers would refuse it too |
| Another itinerary, more than 10 stops, the same stop or artwork twice | Refuses the answer as wrong |
| The list was already there and nobody answers now | Keeps it, and says that it may be old |
| Nobody has the chosen itinerary any more | "Questo itinerario non è più disponibile", without "Riprova" |

On the screens:

- The list is asked again every time it is opened. The itineraries stay in the order of the server, from the closest one.
- The stops are sorted by distance when the itinerary opens, and they do not move while the user walks. This is not yet the
  order of the visit. Without a position they stay as they arrived, and no distance is written.
- A removed stop stays in its place with "Rimetti", so a wrong touch is easy to undo. One stop must always be left.
- The app remembers the choice only for the last itinerary opened, until it is closed: nothing is saved before a visit
  starts.
- A touch on an artwork shows its large image with author and license, the description and the sources.
- A stop that is the artwork itself shows its name once. A museum or a church has its name above its artworks.
- The titles are only in Italian, as the contract gives them.

### The active itinerary

"Avvia" saves a whole copy on the phone, in `visits.db`: one for each user, and only one at a time. From then on it needs no
server, and a change on the cloud does not touch it. The images already seen are visible also without network.

**The order.** The app looks for the shortest tour of all, not "every time the closest one", with the method of Held and Karp
(`Tour.kt`). With 10 stops they are about 100,000 steps, instead of the 3.6 million orders to try. The tests compare it with
all the orders, up to 7 stops.

| Rule | Why |
|---|---|
| Computed at the start, when a stop is removed or put back, when the return changes, and with "Riordina da qui" | Never by itself while the user walks: the numbers would change under their eyes |
| Only about the stops still to see. The ones already seen go first in the list | The numbers of the others stay as they were |
| Every time from the position of that moment | The order and the length are saved, the position never |
| By default the tour goes back to the starting point, and a switch removes the way back. With it, the closest end is the first | The length is the same in both directions |
| Without a position there are no numbers and no length, and the list stays as it was | An order that starts from nowhere has no meaning |
| The length is always "in linea d'aria" | On foot it is longer. The streets are in "Indicazioni", so there are no lines on the map |

The map and the radar are the same of the first screen, but they start from a view of all the stops. The next stop is in
front of the others. The name of a stop can be under the pin of another one: it is always in the list too.

### What the user has seen

| Case | What happens |
|---|---|
| "L'ho vista" | The artwork is marked, and a second touch removes the mark. The `request_id` and the time are the ones of the touch |
| The user is within 300 m of the artwork, plus the error of the position up to 100 m | The mark is `on_site`. Farther, without a position or with a fake one, it is `image_only` |
| A photo recognizes an artwork of the itinerary, live and after the start | It is marked by itself. The mark is read from the history, not saved again |
| "Forse è…", the photo of a book, a photo without a usable position | Nothing is marked |
| "Non è quest'opera", or the entry removed from the history | The mark of that photo disappears with its entry |
| A stop with more artworks | It is green when all of them are seen |
| A stop removed after some of its artworks were seen | They still count and are saved |
| "Concludi" | The artworks marked by hand go to the history as "Vista", then the copy is deleted. The ones in a photo are already there |
| "Abbandona" | The copy is deleted, and the marks made by hand are lost. The photos stay in the history |

"Concludi" writes the history first and deletes the copy after. If the app is closed in the middle, the itinerary is still
there: concluding it again writes the same entries, because their `request_id` is already decided. Without network the
entries wait on the phone, as the ones of the photos.

A mark made by hand has `origin: itinerary`: nobody recognized the artwork, so it must be left out of the measures. The
position is sent rounded to about 100 m, only to sort the list. For a mark only "close" or "not close" is saved.

**The cloud must have version 1.4.0 before the itineraries are used.** An older one accepts a mark made by hand but forgets
`origin`, so the artwork would count as recognized by the phone. Today this cannot happen by itself, because the itineraries
come only from a cloud that knows them.

`visits.db` is at version 2, which adds the marks. An itinerary started with version 1 stays: Room does the migration from
the tables in `app/schemas`.

## Sources and licences

The list is in `profile/Credits.kt`. The licences of the libraries are the ones written in the package (POM) of each one,
the others come from the pages of the authors. Checked on 30 December 2026.

| What | Licence |
|---|---|
| OpenStreetMap data | ODbL 1.0 |
| OpenMapTiles, format and styles of the map | BSD 3-Clause for the code, CC BY 4.0 for the design |
| OpenFreeMap; Noto Sans | MIT; SIL Open Font License 1.1 |
| DINOv2 Small, on the phone; MegaLoc, on the edge | Apache 2.0; MIT |
| Wikidata; images of Wikimedia Commons | CC0 1.0; one for each image, written under it |
| AndroidX, Kotlin, OpenCV, OkHttp, Coil | Apache 2.0 |
| MapLibre; ONNX Runtime | BSD 2-Clause; MIT |
| Firebase Authentication, Google Play services | Android SDK License: they are not open source |

Gemini is a service with its own terms, not something that is distributed with the app. The texts of the licences are in
`res/raw`, because BSD, MIT and Apache want them to be distributed with the app. A new library without its credit makes
`CreditsTest` fail.

## How the login works

Everybody needs an account with email and password, because edge and cloud must know the user. Firebase Authentication
keeps the accounts. The app never saves the password and stays signed in until "Esci", also without network.

`auth/Accounts.kt` gives a token to every request. It lasts one hour and Firebase renews it.

| Case | What the app does |
|---|---|
| Unknown email or wrong password | The same message, not to tell who is registered |
| Forgotten password | Firebase sends an email. Also here the app does not tell if the account exists |
| First access without Internet | It explains that Internet is needed |
| Already signed in, without Internet | The phone still recognizes the saved artworks |
| The edge refuses the token | A new token and one more attempt with the same `request_id`, then "Riprova" |
| Token to renew without Internet | "Riprova", nothing is sent |
| Account disabled or deleted | Back to the login when the token is renewed, within one hour |
| "Esci" during a search | The search is closed and the photos are forgotten, so the next user does not see them |

Tokens and passwords are never logged by the app. The Firebase library writes the email of the user in logcat,
which on the phone is readable only by the system and through USB debugging.

The edge accepts these accounts with `AUTH_MODE=firebase`. With `AUTH_MODE=test` it refuses them.

### Try the login without the real project

The Firebase simulator keeps invented accounts on the computer. It needs Node.js and Java. From a folder outside the
project that contains a `firebase.json` with `{"emulators": {"auth": {"port": 9099}, "ui": {"enabled": false}}}`:

```bash
npx firebase-tools@16.0.1 emulators:start --only auth --project demo-artlens
```

Then, from this folder:

```bash
adb reverse tcp:9099 tcp:9099
./gradlew :app:installDebug -PsimulatedAccounts
```

The app shows "account simulati". Uninstall it before going back to the normal version. If the simulator is stopped, the
app says "Something went wrong" instead of "No connection": this happens only with the simulator.

## How the position works

The position only selects the artworks to compare. It never proves which artwork it is, so the thresholds do not change.

| Case | What the app does |
|---|---|
| In front of the artwork (`on_site`) | Compares the saved artworks within 300 m plus the estimated error |
| "Dal vivo" turned off, or gallery (`image_only`) | No comparison on the phone: the photo goes to the edge |
| No permission, position off, only approximate, error over 100 m | As `image_only`, and it says why |
| Position still being searched | Waits up to 3 seconds after the shot |
| Old position | The error grows by 1.5 m every second, a provisional value |
| Moved by more than 100 m, or app just opened | Downloads the catalogue again. After an error it waits 60 seconds. Meanwhile photos can be taken, with the saved artworks |
| No artwork nearby, or without network far from the saved area | The photo goes to the edge |

The app cannot detect a photo of a photo: the user declares it with the switch, which is on every time the camera opens.

The position comes from the Google location services, only while the app is open. It is kept in memory, never saved
nor logged. The edge receives it to find the nearby artworks, the cloud to choose the edge, only rounded to about 100 m,
and to search a photo. Who sends the map sees which area is on the screen.

### Compass

The app reads the direction of the **back camera** while it is open, and keeps for a photo the one of the shot. It is a
hint: it orders the artworks, it never confirms nor excludes one, and the thresholds do not change.

| Step | What the app does |
|---|---|
| Sensor | Rotation vector of Android: magnetometer, accelerometer and gyroscope together. No permission |
| Direction | The one of the camera, not of the top side of the phone: portrait and landscape give the same value |
| North | From magnetic to geographic with the model inside Android, a few degrees in Rome |
| On the phone | Orders the nearby artworks: one behind the user counts up to 1.5 times its distance, as in the cloud |
| Sent | `heading_deg` and `heading_accuracy_deg`, only with a position and "Dal vivo" on. Otherwise `null` |

It is `null` also when the phone has no sensors, asks for a calibration, estimates an error over 45 degrees, or points
more than about 70 degrees up or down (provisional). Many phones do not estimate the error: then it is `null` too.

The recognition on the phone compares all the nearby artworks, so the direction does not change its result. The edge
passes it to the cloud, which uses it to choose the names suggested to Gemini.

To try it on the emulator, with the phone upright and the camera towards the magnetic east (wait about 10 seconds):

```bash
adb emu sensor set acceleration 0:9.81:0
adb emu sensor set magnetic-field -24:-40:0
```

With "Posizione finta" the position is invented but the direction is the real one of the phone, so the compass can be
tried and shown indoors. The screen and the log declare the invented position. Choose "Tra Colosseo e Arco" and place
the picture of each artwork in its direction, away from metal: Colosseo at 24 degrees, Arco di Costantino at 298
degrees, both from the geographic north. In "Vicino a te" the artwork in front of the camera comes first. The degrees
are in the test tools.

"Posizione finta" is **only for tests**. Screen and log declare it, and the gallery photos are compared as if they were
taken there. The radius is the real one, 300 m, plus an invented error of 10 m:

| Place | Artworks nearby in the mock catalogue |
|---|---|
| Pantheon | 1, so there is no second artwork to compare |
| Colosseo | 2 |
| Tra Colosseo e Arco | 2 in different directions, for the compass |
| San Pietro in Vincoli | 2 in the same place |
| Santa Maria degli Angeli | 4 |
| Tutta Roma | 20, radius 10 km |

To try the app around Rome without a computer, choose "Tutta Roma", stop the mock, then turn "Posizione finta" off: the
automatic download fails and the 20 saved artworks stay.

## How the camera works

- CameraX 1.7.0 shows the preview and takes a JPEG of about 1920x1440, a provisional size to be agreed with edge and
  cloud. The preview shows exactly what ends up in the photo.
- The camera screen stays in portrait and only the buttons turn. The photo is upright however the phone is held.
- The photo is not saved in the gallery and contains no position. CameraX writes a temporary file in the private folder
  of the app and deletes it right after the shot; then the photo is only in memory until the next
  one, because the user can search again.
- The camera permission is asked when the camera is opened. Without it the gallery still works.

## How the recognition works

1. The photo is reduced to fit a square of 224 pixels with a neutral border.
2. DINOv2 Small turns it into one vector of 384 numbers that describes the whole image.
3. The vector is compared with all the ones of the catalogue. An artwork has the score of its closest image.
4. The best artwork is accepted if its similarity is at least 0.75 and at least 0.05 more than the second one.
   Otherwise the photo must go to the edge. These thresholds are provisional.
5. If the edge has more artworks nearby than the ones it sent, the phone never decides alone. In a big museum all the
   artworks have the same position, so the right one is often not among the 50 received, and a similar one could pass the
   thresholds. The photo goes to the edge, which searches all of them. The best candidate is shown as "Forse è…, non
   confermato" only when nobody searched, neither the edges nor the cloud. If the edge searched and nobody reached the
   cloud, there is no proposal, because the edge is more reliable than the phone.

The numbers are in the test tools, under "Ultima foto", and in logcat, tag `RecognitionTest`. Photos and positions are
never logged.

## Tests

| Test | What it checks | Where |
|---|---|---|
| `RecognitionDecisionTest`, `ArtworkRankingTest` | Ranking and acceptance rule | Computer, `./gradlew :app:testDebugUnitTest` |
| `CatalogRowsTest`, `EmbeddingCodecTest`, `EdgeApiTest` | Example of the API contract, wrong data, network errors | Computer |
| `EdgeAddressTest` | Addresses written by hand: accepted, corrected, refused | Computer |
| `MockCloudTest` | Which addresses can only be a mock cloud | Computer |
| `ItineraryFinderTest` | Who is asked for the itineraries, old servers, wrong answers, invented data | Computer |
| `TourTest` | The shortest tour, compared with all the orders | Computer |
| `VisitRepositoryTest` | Active itinerary: one at a time, stops, return, no position, marks by hand and with a photo, the end | Computer |
| `ItineraryBrowserTest` | What the screens of the itineraries show, stops removed and put back, old lists, another user | Computer |
| `NodeDirectoryTest`, `CatalogRefreshTest` | List of the edges, order, saved list, next edge when one fails | Computer |
| `PhotoSearchTest` | Whole path of a photo: other edges, cloud, waiting for the outcome, when it stops | Computer |
| `SearchRequestTest`, `RecognizeTest` | Request, answers, errors, timeout and cancelling, with the examples of the contract | Computer |
| `PhotoQualityTest` | Blur, darkness, night, low contrast, on synthetic images | Phone or emulator |
| `QualityProblemTest` | Limits of the quality and when the user is told | Computer |
| `UploadPhotoTest` | Position removed, rotation, size limit, on synthetic images | Phone or emulator |
| `LoginViewModelTest` | Login screen with invented accounts: double tap, errors, password reset | Computer |
| `CatalogDatabaseTest` | Saving and replacing the catalogue and the list of the edges | Phone or emulator |
| `CompassTest` | Direction of the camera in every position, order of the artworks, unreliable sensors | Computer |
| `NearbyArtworksTest`, `TestPlaceTest` | Side and distance of the artworks, fake positions | Computer |
| `NearbyStateTest`, `PhotoUiStateTest` | What the first screen says, when photos and downloads are possible | Computer |
| `UserLayersTest`, `ArtworkLayerTest` | What the map receives, and which artworks a finger touches | Computer |
| `MapArtworkTest` | Which artworks are on the map and which ones are found | Computer |
| `RadarLayoutTest` | Places, range, north and names on the radar | Computer |
| `MapCatalogTest` | When the artworks of the map are asked, and to which edge | Computer |
| `DirectionsTest` | Address for the map app, also with the Italian numbers and strange names | Computer |
| `CreditsTest` | Every library of the app has its credit, and the texts of the licences are there | Computer |
| `ScreensTest` | Which screen is open after "back", after a photo and from the bar | Computer |
| `TextsTest` | Every text is in both languages, with the same placeholders | Computer |
| `SearchAreaTest`, `PositionTrackerTest` | Distances, radius, old or missing position | Computer |
| `SurfaceRotationTest` | Rotation of the photo from the position of the phone | Computer |
| `PhotoCaptureTest` | A shot is an upright JPEG and leaves no file | Emulator only, it takes a real photo |
| `UnconfirmedProposalTest` | When the proposal of the phone is shown | Computer |
| `ResultCaseTest` | Buttons of every result, what is shown while waiting | Computer |
| `HistoryRepositoryTest`, `HistoryNoteTest` | What is saved, sending, removing, pages, errors, two users | Computer |
| `HistoryListTest` | Filters and days of the history | Computer |
| `HistoryLabelsTest` | Names of the types, who found an artwork or marked it by hand, only web pages can be opened | Computer |
| `HistoryDatabaseTest` | Queries of the history on a real database | Phone or emulator |
| `VisitDatabaseTest` | One active itinerary for each user with its marks, and the change from version 1, on a real database | Phone or emulator |
| `ScaledSideTest` | Rounding of the reduced photo, same cases as the edge | Computer |
| `ImageEmbedderTest` | Model and preprocessing, on synthetic images | Phone or emulator |
| `ReferenceCrossCheckTest` | No reference photo is taken for another artwork | Phone or emulator |
| `ExportSampleVectorTest` | Nothing: it writes the vector of `sample.jpg`, to compare phone and edge | Phone |
| `OrbPipelineTest` | ORB code of the benchmark, on synthetic images | Phone or emulator |
| `MethodBenchmarkTest` | Accuracy and time of the methods | Phone, see below |

`./gradlew :app:connectedDebugAndroidTest` runs the ones for phone or emulator.
`ReferenceCrossCheckTest` and `MethodBenchmarkTest` need the reference photos, 40 files from Wikimedia Commons that are
not in Git: `python3 tools/download_references.py`.

### Tried on the screens

Final screens, 30 December 2026, with the mocks and a fake position. The emulator had the screen and the text size (1.6) of
the Oppo, unless written otherwise. The answers of the mocks are invented: these are tests of the app, not of the accuracy.

| What | Where | Result |
|---|---|---|
| The main screens in English and light, in Italian and dark, both with the largest text (2.0), and with the phone turned | Emulator | No text cut, except names of artworks at the border of the map |
| Photo recognized, uncertain, not found, refused, too large, slow edge, edge off, everything off | Emulator | The expected screen every time |
| "Riprova" when the servers are back, "Non è quest'opera" | Emulator | A new answer |
| No network at all, real photo of the Colosseo | Emulator | Recognized by the phone, similarity 0.82. The radar opens from the result |
| Edge and cloud not reachable, real photo of the Arco di Costantino | Emulator | Recognized by the phone, similarity 0.85 |
| Photo of the Pantheon while near the Colosseo | Emulator | Not recognized, best similarity 0.28 |
| Camera not allowed, then allowed; "Esci" and new login | Emulator | The app explains and goes on |
| Itineraries: old, empty, unavailable servers, servers off after the list, no position, app closed by the phone and opened again | Emulator | The expected screen every time |
| Itineraries in English and dark, with text size 1.6 | Emulator | No text cut in the lists. On the map a name can be under a button |
| Active itinerary: app closed and opened again, no network, no position, reordered from another place, phone turned | Emulator | It is still there, with its order |
| Two artworks marked by hand and one with a photo, then "Concludi" | Emulator | In the history two "Vista" and one photo, also in the mock cloud |
| Photo refused or removed from the history, museum with two artworks, everything seen, "Abbandona" | Emulator | The expected marks, nothing in the history after "Abbandona" |
| "Concludi" with the servers off | Emulator | The entries wait on the phone and leave when the servers are back |
| Update of the app with an itinerary already started | Emulator | It is still there |
| Length of three tours of the mock, compared with a separate program that tries all the orders | Emulator | The same |
| Map, card, "Indicazioni" in Google Maps, history, profile | Oppo A72 | They work |
| Radar without network, tried by hand | Oppo A72 | It works |
| Itinerary started, one artwork marked, servers detached, another one marked, "Concludi", servers back | Oppo A72 | Two "Vista" that wait on the phone, then sent |
| The same by hand, with a photo of the Colosseo on a monitor, the cable detached and the app opened again | Oppo A72 | Recognized by the phone, similarity 0.80. Two "Vista" and one photo in the history, all sent when the cable is back |
| Map moved for some seconds by commands of `adb`, debug version | Oppo A72 | 247 frames, 3.6% late, 95% within 14 ms. About 300 MB of memory |

### Tried with the code of the edge and of the cloud

1 January 2027. The edge was the one of `feature/itinerary`, in Docker on a Mac without GPU, with 20 artworks, 40 reference
photos and the three itineraries prepared for the cloud. It is not the node of the group. Three parts were simulated:

- the cloud: the mock of the edge, or the mock of the app for the history;
- the accounts: the edge in `AUTH_MODE=test` does not accept the simulated ones, so a small program changed the token;
- the position, and the photo in front of the camera of the emulator.

| What | Where | Result |
|---|---|---|
| List, stops, start, map, a painting marked in a museum with three, "Abbandona" | Oppo A72, text size 1.6 | It works |
| "Roma antica": one artwork marked from 161 m, one from 1.6 km, one with a photo, then "Concludi" | Emulator | `on_site`, `image_only`, and a photo `on_site` recognized by the phone |
| The same photo without a position | Emulator | Recognized by the edge. The stop is not marked, as decided |
| Cloud off, edge on | Emulator | The itineraries still come from the edge |
| Edge off, cloud on | Emulator | The itineraries of the mock cloud |
| Both off, no active itinerary, app opened again | Emulator | An error with "Riprova" |
| "I luoghi di Caravaggio" in English, then airplane mode and app opened again: a mark and "Finish" | Emulator | The itinerary is there, on the radar. The entry leaves when the app is opened again with the network |

The three entries of "Roma antica" were also given to the check of the history of the real cloud code, on the computer. The
JSON Schema library was replaced by a small program that reads the same contract. The code of `feature/itinerary-cloud`
accepts them and refuses five wrong ones out of five. The mock cloud of the edge answers 400 to the marks made by hand: it
does not know `origin` and `itinerary_id` yet. The app keeps them and writes that the cloud did not accept them.

Still to try: compass and position outdoors, near a real monument; the itineraries while walking, with the edges and the
cloud of the group.

## Repeat the benchmark

1. Run `MethodBenchmarkTest` once: it is skipped, but Android creates the folder
   `Android/data/it.artlens.mobile/files` on the phone.
2. With `adb push`, copy the photos into `test-photos` inside that folder.
3. Run the test again with the phone unlocked. It writes `benchmark.csv` in the same folder.

Times measured on the emulator are not results.

## Code

| Folder | Content |
|---|---|
| `app/src/main/.../recognition` | Model, ranking and acceptance rule. It stays in the final app |
| `app/src/main/.../catalog` | Client of the edge and saved catalogue. It stays in the final app |
| `app/src/main/.../network` | Token, times and errors, the same for edge and cloud; whether there is a network. It stays in the final app |
| `app/src/main/.../nodes` | Client of the cloud and choice of the edge. It stays in the final app |
| `app/src/main/.../search` | Path of a photo through edges and cloud, request and answer. It stays in the final app |
| `app/src/main/.../history` | Saved history, exchange with the cloud and screen. It stays in the final app |
| `app/src/main/.../itinerary` | Itineraries from edges and cloud, their list, their stops and the active one |
| `app/src/main/.../auth` | Accounts, token and login screen. It stays in the final app |
| `app/src/main/.../location` | Position of the phone, compass and distances. It stays in the final app |
| `app/src/main/.../camera` | Preview, permission and shot. It stays in the final app |
| `app/src/main/.../map` | First screen: map, radar and card of an artwork. It stays in the final app |
| `app/src/main/.../nearby` | Catalogue around the user and its list. It stays in the final app |
| `app/src/main/.../photo` | Comparison and search of the photos, screen of the result. It stays in the final app |
| `app/src/main/.../profile` | Account, sources and licences. It stays in the final app |
| `app/src/main/.../testtools` | Fake position and technical data, for tests, measures and demo. It stays in the final app |
| `app/src/androidTest/.../benchmark` | ORB and SIFT, kept only for the comparison. They are not in the app |
| `benchmark` | Results, labels and summary script |
| `tools` | Mock cloud, mock edge, their catalogue and itineraries, download of the references, export of the model |
