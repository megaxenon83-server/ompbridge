# Releasing

Every release ships **all** apps plus the source archive, even when only one of
them changed. One version, one obvious place to download everything.

## Version numbers

| Product | Where the version lives | Current |
| --- | --- | --- |
| Bridge | `windows/bridge/omp-bridge.mjs` (`const VERSION`) | 2.18.0 |
| Desktop | `desktop-native/app/build.gradle.kts` (`packageVersion`) and `Screens.kt` (`APP_VERSION`) | 0.14.0 |
| Android | `android-native/app/build.gradle.kts` (`versionCode` / `versionName`) | 1.3.0 (70) |

## Build (PowerShell, from the repo root)

```powershell
$jdk='C:\Prosjekter\Inkling\tools\jdk-17.0.20.101-hotspot'
$env:JAVA_HOME=$jdk; $env:PATH="$jdk\bin;$env:PATH"
$env:ANDROID_HOME='C:\Android'; $env:ANDROID_SDK_ROOT='C:\Android'

# 1. Regression suite — never publish without a green run
$node='C:\Users\<user>\AppData\Local\Nimay\OMPBridge\runtime\node.exe'
cd windows\bridge; & $node test\run-all.mjs --e2e; cd ..\..

# 2. Bridge installer
& 'C:\Prosjekter\Inkling\tools\InnoSetup6\ISCC.exe' windows\Setup.iss /DBridgeVersion=2.18.0 /Odist

# 3. Desktop app + installer + portable ZIP
cd desktop-native
& 'C:\Prosjekter\Inkling\tools\gradle-8.9\bin\gradle.bat' :app:createDistributable
cd ..\windows
& 'C:\Prosjekter\Inkling\tools\InnoSetup6\ISCC.exe' DesktopSetup.iss /DDesktopVersion=0.14.0 /Odist

# 4. Signed Android APK (same keystore as previous releases, or updates break)
$env:CHATOMP_KEYSTORE='C:\Prosjekter\Inkling\release\chatomp-development.jks'
$env:CHATOMP_KEYSTORE_PASSWORD='<password>'
$env:CHATOMP_KEY_ALIAS='chat-omp-dev'
$env:CHATOMP_KEY_PASSWORD='<password>'
cd ..\android-native
& 'C:\Prosjekter\Inkling\tools\gradle-8.9\bin\gradle.bat' :app:assembleRelease
```

## Assemble the release folder

Artifacts are collected in `C:\Prosjekter\Inkling\release\<version>\`:

| File | Source |
| --- | --- |
| `OMP-Bridge-Setup-<bridge>.exe` | `windows\dist` |
| `OMP-Desktop-Setup-<desktop>-win-x64.exe` | `windows\dist` |
| `OMP-Desktop-<desktop>-win-x64.zip` | ZIP of `desktop-native\app\build\compose\binaries\main\app\OMP Desktop` |
| `Chat-OMP-OMP-Native-<android>.apk` | `android-native\app\build\outputs\apk\release\app-release.apk` |
| `OMP-Suite-<version>-source.zip` | `git archive --format=zip HEAD` |
| `SHA256SUMS.txt` | `Get-FileHash -Algorithm SHA256` over the five files above |

Verify the APK before publishing:

```powershell
& "C:\Android\build-tools\<latest>\apksigner.bat" verify --print-certs <apk>
```

The certificate must be `CN=Chat OMP OMP Development` with SHA-256
`3c91e9be81796568cddce992ad86da3a52ffddddc587e8bd20f923ffadd0cf1f`, otherwise
existing users cannot update in place.

## Publish

1. `git tag omp-bridge-<version>` on the release commit and push it
   (`git push origin HEAD:main --tags`).
2. Create the GitHub release for that tag with the notes from
   `CHANGELOG.md`, upload the six files, and mark it as a normal release (not a
   draft, not a pre-release — the in-app update check reads
   `releases/latest`).
3. Update the download table in `README.md` to the new tag and versions.

`scripts/publish-release.mjs` does steps 2–3 through the GitHub API: it creates
the release, uploads the assets, rewrites `README.md`'s download table and
verifies that every asset downloads afterwards.
