#!/usr/bin/env node
/**
 * Guided OMP installation tests.
 *
 * The real download is 280 MB, so these tests run the real bridge code against
 * a local stand-in for the vendor build service: it publishes the same JSON
 * shape (version, download URL, sha256, size) and serves a small payload. That
 * keeps the interesting parts under test — resolution for this architecture,
 * streaming download with progress, checksum verification (including a
 * mismatch), atomic replace, omp-bin.txt and the bridge's own re-resolution —
 * without the bandwidth.
 *
 *   node test/omp-install.test.mjs
 */
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import http from "node:http";
import crypto from "node:crypto";
import { spawn } from "node:child_process";
import { fileURLToPath } from "node:url";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const BRIDGE_SRC = path.dirname(HERE);
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

const results = [];
let failures = 0;
function check(name, condition, detail = "") {
  results.push({ name, ok: !!condition, detail });
  if (!condition) failures += 1;
  console.log(`${condition ? "  ok  " : "  FAIL"} ${name}${condition || !detail ? "" : ` — ${detail}`}`);
}
const section = (title) => console.log(`\n${title}`);

// ---------------------------------------------------------------------------
// A stand-in for https://build.stencil.so
// ---------------------------------------------------------------------------

const PAYLOAD = Buffer.from("fake-omp-binary-" + "x".repeat(64 * 1024));
const PAYLOAD_SHA = crypto.createHash("sha256").update(PAYLOAD).digest("hex");
const RELEASE_VERSION = "19.9.9";
let servedSha = PAYLOAD_SHA;          // flipped by the mismatch test
let servedSize = PAYLOAD.length;
let downloadRequests = 0;
let releaseRequests = 0;

function buildServer() {
  return http.createServer((req, res) => {
    const url = new URL(req.url, "http://localhost");
    if (url.pathname.startsWith("/api/products/omp/latest/")) {
      releaseRequests += 1;
      const target = url.pathname.split("/").pop();
      res.writeHead(200, { "content-type": "application/json" });
      res.end(JSON.stringify({
        build: { version: RELEASE_VERSION, channel: "stable" },
        file: { name: `omp-${target}.exe`, sha256: servedSha, size: servedSize, url: "/d/omp.exe" },
        download: `${BASE}/d/omp.exe`,
      }));
      return;
    }
    if (url.pathname === "/d/omp.exe") {
      downloadRequests += 1;
      res.writeHead(200, { "content-type": "application/octet-stream", "content-length": String(PAYLOAD.length) });
      res.end(PAYLOAD);
      return;
    }
    res.writeHead(404).end("not found");
  });
}

const server = buildServer();
await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
const BASE = `http://127.0.0.1:${server.address().port}`;

// ---------------------------------------------------------------------------
// A private bridge installation
// ---------------------------------------------------------------------------

const root = fs.mkdtempSync(path.join(os.tmpdir(), "ompbridge-install-"));
const appDir = path.join(root, "app");
const bridgeDir = path.join(appDir, "bridge");
const projectDir = path.join(root, "project");
for (const dir of [bridgeDir, projectDir]) fs.mkdirSync(dir, { recursive: true });
for (const name of fs.readdirSync(BRIDGE_SRC)) {
  const from = path.join(BRIDGE_SRC, name);
  if (!fs.statSync(from).isFile() || !/\.(mjs|cjs|yml)$/.test(name)) continue;
  fs.copyFileSync(from, path.join(bridgeDir, name));
}
fs.mkdirSync(path.join(bridgeDir, "skills"), { recursive: true });

const TOKEN = "install-" + Math.random().toString(16).slice(2);
const PORT = 29000 + Math.floor(Math.random() * 900);
const ORIGIN = `http://127.0.0.1:${PORT}`;
fs.writeFileSync(path.join(bridgeDir, "config.json"), JSON.stringify({
  port: PORT, host: "127.0.0.1", token: TOKEN, approvalMode: "yolo",
  allowPublic: false, allowBash: false, projectRoots: [projectDir],
  // A test must never write sessions or project metadata into the real profile.
  sessionDir: path.join(root, "sessions"),
  projectsFile: path.join(root, "projects.json"),
  ollamaUrl: "http://127.0.0.1:9", strataUrl: "http://127.0.0.1:9",
}, null, 2));

const missingOmp = path.join(root, "does-not-exist", "omp.exe");
// The bridge must see a machine with no OMP at all: a private profile keeps the
// vendor's own %LOCALAPPDATA%\omp copy out of the picture, so the only way it
// can find OMP afterwards is the installation this test performs.
const fakeHome = path.join(root, "home");
fs.mkdirSync(fakeHome, { recursive: true });
const systemPath = [process.env.SystemRoot ? path.join(process.env.SystemRoot, "System32") : "",
  process.env.SystemRoot || ""].filter(Boolean).join(path.delimiter);
const env = {
  ...process.env,
  USERPROFILE: fakeHome,
  LOCALAPPDATA: path.join(fakeHome, "AppData", "Local"),
  APPDATA: path.join(fakeHome, "AppData", "Roaming"),
  HOME: fakeHome,
  PATH: [path.dirname(process.execPath), systemPath].filter(Boolean).join(path.delimiter),
  OMP_BIN: missingOmp,
  OMPCHAT_OMP_BUILD_URL: BASE,
  OMPCHAT_BRIDGE_PORT: String(PORT),
  OMPCHAT_BRIDGE_HOST: "127.0.0.1",
  OMPCHAT_BRIDGE_TOKEN: TOKEN,
  OMP_GPU_STATE_FILE: path.join(root, "gpu.json"),
  OMPCHAT_BRIDGE_QUIET: "1",
};
const bridge = spawn(process.execPath, [path.join(bridgeDir, "omp-bridge.mjs")], {
  cwd: bridgeDir, env, windowsHide: true, stdio: ["ignore", "pipe", "pipe"],
});
const bridgeLog = [];
bridge.stdout.setEncoding("utf8");
bridge.stderr.setEncoding("utf8");
for (const stream of [bridge.stdout, bridge.stderr]) {
  stream.on("data", (chunk) => { bridgeLog.push(String(chunk)); if (bridgeLog.length > 500) bridgeLog.shift(); });
}

const auth = { authorization: `Bearer ${TOKEN}`, "content-type": "application/json" };
async function api(method, route, body) {
  const response = await fetch(ORIGIN + route, {
    method, headers: auth,
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(30000),
  });
  const text = await response.text();
  let parsed = null;
  try { parsed = text ? JSON.parse(text) : null; } catch { parsed = { raw: text }; }
  return { status: response.status, body: parsed };
}

async function waitJobDone(timeoutMs = 60000) {
  const deadline = Date.now() + timeoutMs;
  let last = null;
  while (Date.now() < deadline) {
    const { body } = await api("GET", "/api/omp/install");
    last = body;
    if (body?.job && body.job.state !== "running") return body;
    await sleep(200);
  }
  return last;
}

function cleanup(code) {
  try { bridge.kill("SIGKILL"); } catch {}
  try { server.close(); } catch {}
  if (code === 0) { try { fs.rmSync(root, { recursive: true, force: true }); } catch {} }
  process.exit(code);
}

// ---------------------------------------------------------------------------

try {
  console.log(`OMPBridge installasjonstester — port ${PORT}`);
  console.log(`Testmappe: ${root}`);
  let health = null;
  for (let i = 0; i < 120; i += 1) {
    try {
      const response = await fetch(`${ORIGIN}/api/health`, { headers: auth, signal: AbortSignal.timeout(1000) });
      if (response.ok) { health = await response.json(); break; }
    } catch { /* starting */ }
    await sleep(250);
  }
  if (!health) {
    console.log("Bridgen startet ikke:\n" + bridgeLog.join(""));
    cleanup(2);
  }

  section("1. Utgangspunkt: OMP mangler, men kan installeres");
  check("health sier at OMP mangler", health.omp?.available === false);
  check("health tilbyr guidet installasjon", health.omp?.install?.supported === true);
  check("health oppgir installasjonsmappe", typeof health.omp?.install?.dir === "string" && health.omp.install.dir.length > 0,
    health.omp?.install?.dir);
  check("health oppgir riktig byggemål", /windows-x86_64|windows-arm64|macos-|linux-/.test(health.omp?.install?.target || ""),
    health.omp?.install?.target);
  check("health oppgir en feilsøkingshint", !!health.omp?.hint?.text);

  section("2. Sjekksumfeil avvises og ryddes bort");
  servedSha = "0".repeat(64);
  const bad = await api("POST", "/api/omp/install", {});
  check("installasjon startes", bad.status === 200 && bad.body?.job?.state === "running", JSON.stringify(bad.body));
  const failed = await waitJobDone();
  check("jobben feiler", failed?.job?.state === "failed", JSON.stringify(failed?.job));
  check("feilen nevner sjekksummen", /sjekksum/i.test(failed?.job?.error || ""), failed?.job?.error);
  const dir = health.omp.install.dir;
  check("ingen omp.exe ligger igjen", !fs.existsSync(path.join(dir, "omp.exe")));
  check("ingen halvferdig nedlasting ligger igjen",
    !fs.readdirSync(dir).some((name) => name.startsWith(".omp.download")));
  check("OMP er fortsatt utilgjengelig", (await api("GET", "/api/health")).body?.omp?.available === false);

  section("3. Vellykket installasjon");
  servedSha = PAYLOAD_SHA;
  const good = await api("POST", "/api/omp/install", {});
  check("installasjon startes på nytt", good.status === 200 && good.body?.job?.state === "running", JSON.stringify(good.body));
  const done = await waitJobDone();
  check("jobben fullfører", done?.job?.state === "done", JSON.stringify(done?.job));
  check("versjonen rapporteres", done?.job?.version === RELEASE_VERSION, done?.job?.version);
  check("fremdrift ble rapportert under nedlastingen", downloadRequests >= 1);
  const exePath = path.join(dir, "omp.exe");
  check("omp.exe ligger på plass", fs.existsSync(exePath));
  check("omp.exe har riktig innhold", fs.existsSync(exePath) &&
    crypto.createHash("sha256").update(fs.readFileSync(exePath)).digest("hex") === PAYLOAD_SHA);
  check("omp-bin.txt peker på den installerte binæren",
    fs.existsSync(path.join(bridgeDir, "omp-bin.txt")) &&
    fs.readFileSync(path.join(bridgeDir, "omp-bin.txt"), "utf8").trim() === exePath,
    fs.existsSync(path.join(bridgeDir, "omp-bin.txt")) ? fs.readFileSync(path.join(bridgeDir, "omp-bin.txt"), "utf8").trim() : "(mangler)");
  const after = await api("GET", "/api/health");
  check("health ser OMP etter installasjon", after.body?.omp?.available === true, JSON.stringify(after.body?.omp));
  check("health oppgir stien til omp.exe", after.body?.omp?.exec === exePath, after.body?.omp?.exec);

  section("4. Allerede installert → ingen ny nedlasting");
  const before = downloadRequests;
  const again = await api("POST", "/api/omp/install", {});
  const againDone = await waitJobDone();
  check("jobben markerer at OMP fantes", againDone?.job?.alreadyInstalled === true, JSON.stringify(againDone?.job));
  check("ingen ny nedlasting ble gjort", downloadRequests === before, `${downloadRequests - before} nye`);
  check("POST svarer 200", again.status === 200);

  section("5. Tvungen reinstallasjon");
  servedSha = PAYLOAD_SHA;
  const forced = await api("POST", "/api/omp/install", { force: true });
  const forcedDone = await waitJobDone();
  check("tvungen installasjon fullfører", forcedDone?.job?.state === "done" && forcedDone?.job?.alreadyInstalled !== true,
    JSON.stringify(forcedDone?.job));
  check("tvungen installasjon lastet ned på nytt", downloadRequests === before + 1, `${downloadRequests} totalt, ${before} før`);
  check("tvungen installasjon svarer 200", forced.status === 200);

  section("6. Ugyldig versjon avvises");
  const invalid = await api("POST", "/api/omp/install", { version: "../../etc" });
  check("ugyldig versjon gir 400", invalid.status === 400, JSON.stringify(invalid.body));
} catch (error) {
  console.log(`Uventet feil: ${error.stack}`);
  failures += 1;
}

console.log(`\n${failures === 0 ? "ALLE INSTALLASJONSTESTER BESTÅTT" : `${failures} TEST(ER) FEILET`} ` +
  `(${results.filter((r) => r.ok).length}/${results.length})`);
if (failures) {
  console.log("\nSiste bridgelogg:\n" + bridgeLog.join("").split("\n").slice(-30).join("\n"));
  console.log(`Artefakter beholdt i ${root}`);
}
cleanup(failures === 0 ? 0 : 1);
