#!/usr/bin/env node
/**
 * "First run on a clean machine" test.
 *
 * A stranger's PC has no bridge config, no pairing token, no TLS material and
 * possibly no OMP. This test unpacks the *real installer artifact* (innoextract)
 * and starts the bridge from that tree with an empty profile, then checks that
 * everything a first run needs appears by itself:
 *
 *   - a config with a fresh 32-byte token and a free port,
 *   - a TLS certificate, published fingerprint and a working HTTPS endpoint,
 *   - a QR/pairing payload a phone can use,
 *   - every module the bridge imports is actually inside the package,
 *   - no dependency on OMP being installed.
 *
 * It also verifies that the packaged file list covers every local import, which
 * is what broke the 2.18.0 test build (loop-guard.cjs and provider-catalog.cjs
 * were missing from Setup.iss).
 *
 *   node test/first-run.test.mjs [--installer <path>]
 */
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import https from "node:https";
import crypto from "node:crypto";
import { spawn, spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const BRIDGE_SRC = path.dirname(HERE);
const REPO = path.resolve(BRIDGE_SRC, "..", "..");
const INNOEXTRACT = process.env.INNOEXTRACT ||
  "C:\\Prosjekter\\Inkling\\tools\\innoextract\\innoextract.exe";

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
let failures = 0;
const results = [];
function check(name, condition, detail = "") {
  results.push({ name, ok: !!condition });
  if (!condition) failures += 1;
  console.log(`${condition ? "  ok  " : "  FAIL"} ${name}${condition || !detail ? "" : ` — ${detail}`}`);
}
const section = (title) => console.log(`\n${title}`);
function skip(name, why) {
  results.push({ name, ok: true, skipped: true });
  console.log(`  skip ${name} — ${why}`);
}

function findInstaller() {
  const explicit = process.argv.indexOf("--installer");
  if (explicit >= 0 && process.argv[explicit + 1]) return process.argv[explicit + 1];
  const dist = path.join(REPO, "windows", "dist");
  if (!fs.existsSync(dist)) return "";
  const candidates = fs.readdirSync(dist)
    .filter((name) => /^OMP-Bridge-Setup-.*\.exe$/i.test(name))
    .map((name) => path.join(dist, name))
    .sort((a, b) => fs.statSync(b).mtimeMs - fs.statSync(a).mtimeMs);
  return candidates[0] || "";
}

/** Local modules the bridge imports; each one must exist in the package. */
function localImports(entryFile) {
  const source = fs.readFileSync(entryFile, "utf8");
  const found = new Set();
  for (const match of source.matchAll(/^import\s+\w+\s+from\s+"(\.\/[^"]+)";$/gm)) {
    found.add(match[1].replace("./", ""));
  }
  for (const match of source.matchAll(/require\("(\.\/[^"]+)"\)/g)) {
    found.add(match[1].replace("./", ""));
  }
  return [...found];
}

async function startInstalledBridge(installDir, { token, port, env }) {
  const bridgeDir = path.join(installDir, "bridge");
  const child = spawn(process.execPath, [path.join(bridgeDir, "omp-bridge.mjs")], {
    cwd: bridgeDir, windowsHide: true, stdio: ["ignore", "pipe", "pipe"],
    env: {
      ...process.env,
      ...(env || {}),
      OMPCHAT_BRIDGE_PORT: String(port),
      OMPCHAT_BRIDGE_HOST: "127.0.0.1",
      OMPCHAT_BRIDGE_TOKEN: token,
      OMPCHAT_BRIDGE_QUIET: "1",
    },
  });
  const log = [];
  child.stdout.setEncoding("utf8");
  child.stderr.setEncoding("utf8");
  for (const stream of [child.stdout, child.stderr]) {
    stream.on("data", (chunk) => { log.push(String(chunk)); });
  }
  return { child, log };
}

async function waitHealth(port, token, timeoutMs = 30000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    try {
      const response = await fetch(`http://127.0.0.1:${port}/api/health`, {
        headers: { authorization: `Bearer ${token}` }, signal: AbortSignal.timeout(900),
      });
      if (response.ok) return await response.json();
    } catch { /* not up yet */ }
    await sleep(250);
  }
  return null;
}

function secureHealth(port, token) {
  return new Promise((resolve, reject) => {
    const request = https.get({ host: "127.0.0.1", port, path: "/api/health", headers: { authorization: `Bearer ${token}` }, rejectUnauthorized: false },
      (response) => {
        const certificate = response.socket?.getPeerCertificate?.() ?? request.socket?.getPeerCertificate?.();
        let body = "";
        response.on("data", (chunk) => { body += chunk; });
        response.on("end", () => resolve({ status: response.statusCode, body, certificate }));
      });
    request.on("error", reject);
  });
}

const installer = findInstaller();
if (!installer) {
  console.log("Fant ingen OMP-Bridge-Setup-*.exe i windows/dist. Bygg installasjonsprogrammet først.");
  process.exit(2);
}
console.log(`Førstegangs-test — installasjonsprogram: ${path.basename(installer)}`);

// ---------------------------------------------------------------------------
section("1. Pakken inneholder alt bridgen importerer");
// ---------------------------------------------------------------------------
const tempRoot = fs.mkdtempSync(path.join(os.tmpdir(), "ompbridge-firstrun-"));
const imports = localImports(path.join(BRIDGE_SRC, "omp-bridge.mjs"));
let extracted = null;
if (fs.existsSync(INNOEXTRACT)) {
  const result = spawnSync(INNOEXTRACT, ["--gog", "--output-dir", tempRoot, "--extract", installer], { encoding: "utf8" });
  const candidate = path.join(tempRoot, "app");
  if (result.status === 0 && fs.existsSync(candidate)) extracted = candidate;
  if (!extracted) console.log(`innoextract feilet: ${(result.stderr || result.stdout || "").slice(0, 400)}`);
} else {
  console.log("innoextract mangler – hopper over utpakking av installasjonsprogrammet.");
}

if (extracted) {
  const missing = imports.filter((name) => !fs.existsSync(path.join(extracted, "bridge", name)));
  check(`alle ${imports.length} lokale moduler er pakket`, missing.length === 0, missing.join(", "));
  check("Bridge.ps1 er med", fs.existsSync(path.join(extracted, "Bridge.ps1")));
  check("TLS-modulen er med", fs.existsSync(path.join(extracted, "bridge", "tls.cjs")));
  check("løkkevakten er med", fs.existsSync(path.join(extracted, "bridge", "loop-guard.cjs")));
  check("leverandørkatalogen er med", fs.existsSync(path.join(extracted, "bridge", "provider-catalog.cjs")));
  check("testene er ikke med i pakken", !fs.existsSync(path.join(extracted, "bridge", "test")));
  check("ingen config.json med token er pakket", !fs.existsSync(path.join(extracted, "bridge", "config.json")));
  check("ingen privat TLS-nøkkel er pakket", !fs.existsSync(path.join(extracted, "bridge", "tls", "key.pem")));
}

// The installer downloads node.exe itself; use the runtime this machine already
// has so the extracted tree can be started the same way a fresh install would.
const nodeExe = path.join(process.env.LOCALAPPDATA || "", "Nimay", "OMPBridge", "runtime", "node.exe");
if (!fs.existsSync(nodeExe)) {
  console.log(`Fant ikke bundlet Node på ${nodeExe}.`);
  process.exit(2);
}

// ---------------------------------------------------------------------------
section("2. Første oppstart på en ren maskin (ingen config, ingen OMP)");
// ---------------------------------------------------------------------------
let installTree = extracted;
if (!installTree) {
  // No innoextract: build the same tree from the [Files] rules in Setup.iss.
  installTree = path.join(tempRoot, "app");
  fs.mkdirSync(path.join(installTree, "bridge", "skills", "device-control"), { recursive: true });
  for (const name of fs.readdirSync(BRIDGE_SRC)) {
    if (!/\.(mjs|cjs|yml|ps1)$/.test(name)) continue;
    fs.copyFileSync(path.join(BRIDGE_SRC, name), path.join(installTree, "bridge", name));
  }
  for (const script of ["Bridge.ps1", "PolyStrata-Compat.ps1"]) {
    fs.copyFileSync(path.join(REPO, "windows", script), path.join(installTree, script));
  }
  check("alle lokale moduler kopieres", imports.every((name) => fs.existsSync(path.join(installTree, "bridge", name))));
}
fs.mkdirSync(path.join(installTree, "runtime"), { recursive: true });
fs.copyFileSync(nodeExe, path.join(installTree, "runtime", "node.exe"));

const profile = path.join(tempRoot, "profile");
fs.mkdirSync(path.join(profile, "AppData", "Local"), { recursive: true });
const cleanEnv = {
  USERPROFILE: profile,
  LOCALAPPDATA: path.join(profile, "AppData", "Local"),
  APPDATA: path.join(profile, "AppData", "Roaming"),
  HOME: profile,
  // No OMP anywhere on this machine as far as the bridge can see.
  OMP_BIN: path.join(profile, "finnes-ikke", "omp.exe"),
  PATH: [path.dirname(nodeExe), process.env.SystemRoot ? path.join(process.env.SystemRoot, "System32") : ""]
    .filter(Boolean).join(path.delimiter),
};
const port = 33000 + Math.floor(Math.random() * 600);
const env = { ...process.env, ...cleanEnv };
// powershell.exe lives in a subfolder of System32, which the clean PATH does not
// include; call it by absolute path so the bridge itself still gets a PATH
// without any omp.exe on it.
const powershell = [path.join(process.env.SystemRoot || "C:\\Windows", "System32", "WindowsPowerShell", "v1.0", "powershell.exe"),
  "powershell"].find((candidate) => !/[\\/]/.test(candidate) || fs.existsSync(candidate));
const start = spawnSync(powershell, [
  "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
  "-File", path.join(installTree, "Bridge.ps1"),
  "-Action", "Start", "-InstallDir", installTree, "-Port", String(port),
], { encoding: "utf8", env, timeout: 120000 });
const configFile = path.join(installTree, "bridge", "config.json");
const config = fs.existsSync(configFile) ? JSON.parse(fs.readFileSync(configFile, "utf8")) : null;
const token = config?.token || "";
let health = null;
try {
  check("Bridge.ps1 Start lager config og starter bridgen", start.status === 0, (start.stderr || start.stdout || "").slice(0, 300));
  check("valgt port havner i config", Number(config?.port) === port, String(config?.port));
  check("token genereres av launcher-en (32 byte hex)", /^[0-9a-f]{64}$/i.test(token), String(token).slice(0, 12));
  health = await waitHealth(port, token);
  check("bridgen starter uten config på forhånd", !!health, ((start.stderr || "") + (start.stdout || "")).slice(-300));
  check("OMP rapporteres som manglende (ikke krasj)", health?.omp?.available === false);
  check("guidet OMP-installasjon tilbys", health?.omp?.install?.supported === true);
  check("config.json lages selv", fs.existsSync(configFile));
  const pidFile = path.join(installTree, "bridge", "bridge.pid");
  check("bridge.pid skrives", fs.existsSync(pidFile));

  const pairing = await (await fetch(`http://127.0.0.1:${port}/api/pairing`, { headers: { authorization: `Bearer ${token}` } })).json();
  check("paringen gir en QR-nytt", /^omp2:\/\/[^:]+:\d+\?token=/.test(pairing.payload || ""), String(pairing.payload).slice(0, 40));
  check("TLS slås på automatisk", pairing.tls === true);
  check("fingeravtrykk publiseres", /^([0-9A-F]{2}:){31}[0-9A-F]{2}$/.test(pairing.fingerprint || ""), String(pairing.fingerprint));
  check("sikker paringsnytt har med fingeravtrykket",
    /&fp=[0-9a-f]{64}$/.test(pairing.securePayload || ""), String(pairing.securePayload).replace(/token=[^&]+/, "token=<skjult>"));
  check("sertifikatet lages i installasjonsmappen", fs.existsSync(path.join(installTree, "bridge", "tls", "cert.pem")));
  const secure = await secureHealth(pairing.httpsPort, token);
  check("HTTPS svarer på første kjøring", secure.status === 200, String(secure.status));
  const served = crypto.createHash("sha256").update(secure.certificate.raw).digest("hex").toUpperCase().replace(/(.{2})(?!$)/g, "$1:");
  check("HTTPS-sertifikatet stemmer med QR-fingeravtrykket", served === pairing.fingerprint);

  const sessions = await (await fetch(`http://127.0.0.1:${port}/api/sessions`, { headers: { authorization: `Bearer ${token}` } })).json();
  check("tom samtaleliste på en ny maskin", Array.isArray(sessions.sessions) && sessions.sessions.length === 0);
  const settings = await (await fetch(`http://127.0.0.1:${port}/api/settings`, { headers: { authorization: `Bearer ${token}` } })).json();
  check("innstillinger har fornuftige standardverdier",
    Number(settings.values?.port) === port && typeof settings.values?.ollamaUrl === "string", JSON.stringify(settings.values));
} finally {
  // Stop through the launcher as well: this is the uninstall/upgrade path.
  const stop = spawnSync(powershell, [
    "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass",
    "-File", path.join(installTree, "Bridge.ps1"),
    "-Action", "Stop", "-InstallDir", installTree,
  ], { encoding: "utf8", env, timeout: 60000 });
  check("Bridge.ps1 Stop stopper bridgen", stop.status === 0, (stop.stderr || stop.stdout || "").slice(0, 300));
  try {
    const after = await fetch(`http://127.0.0.1:${port}/api/health`, { signal: AbortSignal.timeout(1500) });
    check("bridgen svarer ikke etter Stop", !after.ok, String(after.status));
  } catch {
    check("bridgen svarer ikke etter Stop", true);
  }
}
await sleep(300);
if (failures === 0) fs.rmSync(tempRoot, { recursive: true, force: true });

console.log(`\n${failures === 0 ? "ALLE FØRSTEGANGS-TESTER BESTÅTT" : `${failures} TEST(ER) FEILET`} ` +
  `(${results.filter((row) => row.ok).length}/${results.length})`);
if (failures) console.log(`Artefakter beholdt i ${tempRoot}`);
process.exit(failures === 0 ? 0 : 1);
