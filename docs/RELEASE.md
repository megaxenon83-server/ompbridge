# Release-prosedyre (alle apper, hver gang)

**Regel:** hver gang noe er endret og verifisert, publiser en ny release med **alle** appene,
og oppdater denne PC-en etterpå. Ingen GitHub Actions — alt bygges lokalt.

**Token:** bruk miljøvariabelen `GH_TOKEN` i shell-kommandoen. Skriv den aldri til fil,
commit, logg eller chat-historikk.

## 0. Rekkefølge

1. Bump alle versjoner (tabellen under).
2. Bygg bridge-installer, Desktop (distributable + installer), Android APK.
3. Røyktest det som er endret (helst på emulator og Desktop).
4. Stage filer + `SHA256SUMS.txt`.
5. Publiser tag + release + alle seks assets.
6. Oppdater denne PC-en: bridge, Desktop, Android.
7. Verifiser: `/api/health` viser ny versjon, Desktop kjører, `adb` viser ny `versionName`.

## 1. Bump versjoner (alle steder)

| Fil | Felt |
|---|---|
| `android-native/app/build.gradle.kts` | `versionCode` (+1) og `versionName` |
| `windows/Setup.iss` | `#define BridgeVersion` |
| `windows/bridge/omp-bridge.mjs` | `const VERSION` |
| `windows/PolyStrata-Compat.ps1` | versjonsstrengen |
| `windows/DesktopSetup.iss` | `#define DesktopVersion` |
| `desktop-native/app/build.gradle.kts` | `packageVersion` |
| `clients/package.json` + `package-lock.json` | `"version"` |

## 2. Bygg

```powershell
$jdk='C:\Prosjekter\Inkling\tools\jdk-17.0.20.101-hotspot'
$env:JAVA_HOME=$jdk; $env:PATH="$jdk\bin;$env:PATH"
$env:CHATOMP_KEYSTORE='C:\Prosjekter\Inkling\release\chatomp-development.jks'
$env:CHATOMP_KEYSTORE_PASSWORD='android'; $env:CHATOMP_KEY_ALIAS='chat-omp-dev'; $env:CHATOMP_KEY_PASSWORD='android'

# Android
Push-Location 'C:\Prosjekter\ompbridge-git\android-native'
& 'C:\Prosjekter\Inkling\tools\gradle-8.9\bin\gradle.bat' :app:assembleRelease --no-daemon --console=plain
Pop-Location

# Desktop (lukk appen først, ellers låses filene)
Get-Process | Where-Object { $_.ProcessName -match 'OMP Desktop' } | Stop-Process -Force
Push-Location 'C:\Prosjekter\ompbridge-git\desktop-native'
& 'C:\Prosjekter\Inkling\tools\gradle-8.9\bin\gradle.bat' :app:createDistributable --no-daemon --console=plain
Pop-Location

# Installere
& 'C:\Prosjekter\Inkling\tools\InnoSetup6\ISCC.exe' 'C:\Prosjekter\ompbridge-git\windows\Setup.iss' '/DBridgeVersion=<bridge>'
& 'C:\Prosjekter\Inkling\tools\InnoSetup6\ISCC.exe' 'C:\Prosjekter\ompbridge-git\windows\DesktopSetup.iss' '/DDesktopVersion=<desktop>'
```

## 3. Stage filer

`C:\Prosjekter\Inkling\release\<bridge>\`:

- `OMP-Bridge-Setup-<bridge>.exe`
- `OMP-Desktop-Setup-<desktop>-win-x64.exe`
- `OMP-Desktop-<desktop>-win-x64.zip` (zip av `desktop-native/app/build/compose/binaries/main/app/OMP Desktop/`)
- `Chat-OMP-OMP-Native-<android>.apk`
- `OMP-Suite-<bridge>-source.zip` (`git archive`)
- `SHA256SUMS.txt` (alle filene over, lavere hash først)

## 4. Publiser

```python
import json, os, urllib.request, urllib.parse, urllib.error, http.client
REPO = "megaxenon83-server/ompbridge"
TOKEN = os.environ["GH_TOKEN"]
TAG = "omp-bridge-<bridge>"
COMMIT = "<full 40-char sha>"
# 1) opprett tag: POST /repos/{REPO}/git/refs {"ref":"refs/tags/"+TAG,"sha":COMMIT}
# 2) opprett release: POST /repos/{REPO}/releases {tag_name, target_commitish, name, body}
# 3) last opp hver fil: POST uploads.github.com/repos/{REPO}/releases/{id}/assets?name=…
```

Release-notatet skal kort si hva som er endret, hva som er verifisert, og hvilke
versjoner som følger.

## 5. Oppdater denne PC-en

```powershell
$inst='C:\Users\Megaxenon\AppData\Local\Nimay\OMPBridge\bridge'
Copy-Item 'C:\Prosjekter\ompbridge-git\windows\bridge\*.mjs','C:\Prosjekter\ompbridge-git\windows\bridge\*.cjs' $inst -Force
$conn = Get-NetTCPConnection -LocalPort 27778 -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
if($conn){ Stop-Process -Id $conn.OwningProcess -Force }
Start-ScheduledTask -TaskName 'OMP Bridge'

Start-Process 'C:\Prosjekter\ompbridge-git\windows\dist\OMP-Desktop-Setup-<desktop>-win-x64.exe' -ArgumentList '/VERYSILENT','/SUPPRESSMSGBOXES','/NORESTART' -Wait
Start-Process 'C:\Users\Megaxenon\AppData\Local\Programs\OMP Desktop\OMP Desktop.exe'

& 'C:\Android\platform-tools\adb.exe' install -r 'C:\Prosjekter\ompbridge-git\android-native\app\build\outputs\apk\release\app-release.apk'
```

## 6. Verifiser

- `GET /api/health` → ny bridge-versjon
- Desktop kjører og viser ny versjon i Innstillinger
- `adb shell dumpsys package net.nimay.chatompomp | Select-String versionName` → ny Android-versjon
- Røyk test de endrede skjermene før du sier deg ferdig