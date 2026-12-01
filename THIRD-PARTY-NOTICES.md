# Tredjepartsnotiser

OMP Bridge, OMP Desktop og Chat OMP OMP inneholder eller bruker følgende tredjepartskomponenter.
Ved distribusjon skal denne filen følge med installasjonen.

## OMP Desktop

| Komponent | Lisens | Bruk |
|---|---|---|
| Kotlin / kotlinx.coroutines | Apache License 2.0 | Språk og korutiner |
| Compose Multiplatform (JetBrains) | Apache License 2.0 | Brukergrensesnitt |
| Skia (via Compose) | BSD 3-Clause | Grafikk |
| OpenJDK (Eclipse Temurin) | GPL v2 med Classpath Exception | Kjøretid, pakket med appen |
| ZXing | Apache License 2.0 | QR-koder |
| OkHttp / Okio | Apache License 2.0 | HTTP |

## Chat OMP OMP (Android)

| Komponent | Lisens | Bruk |
|---|---|---|
| AndroidX (Compose, Activity, Lifecycle) | Apache License 2.0 | UI og livssyklus |
| Kotlin / kotlinx.coroutines / kotlinx.serialization | Apache License 2.0 | Språk og data |
| ZXing | Apache License 2.0 | QR-skanning |

## OMP Bridge (Windows)

| Komponent | Lisens | Bruk |
|---|---|---|
| Node.js | MIT | Kjøretid, lastes ned fra nodejs.org med SHA-256-kontroll |
| Oh My Pi (OMP) | Se prosjektets lisens | Ikke bundlet; installeres av brukeren |

## Valgfrie integrasjoner

- **PolyStrata** er en valgfri, separat installasjon. OMP Bridge distribuerer ikke PolyStrata.
  Kompatibilitetspatchen kjøres bare etter uttrykkelig samtykke (parameter `/POLYSTRATA=<mappe>`
  eller «Ja» i installasjonsveiviseren).

## Merker

ChatGPT, Claude, Claude Code, DeepSeek og Qwen er varemerker for sine respektive eiere.
Temapalettene er målt fra produktenes egne grensesnitt for visuell gjenkjennelse; ingen kode er gjenbrukt.