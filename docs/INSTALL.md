# Install OMP Bridge, OMP Desktop and Chat OMP OMP

This guide covers a first install on Windows and Android. Existing installations
upgrade in place and keep their configuration, conversations, projects and
pairings.

## 1. Windows: OMP Bridge

Download **OMP-Bridge-Setup-2.18.0.exe** from the
[release page](https://github.com/megaxenon83-server/ompbridge/releases/tag/omp-bridge-2.18.0)
and run it.

- It installs for the current user in `%LOCALAPPDATA%\Nimay\OMPBridge` and needs
  no administrator rights.
- Node.js 22 is downloaded and verified automatically when the machine has none.
- **Oh My Pi (OMP)** is the agent the app talks to. The setup offers a task that
  downloads and installs it (about 280 MB). You can also do it later from either
  app with the **Installer OMP** button, or by running
  `node bridge\omp-bridge.mjs --install-omp`.
- The setup can add firewall rules for ports **27778** (HTTP) and **27779**
  (HTTPS) on private networks. Without those rules the phone cannot reach the PC.
- The Bridge starts immediately and, by default, at every Windows sign-in. **Start
  OMP Bridge** in the Start menu starts it manually.

Check that it runs: open `http://127.0.0.1:27778/api/ping` in a browser on the PC.
A JSON answer means the Bridge is up (the other endpoints require the token from
`bridge\config.json`).

## 2. Windows: OMP Desktop

Download **OMP-Desktop-Setup-0.14.0-win-x64.exe** and run it, or unpack
**OMP-Desktop-0.14.0-win-x64.zip** and start `OMP Desktop.exe` without installing.

Open **Innstillinger → Koble til Android (QR)** (Settings → Connect Android
(QR)) and show the QR code. The code contains the LAN address, the pairing token
and the certificate fingerprint.

## 3. Android: Chat OMP OMP

Download **Chat-OMP-OMP-Native-1.3.0.apk** (Android 8.0 or newer) and open it.
Android may ask you to allow installing from the app that opened the file.

Open Chat OMP OMP, choose **Skann QR-kode** (Scan QR code), and scan the code
from Desktop. The pairing code expires after two minutes.

Already installed? Just install the new APK over the old one — Android keeps the
app data, so conversations, drafts, paired PCs and routine settings survive.

## 4. Models

Open **Innstillinger → Modeller** (Settings → Models) in either app:

- **Ollama** for NVIDIA and (where supported) AMD GPUs. Recommended default.
- **llama.cpp / Vulkan** for Intel GPUs and CPU-only machines.
- **PolyStrata** for Inkling models.
- Any OpenAI-compatible provider with your own API key.

`GET /api/machine/hardware` reports what the Bridge found and which engine it
recommends, so a machine with no GPU is told to use the CPU engine instead of
failing later.

## Upgrade

Both installers upgrade in place: stop OMP Desktop before running its installer
(a running app makes the silent installer abort), and let active work finish
before upgrading the Bridge. The configuration in `bridge\config.json`, the TLS
material in `bridge\tls\`, conversations in `%USERPROFILE%\.omp\agent\sessions`
and the app settings in `%LOCALAPPDATA%\OMPDesktop\settings.json` are kept.

## Uninstall

Uninstall **OMP Bridge for Chat OMP OMP** from Windows Settings. This stops the
Bridge and removes the program files and the startup shortcut, while keeping
`config.json`, the TLS material and your OMP conversations and projects.

Uninstall **OMP Desktop** the same way; its settings file is kept.

## Troubleshooting

- **The phone cannot reach the PC** – allow TCP 27778 and 27779 on the private
  network, confirm that the PC is awake, and check that both devices are on the
  same LAN or Tailscale network.
- **"Sertifikatet stemmer ikke med fingeravtrykket fra paringen"** – the Bridge
  certificate changed (for example after `bridge\tls\` was deleted). Scan the QR
  code again, or pair with the plain `omp2://…:27778?token=…` link.
- **Port 27778 is taken** – change `port` in `bridge\config.json` (HTTPS moves to
  `port + 1`) and re-pair. `Bridge.ps1 -Action Start -Port <port>` creates a
  fresh configuration on a free port.
- **OMP is missing** – press **Installer OMP** in either app, or run
  `node bridge\omp-bridge.mjs --install-omp` on the PC.
- **Startup failures** – read `bridge\bridge.log` and
  `bridge\bridge.stderr.log` in the installation directory.
