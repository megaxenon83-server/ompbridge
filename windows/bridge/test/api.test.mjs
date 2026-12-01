#!/usr/bin/env node
/**
 * Bridge HTTP surface tests: authentication, health, pairing, settings and the
 * endpoints the apps actually call. These run without OMP installed at all, so
 * a fresh machine's first-run experience is covered too.
 *
 *   node test/api.test.mjs
 */
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { spawn } from "node:child_process";
import { fileURLToPath } from "node:url";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const BRIDGE_SRC = path.dirname(HERE);
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

let failures = 0;
const results = [];
function check(name, condition, detail = "") {
  results.push({ name, ok: !!condition });
  if (!condition) failures += 1;
  console.log(`${condition ? "  ok  " : "  FAIL"} ${name}${condition || !detail ? "" : ` — ${detail}`}`);
}
const section = (title) => console.log(`\n${title}`);

const root = fs.mkdtempSync(path.join(os.tmpdir(), "ompbridge-api-"));
const appDir = path.join(root, "app");
const bridgeDir = path.join(appDir, "bridge");
const projectDir = path.join(root, "prosjekt");
const homeDir = path.join(root, "home");
for (const dir of [bridgeDir, projectDir, homeDir]) fs.mkdirSync(dir, { recursive: true });
for (const name of fs.readdirSync(BRIDGE_SRC)) {
  const from = path.join(BRIDGE_SRC, name);
  if (!fs.statSync(from).isFile() || !/\.(mjs|cjs|yml)$/.test(name)) continue;
  fs.copyFileSync(from, path.join(bridgeDir, name));
}
fs.mkdirSync(path.join(bridgeDir, "skills"), { recursive: true });

const TOKEN = "api-" + Math.random().toString(16).slice(2);
const PORT = 30000 + Math.floor(Math.random() * 900);
const ORIGIN = `http://127.0.0.1:${PORT}`;
fs.writeFileSync(path.join(bridgeDir, "config.json"), JSON.stringify({
  port: PORT, host: "127.0.0.1", token: TOKEN, approvalMode: "yolo",
  allowPublic: false, allowBash: false, projectRoots: [projectDir],
  // A test must never write sessions or project metadata into the real profile.
  sessionDir: path.join(root, "sessions"),
  projectsFile: path.join(root, "projects.json"),
  ollamaUrl: "http://127.0.0.1:9", strataUrl: "http://127.0.0.1:9",
}, null, 2));

const env = {
  ...process.env,
  USERPROFILE: homeDir,
  LOCALAPPDATA: path.join(homeDir, "AppData", "Local"),
  OMP_BIN: path.join(root, "missing", "omp.exe"),
  // A clean machine: no omp.exe anywhere, not even on PATH (the vendor
  // installer adds %LOCALAPPDATA%\omp to PATH on machines that have OMP).
  PATH: [path.dirname(process.execPath), process.env.SystemRoot ? path.join(process.env.SystemRoot, "System32") : ""]
    .filter(Boolean).join(path.delimiter),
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
  stream.on("data", (chunk) => { bridgeLog.push(String(chunk)); if (bridgeLog.length > 400) bridgeLog.shift(); });
}

async function request(method, route, { token = TOKEN, body } = {}) {
  const headers = {};
  if (token) headers.authorization = `Bearer ${token}`;
  if (body !== undefined) headers["content-type"] = "application/json";
  const response = await fetch(ORIGIN + route, {
    method, headers, body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(10000),
  });
  const text = await response.text();
  let parsed = null;
  try { parsed = text ? JSON.parse(text) : null; } catch { parsed = { raw: text }; }
  return { status: response.status, body: parsed };
}

function cleanup(code) {
  try { bridge.kill("SIGKILL"); } catch {}
  if (code === 0) { try { fs.rmSync(root, { recursive: true, force: true }); } catch {} }
  process.exit(code);
}

try {
  console.log(`OMPBridge API-tester — port ${PORT}`);
  let up = false;
  for (let i = 0; i < 120; i += 1) {
    try {
      const response = await fetch(`${ORIGIN}/api/ping`, { headers: { authorization: `Bearer ${TOKEN}` }, signal: AbortSignal.timeout(1000) });
      if (response.ok) { up = true; break; }
    } catch { /* starting */ }
    await sleep(250);
  }
  if (!up) { console.log("Bridgen startet ikke:\n" + bridgeLog.join("")); cleanup(2); }

  section("1. Autentisering");
  const anonymous = await request("GET", "/api/health", { token: "" });
  check("uten token avvises forespørselen", anonymous.status === 401, String(anonymous.status));
  const wrong = await request("GET", "/api/health", { token: "feil-token" });
  check("feil token avvises", wrong.status === 401, String(wrong.status));
  const ping = await request("GET", "/api/ping", { token: "" });
  check("ping er åpen for oppdagelse før paring", ping.status === 200 && ping.body?.name === "omp-bridge", String(ping.status));
  check("ping lekker ikke tokenet", !JSON.stringify(ping.body || {}).includes(TOKEN));

  section("2. Health og ping");
  const health = await request("GET", "/api/health");
  check("health svarer 200", health.status === 200);
  check("health oppgir versjon", /^\d+\.\d+\.\d+$/.test(health.body?.version || ""), health.body?.version);
  check("health sier at OMP mangler på en ren maskin", health.body?.omp?.available === false);
  check("health tilbyr guidet installasjon", health.body?.omp?.install?.supported === true);
  const pingAuthed = await request("GET", "/api/ping");
  check("ping svarer med navn og protokoll", pingAuthed.body?.name === "omp-bridge" && pingAuthed.body?.protocol >= 2,
    JSON.stringify(pingAuthed.body));

  section("3. Pairing");
  const pairingAnonymous = await request("GET", "/api/pairing", { token: "" });
  check("pairing krever token", pairingAnonymous.status === 401, String(pairingAnonymous.status));
  const pairing = await request("GET", "/api/pairing");
  check("pairing svarer 200", pairing.status === 200, String(pairing.status));
  check("pairing lister minst én adresse", ((pairing.body?.hosts || []).length + (pairing.body?.candidates || []).length) > 0,
    JSON.stringify(pairing.body?.hosts));
  check("pairing oppgir port", Number(pairing.body?.port) === PORT, String(pairing.body?.port));
  check("pairing gir en QR-payload med token", /^omp2:\/\/.+:\d+\?token=/.test(pairing.body?.payload || ""), pairing.body?.payload);

  section("4. Prosjekter og samtaler");
  const projects = await request("GET", "/api/projects");
  check("prosjektlisten svarer 200", projects.status === 200);
  const sessions = await request("GET", "/api/sessions");
  check("samtalelisten svarer 200 med tom liste", sessions.status === 200 && Array.isArray(sessions.body?.sessions),
    JSON.stringify(sessions.body?.sessions));
  const missingFolder = await request("GET", `/api/state?cwd=${encodeURIComponent(path.join(root, "finnes-ikke"))}`);
  check("manglende mappe gir ikke krasj", missingFolder.status === 200 && missingFolder.body?.cwdMissing === true,
    JSON.stringify(missingFolder.body));

  section("5. Feilhåndtering");
  const unknown = await request("GET", "/api/finnes-ikke");
  check("ukjent endepunkt gir 404", unknown.status === 404, String(unknown.status));
  const badPrompt = await request("POST", "/api/prompt", { body: {} });
  // Uten OMP på maskinen er det første svaret alltid installeringshintet,
  // uansett hva klienten sendte.
  check("prompt uten OMP gir 409 med installeringshint", badPrompt.status === 409 && /OMP/i.test(badPrompt.body?.error || ""),
    `${badPrompt.status} ${JSON.stringify(badPrompt.body?.error)}`);
  const withBody = await request("POST", "/api/prompt", { body: { cwd: projectDir, text: "hei" } });
  check("prompt med gyldig kropp gir samme hint", withBody.status === 409, String(withBody.status));

  section("6. Innstillinger og verktøy");
  const settings = await request("GET", "/api/settings");
  check("innstillinger svarer 200", settings.status === 200);
  check("innstillinger oppgir port", settings.body?.values?.port === PORT);
  const reasoning = await request("POST", "/api/reasoning", { body: { level: "high" } });
  check("resonneringsnivå kan settes", reasoning.status === 200 && reasoning.body?.level === "high");
  const badReasoning = await request("POST", "/api/reasoning", { body: { level: "ekstrem" } });
  check("ugyldig resonneringsnivå avvises", badReasoning.status === 400, String(badReasoning.status));
  const hardware = await request("GET", "/api/machine/hardware");
  check("maskinvareendepunktet svarer", hardware.status === 200 && typeof hardware.body?.cpu === "string",
    JSON.stringify(hardware.body?.cpu));
} catch (error) {
  console.log(`Uventet feil: ${error.stack}`);
  failures += 1;
}

console.log(`\n${failures === 0 ? "ALLE API-TESTER BESTÅTT" : `${failures} TEST(ER) FEILET`} ` +
  `(${results.filter((row) => row.ok).length}/${results.length})`);
if (failures) {
  console.log("\nSiste bridgelogg:\n" + bridgeLog.join("").split("\n").slice(-20).join("\n"));
  console.log(`Artefakter beholdt i ${root}`);
}
cleanup(failures === 0 ? 0 : 1);
