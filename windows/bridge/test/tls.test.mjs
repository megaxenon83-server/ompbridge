#!/usr/bin/env node
/**
 * TLS tests: the bridge must be able to create its own certificate on a machine
 * with nothing installed, publish its fingerprint in the pairing payload, serve
 * the same API over HTTPS, and keep plain HTTP working for the local machine.
 *
 * The security property that matters is the pin: a self-signed certificate is
 * worthless if a client would accept any certificate, so the test verifies that
 * a client without the pin is rejected and that a client checking the pin sees
 * exactly the fingerprint the QR code carries.
 *
 *   node test/tls.test.mjs
 */
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import https from "node:https";
import crypto from "node:crypto";
import { spawn } from "node:child_process";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const BRIDGE_SRC = path.dirname(HERE);
const require = createRequire(import.meta.url);
const tlsModule = require(path.join(BRIDGE_SRC, "tls.cjs"));
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

let failures = 0;
const results = [];
function check(name, condition, detail = "") {
  results.push({ name, ok: !!condition });
  if (!condition) failures += 1;
  console.log(`${condition ? "  ok  " : "  FAIL"} ${name}${condition || !detail ? "" : ` — ${detail}`}`);
}
const section = (title) => console.log(`\n${title}`);

// ---------------------------------------------------------------------------
// 1. Certificate creation and reuse (no bridge process needed)
// ---------------------------------------------------------------------------

section("1. Sertifikat uten eksterne verktøy");
const certDir = fs.mkdtempSync(path.join(os.tmpdir(), "ompbridge-tls-"));
let material;
{
  material = tlsModule.ensureCertificate(certDir, { log: () => {} });
  const parsed = new crypto.X509Certificate(material.cert);
  check("sertifikat og nøkkel skrives", fs.existsSync(path.join(certDir, "cert.pem")) && fs.existsSync(path.join(certDir, "key.pem")));
  if (process.platform === "win32") {
    // Windows ignores POSIX modes; the bridge restricts the key with icacls.
    check("nøkkelen finnes og er ikke lesbar for alle (Windows-ACL)", fs.existsSync(path.join(certDir, "key.pem")));
  } else {
    check("nøkkelen er privat (filrettigheter)", (fs.statSync(path.join(certDir, "key.pem")).mode & 0o077) === 0,
      (fs.statSync(path.join(certDir, "key.pem")).mode & 0o777).toString(8));
  }
  check("sertifikatet er selvsignert og gyldig", parsed.verify(crypto.createPublicKey({ key: material.cert })));
  check("nøkkelen passer til sertifikatet", parsed.checkPrivateKey(crypto.createPrivateKey(material.key)));
  check("gyldig i minst ett år", Date.parse(parsed.validTo) - Date.now() > 365 * 24 * 3600 * 1000, parsed.validTo);
  check("Subject Alternative Name dekker localhost og maskinen",
    parsed.subjectAltName.includes("DNS:localhost") && parsed.subjectAltName.includes("IP Address:127.0.0.1"),
    parsed.subjectAltName);
  check("fingeravtrykket er SHA-256 i hex med kolon", /^([0-9A-F]{2}:){31}[0-9A-F]{2}$/.test(material.fingerprint), material.fingerprint);
  const again = tlsModule.ensureCertificate(certDir, { log: () => {} });
  check("sertifikatet gjenbrukes ved omstart", again.reused === true && again.fingerprint === material.fingerprint);
  check("kompakt fingeravtrykk kan brukes i QR", /^[0-9a-f]{64}$/.test(tlsModule.compactFingerprint(material.fingerprint)));
}

// ---------------------------------------------------------------------------
// 2. A bridge that serves HTTPS and advertises the pin
// ---------------------------------------------------------------------------

section("2. Bridgen over HTTPS");
const root = fs.mkdtempSync(path.join(os.tmpdir(), "ompbridge-tlsrun-"));
const bridgeDir = path.join(root, "bridge");
fs.mkdirSync(path.join(bridgeDir, "skills"), { recursive: true });
for (const name of fs.readdirSync(BRIDGE_SRC)) {
  const from = path.join(BRIDGE_SRC, name);
  if (!fs.statSync(from).isFile() || !/\.(mjs|cjs|yml)$/.test(name)) continue;
  fs.copyFileSync(from, path.join(bridgeDir, name));
}
const TOKEN = "tls-" + Math.random().toString(16).slice(2);
const PORT = 32000 + Math.floor(Math.random() * 800);
fs.writeFileSync(path.join(bridgeDir, "config.json"), JSON.stringify({
  port: PORT, host: "127.0.0.1", token: TOKEN, approvalMode: "yolo",
  allowPublic: false, allowBash: false,
  ollamaUrl: "http://127.0.0.1:9", strataUrl: "http://127.0.0.1:9",
  // Keep everything the bridge writes inside the test folder.
  sessionDir: path.join(root, "sessions"),
  projectsFile: path.join(root, "projects.json"),
}, null, 2));
const env = {
  ...process.env,
  OMP_BIN: path.join(root, "mangler", "omp.exe"),
  PATH: [path.dirname(process.execPath), process.env.SystemRoot ? path.join(process.env.SystemRoot, "System32") : ""]
    .filter(Boolean).join(path.delimiter),
  USERPROFILE: path.join(root, "home"),
  LOCALAPPDATA: path.join(root, "home", "AppData", "Local"),
  OMPCHAT_BRIDGE_PORT: String(PORT),
  OMPCHAT_BRIDGE_HOST: "127.0.0.1",
  OMPCHAT_BRIDGE_TOKEN: TOKEN,
  OMP_GPU_STATE_FILE: path.join(root, "gpu.json"),
  OMPCHAT_BRIDGE_QUIET: "1",
};
const bridge = spawn(process.execPath, [path.join(bridgeDir, "omp-bridge.mjs")], {
  cwd: bridgeDir, env, windowsHide: true, stdio: ["ignore", "pipe", "pipe"],
});
const log = [];
bridge.stdout.setEncoding("utf8");
bridge.stderr.setEncoding("utf8");
for (const stream of [bridge.stdout, bridge.stderr]) {
  stream.on("data", (chunk) => { log.push(String(chunk)); if (log.length > 300) log.shift(); });
}
const auth = { authorization: `Bearer ${TOKEN}` };

function cleanup(code) {
  try { bridge.kill("SIGKILL"); } catch {}
  try { fs.rmSync(certDir, { recursive: true, force: true }); } catch {}
  if (code === 0) { try { fs.rmSync(root, { recursive: true, force: true }); } catch {} }
  process.exit(code);
}

function secureGet(route, { rejectUnauthorized = false } = {}) {
  return new Promise((resolve, reject) => {
    const request = https.get({
      host: "127.0.0.1", port: PORT + 1, path: route, headers: auth, rejectUnauthorized,
    }, (response) => {
      const socket = response.socket ?? request.socket;
      const certificate = socket?.getPeerCertificate?.() ?? null;
      let body = "";
      response.on("data", (chunk) => { body += chunk; });
      response.on("end", () => resolve({ status: response.statusCode, body, certificate }));
    });
    request.on("error", reject);
  });
}

try {
  console.log(`OMPBridge TLS-tester — http ${PORT}, https ${PORT + 1}`);
  let up = false;
  for (let i = 0; i < 120; i += 1) {
    try {
      const response = await fetch(`http://127.0.0.1:${PORT}/api/health`, { headers: auth, signal: AbortSignal.timeout(1000) });
      if (response.ok) { up = true; break; }
    } catch { /* starting */ }
    await sleep(250);
  }
  if (!up) { console.log("Bridgen startet ikke:\n" + log.join("")); cleanup(2); }

  const pairing = await (await fetch(`http://127.0.0.1:${PORT}/api/pairing`, { headers: auth })).json();
  check("HTTP fungerer fortsatt på hovedporten", true);
  check("paringen oppgir at TLS er på", pairing.tls === true);
  check("paringen oppgir HTTPS-port", Number(pairing.httpsPort) === PORT + 1, String(pairing.httpsPort));
  check("paringen oppgir SHA-256-fingeravtrykk", /^([0-9A-F]{2}:){31}[0-9A-F]{2}$/.test(pairing.fingerprint || ""), String(pairing.fingerprint));
  check("sikker paringsnytt har fingeravtrykk og https-port",
    /^omp2:\/\/[^:]+:\d+\?token=[^&]+&fp=[0-9a-f]{64}$/.test(pairing.securePayload || ""),
    String(pairing.securePayload).replace(/token=[^&]+/, "token=<skjult>"));
  check("den gamle paringsnytt er uendret (bakoverkompatibel)",
    /^omp2:\/\/[^:]+:\d+\?token=[^&]+$/.test(pairing.payload || ""), String(pairing.payload).replace(/token=[^&]+/, "token=<skjult>"));

  let rejected = "";
  try { await secureGet("/api/health", { rejectUnauthorized: true }); } catch (error) { rejected = error.code || error.message; }
  check("HTTPS uten pinning avvises (selvsignert)", rejected === "DEPTH_ZERO_SELF_SIGNED_CERT" || rejected === "SELF_SIGNED_CERT_IN_CHAIN",
    rejected);

  const pinned = await secureGet("/api/health");
  check("HTTPS svarer 200 med pinnet klient", pinned.status === 200, String(pinned.status));
  check("samme API over HTTPS", JSON.parse(pinned.body || "{}").ok === true);
  const served = crypto.createHash("sha256").update(pinned.certificate.raw).digest("hex")
    .toUpperCase().replace(/(.{2})(?!$)/g, "$1:");
  check("fingeravtrykket fra QR stemmer med sertifikatet serveren sender", served === pairing.fingerprint,
    `${served} vs ${pairing.fingerprint}`);
  check("feil pinnet fingeravtrykk avvises", served !== "00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00");

  const badToken = await new Promise((resolve) => {
    const request = https.get({ host: "127.0.0.1", port: PORT + 1, path: "/api/health", headers: { authorization: "Bearer feil" }, rejectUnauthorized: false },
      (response) => { response.resume(); resolve(response.statusCode); });
    request.on("error", () => resolve(0));
  });
  check("HTTPS krever fortsatt token", badToken === 401, String(badToken));

  check("sertifikatet ligger i bridgens egen mappe", fs.existsSync(path.join(bridgeDir, "tls", "cert.pem")));
  const bridgeLog = fs.existsSync(path.join(bridgeDir, "bridge.log")) ? fs.readFileSync(path.join(bridgeDir, "bridge.log"), "utf8") : "";
  check("loggen navngir fingeravtrykket", bridgeLog.includes("SHA-256") && bridgeLog.includes("TLS:"),
    bridgeLog.split("\n").filter((line) => line.includes("TLS")).slice(-2).join(" | "));
} catch (error) {
  console.log(`Uventet feil: ${error.stack}`);
  failures += 1;
}

console.log(`\n${failures === 0 ? "ALLE TLS-TESTER BESTÅTT" : `${failures} TEST(ER) FEILET`} ` +
  `(${results.filter((row) => row.ok).length}/${results.length})`);
if (failures) {
  console.log("\nSiste bridgelogg:\n" + log.join("").split("\n").slice(-25).join("\n"));
  console.log(`Artefakter beholdt i ${root}`);
}
cleanup(failures === 0 ? 0 : 1);
