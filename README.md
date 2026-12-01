# OMP Desktop and Chat OMP OMP

> **Status:** Windows 10/11 x64 og Android 8+ er testet. macOS og Linux er ikke støttet ennå.
> AMD/Intel-GPU-er fungerer, men er mindre testet enn NVIDIA.
![OMP Desktop and Chat OMP OMP connected across Windows and Android](docs/assets/omp-banner.png)

Use Oh My Pi on Windows and continue the same project conversation on Android. OMP Bridge connects both clients to the projects and model configuration on your PC.

[Project website](https://megaxenon83-server.github.io/ompbridge/) · [Latest release](https://github.com/megaxenon83-server/ompbridge/releases/latest) · [FAQ](docs/FAQ.md)

## Downloads

| Component | What it does |
| --- | --- |
| [OMP Bridge 2.18.1 for Windows](https://github.com/megaxenon83-server/ompbridge/releases/download/omp-bridge-2.18.1/OMP-Bridge-Setup-2.18.1.exe) | Connects Windows and Android. Starts automatically when you sign in to Windows. Can install Oh My Pi (OMP) for you. |
| [OMP Desktop 0.15.0 Windows installer](https://github.com/megaxenon83-server/ompbridge/releases/download/omp-bridge-2.18.1/OMP-Desktop-Setup-0.15.0-win-x64.exe) | Installs and upgrades the desktop app. Optional desktop shortcut and sign-in launch. |
| [OMP Desktop 0.15.0 for Windows x64](https://github.com/megaxenon83-server/ompbridge/releases/download/omp-bridge-2.18.1/OMP-Desktop-0.15.0-win-x64.zip) | Portable ZIP. Run OMP in project workspaces, preview changes, and pair Android with a one-time QR code. |
| [Chat OMP OMP 1.4.0 for Android](https://github.com/megaxenon83-server/ompbridge/releases/download/omp-bridge-2.18.1/Chat-OMP-OMP-Native-1.4.0.apk) | Continue conversations, review edits, and manage project folders from your phone. |
| [SHA256SUMS.txt](https://github.com/megaxenon83-server/ompbridge/releases/download/omp-bridge-2.18.1/SHA256SUMS.txt) | Checksums for every file above. |
| [All releases](https://github.com/megaxenon83-server/ompbridge/releases/latest) | Previous versions and the source archive. |

Bridge and the Windows installers are in [windows](windows), OMP Desktop in [desktop-native](desktop-native), Chat OMP OMP for Android in [android-native](android-native), and the Docker relay in [chatompompwol](chatompompwol). See the [build instructions](docs/BUILDING.md) and the [release procedure](RELEASE.md).

## PolyStrata

The local-model fixes that belong in [PolyStrata](https://github.com/simplexai-labs/PolyStrata) are version-controlled in [integration/polystrata](integration/polystrata) and attached to the release. PolyStrata is an external MIT-licensed project, so the patch is based on upstream commit `d62dfacbe185dfbb447e79c5fb1091ae189afc64` instead of a modified upstream branch.

The Bridge installer runs the compatibility check before it copies files. It finds PolyStrata through `/POLYSTRATA=<folder>`, `POLYSTRATA_HOME`, the running server process, or a standard install folder. If PolyStrata is found and the patch cannot be applied and verified, or the running server does not advertise `/v1/cancel`, the installation stops with the reason and the log path instead of installing against an unpatched local server. If PolyStrata is installed after the Bridge, run `PolyStrata-Compat.ps1` from the Bridge folder, or re-run this installer; an OMP Suite upgrade also applies it.

## Get started

1. Run the Bridge installer on Windows. It downloads Node.js 22 itself when the machine has none, and it can download and install [Oh My Pi](https://github.com/can1357/oh-my-pi) as part of the setup. Install Git to use Git tracking and review.
2. The Bridge listens on port **27778** (HTTP) and **27779** (HTTPS). New installs and upgrades preserve the pairing credential and the existing configuration, so paired phones keep working. If Oh My Pi is missing later, both apps offer an **Install OMP** button.
3. Extract OMP Desktop and open **Innstillinger → Tilkobling → Vis QR-kode** (Settings → Connection → Show QR code). Choose the PC address that your phone can reach.
4. Install the APK, open Chat OMP OMP, and scan the code from the same trusted network or VPN.

## Conversation and resource monitoring

The token meter shows estimated active context separately from the historical usage reported to OMP. Activity and model transitions appear at the end of the conversation. Settings includes a live host resource panel. Missing hardware readings are marked unavailable.

## Android display

The Android interface fits the device width and uses the screen area available above the keyboard. Long model names shorten to an ellipsis in the composer and remain readable in the model picker. Code blocks can scroll independently.

## Automatic startup

In OMP Desktop, open **Settings → General** to enable automatic launch when you sign in to Windows. Android connects directly to Bridge, so Desktop can remain closed.

## Wake-on-LAN

The Wake-on-LAN button beside Settings in the Android sidebar opens controls to wake or shut down a paired PC. The encrypted QR pairing supplies the PC's MAC address and relay configuration. Install the [chatompompwol relay](chatompompwol/README.md) on a Linux host that remains online on the same LAN.

In Desktop, open **Settings → Wake-on-LAN**, select the relay and show the QR code. Android imports the settings when you scan it. Several wired PCs on the same LAN can share one relay, and each automatic enrollment gets its own MAC-bound access.

Shutdown and wake were confirmed from Android on a physical Windows PC. After sending the magic packet, the Android app waits for Bridge to answer and reports whether the connection returned. OMP runtime readiness is a separate check and is not displayed.

## What changed in 0.8.9

- Android saves multiple PCs. Use the PC picker to switch between them or rename a connection. Each PC has its own project list, chats, and drafts.
- Bridge 2.9.42 standardizes new installs and upgrades on port 27778. Upgrades keep the pairing credential.

## What changed in 0.8.8

- Android now offers Chat, Plan, Build, and Light Context for shared conversations.
- Bridge avoids a separate Ollama warm-up request and reports local model preparation. Windows setup distinguishes port conflicts from active tasks.
- Desktop refreshes local Bridge credentials after a connection failure and offers an installer and a Windows sign-in setting.

## What changed in 0.8.7

- Desktop uses a compact mode picker on the right of the composer and keeps the message field full width. Stop takes the place of Send while OMP runs.
- Android shows its installed version in Settings, has a muted navy launcher icon, and updates its animated activity indicator from live OMP events.

## What changed in 0.8.5

- Added optional local voice conversations in Norwegian and English. Both clients use the speech pack on the Windows host.
- Speak during playback to interrupt a reply and submit a follow-up.
- Desktop adds Chat, Plan, and Build modes for shared conversations and a Light Context switch.
- Bridge frees a supported local chat model before loading its replacement. Android shows an animated progress indicator while OMP works.
- Automated interruption, local speech processing, and Android emulator microphone checks passed. Full microphone conversations on physical devices are pending.

## What changed in 0.8.4

- Fixed Windows Device Control keyboard input. Verified typing and clicking in a dedicated Windows test window, and opening and navigating Android Settings through ADB in an emulator.
- Moved copy and read-aloud icons below the message in both clients.
- The Skills page accepts copied skills.sh install commands, confirms valid sources, and marks installed entries. Activation uses switches.
- Skills discovered by OMP have global and conversation-level controls. The skill test checks whether OMP registered the skill in that conversation. Built-in plugin tests report what they checked and how long it took.

## Work across both devices

- Follow active conversations, continue the same thread, and share registered project folders. Create a Windows project folder from Android with the graphical folder picker.
- Review changes with per-file added and removed line counts, diffs, and undo. Preview a local web project and share test results with Android.
- Copy or read messages aloud using the icons below each message. Follow OMP's live task list during a turn.
- Manage OMP skills, tools, and MCP servers. Enable **Agent Memory**, **Project Status MD**, **Git Overview**, and **Device Control** per shared project.
- Open **Explore skills** from Desktop Settings to preview and batch-install Markdown from pinned GitHub revisions. Paste a skills.sh link or its copied install command, preview the source, and see which skills are already installed. Choose project or global scope, review updates, roll back, and save reusable packs or a project lockfile.
- Check ADB and confirm whether Windows can reach the phone displaying the status. Device Control can open apps, capture a screen, and send input with approval for each action.

[Installation](docs/INSTALL.md) · [Project panel](docs/PROJECT-PANEL.md) · [FAQ](docs/FAQ.md) · [Security](SECURITY.md) · [Build the installer](docs/BUILDING.md)

## Tested hardware and software

| Configuration | Status |
| --- | --- |
| Windows 11 x64, NVIDIA GeForce RTX 4080 | **Tested** (Bridge, Desktop and Android; Inkling 2 Mini via PolyStrata and Ollama gpt-oss:20b / qwen2.5:3b / qwen3.5) |
| Oh My Pi 19.2.1 on Windows x64 | **Tested** (RPC mode, sessions, aborts, reconnects) |
| Ollama (local) | **Tested** |
| AMD GPU | Vendor detection and engine recommendation unit-tested; **not physically verified** |
| Intel GPU | Vendor detection and engine recommendation unit-tested; **not physically verified** |
| CPU only | Engine recommendation unit-tested; **not physically verified** |
| Windows ARM64 | Not tested |
| Clean Windows install with UAC/firewall/uninstall | First run, start/stop and packaging are automated; the full installer run on a fresh machine is still outstanding |

## HTTP and TLS

- **HTTP stays available**: port 27778 works exactly as before, and existing pairings continue to use it. Nothing has to be re-paired to upgrade.
- **HTTPS is optional and on by default**: the Bridge creates a self-signed certificate on first start and listens on port 27779. Its SHA-256 fingerprint travels in the pairing payload, and both apps accept only that certificate (certificate pinning). Turn it off with `"tls": false` in `bridge/config.json`; HTTP keeps working either way.
- If a firewall blocks 27779, pair with the plain `omp2://…:27778?token=…` link that `/api/pairing` also returns.

Use Bridge on a trusted private network or VPN. Keep the Bridge ports off the public internet.

## Krav

- Windows 10 eller 11, x64 (ARM64 er ikke testet for Desktop)
- Node.js 22 eller nyere – installasjonsprogrammet laster ned og verifiserer Node automatisk hvis det mangler
- [Oh My Pi (OMP)](https://github.com/can1357/oh-my-pi) – **appen kan installere det for deg**:
  bridgen har en guidet installasjon som laster ned den offisielle Windows-binæren, verifiserer
  SHA256 og legger den i `<installasjon>\omp`. Knappen «Installer OMP» vises i Android og Desktop
  når bridgen rapporterer at OMP mangler, og installasjonsprogrammet har oppgaven «Last ned og
  installer Oh My Pi (OMP)». Har du OMP fra før, brukes den: bridgen ser etter `OMP_BIN`,
  `omp-bin.txt`, `<installasjon>\omp`, PATH, npm/bun og `%LOCALAPPDATA%\omp`.
- Android 8.0 (API 26) eller nyere for Chat OMP OMP

## Førstegangsoppsett

1. Installer **OMP Bridge** (Windows). Installasjonsprogrammet oppretter `config.json` med en
   tilfeldig token, velger port 27778 (HTTPS på 27779), og kan legge inn brannmurregel for begge
   portene på private nettverk. Mangler OMP, kryss av for oppgaven som installerer det.
2. Installer **OMP Desktop**. Den kobler seg til bridge på `127.0.0.1:27778` automatisk.
3. Åpne **Innstillinger → Koble til Android (QR)** i Desktop, og skann koden med Chat OMP OMP.
   QR-koden viser LAN-adressen først og Tailscale-adresse som alternativ, og inneholder
   sertifikatets fingeravtrykk slik at forbindelsen blir kryptert og pinnet.
4. Modeller: bruk Ollama (anbefalt på NVIDIA/AMD), llama.cpp (CPU/Vulkan) eller en skybasert
   leverandør med din egen API-nøkkel.

## Maskinvare

| Maskinvare | Anbefalt motor | Merknad |
|---|---|---|
| NVIDIA | Ollama (CUDA), PolyStrata for Inkling | Raskest; VRAM-overvåking støttet |
| AMD | Ollama (ROCm der støttet), llama.cpp Vulkan | Mindre testet |
| Intel GPU | llama.cpp Vulkan | CPU fungerer som reserve |
| Ingen GPU | llama.cpp CPU | Tregt, men fungerer |

Bridge eksponerer `GET /api/machine/hardware` med CPU, RAM, GPU-er og anbefalt motor.

## Feilsøking

- **«OMP mangler»**: trykk «Installer OMP» i appen, eller kjør
  `node bridge/omp-bridge.mjs --install-omp` på PC-en. Du kan også peke `OMP_BIN` til `omp.exe`.
- **Telefonen får ikke kontakt**: sjekk at Windows-brannmuren tillater TCP 27778 og 27779 på
  private nettverk. Installasjonsprogrammet kan legge inn regelen; ellers legg den til manuelt.
- **«Sertifikatet stemmer ikke med fingeravtrykket fra paringen»**: bridgens sertifikat er byttet
  (f.eks. etter at `bridge\tls\` ble slettet). Skann QR-koden på nytt.
- **Porten er opptatt**: bridgen bruker 27778 som standard og kan endres i `bridge/config.json`.
- **Ingen GPU funnet**: bridgen faller tilbake til CPU; forvent lavere hastighet.

## Sikkerhet

- Bridgen krever bearer-token på alle API-kall, og avviser som standard adresser utenfor private
  nettverk (10/8, 172.16/12, 192.168/16, Tailscale 100.64/10, lokal IPv6). `allowPublic=true`
  må settes bevisst for å svare offentlige adresser.
- **Trafikken er kryptert.** Bridgen lager sitt eget selvsignerte sertifikat ved første start
  (ingen OpenSSL, ingen administrator), lytter på HTTPS på `port + 1` (27779) og sender
  sertifikatets SHA-256-fingeravtrykk i paringen. Android og Desktop godtar **bare** det
  sertifikatet (certificate pinning), så en maskin i midten kan ikke utgi seg for PC-en selv om
  sertifikatet ikke er utstedt av en CA. Vanlig HTTP på 27778 beholdes for den lokale maskinen og
  for paringer som ble gjort før TLS fantes; nye paringer bruker HTTPS.
- Sertifikatet ligger i `bridge\tls\` (nøkkelen er begrenset til din bruker). Sletter du mappa,
  lages et nytt sertifikat ved neste start, og parede telefoner må pares på nytt.
- `allowBash`, godkjenningsmodus og prosjektrot settes i `bridge/config.json`.
