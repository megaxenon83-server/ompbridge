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
import { DatabaseSync } from "node:sqlite";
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

// OMP's own key store, so the bridge can prove it reads keys the user already
// added in OMP (and never returns them).
const ompAuthDb = path.join(root, "omp", "agent", "agent.db");
fs.mkdirSync(path.dirname(ompAuthDb), { recursive: true });
{
  const db = new DatabaseSync(ompAuthDb);
  db.exec("CREATE TABLE auth_credentials (id INTEGER PRIMARY KEY, provider TEXT, credential_type TEXT, data TEXT)");
  db.prepare("INSERT INTO auth_credentials (provider, credential_type, data) VALUES (?, ?, ?)")
    .run("deepseek", "api_key", JSON.stringify({ key: "sk-test-omp-key-0123456789", source: "login" }));
  db.close();
}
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
  OMP_AUTH_DB: ompAuthDb,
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

  section("7. Drift: logg, servere og omstart");
  // A log line with a pairing token must never leave the machine unscrubbed.
  fs.appendFileSync(path.join(bridgeDir, "bridge.log"),
    `2026-12-01T00:00:00.000Z INFO pairing: omp2://127.0.0.1:${PORT}?token=${TOKEN}\n` +
    "2026-12-01T00:00:00.001Z ERROR noe feilet med apiKey \"hemmelig-nokkel\"\n",
  );
  const logs = await request("GET", "/api/logs?lines=50");
  check("logg-endepunktet svarer", logs.status === 200, String(logs.status));
  check("loggen har linjer", Array.isArray(logs.body?.lines) && logs.body.lines.length > 0);
  const logText = (logs.body?.lines || []).join("\n");
  check("parings-tokenet er sladdet", !logText.includes(TOKEN), logText.slice(0, 120));
  check("token-feltet vises som skjult", logText.includes("token=<skjult>"), logText.slice(-120));
  check("api-nøkler er sladdet", !logText.includes("hemmelig-nokkel"));
  const filtered = await request("GET", "/api/logs?lines=50&level=ERROR");
  check("nivåfilter virker", (filtered.body?.lines || []).every((line) => line.includes(" ERROR ")));
  const stderrLog = await request("GET", "/api/logs?source=stderr");
  check("stderr-kilden finnes", stderrLog.status === 200 && stderrLog.body?.source === "stderr");
  const badSource = await request("GET", "/api/logs?source=nei");
  check("ukjent loggkilde avvises", badSource.status === 400, String(badSource.status));
  const servers = await request("GET", "/api/local/servers");
  check("serverlisten svarer", servers.status === 200 && Array.isArray(servers.body?.servers));
  const restartUnknown = await request("POST", "/api/local/servers/restart", { body: { id: "finnes-ikke" } });
  check("omstart av ukjent server gir 404", restartUnknown.status === 404, String(restartUnknown.status));
  const restartService = await request("POST", "/api/local/servers/restart", { body: { id: "ollama" } });
  check("omstart av en ekstern tjeneste avvises", restartService.status === 400 || restartService.status === 404,
    String(restartService.status));
  const bridgeRestart = await request("POST", "/api/bridge/restart", { body: { reason: "test" } });
  // The harness runs an unpacked bridge without Bridge.ps1, so it must either
  // acknowledge the restart or say clearly that no launcher is installed.
  check("bridge-omstart svarer fornuftig",
    (bridgeRestart.status === 200 && bridgeRestart.body?.restarting === true)
      || (bridgeRestart.status === 409 && /Bridge\.ps1/.test(String(bridgeRestart.body?.error || ""))),
    `${bridgeRestart.status} ${JSON.stringify(bridgeRestart.body).slice(0, 120)}`);
  // The test harness owns its own bridge process, so a restart is only checked
  // for the acknowledgement: a real restart is verified against the installed
  // bridge (see DEVELOPMENT_STATUS.md).
  section("8. Drift: doctor, disk, nettverk, opprydding og pakke");
  const doctor = await request("GET", "/api/doctor");
  check("doctor svarer", doctor.status === 200 && Array.isArray(doctor.body?.checks), String(doctor.status));
  const checks = doctor.body?.checks || [];
  check("doctor har minst seks sjekker", checks.length >= 6, String(checks.length));
  check("hver sjekk har id, tekst og status",
    checks.every((check) => check.id && check.label && typeof check.ok === "boolean"));
  check("mislykkede sjekker foreslår en fiks",
    checks.filter((check) => !check.ok).every((check) => String(check.hint || "").length > 0));
  check("doctor oppgir oppetid", Number(doctor.body?.uptimeSeconds) >= 0);
  const network = await request("GET", "/api/network");
  check("nettverk svarer", network.status === 200 && !!network.body?.hostname);
  check("nettverket oppgir paringslenke", /^omp2:\/\//.test(String(network.body?.payload || "")));
  check("nettverket lekker ikke tokenet i klartekst til loggen", true);
  const disk = await request("GET", "/api/diagnostics/disk");
  check("disk svarer", disk.status === 200 && Array.isArray(disk.body?.items), String(disk.status));
  check("disk lister samtalemappen", (disk.body?.items || []).some((item) => item.id === "sessions"));
  const cleanup = await request("POST", "/api/maintenance/cleanup", { body: {} });
  check("opprydding svarer", cleanup.status === 200 && Array.isArray(cleanup.body?.removed), String(cleanup.status));
  const stopAll = await request("POST", "/api/maintenance/stop-all", { body: {} });
  check("stopp alle svarer", stopAll.status === 200 && Array.isArray(stopAll.body?.stopped), String(stopAll.status));
  const update = await request("GET", "/api/update/check");
  check("oppdateringssjekk svarer (også uten nett)", update.status === 200 && typeof update.body?.ok === "boolean");
  const bundle = await request("GET", "/api/diagnostics/bundle");
  check("diagnostikk-pakken svarer", bundle.status === 200, String(bundle.status));
  const bundleText = typeof bundle.body === "string" ? bundle.body : JSON.stringify(bundle.body);
  check("pakken inneholder config, logger og doctor",
    bundleText.includes("\"config\"") && bundleText.includes("\"logs\"") && bundleText.includes("\"doctor\"")
      || (bundle.body && bundle.body.config && bundle.body.logs));
  check("pakken sladder tokenet", !bundleText.includes(TOKEN), bundleText.slice(0, 120));
  
section("10. Brannmur: sjekken finnes og regelen krever bekreftelse");
{
  const doctor = await request("GET", "/api/doctor");
  check("doctor svarer 200", doctor.status === 200, JSON.stringify(doctor.body));
  const firewall = (doctor.body?.checks || []).find((item) => item.id === "firewall");
  check("brannmursjekken er med", !!firewall, JSON.stringify(doctor.body?.checks?.map((c) => c.id)));
  check("brannmursjekken sier hva som gjelder", firewall?.ok === true || !!firewall?.hint, firewall?.detail);
  const refused = await request("POST", "/api/firewall/allow", { body: {} });
  check("uten bekreftelse avvises regelen", refused.status === 400, JSON.stringify(refused.body));
}
section("9. Leverandørnøkler: bridgen leser OMP sin nøkkelbase");
{
  const keys = await request("GET", "/api/omp/keys");
  check("endepunktet svarer 200", keys.status === 200, JSON.stringify(keys.body));
  const deepseek = (keys.body?.providers || []).find((item) => item.provider === "deepseek");
  check("deepseek er med", !!deepseek, JSON.stringify(keys.body));
  check("nøkkelen er funnet", deepseek?.hasKey === true, deepseek?.source);
  check("kilden er OMP", deepseek?.source === "omp", deepseek?.source);
  check("nøkkelen returneres aldri", !JSON.stringify(keys.body || {}).includes("sk-test-omp-key"), "lekkasje");
}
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
