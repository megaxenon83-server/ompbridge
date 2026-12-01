#!/usr/bin/env node
/**
 * End-to-end turn tests against a *real* OMP and a real local model.
 *
 * The protocol tests in turn.test.mjs prove the state machine; this one proves
 * the thing the user actually reported: twenty messages in a row must not end
 * in HTTP 409 «Vent til det aktive svaret er ferdig», stopping mid-answer must
 * leave the session usable, and a reconnecting client must see the real phase.
 *
 * The run is isolated: a private copy of the bridge, its own agent dir, its own
 * session dir and its own GPU-lease file, so the installed app keeps working.
 *
 *   node test/e2e-turn.mjs [--messages 20] [--model ollama/qwen2.5:3b]
 */
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { spawn, execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const BRIDGE_SRC = path.dirname(HERE);
const argValue = (name, fallback) => {
  const index = process.argv.indexOf(name);
  return index >= 0 && process.argv[index + 1] ? process.argv[index + 1] : fallback;
};
const MESSAGES = Number(argValue("--messages", "20"));
const MODEL = argValue("--model", "ollama/qwen2.5:3b");
const VERBOSE = process.argv.includes("--verbose");

const results = [];
let failures = 0;
function check(name, condition, detail = "") {
  results.push({ name, ok: !!condition, detail });
  if (!condition) failures += 1;
  console.log(`${condition ? "  ok  " : "  FAIL"} ${name}${condition || !detail ? "" : ` — ${detail}`}`);
}
const section = (title) => console.log(`\n${title}`);
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function resolveOmp() {
  if (process.env.OMP_REAL_BIN) return process.env.OMP_REAL_BIN;
  const candidates = [
    path.join(process.env.LOCALAPPDATA || "", "omp", "omp.exe"),
    path.join(os.homedir(), ".local", "bin", "omp"),
    "/usr/local/bin/omp",
  ];
  for (const candidate of candidates) {
    try { if (candidate && fs.existsSync(candidate)) return candidate; } catch {}
  }
  return "";
}

const ompBin = resolveOmp();
if (!ompBin) {
  console.log("Fant ikke omp.exe. Sett OMP_REAL_BIN til stien.");
  process.exit(2);
}

const TOKEN = "e2e-" + Math.random().toString(16).slice(2);
const PORT = 28000 + Math.floor(Math.random() * 800);
const ORIGIN = `http://127.0.0.1:${PORT}`;

const root = fs.mkdtempSync(path.join(os.tmpdir(), "ompbridge-e2e-"));
const bridgeDir = path.join(root, "bridge");
const projectDir = path.join(root, "prosjekt");
const sessionsDir = path.join(root, "sessions");
const agentDir = path.join(root, "agent");
const cacheDir = path.join(root, "cache");
for (const dir of [bridgeDir, projectDir, sessionsDir, agentDir, cacheDir]) fs.mkdirSync(dir, { recursive: true });
fs.writeFileSync(path.join(projectDir, "notat.txt"), "Dette er et tomt testprosjekt.\n");

for (const name of fs.readdirSync(BRIDGE_SRC)) {
  const from = path.join(BRIDGE_SRC, name);
  if (!fs.statSync(from).isFile() || !/\.(mjs|cjs|yml)$/.test(name)) continue;
  fs.copyFileSync(from, path.join(bridgeDir, name));
}
fs.mkdirSync(path.join(bridgeDir, "skills"), { recursive: true });

const config = {
  port: PORT,
  host: "127.0.0.1",
  token: TOKEN,
  approvalMode: "yolo",
  allowPublic: false,
  allowBash: false,
  projectRoots: [projectDir],
  sessionDir: sessionsDir,
  projectsFile: path.join(cacheDir, "projects.json"),
  ollamaUrl: "http://127.0.0.1:11434",
  strataUrl: "http://127.0.0.1:8080",
  maxChildren: 2,
  idleMinutes: 30,
};
fs.writeFileSync(path.join(bridgeDir, "config.json"), JSON.stringify(config, null, 2));

const env = {
  ...process.env,
  OMP_BIN: ompBin,
  PI_CODING_AGENT_DIR: agentDir,
  OMP_GPU_STATE_FILE: path.join(cacheDir, "gpu.json"),
  OMPCHAT_BRIDGE_PORT: String(PORT),
  OMPCHAT_BRIDGE_HOST: "127.0.0.1",
  OMPCHAT_BRIDGE_TOKEN: TOKEN,
  OMPCHAT_TURN_SLOW_MS: "60000",
  OMPCHAT_TURN_HANG_MS: "900000",
};

let bridge = null;
function startBridge() {
  bridge = spawn(process.execPath, [path.join(bridgeDir, "omp-bridge.mjs")], {
    cwd: bridgeDir, env, windowsHide: true, stdio: ["ignore", "pipe", "pipe"],
  });
  bridge.stdout.setEncoding("utf8");
  bridge.stdout.on("data", (chunk) => { if (VERBOSE) process.stdout.write(String(chunk)); });
  bridge.stderr.setEncoding("utf8");
  bridge.stderr.on("data", (chunk) => { if (VERBOSE) process.stderr.write(String(chunk)); });
}

async function stopBridge() {
  if (!bridge) return;
  const pid = bridge.pid;
  try {
    if (process.platform === "win32") {
      execFileSync("taskkill", ["/PID", String(pid), "/T", "/F"], { windowsHide: true, stdio: "ignore" });
    } else {
      bridge.kill("SIGKILL");
    }
  } catch {}
  await sleep(300);
}

const auth = { authorization: `Bearer ${TOKEN}`, "content-type": "application/json" };
async function api(method, route, body, timeoutMs = 120000) {
  const response = await fetch(ORIGIN + route, {
    method, headers: auth, body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(timeoutMs),
  });
  const text = await response.text();
  let parsed = null;
  try { parsed = text ? JSON.parse(text) : null; } catch { parsed = { raw: text }; }
  return { status: response.status, body: parsed };
}

const events = [];
let sseController = null;
async function subscribe() {
  sseController?.abort();
  sseController = new AbortController();
  const response = await fetch(`${ORIGIN}/api/events?cwd=${encodeURIComponent(projectDir)}`, {
    headers: auth, signal: sseController.signal,
  });
  if (!response.ok) throw new Error(`SSE svarte ${response.status}`);
  const decoder = new TextDecoder();
  const state = { buffer: "" };
  (async () => {
    try {
      for await (const chunk of response.body) {
        state.buffer += decoder.decode(chunk, { stream: true });
        let index;
        while ((index = state.buffer.indexOf("\n\n")) >= 0) {
          const block = state.buffer.slice(0, index);
          state.buffer = state.buffer.slice(index + 2);
          for (const line of block.split("\n")) {
            if (!line.startsWith("data: ")) continue;
            try { events.push(JSON.parse(line.slice(6))); } catch {}
          }
        }
      }
    } catch { /* aborted */ }
  })();
  return response;
}

let lastSettledToken = 0;
async function waitFor(predicate, timeoutMs = 60000, from = 0) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    for (let i = from; i < events.length; i += 1) if (predicate(events[i])) return events[i];
    await sleep(50);
  }
  return null;
}
async function waitSettle(timeoutMs = 180000, from = 0) {
  const event = await waitFor((candidate) => candidate.type === "turn_settled" &&
    (candidate.token ?? 0) > lastSettledToken, timeoutMs, from);
  if (event) lastSettledToken = event.token ?? 0;
  return event;
}

async function prompt(text, extra = {}) {
  return api("POST", "/api/prompt", { cwd: projectDir, text, ...extra });
}

const timings = [];
async function promptAndSettle(text, timeoutMs = 180000) {
  const from = events.length;
  const started = Date.now();
  const response = await prompt(text);
  if (response.status !== 200) return { response, settled: null, ms: Date.now() - started };
  const settled = await waitSettle(timeoutMs, from);
  const ms = Date.now() - started;
  timings.push(ms);
  return { response, settled, ms };
}

async function main() {
  console.log(`OMPBridge ende-til-ende — omp ${ompBin}, modell ${MODEL}, ${MESSAGES} meldinger`);
  console.log(`Isolert testmiljø: ${root}`);
  startBridge();

  let health = null;
  for (let i = 0; i < 200; i += 1) {
    try {
      const response = await fetch(`${ORIGIN}/api/health`, { headers: auth, signal: AbortSignal.timeout(1000) });
      if (response.ok) { health = await response.json(); break; }
    } catch { /* starting */ }
    await sleep(250);
  }
  if (!health) { console.log("Bridgen startet ikke."); await stopBridge(); process.exit(2); }
  check("bridgen svarer /api/health", health.ok === true);
  check("OMP er funnet", health.omp?.available === true, JSON.stringify(health.omp));

  await subscribe();

  section("A. Modellvalg og ny samtale");
  const models = await api("GET", `/api/models?cwd=${encodeURIComponent(projectDir)}`);
  const list = models.body?.models || [];
  check("OMP lister modeller", list.length > 0, `${list.length} modeller`);
  const [provider, ...rest] = MODEL.split("/");
  const modelId = rest.join("/");
  const match = list.find((item) => item.provider === provider && item.id === modelId);
  check(`modellen ${MODEL} finnes`, !!match, list.slice(0, 5).map((m) => `${m.provider}/${m.id}`).join(", "));
  if (match) {
    const selected = await api("POST", "/api/model", { cwd: projectDir, provider, modelId });
    check("modellbytte godtas", selected.status === 200, JSON.stringify(selected.body?.error));
  }
  const created = await api("POST", "/api/sessions/new", { cwd: projectDir });
  check("ny samtale opprettes", created.status === 200 && !!created.body?.sessionFile, JSON.stringify(created.body?.error));
  const sessionFile = created.body?.sessionFile || "";

  section(`B. ${MESSAGES} meldinger på rad`);
  let rejected = 0;
  let unsettled = 0;
  for (let i = 1; i <= MESSAGES; i += 1) {
    const { response, settled, ms } = await promptAndSettle(`Svar bare med tallet ${i}, uten andre ord.`);
    if (response.status !== 200) {
      rejected += 1;
      console.log(`       melding ${i}: HTTP ${response.status} — ${response.body?.error || ""}`);
    }
    if (!settled) { unsettled += 1; console.log(`       melding ${i}: ingen turn_settled`); }
    if (i % 5 === 0 || i === 1) console.log(`       melding ${i}: ${response.status}, ${(ms / 1000).toFixed(1)} s`);
  }
  check(`alle ${MESSAGES} meldinger fikk 200`, rejected === 0, `${rejected} avvist`);
  check(`alle ${MESSAGES} turer ble avsluttet`, unsettled === 0, `${unsettled} uten avslutning`);
  const stateAfter = await api("GET", `/api/state?cwd=${encodeURIComponent(projectDir)}&file=${encodeURIComponent(sessionFile)}`);
  check("sesjonen er ikke låst etter serien",
    stateAfter.body?.turn?.active === false && stateAfter.body?.state?.working === false,
    JSON.stringify({ turn: stateAfter.body?.turn, working: stateAfter.body?.state?.working }));
  if (timings.length) {
    const sorted = [...timings].sort((a, b) => a - b);
    console.log(`       svartid: min ${(sorted[0] / 1000).toFixed(1)} s, median ${(sorted[Math.floor(sorted.length / 2)] / 1000).toFixed(1)} s, maks ${(sorted[sorted.length - 1] / 1000).toFixed(1)} s`);
  }

  section("C. Avbrudd midt i genereringen");
  for (let attempt = 1; attempt <= 3; attempt += 1) {
    const from = events.length;
    const response = await prompt(`Skriv en lang liste med ${100 + attempt} tall, ett per linje.`);
    check(`avbrudd ${attempt}: meldingen godtas`, response.status === 200, `${response.status} ${response.body?.error || ""}`);
    const streaming = await waitFor((event) => event.type === "message_delta" || event.type === "turn_status" && event.phase === "generating", 60000, from);
    check(`avbrudd ${attempt}: svaret er i gang`, !!streaming);
    await sleep(700);
    const abort = await api("POST", "/api/abort", { cwd: projectDir });
    check(`avbrudd ${attempt}: stopp svarer 200`, abort.status === 200, JSON.stringify(abort.body?.error));
    const settled = await waitSettle(30000, from);
    // OMP often confirms the stop with its own agent_end/prompt_result before
    // the abort RPC returns, so either terminal path is a correct ending.
    check(`avbrudd ${attempt}: turen avsluttes`,
      ["abort", "agent_end", "prompt_result", "session_settled"].includes(settled?.reason), settled?.reason);
    await sleep(500);
    const next = await promptAndSettle("Svar bare med ordet klar.");
    check(`avbrudd ${attempt}: ny melding godtas`, next.response.status === 200, JSON.stringify(next.response.body?.error));
    check(`avbrudd ${attempt}: ny tur fullfører`, !!next.settled);
  }

  section("D. Modellbytte midt i samtalen");
  const other = list.find((item) => item.provider === provider && item.id !== modelId);
  if (other) {
    const switched = await api("POST", "/api/model", { cwd: projectDir, provider: other.provider, modelId: other.id, file: sessionFile });
    check("bytte til annen modell godtas", switched.status === 200, JSON.stringify(switched.body?.error));
    const after = await promptAndSettle("Svar bare med ordet bytte.");
    check("melding etter modellbytte godtas", after.response.status === 200, JSON.stringify(after.response.body?.error));
    check("melding etter modellbytte fullfører", !!after.settled);
    await api("POST", "/api/model", { cwd: projectDir, provider, modelId, file: sessionFile });
  } else {
    console.log("       (bare én modell tilgjengelig, hopper over)");
  }

  section("E. Gjenoppkobling midt i en tur");
  {
    const response = await prompt("Skriv en lang liste med 60 tall, ett per linje.");
    check("melding godtas", response.status === 200, JSON.stringify(response.body?.error));
    const streaming = await waitFor((event) => event.type === "message_delta", 60000);
    check("svaret er i gang før vi kobler fra", !!streaming);
    sseController?.abort();
    await sleep(600);
    const before = events.length;
    const helloResponse = await subscribe();
    const hello = await waitFor((event) => event.type === "hello", 15000, before);
    check("ny SSE-tilkobling får hello", !!hello && helloResponse.ok);
    check("hello rapporterer aktiv tur", hello?.turn?.active === true, JSON.stringify(hello?.turn));
    check("hello rapporterer en fase", !!hello?.turn?.phase, String(hello?.turn?.phase));
    const live = await api("GET", `/api/state?cwd=${encodeURIComponent(projectDir)}&file=${encodeURIComponent(sessionFile)}`);
    check("state viser at turen er aktiv", live.body?.turn?.active === true || live.body?.state?.working === true,
      JSON.stringify({ turn: live.body?.turn?.active, working: live.body?.state?.working }));
    await api("POST", "/api/abort", { cwd: projectDir });
    const settled = await waitSettle(30000, before);
    check("turen avsluttes etter gjenoppkobling", !!settled);
    const next = await promptAndSettle("Svar bare med ordet igjen.");
    check("melding etter gjenoppkobling godtas", next.response.status === 200);
  }

  section("F. Status og fremdrift");
  {
    const phases = new Set(events.filter((event) => event.type === "turn_status" && event.active).map((event) => event.phase));
    check("klientene har fått faseinformasjon", phases.size > 0, [...phases].join(","));
    check("minst én genereringsfase er rapportert", phases.has("generating") || phases.has("prefill"),
      [...phases].join(","));
    const statusWithProgress = events.filter((event) => event.type === "turn_status" && event.active && event.chars > 0);
    check("fremdrift (tegn) rapporteres under generering", statusWithProgress.length > 0);
    const stuck = events.filter((event) => event.type === "turn_stalled");
    check("ingen falske heng-varsler", stuck.length === 0, `${stuck.length} stk`);
  }

  await stopBridge();
  console.log(`\n${failures === 0 ? "ALLE ENDE-TIL-ENDE-TESTER BESTÅTT" : `${failures} TEST(ER) FEILET`} ` +
    `(${results.filter((r) => r.ok).length}/${results.length})`);
  if (failures) console.log(`Artefakter beholdt i ${root}`);
  else fs.rmSync(root, { recursive: true, force: true });
  process.exit(failures === 0 ? 0 : 1);
}

main().catch(async (error) => {
  console.log(error.stack || String(error));
  await stopBridge();
  process.exit(3);
});
