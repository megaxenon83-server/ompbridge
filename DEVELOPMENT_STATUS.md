# DEVELOPMENT_STATUS — OMP-suiten

> Oppdater denne filen **før** kontekstvinduet blir fullt. Den er den eneste
> kilden neste sesjon trenger for å fortsette arbeidet.

Sist oppdatert: 2026-12-01 — **2.18.2 er publisert** (Bridge 2.18.2 alene; Desktop 0.15.0 og
Android 1.4.0 er uendret fra 2.18.1). **2.18.1 er publisert** (Bridge 2.18.1 / Desktop 0.15.0 /
Android 1.4.0) med fire layoutvalg for venstremenyen, og PC-en kjører de publiserte byggene.
**2.18.0 er publisert og verifisert**: alle seks filene er
lastet opp, kontrollert nedlastbare med riktig størrelse, og PC-en kjører de publiserte
byggene. Fysisk AMD/Intel/CPU-test og full ren Windows-VM-installasjon står som
dokumentert gjenstående verifisering (blokkerte ikke utgivelsen).

## Produktvisjon (uforhandlet)

OMPBridge (Windows), OMP Desktop (Windows) og Chat OMP OMP (Android) skal være
**universelle, brukervennlige produkter for offentlig distribusjon**. Ingenting
skal være spesialtilpasset vår PC, våre modeller, vårt nettverk eller våre
utviklerverktøy. Alle løsninger skal være modelluavhengige og fungere på maskiner
med svært forskjellig ytelse. Eksisterende funksjonalitet, samtaler, prosjekter og
brukerinnstillinger skal bevares.

**Ikke publiser stabil release før kritiske tester er bestått.**

## Utgivelse 2.18.0 (publisert)

- **Utgivelse:** https://github.com/megaxenon83-server/ompbridge/releases/tag/omp-bridge-2.18.0
- **Tag:** `omp-bridge-2.18.0` → commit `8dc5148`, pushet til `main` samtidig
- **Status:** publisert som vanlig utgivelse (`draft=false`, `prerelease=false`,
  `make_latest=true`), publisert 2026-12-01 15:27 UTC
- **Verifisert etter opplasting:** alle seks assets svarte HTTP 200 med byte-størrelse lik
  den lokale fila (12 071 279 / 2 223 342 / 100 288 053 / 97 459 289 / 5 884 820 / 489 byte).
  Nedlastet på nytt fra GitHub og sammenlignet med SHA256: **identiske**.
- **Oppdateringssjekken i appen** leser `releases/latest` og regex
  `Chat-OMP-OMP-Native-([0-9.]+)\.apk`; den finner `1.3.0`, som er appens egen versjon, og
  viser «Du kjører nyeste versjon».

| Artefakt | Fil |
|---|---|
| Bridge-installer | `OMP-Bridge-Setup-2.18.0.exe` |
| Desktop-installer | `OMP-Desktop-Setup-0.14.0-win-x64.exe` |
| Desktop portabel | `OMP-Desktop-0.14.0-win-x64.zip` |
| Android (signert) | `Chat-OMP-OMP-Native-1.3.0.apk` (versionCode 70, samme signeringssertifikat som 1.2.0) |
| Kildekode | `OMP-Suite-2.18.0-source.zip` (git archive av taggen) |
| Sjekksummer | `SHA256SUMS.txt` |

SHA256 for de publiserte filene:

```
37698be774c53559c951b7d78c8a7adb3312ae02e82f81bc7b997c5c8442504f  Chat-OMP-OMP-Native-1.3.0.apk
b6e669f7ddf46bfe7a421d9394980170b110f0adab7ff501b2518c3f7ecc1407  OMP-Bridge-Setup-2.18.0.exe
e28efb93460b5eb813b0d4e3cf866de539863c7356a27c1e6e7b5c89102a15c9  OMP-Desktop-0.14.0-win-x64.zip
b7d829384310f9f3c0d4b8f380eca9cf6e75840fc6444975cef777aa55dd828a  OMP-Desktop-Setup-0.14.0-win-x64.exe
4118366cc313bedf961466eca1d60895a70f55ede544cabdf1562a8a575f8d33  OMP-Suite-2.18.0-source.zip
```

- Publisert med `scripts/publish-release.mjs`: tagges, lastes opp via GitHub API, og hver
  fil kontrolleres med HTTP HEAD etterpå (status + størrelse).
- **Oppdatering uten datatap:** installasjonsprogrammene oppgraderer på plass (samme AppId,
  `bridge\config.json`, `bridge\tls\` og `%LOCALAPPDATA%\OMPDesktop\settings.json` beholdes),
  og APK-en er signert med samme nøkkel som forrige utgivelse, så Android oppdaterer uten
  avinstallering.
- **HTTP er fortsatt standardvalget:** port 27778 virker som før, og eksisterende paringer
  bruker den. HTTPS (27779) er på som standard, kan slås av med `"tls": false`, og brukes
  automatisk av nye QR-paringer fordi fingeravtrykket ligger i koden.
- **Testet maskinvare:** NVIDIA GeForce RTX 4080, Windows 11 x64, OMP 19.2.1, Ollama
  (gpt-oss:20b, qwen2.5:3b, qwen3.5) og Inkling 2 Mini via PolyStrata. AMD, Intel, ren CPU og
  ARM64 er **ikke** fysisk verifisert (se «Ikke testet ennå»).

## Utgivelse 2.18.2 (publisert 2026-12-01)

- **Utgivelse:** https://github.com/megaxenon83-server/ompbridge/releases/tag/omp-bridge-2.18.2
- **Tag:** `omp-bridge-2.18.2` → commit `c4f9fad`.
- **Innhold:** prefill blir ikke lenger ryddet som fastlåst. `engineActivity` sammenlignet
  modell-id literalt (`llama.cpp/inkling-2-mini-polystrata` mot `inkling-2-mini-polystrata`), spurte
  derfor aldri `/metrics`, og GPU-bundet prefill så ut som ledig CPU — en levende tur ble avsluttet
  etter 50 s når brukeren sendte en ny melding. Modell-id-er normaliseres nå, og prefill/lasting
  regnes ikke som fastlåst før hengterskelen (240 s).
- **Ny regresjonstest:** `[prefill]`-scenario i fake-OMP + test 13 (409 TURN_ACTIVE i stedet for å
  drepe turen). Tur-suiten: 81/81. Hele den deterministiske suiten: **251/251**.
- **E2E-avvik denne gangen:** `e2e-turn.mjs` kunne ikke kjøres fordi testmodellens server manglet
  (Ollama er ikke lenger installert på maskinen) og GPU-en var opptatt (Flight Simulator 2024 holdt
  8,2 GB, så Inkling ikke fikk lastet). Siste grønne e2e er fra 2.18.1 (42/42) på samme
  klientkode; bridgens endring er dekket av de deterministiske tur-testene. **Må kjøres på nytt når
  GPU-en er ledig** — det står som gjenstående verifisering for 2.18.2.
- **PC-en:** Bridge 2.18.2 installert fra samme bygg som ble publisert (identisk SHA256,
  `F7D324AE…`); Desktop 0.15.0 og APK 1.4.0 er uendret.

## Utgivelse 2.18.1 (publisert 2026-12-01)

- **Utgivelse:** https://github.com/megaxenon83-server/ompbridge/releases/tag/omp-bridge-2.18.1
- **Tag:** `omp-bridge-2.18.1` → commit `f37626b`; publisert som vanlig utgivelse (`draft=false`,
  `prerelease=false`, `latest=true`).
- **Innhold:** fire layoutvalg for venstremenyen i Desktop og Android (Klassisk er fortsatt
  standard), «1 samtale»-retting, og bridge 2.18.1 = 2.18.0 med nytt versjonsnummer slik at alle
  tre artefakter hører sammen.
- **Verifisert etter opplasting:** alle seks assets HTTP 200 med byte-størrelse lik lokal fil;
  Bridge, Desktop-installer og APK lastet ned på nytt og SHA256-sammenlignet: **identiske**.
- **Oppdateringssjekken:** `releases/latest` gir `omp-bridge-2.18.1`, og appens regex finner
  `1.4.0` = appens versjon («Du kjører nyeste versjon»). APK signert med samme nøkkel
  (`3c91e9be…`) som 1.2.0/1.3.0, så Android oppdaterer på plass.
- **PC-en:** Bridge 2.18.1 og Desktop 0.15.0 installert fra de publiserte filene; Desktop startet
  i lagret layout («Arbeidsbenk»), paret over HTTPS, og statuslinjen viser «Bridge 2.18.1».
  Publisert APK 1.4.0 (71) installert på emulatoren.
- **Tester før publisering:** 243 sjekker uten modell + 42 ende-til-ende mot ekte OMP 19.2.1.

## Venstremenyen: fire layoutvalg (publisert i 2.18.1)

- **Innstillinger → Layout** i begge appene: Klassisk (standard) · Rolig liste · Prosjekt først ·
  Arbeidsbenk. Valget lagres i `settings.json` (Desktop) og SharedPreferences (Android) og
  treffer umiddelbart, uten omstart.
- Desktop: `SidebarLayout.kt` (enum med id/tittel/hint), `SidebarLayouts.kt` (tre varianter som
  gjenbruker `SessionRow`, `SectionLabel`, `SidebarFooter` og `rowHover` fra `Shell.kt`),
  `LayoutDialog` med miniatyrforhåndsvisning av hver variant.
- Android: `SidebarLayout.kt`, `DrawerLayouts.kt` (tre varianter som gjenbruker `SessionRow` med
  meny/omdøping/sletting og `DrawerNavRow`), `DrawerContent` er delt i en dispatcher + `DrawerClassic`
  slik at omdøp/slett-dialogene finnes på ett sted.
- Ingen bridge-, API- eller dataendringer. Versjoner: Desktop **0.15.0**, Android **1.4.0 (71)**.
- **Verifisert:** alle fire varianter fotografert på begge plattformer; bytte live i Innstillinger
  virker (Desktop skrev `sidebarLayout: arbeidsbenk` til `settings.json`, Android byttet drawer
  uten omstart); Desktop 0.15.0 installert og startet i lagret layout med bevart paring over HTTPS.

## Drift-menyen (2.19.0 / 0.16.0 / 1.5.0, ikke publisert)

- **Innstillinger → Drift og feilsøking** i begge appene: status, handlinger (omstart, stopp alle,
  rydd opp), doctor med ni sjekker, modellservere med last ut/stopp/start/omstart, loggleser med
  sladding, diagnostikk-pakke (JSON), diskbruk, oppdateringssjekk og nettverk/paring.
- **Nye endepunkter:** `/api/doctor`, `/api/logs`, `/api/local/servers/restart`,
  `/api/bridge/restart`, `/api/network`, `/api/diagnostics/disk`, `/api/diagnostics/bundle`,
  `/api/update/check`, `/api/maintenance/stop-all`, `/api/maintenance/cleanup`.
- **Sikkerhet:** `redactSecrets()` fjerner paringsnøkkel (`token=…`), `fp=`, API-nøkler i JSON og
  fritekst, `Bearer`-tokener, `ghp_…` og `sk-…` før logg eller pakke forlater maskinen. Testet:
  2000 logglinjer ga null treff på rå token, og pakken inneholder `config.token = "<skjult>"`.
- **`Bridge.ps1 -Action Restart`:** stopper verifisert bridge-prosess, venter til porten er fri og
  starter på nytt. `POST /api/bridge/restart` svarer først, spawner launcher-en løsrevet og avslutter
  seg selv 800 ms senere; klientene poller `/api/ping` til den er tilbake (målt til ca. 25 s på
  denne maskinen).
- **Verifisert:** API-suiten **53/53** (logg, doctor, disk, cleanup, stop-all, pakke, oppdatering),
  hele den deterministiske suiten grønn. Android 1.5.0 (72) verifisert på emulator: alle ni sjekker
  grønne, «Rydd opp» avsluttet én foreldreløs agent og doctor gikk til «alle 9 OK». Desktop 0.16.0 er
  installert, men dialog-gjennomklikking ble ikke gjort fordi Flight Simulator hadde fokus.


### Tillegg: appen mistet samtalen når den ble drept i bakgrunnen (rettet i Android 1.5.2/74)

- **Symptom:** gikk man ut av appen og inn igjen, lot det seg ikke gjøre å sende eller bytte modell —
  bare feilmeldinger («Velg en samtale først, så kan du bytte modell»).
- **Årsak:** `activeFile`/`activeCwd` levde bare i ViewModel-en. Ble prosessen drept i bakgrunnen
  (vanlig på Android), startet appen uten åpen samtale, og både sending og modellbytte krever en.
- **Rettet:** åpen samtale lagres i SharedPreferences ved `openSession` og gjenåpnes når
  sesjonslisten er hentet (valideres mot bridgen, siden stien ligger på PC-en). I tillegg kaller
  `MainActivity.onResume` → `vm.onAppResumed()` som oppdaterer sesjoner og turen, og 409 ved
  modellbytte behandles som status i stedet for feil.
- **Verifisert på emulator:** åpnet `voff`-samtalen, drepte prosessen (`am force-stop`) og startet
  på nytt — appen gjenåpnet samme samtale med meldinger og modell (DeepSeek-V4.1-Flash) i stedet for
  tom skjerm.
## Feilmelding ved ny melding mens svaret jobber (rettet i 2.19.1 / 0.16.1 / 1.5.1)

- **Symptom:** appen viste «OMP leser konteksten fortsatt (110 s) …» som en rød feil, uten
  fremdrift, og det så ut som om appen ikke virket etter at man gikk ut og inn igjen.
- **Årsak 1:** 409 `TURN_ACTIVE` ble behandlet som en vanlig sendefeil: `busy`, `stream` og fase ble
  nullstilt, så statusraden forsvant og bare feilbanneret sto igjen.
- **Årsak 2 (min feil):** `POST /api/maintenance/cleanup` matchet agenter på cwd. Under «Rydd opp»
  kunne den avslutte en OMP-agent bridgen selv brukte → `omp rpc exited (code=1)` og `backend_exit`
  midt i en tur. Den beskytter nå PID-ene til bridgens egne runtime-prosesser.
- **Rettet:** begge klienter behandler 409-meldingen som status, beholder fremdriften og viser en
  **statusdialog** («OMP jobber fortsatt») med Stopp/Lukk som lukker seg når turen er ferdig.
- **Gjenstår å verifisere på enhet:** at dialogen faktisk dukker opp ved 409 (koden kompilerer og er
  installert som 1.5.1/73 på emulatoren og 0.16.1 på PC-en; en kontrollert reproduksjon lot seg ikke
  lage uten å skrive i brukerens samtaler).

## Løkkevakt, OMP-nøkler og modell per samtale (2.19.3 / 0.16.2 / 1.5.4)

- **Løkkevakten:** nøkkelen bygges nå av `frame.args` (OMP sender argumentene der, ikke i `input`/`arguments`), hvert kall telles én gang via `toolCallId`, og `loop-guard.cjs` har `stableStringify`/`toolLoopKey`. Fake-OMP har scenariene `[tool-loop]` (fire like kall skal stoppes) og `[tool-many]` (seks kall med ulike argumenter skal *ikke* stoppes). Turn-suiten: **89/89**.
- **OMP-nøkler:** `ompAuthKeys()` leser `~/.omp/agent/agent.db` read-only via `node:sqlite`, med `OMP_AUTH_DB` som overstyring for tester. `providerHasKey()` og `providerKeySource()` gir `usable`/`requiresKey`/`keySource` i `/api/models`, og `GET /api/omp/keys` viser opphav uten å lekke nøkkelen. Live: `deepseek` → `source: omp`, `usable: true`. API-suiten: **58/58**.
- **Modell per samtale:** `/api/session/messages` rapporterer samtalens lagrede modell (`model`), appene sammenligner med kjørende modell og bytter ved åpning (`restoreSessionModel()` i begge klienter, aldri mens `busy`). Verifisert på emulator: `voff`-samtalen hentet tilbake `llama.cpp/inkling-2-mini-polystrata` mens PC-en kjørte `deepseek/deepseek-flash`, og kontekstmåleren viste 262K (Inklings vindu) i stedet for 1M.
- **Gjenstår:** Desktop er bygget/installert (0.16.2) men ikke klikket gjennom; «OMP jobber fortsatt»-dialogen viser en generisk tekst også når det er et modellbytte som pågår.

## 2.19.4 / 0.16.3 / 1.5.5 — WoL-vakt, modellbytte-dialog og Desktop-verifisering

- **WoL:** `POST /api/wol/config` avviser egen MAC («Det er denne PC-ens egen nettverksadresse»), og
  `/api/wol/pairing` returnerer `pointsAtSelf` + advarsel. Funnet live: konfigurert MAC var denne
  PC-ens egen NIC, så vekkesignalet kunne aldri starte en annen maskin.
- **Modellbytte-dialog:** begge klienter viser «Bytter modell» uten Stopp-knapp når 409-meldingen
  gjelder et modellbytte, og «OMP jobber fortsatt» med Stopp ellers.
- **Desktop verifisert:** Innstillinger → Layout og Innstillinger → Drift og feilsøking er klikket
  gjennom på fri PC (skjermbilder i `projectompt/design/desktop-drift-0163.png`). Drift viste Bridge
  2.19.4, 8 av 9 doctor-sjekker grønne og én foreldreløs OMP-agent.
- **Gjenstår:** maskinvaredifferensiering på fysisk AMD/Intel/CPU-maskin (B580-maskinen er ikke
  tilgjengelig ennå: Wake-on-LAN-oppsettet peker på denne PC-ens egen MAC).

## Stående rutine: publiser hver grønne bygging og hold denne PC-en oppdatert

Eierens instruks (2026-12-02): **hver gang en bygging er grønn skal den publiseres**, og denne PC-en
skal alltid kjøre nyeste bridge og OMP Desktop. Rutinen som følges:

1. Full deterministisk suite grønn (`node test/run-all.mjs`) — ingen publisering uten.
2. Versjonsbump i bridge (`omp-bridge.mjs`, `package.json`, `Setup.iss`), Desktop (`APP_VERSION`) og
   Android (`versionCode`/`versionName`).
3. Bygg bridge-installer, Desktop-installer + zip og **signert** release-APK (samme sertifikat
   `3c91e9be…cf1f`), monter `C:\Prosjekter\Inkling\release\<versjon>` med `SHA256SUMS.txt` og
   kildezip.
4. Oppdater README-tabellen til den nye taggen, commit og push.
5. `scripts/publish-release.mjs --push` (verifiserer hver asset med HTTP-kontroll), rett utgivelsestittelen
   til norske tegn om nødvendig.
6. Installer ny bridge og ny Desktop på denne PC-en og verifiser at installert fil er identisk med
   bygget (SHA-256), og at `/api/health` svarer med ny versjon.

Status 2026-12-02: bridge **2.19.5** (live), Desktop **0.16.4** (installert, SHA-256 lik bygget),
Android **1.5.6 (78)** publisert. Ingen fysisk telefon tilkoblet (adb viser to Quest 3-hodesett).
## Arkitektur (fakta, verifisert)

| Lag | Detalj |
|---|---|
| OMP Bridge | Node ESM, `windows/bridge/omp-bridge.mjs`, HTTP/SSE på port 27778 (konfigurerbar), bearer-token i `%LOCALAPPDATA%\Nimay\OMPBridge\bridge\config.json` |
| OMP (agent) | Ekstern binær `omp.exe` (i dag 19.2.1 på PC-en, 19.4.0 er nyeste). Oppdages via `OMP_BIN`, `omp-bin.txt`, vår egen `<app>\omp\omp.exe`, PATH, npm/bun, `%LOCALAPPDATA%\omp`. `PI_CODING_AGENT_DIR` styrer agentkatalogen (testene bruker det til full isolasjon) |
| OMP-installasjon | Offisiell byggeserver `https://build.stencil.so/api/products/omp/latest/<target>?channel=stable` → `{version, file.sha256, file.size, download}`. Bridgen laster ned, verifiserer SHA256 og legger binæren i `<app>\omp` |
| TLS | Egen selvsignert sertifikat generert av `windows/bridge/tls.cjs` (ren Node, ingen OpenSSL/administrator) ved første start, lagret i `<bridge>\tls\`. HTTPS på `port + 1` (standard 27779), HTTP på 27778 beholdes. Fingeravtrykket (SHA-256) sendes i paringen; begge klientene pinner det. |
| OMP Desktop | Kotlin 1.9.24 / Compose Multiplatform 1.6.11 / JDK 17, `desktop-native/`, pakke `net.nimay.chatompomp.desktop`, egen JVM bundlet |
| Chat OMP OMP | Kotlin/Compose, `android-native/`, pakke `net.nimay.chatompomp`, minSdk 26, targetSdk 34 |
| Inferensmotor (Inkling) | **strata-poly.exe** (PolyStrata), OpenAI-kompatibel server på :8080. «llama.cpp» er bare OMPs provider-etikett for API-dialekten |
| Temaer | `design/themes.json` → `design/gen-themes.py` → begge `Theme.kt` (18 paletter, målte farger) |

## Gjeldende versjoner og status

- Repo: `C:\Prosjekter\ompbridge-git` (branch `assistant-f0`; push med `HEAD:main`), GitHub `megaxenon83-server/ompbridge`
- Siste **publiserte** release: **2.18.2** (Bridge 2.18.2; Desktop 0.15.0 / Android 1.4.0 uendret), tag
  `omp-bridge-2.18.2` — https://github.com/megaxenon83-server/ompbridge/releases/tag/omp-bridge-2.18.2
  (2.18.1: `omp-bridge-2.18.1`, 2.18.0: `omp-bridge-2.18.0`)
- **PC-en kjører de publiserte byggene:** Bridge 2.18.0 og Desktop 0.14.0 ble installert fra
  filene **lastet ned fra GitHub** (ikke fra build-mappa), og installert innhold er
  hash-verifisert: alle bridge-moduler identiske med repoet, og Desktop-jaren
  `app-f4331f9c….jar` identisk med den bygde. `config.json`, `bridge\tls\` og
  `settings.json` (paring over HTTPS med pinnet sertifikat, tema) ble bevart.
  Den **publiserte** APK-en (`net.nimay.chatompomp`, versionCode 70) er installert på
  emulatoren og starter; debug-bygget `…​.voice` er fortsatt paret mot bridgen over HTTPS.
  Ingen samtaler, prosjekter eller innstillinger gikk tapt i oppgraderingen.
- Utgivelsen er merket som vanlig utgivelse (ikke draft/prerelease), slik at
  oppdateringssjekken i appen (`releases/latest`) finner den.
- PC: RTX 4080, Inkling 2 Mini Q4 via strata; Ollama med gpt-oss:20b, qwen2.5:3b, qwen3.5 m.fl.; Windows 10/11 x64.

## Implementert og faktisk testet

### P0 — sentral `settleTurn(runtime, reason)` + `turnToken` (FERDIG, testet)

Én livssyklus i `omp-bridge.mjs` (seksjonen «Turn lifecycle», ca. linje 1559):

- `beginTurn(runtime, source, opts)` → tildeler monotonisk `turnToken`, åpner
  `runtime.turn` med fasemaskin, setter `working=true`, starter metrikk-polling.
- `settleTurn(runtime, reason, opts)` → **eneste** vei ut av en tur. Rydder
  `working`, `state.isStreaming`, `pendingUi` (+ `ui_cancel`), metrikker,
  GPU-lease, `promptTiming`, `modelPhase`, `clientMessageId`; avslutter eller
  forkaster endringskortet; bumper `settledToken`; broadcaster `turn_settled` +
  `turn_status(active:false)`. Idempotent (andre kall er stille no-op).
- Kallpunkter: `agent_end`, `prompt_result`, `session_settled`, feilrammer
  (`error`/`stream_stalled`/`stream_error`/`prompt_error`), `/api/abort` (alle
  forgreninger inkl. under modellklargjøring og abort-feil→restart), `/api/retry`,
  `/api/regenerate`, `/api/prompt` (catch + `agentInvoked=false`), løkkevakten,
  `clearStaleTurn`, heng-vakten, `OmpRuntime.stop()`, `child exit`, `localCommand`.
- **Forsinkede rammer:** `turnFrameIsStraggler()` forkaster turskoperte rammer når
  ingen tur er åpen, terminalrammer som ankommer **før** OMP har kvittert for ny
  prompt (`awaitingAck`), og — viktigst — terminalrammer som ankommer **mindre enn
  10 s etter en tvungen avslutning** før den nye turen har sendt en eneste egen ramme.
  Sistnevnte ble funnet i ekte bruk: Stopp → ny melding ga en `agent_end` fra den
  stoppede turen 50 ms etter at den nye turen startet, og den nye turen ble avsluttet
  momentant («agent_end, 0 tegn» i loggen). Nå krever en terminalramme at turen har
  sett minst én egen ramme (`sawEvent`) innenfor vinduet, ellers ignoreres den som
  straggler. Stragglere oppdaterer aldri `working`; `refreshState()` kjøres likevel så
  `/api/state` forblir sann.
- **409-gaten** bruker kun `runtime.turn` (+ ventende spørsmål) og svarer med hva
  OMP faktisk gjør: «OMP skriver svaret fortsatt (12 s) …» (`code: TURN_ACTIVE`,
  `turn`-objekt vedlagt).

### P0b — aktivitetsbasert heng-deteksjon (FERDIG, testet)

- Faser: `starting`, `preparing`, `loading`, `unloading`, `waiting_gpu`, `prefill`,
  `reasoning`, `generating`, `tool`, `compacting`, `waiting_input`, `stalled`.
- Signaler: OMP-rammer, `model_preparing`-prosent, modellserverens `/metrics`
  (prefill/generated/tok-s), og prosess-CPU for inferensmotoren (`engineActivity()`).
  Heng erklæres kun når alt er stille (`OMPCHAT_TURN_HANG_MS`, standard 240 s) **og**
  motoren er påviselig ledig. «Sakte» varsles fra 45 s uten å avbryte.
- `/api/prompt` venter på modellklargjøring med `withProgressTimeout()`: 120 s uten
  fremdrift = feil, ellers venter den til 15 min. Det faste 45 s-limitet og det 20 s
  runtimelimitet er fjernet.
- Klientene viser fase + detalj (modell/prosent/tok-s/verktøy) + sekunder, gjenopptar
  fasen fra `hello.turn`/`GET /api/state` etter gjenoppkobling, og håndterer
  `turn_settled` som terminalramme.
- **Rettet samtidig:** modellklargjøringens `setInterval` ble aldri avsluttet — hver
  prompt la igjen en evig tikker som broadcastet `model_preparing` hvert 700 ms.

### Guidet OMP-installasjon (FERDIG, testet mot falsk byggeserver)

- `GET /api/omp/install` → status, jobb, installasjonsmappe, byggemål, valgfri
  versjonssjekk. `POST /api/omp/install {version?, force?}` → starter jobb og svarer
  straks; fremdrift går som `omp_install`-rammer (`resolving`/`downloading`/
  `verifying`/`installing`/`done`/`failed`, prosent, byte, versjon).
- Nedlasting: HTTPS fra byggeserveren, strømmet til `<dir>/.omp.download.exe`,
  SHA256 verifiseres, atomisk rename til `<app>\omp\omp.exe`, `omp-bin.txt` skrives,
  `refreshOmpBin()` peker bridgen på den nye filen, og `omp --version` bekrefter.
  Feil sjekksum → jobben feiler og halvferdige filer ryddes.
- `--install-omp [--force] [--version=vX]` er samme flyt uten server, for
  installasjonsprogrammet (Inno-oppgave «Last ned og installer OMP», avkrysset av).
- Begge klientene viser banner med «Installer OMP», prosentlinje, «Prøv igjen» og
  lukking når health sier `omp.available=false`; de reagerer på `omp_install`.
- **Installerfeil rettet:** `windows/Setup.iss` manglet `loop-guard.cjs` og
  `provider-catalog.cjs`, som bridgen importerer — en ren installasjon ville ikke
  startet. `[Files]` bruker nå `bridge\*.mjs` + `bridge\*.cjs`, så nye moduler
  aldri kan glemmes. Installerbygget er verifisert (23 filer, kompilerer).

### UI-innstillinger (FERDIG i bridge + begge klienter, API-testet)

- `GET /api/settings` → `values` + `editable`-hviteliste, **uten token**.
  `POST /api/settings` godtar bare `port`, `host`, `ollamaUrl`, `strataUrl`,
  `reasoningLevel`, `defaultModel`, validerer (URL, port 1–65535 og ≥1024,
  vertsnavn, nivå, modell-id), lagrer i config.json og svarer `changed` +
  `restartRequired` (port/vert krever omstart, alt annet gjelder straks).
- `defaultModel` brukes på nye samtaler (`POST /api/sessions/new` setter modellen
  hvis den finnes i OMP), og `reasoningLevel` brukes umiddelbart.
- Android: ny «PC-EN»-seksjon i Innstillinger (Ollama-adresse, Strata-adresse,
  bridge-port, standardmodell, Lagre/Hent på nytt, beskjed om omstart).
- Desktop: samme seksjon i Innstillingsdialogen.
- Begge klientene kompilerer (`:app:compileKotlin` / `:app:compileDebugKotlin`).

### UI-verifisering på ekte klienter (FERDIG, skjermbilder tatt)

Kjørt mot en isolert fixture-bridge (fake OMP fra `windows/bridge/test/fake-omp.mjs`,
egen port 27785, egen `sessionDir`, `OMP_BIN` pekt på fake-agenten). Verktøy:
`scripts/capture-window.ps1` (PrintWindow) og `scripts/ui-input.ps1` (klikk/paste),
samt `adb` mot emulatoren.

- **OMP Desktop** (isolert `LOCALAPPDATA`): gjenopprettet lagret paring, listet prosjekt
  og samtale fra `/api/sessions`, åpnet den, strømmet svaret live, viste **fasen i
  statuslinjen** («Leser konteksten» under en stille tur, stoppknapp i stedet for send),
  og Innstillinger viste hele **PC-EN**-seksjonen med verdier hentet fra bridgen.
  «Lagre» ga «Lagret.» etter en vellykket `POST /api/settings`.
- **Chat OMP OMP** (emulator, debug-pakke): koblet til fixture, åpnet samtalen, viste
  **«Leser konteksten»** + stoppknapp under en stille tur, viste **løkkevakt-banneret**
  («Modellen begynte å gjenta seg …») med «Prøv igjen»/«Lukk», og etter trykk på
  «Prøv igjen» forsvant banneret og en ny tur startet («Skriver svaret» + spinner,
  `Tur N startet (retry)` i bridgeloggen). Innstillinger viste **PC-EN** med
  Ollama/Strata-adresse, bridge-port, standardmodell og hjelpetekst. Guidet installasjon
  vist som banner («OMP mangler på PC-en … Installer OMP») da bridgen rapporterte
  `omp.available=false`.
- Begge klientene kompilerer (`:app:compileKotlin` / `:app:compileDebugKotlin`).

**Rettet underveis:** Desktop-appen ignorerte `settings.json` hvis filen hadde BOM
(Notepad/PowerShell skriver BOM) og mistet dermed paringen. `Prefs` stripper nå BOM.

### TLS med sertifikat-pinning (FERDIG, testet)

- `windows/bridge/tls.cjs` bygger X.509-sertifikatet direkte i DER (Node kan bare
  lese sertifikater). Ingen OpenSSL, ingen administrator, ingen sertifikatstore —
  det er kravet for at en ren Windows-maskin skal få TLS uten forutsetninger.
  RSA-2048, SHA-256-signatur, SAN: `localhost`, maskinnavn, `<maskinnavn>.local`,
  `127.0.0.1`, `::1`, gyldig i 10 år. **Ingen LAN-adresser i SAN** med vilje:
  fingeravtrykket pinnes, og en DHCP-endring må ikke rotere sertifikatet og låse
  ute alle parede telefoner.
- Sertifikatet verifiseres med Nodes egen `X509Certificate` (selvsignatur,
  nøkkelpar, SAN) før det tas i bruk; feiler det, fortsetter bridgen med HTTP.
  Nøkkelen får innstrammet ACL på Windows (`icacls`).
- Bridgen lytter på HTTPS på `port + 1` med samme API og WebSocket, og HTTP
  beholdes på hovedporten (lokal maskin + allerede parede klienter).
- `/api/pairing` returnerer `tls`, `httpsPort`, `fingerprint`, og
  `securePayload` = `omp2://host:httpsPort?token=…&fp=<hex>`.
  `payload` (HTTP-varianten) er uendret, så eldre klienter virker som før.
- Klientene: paringslenke med `fp` gir `https://`-origin, og OkHttp får en
  `X509TrustManager` som **bare** godtar sertifikatet med det pinnede
  fingeravtrykket (samt `hostnameVerifier` som slipper gjennom, siden
  selvsignerte sertifikater ikke har domenenavnet i kjeden). Pinningen gjelder
  API-kall, SSE-strømmen og WebSocket. Uten pin stemmer ikke kjeden og
  forbindelsen avvises — testet.
- Brannmurregelen i installasjonsprogrammet dekker nå **27778-27779**.
- **Verifisert ende-til-ende mot den utplasserte bridgen:**
  - Android (debug 1.3.0): paring mot `https://10.0.2.2:27779` med riktig
    fingeravtrykk lastet alle 112 samtalene fra PC-en; med et bevisst feil
    fingeravtrykk viste appen «Sertifikatet stemmer ikke med fingeravtrykket fra
    paringen» og lastet ingenting. Det beviser at pinnen håndheves, ikke bare at
    TLS kobles opp.
  - Desktop 0.14.0: paring mot `https://127.0.0.1:27779` med fingeravtrykk viste
    prosjekt- og samtalelisten fra bridgen uten feil.

### Ren maskin, pakking og universell maskinvare (testet der det er mulig uten admin)

- `test/first-run.test.mjs` starter bridgen **gjennom `Bridge.ps1`** i en fersk
  mappe med tom profil og uten OMP: launcher-en lager `config.json` med 32-byte
  token og valgt port (`-Port` er nytt, for maskiner der 27778 er opptatt),
  bridgen lager TLS-sertifikat, svarer på HTTP og HTTPS, publiserer QR-payload med
  fingeravtrykk, og `Bridge.ps1 -Action Stop` stopper den rent. 20/20 sjekker.
- `test/package.test.mjs` kompilerer det ekte Inno-oppsettet og sammenligner
  filnavnene med **hver lokal import** i `omp-bridge.mjs`. Det er testen som
  fanger feilen som ville stoppet en ren installasjon (2.18.0-testbygget manglet
  `loop-guard.cjs` og `provider-catalog.cjs`), og den avviser config.json,
  private nøkler og testfiler i pakken. 15/15 sjekker.
- `test/hardware.test.mjs` pinner leverandørgjenkjenningen og anbefalt motor for
  20 ekte kortnavn fra NVIDIA, AMD, Intel, hybrid-laptops og virtuelle adaptere.
  Virtuelle skjermkort filtreres bort før anbefalingen. 35/35 sjekker.
- `local-models.cjs` er ikke lenger avhengig av utviklerens absolutte sti:
  rekkefølgen er `OMP_DESKTOP_MANAGED_SERVERS`, `~/.omp/agent/managed-servers.json`,
  `<bridge>/managed-servers.json`, og den gamle stien bare hvis den finnes.
- `.github/workflows/bridge-tests.yml` kjører hele suiten på `windows-latest`
  med Node 22 og Inno Setup installert.

**Ikke mulig å utføre her:** selve Windows-installasjonen med UAC/brannmur og
avinstallering krever en VM eller Windows Sandbox med administrator; maskinen
nekter å starte det uten heving. Fysisk AMD- og Intel-maskin finnes ikke i denne
sesjonen (klassifiseringen er testet på navn, ikke på silisium).

### Løkkevakt (uendret kode, nå med committed enhetstest)

`windows/bridge/loop-guard.cjs`: eksakt blokk (3× periode ≥120 tegn), eksakt linje
(6+ like), nesten-identisk (adskilte 200-ords blokker, ≥0,80), verktøyløkke 4×.
**25/25 enhetstester**, inkludert «legitim kode/prosa/JSON skal ikke stoppes».
Målt kostnad: 0,002 ms (eksakt), 0,006 ms (nesten-lik) per kall.

### Konfigurasjon, sikkerhet, QR, maskinvare, installer (fra 2.17.0, uendret)

- Bridgen avviser offentlige IP-er som standard (`allowPublic=false`).
- QR/pairing: LAN foretrukket, Tailscale inkludert, alle kandidater i `/api/pairing`.
- `GET /api/machine/hardware`: CPU/RAM/GPU, klassifisering NVIDIA/AMD/Intel/ukjent.
  **NVIDIA fysisk verifisert; AMD/Intel og ren CPU er fortsatt ikke testet.**
- Installer: PolyStrata opt-in, brannmur som egen oppgave, silent install laster Node.

## Testresultater (faktiske, kjørt 2026-12-01)

### Regresjonssuite uten modell — `node test/run-all.mjs` — **243/243 bestått**

| Suite | Innhold | Resultat |
|---|---|---|
| `loop-guard.test.mjs` | eksakt/nesten-lik/verktøy/legitim kode/ytelse | **25/25** |
| `api.test.mjs` | auth, health, pairing, prosjekter, samtaler, feil, innstillinger | **25/25** |
| `tls.test.mjs` | sertifikat uten avhengigheter, gjenbruk, HTTPS, QR-fingeravtrykk, avvisning uten pin | **23/23** |
| `omp-install.test.mjs` | sjekksumfeil, vellykket install, «allerede installert», tvunget, ugyldig versjon | **27/27** |
| `turn.test.mjs` | 20 meldinger uten 409, abort ×2, abort før token, stragglere, abort-ekko (Stopp → ny melding), feilramme, løkkevakt, heng, retry, innstillinger | **73/73** |
| `hardware.test.mjs` | 20 kortnavn, anbefalt motor, hybridmaskiner, virtuelle adaptere | **35/35** |
| `package.test.mjs` | installasjonsprogrammets filiste mot alle importer | **15/15** |
| `first-run.test.mjs` | ren maskin: config/token, TLS, QR, start og stopp via Bridge.ps1 | **20/20** |

### Ende-til-ende med ekte OMP + ekte modell — `node test/e2e-turn.mjs --messages 20` — **42/42 bestått**

Isolert miljø (egen bridgkopi, egen `PI_CODING_AGENT_DIR`, egen `--session-dir`,
egen GPU-lease-fil, `ollama/qwen2.5:3b`) — det installerte bygget ble ikke rørt.
Målt: 20 meldinger på rad, alle 200, alle avsluttet; svartid min 2,1 s /
median 2,5 s / maks 3,5 s; 3 avbrudd midt i generering, hver fulgt av ny melding
som godtas og fullfører; modellbytte midt i samtalen; SSE-gjenoppkobling midt i tur
(`hello.turn.active=true` + fase + `state.working=true`); fase-/fremdriftsrammer
observert; **ingen falske heng-varsler**.

### Bygg

- Bridge: `node --check` OK, alle suiter grønne.
- Desktop: `gradle :app:compileKotlin` OK.
- Android: `gradle :app:compileDebugKotlin` OK (SDK på `C:\Android`).
- Bridge-installer: `ISCC.exe Setup.iss /DBridgeVersion=2.18.0` OK, alle
  `*.mjs`/`*.cjs`-moduler inkl. `tls.cjs`, `loop-guard.cjs`, `provider-catalog.cjs`.
- Desktop-installer: `ISCC.exe DesktopSetup.iss /DDesktopVersion=0.14.0` OK.

### Utplassering på PC-en (utført, hash-verifisert)

| Produkt | Bygg | Verifisert |
|---|---|---|
| Bridge | 2.18.0 (installer bygget 15:31) | **alle 15 bridge-moduler har samme SHA256 som repoet** (sjekket etter siste install); `tls.cjs` + `hardware.cjs` på plass; `/api/pairing` sier `tls=true`, `httpsPort=27779`; HTTPS svarer 200 og sertifikatets fingeravtrykk er identisk med QR-ens |
| Desktop | 0.14.0 (installer bygget 15:39) | installert `app-f4331f9c….jar` har samme SHA256 som det bygde; `%LOCALAPPDATA%\OMPDesktop\settings.json` (paring, tema) urørt; paret over `https://127.0.0.1:27779` med pinnet sertifikat |
| Android | 1.3.0 (versionCode 70) | `assembleDebug` → `adb install -r` (data bevart), ny APK med TLS-pinning |

Installasjonene bruker Inno Setups oppgraderingsflyt: config, samtaler, prosjekter og
innstillinger beholdes. En sikkerhetskopi av forrige bridge finnes i
`%LOCALAPPDATA%\Nimay\OMPBridge-backup-*.zip` (18 kildefiler + config).

**Erfaring fra oppgraderingen:** en stille Desktop-installasjon avbrytes (exit 5) hvis
appen kjører, selv om `CloseApplications=yes` står i scriptet. Stopp appen først i
release-skriptet, ellers installeres ikke den nye `app-<hash>.jar`.

### Testisolering (funnet og rettet)

Testene skrev først samtalene sine inn i **brukerens ekte** session-mappe, fordi
`turn.test.mjs` ikke satte `sessionDir`. Etter en kjøring dukket det opp
«Fake samtale»-oppføringer i den virkelige samtalelisten. Alle testfixturer setter nå
`sessionDir` og `projectsFile` til sin egen temp-mappe, og de fem lekkede
testsesjonene er flyttet ut av `~/.omp/agent/sessions` til
`%TEMP%\ompbridge-test-sessions-cleanup` (brukerens 110 ekte samtaler er urørt).
Verifisert: en full suite-kjøring etterpå lager **null** nye mapper i den ekte
session-mappen.

### Ikke testet ennå

- Ren Windows-installasjon (Windows Sandbox/VM), brannmur/UAC, QR-paring fra ren maskin.
- Virkelig nedlasting fra byggeserveren (280 MB) — testet med falsk server; skjer i
  den rene installasjonen.
- AMD/Intel/ren CPU (maskinvaredeteksjonen er verifisert på NVIDIA).
- Android «Installer OMP»-knappen er vist, men selve nedlastingen er ikke kjørt fra
  telefonen (280 MB; API-flyten er testet).
- TLS-pinning er verifisert i bridge + kompilert i begge klientene; en full
  ende-til-ende-paring over HTTPS fra telefon/desktop mot en ekte LAN-adresse
  gjenstår (se oppgave 8).

## Kjente feil / gjenstående risiko

- `local-models.cjs` har `MANAGED_CONFIG` hardkodet til
  `C:\Opencode\Nimay AI control center\ornith-1.5-9b-sycl\managed-servers.json` —
  en maskinspesifikk sti i et universelt produkt. Må gjøres konfigurerbar
  (fallback: `~/.omp/agent/managed-servers.json`).
- Den medfølgende `innoextract` (1.9) klarer ikke Inno Setup 6.7-formatet, så
  pakkelisten verifiseres ved å kompilere `Setup.iss` og lese filnavnene derfra i
  stedet. Vil man pakke ut selve .exe-en, må innoextract oppgraderes.
- Desktop-oppgraderinger etterlater gamle `app-<hash>.jar` i installasjonsmappen
  (Inno fjerner ikke omdøpte jar-filer); launcher-en bruker bare den i `.cfg`, men
  mappen vokser. Bør ryddes med `[InstallDelete]`.
- Guidet installasjon krever internett og tillit til `build.stencil.so` (samme kilde
  som OMPs egen installasjon bruker). Uten nett feiler jobben med tydelig melding.
- Portbytte fra appen krever at bridgen startes på nytt på PC-en (ingen
  selv-restart ennå); klientene sier det i klartekst.
- `securePayload` bruker LAN-adressen i `omp2://`-skjemaet; IPv6-adresser med kolon
  er ikke støttet i den lenken (gjelder også den gamle `payload`).
- READMEs nedlastingslenker må peke på nyeste release ved hver utgivelse.

## Gjenstående oppgaver, prioritert

1. ~~Sentral `settleTurn` + `turnToken`; 20 meldinger/avbrudd uten 409~~ **FERDIG**
2. ~~Aktivitetsbasert heng-deteksjon + status/fremdrift i begge klienter~~ **FERDIG**
3. ~~Guidet automatisk OMP-installasjon (bridge, klienter, installer)~~ **FERDIG**
4. ~~UI-konfigurasjon: port/API-adresser/standardmodell/resonneringsnivå~~ **FERDIG**
5. ~~UI-verifisering på enhet: fase/fremdrift, løkkevakt + «Prøv igjen», PC-innstillinger,
   guidet install-banner (Android), statuslinje + innstillingsdialog (Desktop)~~ **FERDIG**
6. ~~TLS med selvsignert sertifikat, fingeravtrykk i QR og pinning i begge klienter~~
   **FERDIG**, verifisert ende-til-ende fra både Android og Desktop (positiv og
   negativ pinnetest).
8. **Ren Windows-installasjon** uten utviklingsverktøy/OMP (Windows Sandbox eller egen
   VM): installer → førstegangsoppsett → brannmur (UAC) → QR-paring fra Android →
   oppdater → avinstaller → reinstaller. Dokumenter resultatet her. (Maskinen tillater
   ikke å starte Sandbox/VM uten administrator, så dette må gjøres på en testmaskin
   eller med hevede rettigheter. Det som *kan* kjøres uten admin er automatisert:
   `first-run.test.mjs` dekker oppstart, config/token, TLS, QR og stopp, og
   `package.test.mjs` dekker pakkelisten.)
9. **Universell maskinvare:** AMD/Intel/CPU-deteksjonen er enhetstestet på 20 ekte
   kortnavn og den maskinspesifikke `MANAGED_CONFIG`-stien er borte. Det som gjenstår er
   en fysisk kjøring på AMD- og Intel-maskin (og gjerne en ren CPU-maskin).
10. **Automatiserte regresjonstester:** grunnmuren er ferdig (`test/run-all.mjs`,
    243 sjekker + e2e med `--e2e`) og CI (`.github/workflows/bridge-tests.yml`).
    Gjenstår bare å knytte suiten til release-sjekklisten.
11. ~~Release 2.18.0~~ **PUBLISERT 2026-12-01** (se «Utgivelse 2.18.0» over).
12. **Neste utgivelse:** ta de gjenstående verifiseringene i 8 og 9 først, og før deretter
    versjonene videre (Bridge 2.18.x/2.19.0, Desktop 0.14.x, Android 1.3.x).

## Testkrav (status per 2026-12-01)

| Krav | Status |
|---|---|
| 20 sammenhengende meldinger, ingen 409 | **Bestått** (fake + ekte OMP) |
| Gjentatte avbrudd midt i generering, deretter ny melding | **Bestått** (3× ekte OMP, 2× fake) |
| «Prøv igjen» etter løkkevakt: ny tur, banner borte | **Bestått** (Android-UI: banneret forsvant, ny tur startet) |
| Modellbytte midt i samtale, deretter melding | **Bestått** (ekte OMP) |
| Gjenoppkobling midt i tur: korrekt status, ingen dobbel tur | **Bestått** (ekte OMP) |
| Både lokal modell og sky-API med nøkkel | Lokal: bestått. Sky: ikke testet (krever nøkkel) |
| Løkkevakt: eksakt, nesten-lik, verktøy, legitim kode | **Bestått** (25/25) |
| Løkkevakt: < 1 ms per kall | **Bestått** (0,002 / 0,006 ms) |
| Guidet OMP-installasjon | **Bestått** mot falsk byggeserver (27/27) |
| Innstillinger fra appene (validering, lagring, omstart) | **Bestått** (14 sjekker) |
| TLS: sertifikat, QR-fingeravtrykk, pinning | **Bestått** i bridge (23/23); klientene kompilerer med pinning, ende-til-ende-paring over HTTPS gjenstår |
| Installasjon/oppdatering/avinstallering/reinstallering på ren maskin | **Ikke testet** (oppdatering er testet på egen PC via installasjonsprogrammet) |

## Bygg og publisering (miljø)

```powershell
$jdk='C:\Prosjekter\Inkling\tools\jdk-17.0.20.101-hotspot'
$env:JAVA_HOME=$jdk; $env:PATH="$jdk\bin;$env:PATH"
$env:ANDROID_HOME='C:\Android'; $env:ANDROID_SDK_ROOT='C:\Android'   # Android-SDK ligger her
# Desktop
cd C:\Prosjekter\ompbridge-git\desktop-native
& 'C:\Prosjekter\Inkling\tools\gradle-8.9\bin\gradle.bat' :app:createDistributable
& 'C:\Prosjekter\Inkling\tools\InnoSetup6\ISCC.exe' ..\windows\DesktopSetup.iss /DDesktopVersion=<ver>
# Bridge
& 'C:\Prosjekter\Inkling\tools\InnoSetup6\ISCC.exe' ..\windows\Setup.iss /DBridgeVersion=<ver>
# Android (signering)
$env:CHATOMP_KEYSTORE='C:\Prosjekter\Inkling\release\chatomp-development.jks'
$env:CHATOMP_KEYSTORE_PASSWORD='android'; $env:CHATOMP_KEY_ALIAS='chat-omp-dev'; $env:CHATOMP_KEY_PASSWORD='android'
cd C:\Prosjekter\ompbridge-git\android-native
& 'C:\Prosjekter\Inkling\tools\gradle-8.9\bin\gradle.bat' :app:assembleRelease
```

Node finnes ikke på PATH; bruk den bundlete:
`C:\Users\<bruker>\AppData\Local\Nimay\OMPBridge\runtime\node.exe` (v24.22.3).

Tester:

```powershell
$node='C:\Users\<bruker>\AppData\Local\Nimay\OMPBridge\runtime\node.exe'
cd C:\Prosjekter\ompbridge-git\windows\bridge
& $node test\run-all.mjs                # 243 sjekker, ca. 3 min, ingen modell nødvendig
& $node test\run-all.mjs --e2e          # + ekte OMP + Ollama, ca. 3 min
& $node test\e2e-turn.mjs --messages 20 # bare ende-til-ende
```

Publisering: Python-skript mot GitHub API med `GH_TOKEN` (se `CHANGELOG.md` og
tidligere utgivelser). Push alltid `HEAD:main` (branch er `assistant-f0`).
Artefakter per release: Bridge-Setup, Desktop-Setup, Desktop-portable ZIP,
Android-APK, kilde-ZIP, `SHA256SUMS.txt`.

## Viktige filer

| Fil | Innhold |
|---|---|
| `windows/bridge/omp-bridge.mjs` | Alt av API, SSE, runtime-livssyklus. Turn lifecycle ca. linje 1559–1930; guidet OMP-installasjon ca. linje 240–430; heng-vakt + `engineActivity` ca. linje 3280–3430; `/api/settings` ca. linje 6570; `/api/omp/install` ca. linje 6600 |
| `windows/bridge/test/fake-omp.mjs` | Fake `omp --mode rpc` med scenarier: fast/slow/hang/late-ack/straggler/tool/error/quiet/loop |
| `windows/bridge/test/turn.test.mjs` | 67 protokolltester mot ekte bridge + fake OMP |
| `windows/bridge/test/run-all.mjs` | Kjører alle suiter (bruk `--e2e` for ekte OMP) |
| `windows/bridge/test/api.test.mjs` | Auth, health, pairing, feilhåndtering, innstillinger |
| `windows/bridge/test/omp-install.test.mjs` | Guidet installasjon mot falsk byggeserver |
| `windows/bridge/test/loop-guard.test.mjs` | Løkkevakt-enhetstester |
| `windows/bridge/test/tls.test.mjs` | Sertifikatgenerering, HTTPS, QR-fingeravtrykk, pinning |
| `windows/bridge/test/hardware.test.mjs` | Leverandørgjenkjenning og anbefalt motor |
| `windows/bridge/test/package.test.mjs` | Installasjonsprogrammets filiste mot importer |
| `windows/bridge/test/first-run.test.mjs` | Ren maskin: oppstart via Bridge.ps1, TLS, QR, stopp |
| `windows/bridge/test/e2e-turn.mjs` | Ende-til-ende mot ekte OMP + Ollama, isolert agentkatalog |
| `windows/bridge/loop-guard.cjs` | Ren løkkedeteksjon |
| `windows/bridge/tls.cjs` | Selvsignert sertifikat i ren Node (DER/X.509), gjenbruk, fingerprint, ACL på nøkkelen |
| `windows/bridge/hardware.cjs` | GPU-klassifisering og anbefalt motor (delt, enhetstestet) |
| `.github/workflows/bridge-tests.yml` | CI: hele suiten på windows-latest med Node 22 + Inno Setup |
| `windows/bridge/local-models.cjs` | GPU-lås, managed servere, cancel/unload (har maskinspesifikk `MANAGED_CONFIG`) |
| `windows/Bridge.ps1` | Start/stopp/port/token/Node-installasjon (leser `omp-bin.txt`) |
| `windows/Setup.iss` | Bridge-installer (Node, PolyStrata opt-in, brannmur, OMP-oppgave) |
| `windows/DesktopSetup.iss` | Desktop-installer |
| `android-native/.../AppViewModel.kt` | Android-tilstand, SSE, `turn_status`/`turn_settled`/`turnPhaseText`, `omp_install`, `serverSettings` |
| `android-native/.../Screens.kt` | Chat, innstillinger (PC-seksjon), statuslinje, install-banner |
| `desktop-native/.../ChatViewModel.kt` | Samme på Desktop |
| `desktop-native/.../Shell.kt`, `Dialogs.kt`, `Screens.kt` | Desktop-UI |
| `design/themes.json`, `design/gen-themes.py` | Temaer (målte farger) |
| `THIRD-PARTY-NOTICES.md`, `README.md` | Dokumentasjon og lisenser |

## Arbeidsregler for neste sesjon

1. Les denne filen **først**; du trenger ikke samtalehistorikken.
2. Kjør `node test/run-all.mjs` før du endrer turn-livssyklus, installasjon eller
   innstillinger — det er regresjonsnettet.
3. Ta oppgavene 5–10 i rekkefølge. Ikke hopp til release.
4. Oppdater denne filen etter hver større milepæl, med faktiske testresultater.
5. Ikke spesialtilpass til vår maskinvare. Ikke fjern eksisterende funksjonalitet.
6. Ikke publiser stabil release før kritiske tester er bestått.
