## Bridge 2.20.3 / Android 1.6.2 — de to Android-feilene og abort-ekkoet

- **Android «prosjekt først»:** NYLIG-radene var tomme fordi de to første elementene i den late
  listen ble målt til null høyde. Et bevisst 2 dp-element først i listen gjør at radene tegnes.
- **Android-skuffen:** var 360 dp bred og lot chat-skjermens «+» lyse gjennom i kanten. Skuffen dekker
  nå 94 % av bredden og bakgrunnen dempes kraftigere.
- **Bridge — abort-ekko:** når en tur avbrytes (Stopp, løkkevakt, fastlåst tur, modellbytte), svarer
  OMP med en avslutningsramme. Kom neste melding umiddelbart, kunne ekkoet lande i den nye turen og
  avslutte den som «agent_end» uten svar. Bridgen husker nå aborten og ignorerer ekkoet til den nye
  turen har produsert noe.
- Tester: turn-suiten **96/96** (to kjøringer på rad, ny sjekk «ny melding godtas etter tekstløkke»),
  hele den deterministiske suiten grønn.
## Bridge 2.19.5 / Desktop 0.16.4 / Android 1.5.6 (ikke publisert) — tekstløkkevakten drepte lange, gyldige svar

Etter at verktøyløkkevakten ble rettet i 2.19.3 fortsatte noen turer å stoppe med «Interrupted by user».
Loggen viste at det var **tekst**-vakten, ikke verktøyvakten:

- `04:44:41 Løkke oppdaget (blokk x3)` etter 429 s, 62 verktøykall
- `11:10:17 Løkke oppdaget (linje x6)` etter 456 s, 43 verktøykall

To feil gjorde at den slo til på helt vanlige svar:

1. **Resonnering ble talt som svartekst.** `message_delta` fra `thinking_delta` gikk i samme buffer som
   svaret, så en modell som tenker i gjentatte vendinger («jeg må sjekke …») utløste linjeregelen.
2. **Terskelen var alt for lav.** En linje på 24 tegn som gjentas 6 ganger er sant i ethvert langt svar
   som siterer kode, en filliste eller en tabell. Blokkregelen krevde bare 120 tegn.

Rettet: bare **svartekst** teller; en linje må være 80+ tegn, gjentas minst 8 ganger **og** dominere de
siste 60 linjene; en blokk må være 600+ tegn og identisk tre ganger på rad. Gjentakelse sjekkes også når
en melding fullføres, ikke bare hvert 2,5 sekund.

I tillegg viser begge appene nå **hvorfor** en tur ble avsluttet (`hang`, `stale`, `prompt_failed`, …) i
stedet for at turen bare forsvinner.

Tester: løkkevakt-enhet **29/29** (nye: gjentatte linjer i lang forklaring, korte linjer, stor blokk 3×),
turn-suiten **95/95** (nye scenarier `[text-long]`, `[think-repeat]`, `[text-loop]`), hele suiten grønn.
## Bridge 2.19.4 / Desktop 0.16.2 / Android 1.5.4 — tok/s tilbake for lokale servere

- Telemetripollingen som gir appene tok/s krevde `origin` på den residente modellen, men
  oppføringen skrives fra modellregisteret med bare `baseUrl`. Polleren returnerte stille, så
  fasen og kontekstbruken kom fram, men aldri tok/s. `readResident()` utleder nå origin fra
  `baseUrl`.
- Polleren krevde i tillegg at resident modell-id var lik samtidens modell. Med flere installerte
  modeller og bytte på forespørsel henger den oppføringen etter; nå brukes origoen til modellen
  turen faktisk bruker.
- Verifisert på PolyStrata med tre modeller (Caveling 2 Mini, Inkling 2 Mini AntiLoop, Inkling 2
  Mini): `turn_status.tokPerSec` 109–140 og `model_metrics.live.tok_s` 132–139 under generering.
- Ny enhetstest: `windows/bridge/test/local-models.test.mjs`.

## Bridge 2.19.3 / Desktop 0.16.2 / Android 1.5.4 (ikke publisert) — løkkevakt, OMP-nøkler og modell per samtale

Tre rotårsaker rettet, alle med tester.

### Løkkevakten drepte legitim lesing
- Vakten sammenlignet verktøykall som `navn + argumenter`, men leste argumentene fra `input`/`arguments`. OMP sender dem i `args`, så hvert kall av samme verktøy ble identisk: fire `glob`/`grep` under prosjektlesing så ut som en løkke, og turen ble avbrutt etter 20–40 sekunder (loggen viste «Løkke oppdaget (verktøy x4)»).
- Nå bygges nøkkelen med `stableStringify(frame.args)`, hvert kall telles én gang (unike `toolCallId`), og varselet navngir verktøyet og argumentene som gjentok seg.
- «Interrupted by user» i samtalen er OMPs egen etikett når bridgen avbryter; banneret forklarer nå hva som faktisk skjedde.

### Bridgen leser API-nøklene OMP allerede har
- OMP lagrer leverandørnøkler i `%USERPROFILE%\.omp\agent\agent.db` (`auth_credentials`, JSON `{ key, source }`). Bridgen leser den read-only (node:sqlite, bufret på mtime) og regner en leverandør som konfigurert hvis nøkkelen finnes der, i `config.json` eller er lokal.
- Nytt: `GET /api/omp/keys` viser hvilke leverandører som har nøkkel og hvor den kommer fra (`omp`/`bridge`/`local`) — aldri nøkkelen selv. `/api/models` får `usable`, `requiresKey` og `keySource`.
- API-nøkkel-sjekken ved sending bruker samme funksjon, så en nøkkel lagt inn i OMP ikke lenger må legges inn en gang til.

### Modell per samtale
- Hver samtale husker modellen sin i transcripten (`model_change`). Bridgen rapporterer den allerede i `/api/session/messages`; appene bruker den nå: når en samtale åpnes og PC-en kjører en annen modell, byttes modellen automatisk (én modell i VRAM om gangen, aldri midt i en tur).
- Kontekstmåleren følger modellen som faktisk kjøres (DeepSeek 1 000 000 tok, Inkling 262 144 tok i stedet for et fast tall).
## Bridge 2.19.1 / Desktop 0.16.1 / Android 1.5.1 (ikke publisert) — status i stedet for feilmelding

Når et svar fortsatt leser konteksten (prefill) og du sender en ny melding, svarte bridgen 409
TURN_ACTIVE — og appene viste det som en rød feilmelding, ryddet bort fremdriftsvisningen og lot
det se ut som om ingenting skjedde. Det er rettet i begge klientene:

- 409 med «fortsatt (…) s», «Vent til …» eller «venter på svar» behandles som **status**, ikke feil.
- Fremdriften beholdes: fase, prosent, tok/s og sekunder fortsetter å oppdateres fra `turn_status`.
- En **statusdialog** vises: «OMP jobber fortsatt» med meldingen og knappene Stopp og Lukk. Den
  lukker seg selv når turen avsluttes.
- Bridgens «Rydd opp» kunne tidligere avslutte en *levende* OMP-agent (backend_exit midt i en tur).
  Den beskytter nå PID-ene bridgen faktisk kjører.

Svar på spørsmålet «må appen være åpen?»: nei. Bridgen kjører turen videre på PC-en; appen
henter fasen på nytt ved gjenoppkobling. Det som manglet var at den ikke skulle tolke 409 som en feil.
## Bridge 2.19.0 / Desktop 0.16.0 / Android 1.5.0 (ikke publisert) — Drift-menyen

Ny meny under **Innstillinger → Drift og feilsøking** i begge appene. Alt som før krevde en
terminal eller et nytt installasjonsprogram er nå ett trykk unna, og loggen sladdes før den vises.

- **Status** — bridgeversjon og oppetid, paringsadresse, OMP funnet/mangler, og et sammendrag av
  doctor-sjekkene.
- **Handlinger** — start bridgen på nytt (med bekreftelse), stopp alle kjøringer, rydd opp
  (avslutter foreldreløse `omp.exe`-agenter).
- **Doctor** — ni sjekker med grønt/rødt og en konkret fiks: HTTP/HTTPS-port, TLS-sertifikatets
  gyldighet, OMP-binær, skrivbar samtalemappe, ledig disk, foreldreløse agenter, paringsnøkkel og
  resident modell.
- **Modeller og VRAM** — hvilke modellservere som kjører og er lastet, med «Last ut», «Stopp»,
  «Start» og «Start på nytt» per server (Ollama vises som ekstern tjeneste uten start/stopp).
- **Logg** — bridge.log eller stderr, filtrert på INFO/WARN/ERROR, sladdet for paringsnøkkel,
  API-nøkler og GitHub-tokens, med «Kopier loggen».
- **Diagnostikk-pakke** — laster ned en JSON med versjoner, maskinvare, doctor, servere, config
  uten hemmeligheter og de siste logglinjene.
- **Disk** — størrelse på samtaler, OMP-binær, Ollama-modeller, bridge-logger og modeller, pluss
  ledig plass.
- **Oppdatering** — nyeste utgivelse fra GitHub sammenlignet med det du kjører.
- **Nettverk og paring** — maskinnavn, adresser, Tailscale-indikator og paringslenken.

Nye bridge-endepunkter: `GET /api/doctor`, `GET /api/logs` (sladdet), `POST /api/local/servers/restart`,
`POST /api/bridge/restart` (starter `Bridge.ps1 -Action Restart` løsrevet), `GET /api/network`,
`GET /api/diagnostics/disk`, `GET /api/diagnostics/bundle`, `GET /api/update/check`,
`POST /api/maintenance/stop-all` og `POST /api/maintenance/cleanup`. `Bridge.ps1` har fått
handlingen `Restart`.

Testet: API-suiten 53/53 (inkludert at logg og diagnostikk-pakke ikke lekker tokenet) og de øvrige
suite-ne grønne. Android-skjermen er verifisert på enhet (alle ni sjekker grønne, «Rydd opp» fjernet
en foreldreløs agent og doctor gikk fra «1 av 9 feiler» til «alle 9 OK»). Desktop-dialogen er bygget
og installert, men kunne ikke klikkes gjennom i denne økten fordi Flight Simulator hadde fokus.

## Bridge 2.18.2 / Desktop 0.15.0 / Android 1.4.0 — prefill blir ikke lenger ryddet som fastlåst

Feil i `engineActivity`: OMP oppgir modell-id med leverandørprefiks (`llama.cpp/inkling-2-mini-polystrata`)
mens den residente modellen lagres uten (`inkling-2-mini-polystrata`). Sammenligningen var literær, så
`/metrics` aldri ble spurt, CPU-tid var eneste signal — og en GPU-bundet prefill ser ut som ledig CPU.
Etter 50 sekunder uten rammer ble en *levende* tur derfor avsluttet som «stale» når brukeren sendte en ny
melding, og svaret forsvant.

- Modell-id-er normaliseres før sammenligning, så `/metrics` (`live.state`) faktisk brukes.
- Prefill-, lasting- og modellfaser regnes ikke som fastlåst før hengterskelen (240 s), ikke 45 s.
- Loggen sier nå hvilket signal som avgjorde: `... fase prefill, motor metrics`.
- Ny regresjonstest: `[prefill]`-scenario i fake-OMP + «13. Prefill uten rammer blir ikke ryddet som
  fastlåst» (409 TURN_ACTIVE i stedet for at turen drepes). Tur-suiten: 81/81.

## Bridge 2.18.1 / Desktop 0.15.0 / Android 1.4.0 — fire layoutvalg for venstremenyen

Bridge 2.18.1 er 2.18.0 med nytt versjonsnummer, slik at alle tre artefaktene hører sammen.

Venstremenyen kan nå velges under **Innstillinger → Layout** i begge appene. Valget lagres
lokalt (`settings.json` på PC-en, SharedPreferences på Android) og slår inn med en gang, uten
omstart. Klassisk er fortsatt standard, så ingenting endrer seg for den som ikke velger.

- **Klassisk** — slik menyen har vært: prosjekter, samtaler og verktøy.
- **Rolig liste** — én liste sortert etter tid (I dag / I går / Siste 7 dager / Eldre), med
  prosjektet som filter øverst. Fanene og de faste prosjekttallene er borte.
- **Prosjekt først** — prosjektet er inngangen: det aktive prosjektet folder seg ut med sine
  samtaler, de andre ligger sammenklappet med ulest-merke. «Nylig» øverst for å hoppe tilbake.
- **Arbeidsbenk** — kommandofelt øverst (søk/hopp/ny samtale), festede prosjekter som fliser,
  aktive samtaler under, og PC-status nederst.

Begge appene deler samme fire id-er (`klassisk`, `liste`, `prosjekt`, `arbeidsbenk`), så
lagringsformatet er likt og en framtidig synk er mulig. Implementasjonen er ren layout: ingen
endringer i bridge, API, samtaledata eller varsler.

Verifisert med skjermbilde av alle fire varianter på begge plattformer, og ved å bytte layout
live i Innstillinger (Desktop: Lagringsfilen fikk `sidebarLayout`; Android: drawer-en byttet uten
omstart).

## Bridge 2.18.0 / Desktop 0.14.0 / Android 1.3.0 — sesjonen låser seg ikke lenger

**Kritisk feil rettet:** etter et vellykket svar kunne sesjonen bli stående som «opptatt»,
slik at neste melding ble avvist med HTTP 409 («Vent til det aktive svaret er ferdig») selv om
svaret var ferdig. Feilen var at «er turen over?»-tilstanden ble ryddet manuelt i et dusin
forgreninger, og én manglende forgrening låste samtalen.

- **Én sentral tur-livssyklus i bridgen:** `beginTurn()` / `settleTurn(runtime, reason)` kalles fra
  *alle* veier som kan avslutte en tur — `agent_end`, `prompt_result`, `session_settled`,
  feilrammer, `/api/abort`, `/api/retry`, `/api/regenerate`, løkkevakten, hengvakten,
  `clearStaleTurn`, catch/finally i `/api/prompt`, prosess-exit og `stop()`.
- **Turn-token:** hver forespørsel merkes, og forsinkede rammer fra en eldre tur ignoreres. Det
  retter en reell kappløpfeil: **Stopp → ny melding** fikk den stoppede turens `agent_end` noen
  millisekunder etter at den nye turen startet, og den nye turen ble avsluttet momentant.
- **Aktivitetsbasert heng-deteksjon** i stedet for tidsgrenser: modellinnlasting, prefill,
  resonnering, verktøykall og generering teller som aktivitet (OMP-rammer, lastingsprosent,
  modellserverens `/metrics`, motorens CPU-tid). En tur erklæres bare hengt når alt er stille
  *og* motoren er påviselig ledig. Det faste 45 s-limitet på modellklargjøring er fjernet —
  en kald modell på en svak maskin får den tiden den trenger.
- **Status og fremdrift i begge klienter:** fasen vises som tekst («Leser konteksten»,
  «Skriver svaret · 42 tok/s · 12 s»), gjenopptas etter gjenoppkobling, og ryddes av
  `turn_settled` også når ingen terminalramme kommer.
- **Guidet OMP-installasjon:** mangler Oh My Pi, kan appen installere det: bridgen laster ned den
  offisielle Windows-binæren, verifiserer SHA256 og legger den i `<installasjon>\omp`. Knappen
  «Installer OMP» finnes i Android og Desktop, og installasjonsprogrammet har en egen oppgave.
- **Innstillinger fra appene:** Ollama- og Strata-adresse, bridge-port og standardmodell for nye
  samtaler kan settes i begge klienter (validering og `restartRequired` i bridgen).
- **TLS med sertifikat-pinning:** bridgen lager sitt eget sertifikat ved første start (ingen
  OpenSSL, ingen administrator), lytter på HTTPS på `port + 1` (27779) og sender SHA-256-
  fingeravtrykket i paringen. Android og Desktop godtar bare det sertifikatet.
  **HTTP på 27778 beholdes** som fullverdig alternativ; HTTPS kan slås av med `"tls": false`.
- **Universell maskinvare:** GPU-klassifisering for NVIDIA/AMD/Intel/CPU i egen modul, virtuelle
  skjermkort holdes utenfor, og den maskinspesifikke `managed-servers.json`-stien er borte.
- **Installatørfeil rettet:** 2.18.0-testbygget pakket ikke `loop-guard.cjs` og
  `provider-catalog.cjs`, som bridgen importerer — en ren installasjon ville ikke startet.
  Alle `*.mjs`/`*.cjs` pakkes nå automatisk, og en test sammenligner pakkelisten med importene.
- **Mindre:** Desktop ignorerer ikke lenger `settings.json` med BOM (Notepad/PowerShell legger på
  BOM, og appen mistet paringen), QR-koden bruker den pinnede TLS-lenken der den finnes, og
  `app-check for oppdatering` viser versjonsnummeret i stedet for ordet «latest».

**Testet:** 243 automatiske sjekker uten modell (løkkevakt, HTTP-flate, TLS, guidet installasjon,
pakkeliste, førstegangsoppsett, tur-livssyklus med 20 meldinger og avbrudd, maskinvareklassifisering)
og 42 ende-til-ende-sjekker mot ekte OMP 19.2.1 med Ollama `qwen2.5:3b` — 20 meldinger på rad uten
409, tre avbrudd midt i generering, modellbytte, gjenoppkobling midt i tur, ingen falske hengvarsler.

**Maskinvare som faktisk er testet:** NVIDIA GeForce RTX 4080 (Windows 11 x64) med Inkling 2 Mini via
PolyStrata og Ollama (gpt-oss:20b, qwen2.5:3b, qwen3.5), pluss ren CPU-deteksjonslogikk i enhetstester.
AMD-, Intel- og ren CPU-maskin er **ikke** fysisk verifisert i denne utgivelsen; klassifiseringen er
testet på 20 ekte kortnavn. ARM64 er ikke testet. Se `DEVELOPMENT_STATUS.md`.
## Bridge 2.17.0 / Desktop 0.11.0 / Android 1.2.0 — løkkevakt, kontekstvakt og resonneringsvalg

- **Løkkevakt (modelluavhengig):** bridge oppdager eksakt gjentakelse av blokk/linje i strømmen,
  avbryter turen og varsler appen med «Prøv igjen». Verifisert med en gjentakelsesprompt:
  `loop_guard (blokk x3, canRetry=true)`.
- **Kontekstvakt:** varsel ved 75 % og 90 % av modellens kontekstvindu, med «Komprimer» som lager
  et sammendrag (mål, siste arbeid, filer) og starter ny samtale med sammendraget.
- **Resonneringsvalg:** Lav (512) / Normal (1024) / Høy (2048) i Innstillinger på begge plattformer;
  valget sendes til strata via `/settings` og verifisert i `strata-…shared-settings.json`.
- **Orphan-guard** (fra 2.16.7) avbryter hengende forespørsler når ingen tur er aktiv.
- Ytelse målt på RTX 4080: prefill 1470–1610 tok/s, dekoding 60–69 tok/s, VRAM ~15,4 GB.
## Bridge 2.16.7 / Desktop 0.10.4 / Android 1.1.4 — modellen låser seg ikke lenger

- **Rotårsak funnet i loggen:** strata-serveren hadde hengende forespørsler (`in_flight: 2`) som
  blokkerte den ene tjenerslotten. OMP sine strømmer stoppet etter 5 min («OpenAI responses stream
  stalled»), ble automatisk forsøkt på nytt, og nye forespørsler ble stående i kø — derfor sluttet
  Inkling å svare.
- **Fiks 1:** bridge avbryter hengende forespørsler på en managed server naar ingen tur er aktiv
  (sjekk hvert 30. sekund, via `/v1/status` + `/v1/cancel`). Verifisert i loggen: «Avbryter 2
  hengende forespørsel(er) på inkling (ingen aktiv tur)».
- **Fiks 2:** strømstopp på en lokal modell avbryter den hengende genereringen umiddelbart, og
  etter tre stopp på ti minutter lastes modellen ut slik at neste melding starter rent.
- Verifisert: modellen svarer normalt etter avbrytelse (svar på 0,4 s via strata).
## Bridge 2.16.6 / Desktop 0.10.4 / Android 1.1.4 — kopier-ikon og tid paa Desktop

- Desktop: kopier-ikon (hake ved trykk) og klokkeslett under assistentmeldinger, samme som Android.
- Verifisert: Desktop viser «I DAG»-skille, 10:56/10:57 og kopier-ikon; Android viser «I DAG» + 10:56.
## Bridge 2.16.5 / Desktop 0.10.3 / Android 1.1.4 — dato/tid og verifisert

- Dagsskillet bruker naa forrige melding som faktisk har tidsstempel, saa foerste
  tidsstemplede melding alltid faar «I DAG»/«I GÅR»/dato.
- Verifisert: Android viser «I DAG» + 10:56 ved meldingene; Desktop viser «I GÅR» + 14:36.
## Bridge 2.16.4 / Desktop 0.10.2 / Android 1.1.3 — dato og klokkeslett i chatten

- Begge apper viser naa **dagsskillete** («I DAG», «I GÅR» eller «12. november») foer foerste
  melding naar dagen skifter, og **klokkeslett (HH:mm)** under hver melding ved siden av
  kopier-ikonet / under brukerboblen.
- Meldingsdataene hadde tidligere tidsstempel, men UI-en rendret det aldri.
## Bridge 2.16.3 / Desktop 0.10.1 / Android 1.1.2 — rask feil naar sky-modell mangler noekkel

- Bridge: `/api/prompt` avviser umiddelbart (409) naar den aktive modellen er en sky-modell uten
  API-noekkel, i stedet for aa henge til leverandoeren timer ut.
- Verifisert: bytte til DeepSeek uten noekkel gir 409 paa 0 sekunder.
- Stabilitet: 5/5 runder mot gpt-oss:20b, 2 s per runde, stabil resident, ingen lease-lekkasje.
## Bridge 2.16.2 / Desktop 0.10.1 / Android 1.1.2 — gyldig standardtema

- Desktop og Android: standardtemaet var fortsatt `omp`, en palett som ikke finnes lenger, saa
  nye installasjoner falt tilbake til foerste tema. Standard er naa `nimay`.
- Verifisert: Desktop-temabytte via UI (Tema-dialogen) bytter palett umiddelbart og lagres i
  `settings.json`; Claude Code-temaet gir coral-aksent og nesten-sort bakgrunn.
## Bridge 2.16.1 / Desktop 0.10.0 / Android 1.1.1 — feilvarsler ryddes ved navigasjon

- Android: feil fra en verktøyskjerm (for eksempel Git) henger ikke lenger igjen på chat-skjermen;
  varselet ryddes når man forlater skjermen.
## Bridge 2.16.0 / Desktop 0.10.0 / Android 1.1.0 — ekte temaer og roligere chat

- **Temaer er samplet fra de ekte produktene**, ikke gjettet: ChatGPT (chatgpt.com),
  Claude (Claude Desktop-appen), Claude Code (code.claude.com sine CSS-variabler),
  DeepSeek (chat.deepseek.com), Qwen (qwen.ai sine design-tokens). Kilder og verdier
  staar i `docs/THEMES.md`; tabellen genereres til begge apper fra `design/themes.json`.
- Nye paletter: ChatGPT, Claude, Claude Code, DeepSeek, Qwen og Nimay OMP - hver i lys og
  moerk variant - pluss Grafitt, Dyp skog, Ametyst, Blaatime, Papir og Frost.
- Nimay OMP er husets palett: blaa aksent `#4D8DFF` paa nesten-sort blagraa, laget for
  aa vaere behagelig for oeynene.
- **Kopier** er naa et lite ikon under assistentmeldingen (hake + kvittering), ikke en
  tekstknapp.
- **Chat / Plan / Bygg** er tilbake som segmentert kontroll i skrivefeltet; modellmerket
  har faatt sin egen rad.
- **Statuslinjen spinner ikke lenger i det uendelige**: spinner kun mens noe jobber,
  «Modell klar» vises kort og forsvinner av seg selv.
- **Endringskortet** (diff) ryddes naar en ny melding sendes, og auto-scroll gaar til siste
  melding - det ligger ikke lenger fast nederst.
- Tekst i skjermer uten Surface bruker naa temaets blekkfarge (LocalContentColor), saa
  innstillinger og lister er lesbare i alle temaer.
## Bridge 2.15.4 / Desktop 0.9.35 / Android 1.0.49 — krasjet ved sending er funnet og fikset

- **Rotårsak til CTD:** `send()` la den optimistiske brukermeldingen inn **to ganger**, så
  `LazyColumn` fikk to like nøkler («Key "local-…user" was already used») og appen krasjet
  i layout-passet. Dette skjedde typisk rett etter et modellbytte.
- Fikset: duplikat-innsettingen er fjernet, optimistiske id-er er unike, og listas nøkler
  tåler duplikater.
- Android: sending mens et modellbytte fortsatt pågår venter nå på at byttet blir ferdig i
  stedet for å feile med «Vent til modellbyttet er ferdig».
- Verifisert: velg gpt-oss → skriv → send → svar mottatt, appen kjører (ingen FATAL).
## Bridge 2.15.3 / Desktop 0.9.35 / Android 1.0.47 — roligere skuff

- Android: den fullpakkede ikonstripen nederst i skuffen er erstattet av tre rene rader
  med ikon, navn og chevron: **Rutiner**, **Verktøy** og **Innstillinger**. Git, Terminal,
  Filer, Enheter, Tale, Wake-on-LAN og Modeller og nøkler ligger inne i Verktøy.
- Etikettene klippes ikke lenger, og raden følger samme stil som samtalelisten.
## Bridge 2.15.2 / Desktop 0.9.35 / Android 1.0.46 — krasjlogg

- Android: uinnfangede krasj skrives til `Android/data/net.nimay.chatompomp/files/crash.txt`
  slik at de kan hentes ut og analyseres i stedet for å forsvinne.
- Stress-testet: fire bytter mellom gpt-oss:20b og inkling-2-mini-polystrata uten krasj.
## Bridge 2.15.1 / Desktop 0.9.35 / Android 1.0.45 — Innstillinger tilbake, modellbytte fikset

- Android: **Innstillinger-skjerm** med språk, **tema-velger**, light context, arbeidsmodus og
  plugins. Den gamle innstillingene var blitt utilgjengelig da tannhjulet forsvant fra
  skrivefeltet, så tema-velgeren «manglet».
- Android: **modellbytte uten aktiv samtale** henger ikke lenger på «Henter modeller …»:
  listen hentes for siste prosjekt, og mangler det prosjekt får man en tydelig beskjed.
- Android: skuffen lukkes når man åpner en skjerm, så tilbake går rett til samtalen.
- Android: 401/403-håndteringen kjører nå på hovedtråden, så paringsvarselet ikke kan
  krasje appen.
- Verifisert på emulator: Innstillinger → Tema viser alle temaene; bytte til gpt-oss:20b og
  inkling-2-mini-polystrata oppdaterer modellmerket uten krasj.
## Bridge 2.15.0 / Desktop 0.9.35 / Android 1.0.43 — flere PC-er, sveip tilbake og paringsvern

- Android: **flere PC-er er tilbake**. Skuffen har «PC-er» med liste, aktiv markering,
  bytte, fjerning og «Legg til PC». Gamle enkeltparinger migreres automatisk.
- Android: **«Koble fra» sletter ikke lenger alt** — bare den aktive PC-en. Tema, utkast,
  språk og andre PC-er beholdes.
- Android: **sveip tilbake med tommelen** går et hakk tilbake i appen i stedet for å lukke
  den: underside → forelder, skuff → lukk, dialog/ark → lukk, og rot → avslutt.
- Android: **paringsvern** — når bridgen avviser tokenet (401/403) vises et tydelig varsel
  «Paringen er utløpt» med «Skann QR» i stedet for stille feil.
- Verifisert på emulator: PC-listen viser aktiv PC, og sveip fra venstre kant gikk fra
  Filer → Verktøy → samtale uten å avslutte appen.
## Bridge 2.14.2 / Desktop 0.9.35 / Android 1.0.42 — llama.cpp-installer rettet

- Bridge: `POST /api/llama/install` så bare på «latest»-releasen, som ikke inneholder
  Windows-binærer. Nå skannes de ti nyeste releasene etter `bin-win-cpu-x64.zip`
  (fallback Vulkan). Verifisert: installerte llama-server.exe på ~5 s.
- Full GGUF-kjede verifisert: `tinyllamas/stories15M-q4_0.gguf` ble lastet ned, registrert
  som server på port 8127 og svarte på `/v1/models`.
- Testserveren og testmodellen er fjernet etterpå.
- CHANGELOG og `docs/RELEASE.md` er oppdatert med hele 2.11.x–2.14.x-løpet og den faktiske
  bygge-/publiseringsflyten.
## Bridge 2.14.1 / Desktop 0.9.35 / Android 1.0.42 — søk på mobil og søkefiks

- Android: «Modeller og nøkler» har fått «Søk etter modell» med treffliste og «Last ned».
  Søket bruker samme bridge-endepunkt som Desktop (Ollama + Hugging Face).
- Feil funnet i grundig test: søkeruten i bridge brukte `searchTerm`, som bare fantes i
  assistent-ruten, så alle søk ga null treff. Nå brukes riktig `query`, og treff som kan
  lastes ned med Ollama sorteres først.

## Bridge 2.14.0 / Desktop 0.9.35 / Android 1.0.39 — modellassistent overalt

- Android: Modellassistent øverst i «Modeller og nøkler» — spør om modeller og få svar fra
  den lokale modellen via bridgen.
- Desktop: ny rad «Modellassistent (DeepSeek-agent)» i Samtaleinnstillinger som åpner
  modellvinduet med assistent-chatten.

## Bridge 2.13.2 / Desktop 0.9.34 / Android 1.0.38 — GGUF-server og llama.cpp-installer

- Bridge: `POST /api/llama/install` laster ned nyeste Windows-x64 llama.cpp fra GitHub,
  pakker ut og finner `llama-server.exe` med jobbfremdrift.
- Bridge: `POST /api/models/gguf/install` slår opp GGUF-filer i et Hugging Face-repo
  (Q4_K_M foretrukket), laster ned, registrerer en llama.cpp-server på ledig port og
  starter den.
- Desktop: HF-treff har «Server»-handling, og modellvinduet har «Installer llama.cpp».

## Bridge 2.13.0 / Desktop 0.9.32 / Android 1.0.38 — modellassistent

- Bridge: `POST /api/assistant/chat` svarer med den residente lokale modellen og en fast
  systemprompt om modellvalg; faller tilbake til et deterministisk svar uten modell.
- Desktop: chat-panel i modellvinduet med historikk.

## Bridge 2.12.4 / Desktop 0.9.31 / Android 1.0.38 — sletting med rester

- Bridge: `POST /api/models/delete` prøver Ollama først; finnes ikke modellen der, stoppes
  og fjernes en registrert llama.cpp-server med samme navn/id.

## Bridge 2.12.3 / Desktop 0.9.31 / Android 1.0.38 — QR-paring tilbake

- Desktop: «Koble til Android (QR)» i Innstillinger henter `GET /api/pairing` og tegner en
  ekte QR (`omp2://host:port?token=…`) med ZXing, pluss «Kopier lenke».
- Android: `pair()` godtar `omp2://…` direkte, i tillegg til de gamle ticket-lenkene.

## Bridge 2.12.2 / Desktop 0.9.30 / Android 1.0.37 — modellrådgiver

- Bridge: `POST /api/assistant` tolker behov (koding/chat/vision/liten), søker Ollama og
  Hugging Face, rangerer treff og foreslår modeller.
- Desktop: «Spør rådgiveren» i modellvinduet med forslag og «Last ned».

## Bridge 2.12.0 / Desktop 0.9.29 / Android 1.0.37 — modellsøk

- Bridge: `GET /api/models/search?q=` søker i Ollama-biblioteket og Hugging Face (GGUF).
- Desktop: søkefelt med resultatliste i modellvinduet.

## Bridge 2.11.8 / Desktop 0.9.28 / Android 1.0.37 — én sann arbeidstilstand

- Bridge: `working` er med i `state`-frames, sann ved tur, komprimering eller forberedelse.
- Android og Desktop: `busy` bruker `working`, så stopp-knappen vises når noe jobber.
- Varselbanneret har fått «Stopp», og vaktteksten skiller komprimering fra klargjøring.
- Dobbeltsending-vakt (`sending`); utkastet tømmes ved sending, og «Modell klar»
  nullstilles når en ny prompt starter.

## Bridge 2.11.7 / Desktop 0.9.27 / Android 1.0.36 — Ny samtale ved full kontekst

- Android og Desktop: varselet om full kontekst har fått en «Ny samtale»-knapp som starter
  en fersk samtale i samme prosjekt.

## Bridge 2.11.6 / Desktop 0.9.26 / Android 1.0.35 — kontekstvakt

- Bridge: `/api/prompt` avviser med tydelig melding når konteksten er over modellvinduet.
- Android og Desktop: samme forhåndssjekk før sending, så man slipper en heng.

## Bridge 2.11.5 / Desktop 0.9.25 / Android 1.0.34 — fastlåst tur ryddes automatisk

- Bridge: før prompt- og modellbytte-vakten kalles `clearStaleTurn`: har turen vært uten
  aktivitet i over 20 s, avbrytes den, GPU-låsen frigjøres og `turn_stalled` sendes.
- Kombinert med turvakten (90 s) og feil-frame-håndteringen i 2.11.4.

## Bridge 2.11.4 / Desktop 0.9.25 / Android 1.0.34 — turen avsluttes på feil-frame

- Bridge: `error`, `stream_stalled` og `prompt_error` avslutter turen, frigjør GPU-låsen og
  broadcaster `turn_stalled`.
- Bridge: turvakt som frigjør etter 90 s uten frames.
- Android: `isCompacting` regnes som opptatt, så stopp-knappen blir stående og vakten ikke
  nullstiller UI-et under komprimering. «Frigjør» gir status (busy/ok/feil).
## Bridge 2.10.9 / Desktop 0.9.22 / Android 1.0.30 — Bolk 7: tydelig når eksakte alarmer er av

- Android: Rutiner viser nå et varsel når eksakte alarmer er avslått, med en knapp som
  åpner den riktige innstillingen. Tidstriggere virker fortsatt (inexakt alarm +
  WorkManager), men brukeren får vite hvorfor de kan bli forsinket.
## Bridge 2.10.8 / Desktop 0.9.21 / Android 1.0.29 — Bolk 6: eksakte alarmer og UX-funn

- Android: tidstriggere planlegges nå som eksakte alarmer (setExactAndAllowWhileIdle) på
  neste klokkeslett, med SCHEDULE_EXACT_ALARM. Er tillatelsen avslått, brukes en inexakt
  alarm, og den periodiske WorkManager-sjekken blir stående som sikkerhetsnett.
- Android: alarmene planlegges på nytt når rutiner endres og ved appstart, og receiveren
  kjører samme trigger-vurdering som workeren.
- Desktop: Chat/Plan/Bygg-chipene er nå selectable med radioknapp-rolle, så de kan brukes
  med tastatur og leses riktig av skjermlesere.
- Android: modellvalg i leverandørkortet er tekstknapper med 48dp trefflate i stedet for
  små chips.

## Bridge 2.10.7 / Desktop 0.9.20 / Android 1.0.28 — Bolk 5: meldingskort og diff

- Desktop: verktøykort med kommando og resultat i egne blokker, statusprikk og hover.
  Resultatet pakkes ut av JSON, så man ser kommandoutskriften i stedet for rå JSON.
- Desktop: diff-rendering med grønne tillegg, røde slettinger og dempede hunk-hoder.
- Desktop: resonneringsraden er en rolig, kollapset linje med venstre regel i stedet for
  et kort; brukerboblen bruker skallets raised-tone.

## Bridge 2.10.6 / Desktop 0.9.19 / Android 1.0.27 — Bolk 4: verktøyskjermene i samme tone

- Desktop: felles verktøylinje uten egen bakgrunn og uten harde skiller — tilbakepilen har
  hover, tittelen bruker appens blekk- og dempede farger, og underteksten er lik skallet.
- Desktop: Material-formene (felt, knapper, kort, menyer) følger skallets radius-skala.
- Desktop: filradene har avrundet hover-tone og «…»-menyen er alltid synlig.

## Bridge 2.10.5 / Desktop 0.9.18 / Android 1.0.26 — Bolk 3: leverandører og modeller i Android

- Android: «Modeller og nøkler» viser hele leverandørkatalogen fra bridgen, med status
  (lokal / konfigurert / ikke konfigurert), API-nøkkel, base-URL og modell.
- Android: hent modellene til en leverandør og velg blant dem med ett trykk.
- Android: modellene som ligger på PC-en listes med størrelse og kan slettes, og nye
  modeller lastes ned med levende fremdrift (prosent og status).
- Android: lazy-lister fikk unike nøkler, så skjermen ikke krasjer når en leverandør og
  en lokal modell har samme navn.

## Bridge 2.10.4 / Desktop 0.9.17 / Android 1.0.25 — Bolk 2: filkopiering

- Bridge: kopiering av enkeltfiler virker nå (målet ble alltid laget som mappe), og
  strømmen avsluttes skikkelig, så filer ikke blir 0 byte. Enkeltfiler rapporterer
  total størrelse, så fremdriften kan vises i prosent.
- Desktop: «Kopier hit» og «Kopier til …» i Filer, med levende fremdrift, avbryt og
  oppdatert filliste når jobben er ferdig.
- Desktop: filradenes «…»-meny vises nå alltid, og sti-dialogene tar fokus og
  bekreftes med Enter.
- Android: samme kopiering i filvisningen, med fremdrift, avbryt og oppdatert liste.

## Bridge 2.10.3 / Desktop 0.9.16 / Android 1.0.24 — Bolk 1: arbeidsmodus i Desktop

- Desktop: Chat / Plan / Bygg er tilbake som segmenterte chips i composeren, i samme
  premium-tone som resten av skallet. Valget sendes som bridgens chatProfile sammen med
  hver oppgave, så chat-profiles.json og OMPs arbeidsmodus følger valget.
- Desktop: klikk på en samtale i sidemenyen tar deg alltid tilbake til chat-skjermen
  (tidligere ble du stående i en verktøyskjerm).
- Android: arbeidsmodus-chipene i samtaleinnstillingene er koblet til samme chatProfile,
  og modusen vises i modell-chippen i composeren.

## Bridge 2.9.88 / Desktop 0.8.45 / Android 1.0.18 — Fase 16a: Rutiner

- Bridge: new `POST /api/device/action` endpoint that reuses the ADB device-control
  commands behind OMP's `omp_device` tool (`open`, `tap`, `type`, `key`, `screen`,
  `apps`, `check`, `foreground`). Nothing else in the bridge changed.
- Android: new «Rutiner» screen in the drawer. Create routines with plain-language
  steps — open app, open URL, tap by text or by a point picked on a live screenshot,
  type, key, wait, check — stored as JSON on the phone.
- Android: Test runs every step with a big STOPP overlay, plus a STOPP action in a
  notification so a routine can be stopped while another app is in front.
- Android: template «Stemple inn» (no real secrets in this phase); a failing step
  stops the routine with a clear message and the last result is kept per routine.
- Verified on the emulator: «Åpne app» opened Settings, STOPP cancelled a running
  routine immediately, and a failing check stopped with «Fant ikke … på skjermen.»

## OMP Suite 0.3.0 — Fase 1: native Android app

- New native Jetpack Compose app in `android-native/` (package `net.nimay.chatompomp.native`, preview) shipped alongside the stable WebView app.
- Pairing by QR scan (CameraX + ZXing) or pasted link, with a confirmation dialog and AES-GCM credential exchange.
- Conversation drawer with edge swipe, grouped by project; per-session changes side files are filtered out.
- Chat with live SSE streaming, reasoning and tool rows, plus a compact near-black composer that hides the keyboard after sending.
- New conversation from any project (`/api/sessions/new`) and a model picker backed by `/api/models` + `/api/model`.
- Release signing uses the same production keystore as the WebView app (`chat-omp-dev`), so the preview installs alongside it.
- Stable apps unchanged in this release: Bridge 2.9.64, Desktop 0.8.30, WebView Android 0.2.30.

## Bridge 2.9.64 / Desktop 0.8.30 / Android 0.2.30

### Phase 0 fix: composer and settings redesign

- Compact ChatGPT-style composer with a near-black background, discreet border, smaller model picker, smaller microphone and a round send/stop button. The text field grows with the message and is capped at two rows when empty.
- One settings (gear) menu now gathers reasoning level, Light context, chat mode, Plugins and Skills. Light context is a real switch.
- Work status ("OMP tenker" / "OMP arbeider" / tokens per second) is shown directly above the composer with a short fade animation.
- Tool calls, reasoning and status update live in chronological order while OMP works.
- The plug-in/skill toggles are real switches (track + thumb) instead of the raw checkboxes that looked like plain boxes in the Android WebView.
- Removed the blue-grey radial gradient behind the conversation for a smooth, near-black background; the top bar is flat too.
- Empty "0 files changed" cards are no longer shown.
- The task overview collapses to one compact line with progress and only expands on tap.
- Desktop: flat near-black composer, discreet border, and a gear button for Plugins and Skills.

### Phase 0 baseline

- Android: swipe in from the left edge to open the conversation drawer, with a slide-in animation, instead of tapping the corner button.
- OMP Desktop Plugins page regrouped into clear sections (Skills, Prosjektutvidelser, Installerte pakker, Kilder) with short descriptions instead of one mixed list.
- Release automation: every release ships all four installers plus source and checksums.

## Bridge 2.9.63 / Desktop 0.8.29 / Android 0.2.29

### Android/Desktop UI polish (phase 0)

- Skills/plugin toggles are real switches (track + thumb) instead of a CSS pseudo-element that rendered as a plain box in the Android WebView.
- Android: swipe in from the left edge to open the conversation drawer, with a slide-in animation, instead of tapping the corner button.
- OMP Desktop Plugins page regrouped into clear sections (Skills, Prosjektutvidelser, Installerte pakker, Kilder) with short descriptions instead of one mixed list.
- Release automation: the GitHub Actions workflow builds all four installers (Bridge, Desktop installer, portable Desktop ZIP, Android APK), the Android build can sign with the existing release keystore, and every phase ships all apps plus source and checksums.

### Performance and correctness

- Large conversations stay responsive. Both clients rebuilt the whole transcript on every animation frame while OMP streamed, so each frame cost grew with the conversation (~1300 DOM nodes and ~380k characters per frame at a 100k-token context). The list is now reconciled: unchanged rows are kept and only the streaming row is rebuilt.
- The bridge no longer sends a full copy of the streaming message with every token. Snapshots are rate limited and get sparser as the answer grows (a 60k-character answer went from ~450 MB to ~23 MB of streamed JSON).
- Android delivers live frames from Bridge in batches instead of one `evaluateJavascript` call per token on the UI thread.
- Reading a transcript parses only the appended tail instead of the whole JSONL file, and the app-message mapping is memoised.
- The streamed-token newline scanners in Bridge and the desktop SSE client are linear again instead of quadratic.
- Token totals, timeline de-duplication keys and scroll anchors are cached instead of recomputed for every message on every frame.
- Turn-change tracking reuses file hashes by modification stamp and no longer snapshots the whole workspace after every tool call, which used to block the bridge and stall the live stream.
- Security: the terminal WebSocket upgrade now requires the pairing token, the protected-path guard actually matches Windows system folders, and the upload endpoint no longer crashes the bridge on its first chunk.
- Fixed duplicate `POST /api/projects/hide` / `move-session` handlers, which made hiding an auto-discovered project impossible.
- Fixed `git status --porcelain=v2` rename paths, a BOM in a transcript dropping the session record, and a notification de-duplication set that never shrank.
- Fixed an OMP child that outlived a timed-out start and then tore down the replacement runtime.
- A cancelled copy/move now stops instead of continuing and deleting the source.
- Android: Stop works during the first turn of a new conversation.
- Session routes are confined to the sessions folder instead of accepting any absolute path, so a crafted rename/move can no longer rewrite unrelated files.
- "Always allow" records a scoped approval entry instead of flipping the whole bridge into yolo mode.
- Terminal shells are reaped when they exit and killed on bridge shutdown; the WebSocket frame buffer is capped.
- The bridge drops streamed progress while a slow client is congested instead of buffering every token in memory.
- `git` output is capped at 8 MB; the transcript cache and model-catalogue/signature lookups are bounded and memoised.
- Desktop no longer opens two live streams per shared thread, compares session paths case-insensitively, refreshes shared history in linear time, and the Nettleser window blocks downloads.
- Android stops polling while backgrounded, backs off when the live stream drops, prompts for a new QR code on 401, and debounces draft writes (surfacing when they are too large to store).

## Bridge 2.9.62 / Desktop 0.8.28 / Android 0.2.28

- Stop now cancels the local PolyStrata turn, so the model lock is released instead of blocking the next switch.
- A local model that will not unload no longer blocks switching to a cloud model; a local switch still reports the reason.
- Model discovery keeps the local model visible while the engine is unloaded, and the launcher loads an idle server instead of waiting for a request that never comes.
- The remembered local model stays truthful when an unload cannot complete.
- The model server's 409 message is shown in the apps instead of a bare HTTP status.
- A switch back to a local model waits out the brief 409 that can follow a cancel instead of failing.
- PolyStrata compatibility fixes are version-controlled in `integration/polystrata` (upstream `d62dfac`), since the upstream repository is external.

## Bridge 2.9.61 / Desktop 0.8.27 / Android 0.2.28

- Allow a cloud chat and a local chat to run concurrently in the same project.
- Reject a switch to another local model while a local generation has the GPU.
- Keep the Android model picker visible alongside the reasoning control.
- Avoid touching unrelated model servers when switching models.

## Bridge 2.9.60 / Desktop 0.8.26 / Android 0.2.27

- Fixed Windows drive discovery in the Android folder picker.
- Android prompts for a fresh QR code when Bridge rejects a saved pairing.
- Renamed the imported chat group to Oh My Pi chats.

## Bridge 2.9.59 / Desktop 0.8.25 / Android 0.2.26

- Setup offers to download and verify a private Node.js runtime when Node.js 22 or newer is unavailable.
- The current Desktop and Android build sources are available in the repository alongside Bridge and the relay.

## OMP Desktop 0.8.25 / Android 0.2.26 / Bridge 2.9.58

- Keep the visible message or tool output in place while OMP streams, even if earlier content grows.
- Pause automatic scrolling while inspecting expanded reasoning or tool output.
- Jump to the latest message with the down arrow, or scroll to the bottom to resume following.
- This bundle includes Bridge 2.9.58 unchanged.

## OMP Desktop 0.8.24 / Android 0.2.25 / Bridge 2.9.58

- Added per-model reasoning controls beside the model picker in Desktop and Android.
- Kept the live session open during OMP's thinking-loop recovery and display reported retry attempts in the activity indicator.
- Added live generation speed and a breakdown of prompt processing, first-token latency, output, cache, and active context. The clients mark estimated values.
- Deduplicated Windows GPU adapters by LUID and merged NVIDIA temperature, dedicated memory, and utilization readings when the physical adapter can be matched.

## OMP Desktop 0.8.7 · Android 0.2.7 · Bridge 2.9.39

- Desktop moves Chat, Plan, and Build into a compact mode picker and keeps the composer full width.
- Android adds a version label, muted navy launcher icon, and distinct live work states.

## OMP Desktop 0.8.5 · Android 0.2.5 · Bridge 2.9.39

- Added optional Norwegian and English voice conversations with spoken interruption.
- Added Chat, Plan, Build, and Light Context controls for shared conversations in Desktop.
- Shared local model switching now releases the old model before loading the replacement.
- Added an animated Android work indicator.

## OMP Desktop 0.8.4 · Android 0.2.4 · Bridge 2.9.38

- Fixed Windows Device Control typing and key presses. The device self-test checks the Windows foreground window and validates an ADB screenshot.
- Moved copy and read-aloud controls below messages on Desktop and Android.
- The local Skills page accepts copied skills.sh installation commands without running them. It confirms valid sources, marks installed skills, and uses switches for activation.
- Added global skill activation, per-conversation overrides, and checks for skills loaded by OMP. Built-in plugin self-tests report measured duration.

## OMP Desktop 0.8.3 · Android 0.2.3 · Bridge 2.9.37

- Added a localhost Skills page with reviewed batch imports, project and global scopes, project overrides, update previews, rollback, lockfiles, reusable packs, and editable prompts with Try in OMP.
- Redesigned Desktop Plugins, added runnable checks for the bundled project plugins, and refined Android switches.
- Added a conversation token meter and detailed OMP-reported input, output, and cache usage to both clients.

## OMP Desktop 0.8.2 · Android 0.2.2 · Bridge 2.9.36

- Replaced copy and read-aloud text buttons with icons. Aligned Desktop Settings with the conversation toolbar and added consistent switches in both clients.
- Added project switches for Agent Memory, Project Status MD, Git Overview, and Device Control. Plugin and skill choices are shared between Windows and Android.
- Added a skills.sh catalog with preview, GitHub revision verification, and Markdown-only imports that start disabled.
- Added an ADB status panel, Windows Platform Tools installation, and verification that the PC reaches the Android device displaying the status.
- Device Control can list and open Android apps, capture screenshots, and send approved input.

## OMP Desktop 0.8.1 · Android 0.2.1 · Bridge 2.9.35

- Active conversations appear at the top of the sidebar on Windows and Android. Conversations waiting for your input appear first.
- Bridge shares activity status and returns completed conversations to the normal project list.
- Conversations in separate projects can run concurrently when they do not need to unload a model in use.

## OMP Desktop 0.8.0 · Android 0.2.0 · Bridge 2.9.34

- Windows and Android share registered project folders and update the same conversation thread.
- Both clients expose settings for OMP skills, MCP servers, and tools in shared threads.
- Installed plugins can be switched on and off. Device Control adds a skill and a tool for approved screenshots and input.

## OMP Desktop 0.7.2 · Android 0.1.7

- Added copy and read-aloud actions under text messages. Read-aloud uses a local system voice and can be stopped from the message.
- The task list shows completed and remaining OMP tasks below the conversation header and collapses when all tasks are done.

## OMP Desktop 0.7.1 · Android 0.1.6 · Bridge 2.9.33

- Added the Desktop version to the top bar.
- Desktop can read managed llama.cpp configuration with a Windows UTF-8 marker and checks whether the selected server needs a restart.
- Managed llama.cpp models such as Ornith are marked as local. Desktop checks port ownership before stopping a managed server.
- Resizing or opening the project panel updates the preview viewport.
- Ornith 1.5 128K was tested against a local llama.cpp server with 131,072 tokens per session. GPU and batch settings depend on the local configuration.

## OMP Desktop 0.7.0 · Android 0.1.6 · Bridge 2.9.33

- Added a project panel with preview, changes, tests, terminal, and files alongside the conversation.
- Local web projects can be previewed at mobile width. Selected elements can be added to a draft as context.
- Change cards open file diffs. The test panel shows terminal output and exit status.
- Test results can be shared in the same conversation and opened on Android with a QR code.

## OMP Desktop 0.6.1 · Android 0.1.5 · Bridge 2.9.32

- Added a Windows installer with startup at sign-in and port 7778 as the default for new installations.
- Added a separate Android app with a folder picker, shared conversations, archive, and trash.
- Conversation renaming works in both directions between Android and Desktop.
- Added live OMP tasks and per-turn change cards with diffs and undo where supported.
- New project folders created through Bridge use local Git tracking when Git is available.

[Older releases and notes](https://github.com/megaxenon83-server/ompbridge/releases)
