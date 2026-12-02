#!/usr/bin/env node
/**
 * Turn-lifecycle regression tests for OMPBridge.
 *
 * These tests drive the real bridge process over its real HTTP/SSE surface,
 * against a fake OMP (test/fake-omp.mjs) that can hang, answer, fail, send its
 * terminal frames twice and acknowledge a prompt late. Nothing here needs a
 * model, a GPU or an installed OMP, which is what makes the "success path got
 * 409" bug impossible to leave unfixed again.
 *
 *   node test/turn.test.mjs            # all tests
 *   node test/turn.test.mjs --verbose  # echo bridge log lines
 *
 * Exit code 0 means every test passed.
 */
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { spawn } from "node:child_process";
import { fileURLToPath } from "node:url";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const BRIDGE_SRC = path.dirname(HERE);
const VERBOSE = process.argv.includes("--verbose");
const TOKEN = "test-token-" + Math.random().toString(16).slice(2);
const PORT = 27000 + Math.floor(Math.random() * 900);
const ORIGIN = `http://127.0.0.1:${PORT}`;

const results = [];
let failures = 0;
function check(name, condition, detail = "") {
  results.push({ name, ok: !!condition, detail });
  if (!condition) failures += 1;
  console.log(`${condition ? "  ok  " : "  FAIL"} ${name}${condition || !detail ? "" : ` — ${detail}`}`);
}
function section(title) {
  console.log(`\n${title}`);
}

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

// ---------------------------------------------------------------------------
// Fixture: a private copy of the bridge so the test never touches the
// installed config, the real session folder or the real GPU lease.
// ---------------------------------------------------------------------------

const root = fs.mkdtempSync(path.join(os.tmpdir(), "ompbridge-test-"));
const bridgeDir = path.join(root, "bridge");
const projectDir = path.join(root, "project");
const cacheDir = path.join(root, "cache");
for (const dir of [bridgeDir, projectDir, cacheDir]) fs.mkdirSync(dir, { recursive: true });

const copyable = /\.(mjs|cjs|yml|ps1)$/;
for (const name of fs.readdirSync(BRIDGE_SRC)) {
  const from = path.join(BRIDGE_SRC, name);
  if (!fs.statSync(from).isFile() || !copyable.test(name)) continue;
  fs.copyFileSync(from, path.join(bridgeDir, name));
}
fs.copyFileSync(path.join(HERE, "fake-omp.mjs"), path.join(bridgeDir, "fake-omp.mjs"));
fs.mkdirSync(path.join(bridgeDir, "skills"), { recursive: true });
fs.writeFileSync(path.join(bridgeDir, "config.json"), JSON.stringify({
  port: PORT,
  host: "127.0.0.1",
  token: TOKEN,
  approvalMode: "yolo",
  allowPublic: false,
  allowBash: false,
  projectRoots: [projectDir],
  // A test must never write sessions or project metadata into the real profile.
  sessionDir: path.join(root, "sessions"),
  projectsFile: path.join(root, "projects.json"),
  ollamaUrl: "http://127.0.0.1:9",
  strataUrl: "http://127.0.0.1:9",
  // The fake OMP reports a cloud model; it needs a saved provider entry or the
  // bridge (correctly) refuses to send a prompt without a key.
  providers: { test: { apiKey: "test-key", baseUrl: "http://127.0.0.1:9/v1", model: "fake-1" } },
}, null, 2));

const fakeLog = path.join(root, "fake-omp.log");
const env = {
  ...process.env,
  OMP_BIN: `${process.execPath}|${path.join(bridgeDir, "fake-omp.mjs")}`,
  OMPCHAT_BRIDGE_PORT: String(PORT),
  OMPCHAT_BRIDGE_HOST: "127.0.0.1",
  OMPCHAT_BRIDGE_TOKEN: TOKEN,
  OMPCHAT_OLLAMA_URL: "http://127.0.0.1:9",
  OMPCHAT_STRATA_URL: "http://127.0.0.1:9",
  OMP_GPU_STATE_FILE: path.join(cacheDir, "gpu.json"),
  OMPCHAT_TURN_SLOW_MS: "2500",
  OMPCHAT_TURN_HANG_MS: "12000",
  OMPCHAT_TURN_STATUS_MS: "200",
  OMPCHAT_BRIDGE_QUIET: "0",
  FAKE_OMP_LOG: fakeLog,
  PI_CODING_AGENT_DIR: path.join(cacheDir, "agent"),
};
fs.mkdirSync(env.PI_CODING_AGENT_DIR, { recursive: true });

let bridge = null;
const bridgeLog = [];
function startBridge() {
  bridge = spawn(process.execPath, [path.join(bridgeDir, "omp-bridge.mjs")], {
    cwd: bridgeDir, env, windowsHide: true, stdio: ["ignore", "pipe", "pipe"],
  });
  const collect = (stream, source) => {
    stream.setEncoding("utf8");
    stream.on("data", (chunk) => {
      for (const line of chunk.split(/\r?\n/)) {
        if (!line.trim()) continue;
        bridgeLog.push(line);
        if (bridgeLog.length > 4000) bridgeLog.shift();
        if (VERBOSE) console.log(`    [${source}] ${line}`);
      }
    });
  };
  collect(bridge.stdout, "bridge");
  collect(bridge.stderr, "bridge!");
}

async function stopBridge() {
  if (!bridge) return;
  try { bridge.kill("SIGKILL"); } catch {}
  await sleep(150);
}

function cleanup() {
  try { fs.rmSync(root, { recursive: true, force: true }); } catch {}
}

// ---------------------------------------------------------------------------
// HTTP + SSE client
// ---------------------------------------------------------------------------

const auth = { authorization: `Bearer ${TOKEN}`, "content-type": "application/json" };

async function api(method, route, body) {
  const response = await fetch(ORIGIN + route, {
    method,
    headers: auth,
    body: body === undefined ? undefined : JSON.stringify(body),
    signal: AbortSignal.timeout(30000),
  });
  const text = await response.text();
  let parsed = null;
  try { parsed = text ? JSON.parse(text) : null; } catch { parsed = { raw: text }; }
  return { status: response.status, body: parsed };
}

const events = [];
let subscriber = null;
async function subscribe() {
  const controller = new AbortController();
  const response = await fetch(`${ORIGIN}/api/events?cwd=${encodeURIComponent(projectDir)}`, {
    headers: auth, signal: controller.signal,
  });
  if (!response.ok) throw new Error(`SSE svarte ${response.status}`);
  const decoder = new TextDecoder();
  let buffer = "";
  (async () => {
    try {
      for await (const chunk of response.body) {
        buffer += decoder.decode(chunk, { stream: true });
        let index;
        while ((index = buffer.indexOf("\n\n")) >= 0) {
          const block = buffer.slice(0, index);
          buffer = buffer.slice(index + 2);
          for (const line of block.split("\n")) {
            if (!line.startsWith("data: ")) continue;
            try { events.push(JSON.parse(line.slice(6))); } catch { /* ignore */ }
          }
        }
      }
    } catch { /* aborted */ }
  })();
  subscriber = controller;
}

/** Wait for the first event after `from` that matches, returning it or null. */
async function waitFor(predicate, timeoutMs = 15000, from = events.length) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    for (let i = from; i < events.length; i += 1) {
      if (predicate(events[i])) return events[i];
    }
    await sleep(25);
  }
  return null;
}

// SSE frames are delivered asynchronously, so an event from the previous test
// can still be in flight when the next one starts. /api/prompt answers with the
// token of the turn it opened, which is the only safe way to tell this turn's
// terminal event from the previous one's.
let lastSettledToken = 0;
async function waitSettleToken(token, timeoutMs = 20000) {
  if (token == null) {
    const any = await waitFor((candidate) => candidate.type === "turn_settled" &&
      (candidate.token ?? 0) > lastSettledToken, timeoutMs, 0);
    if (any) lastSettledToken = Math.max(lastSettledToken, any.token ?? 0);
    return any;
  }
  const event = await waitFor((candidate) => candidate.type === "turn_settled" &&
    (candidate.token ?? 0) === token, timeoutMs, 0);
  if (event) lastSettledToken = Math.max(lastSettledToken, event.token ?? 0);
  return event;
}
async function waitStalledToken(token, timeoutMs = 25000) {
  return waitFor((candidate) => candidate.type === "turn_stalled" &&
    (candidate.token ?? 0) === token, timeoutMs, 0);
}

async function prompt(text, extra = {}) {
  return api("POST", "/api/prompt", { cwd: projectDir, text, ...extra });
}

async function turnTokenOf(response) {
  return response?.body?.turn?.token ?? null;
}

/** Send a prompt, wait for its turn to settle, and return both parts. */
async function promptAndSettle(text, timeoutMs = 20000) {
  const from = events.length;
  const response = await prompt(text);
  if (response.status !== 200) return { response, settled: null, from, token: null };
  const turn = response.body?.turn;
  if (turn && turn.active === false) {
    // The turn ended before the HTTP answer came back.
    return { response, settled: { type: "turn_settled", token: turn.token, reason: turn.reason, fromResponse: true }, from, token: turn.token };
  }
  const settled = await waitSettleToken(turn?.token, timeoutMs);
  return { response, settled, from, token: turn?.token ?? null };
}

async function state() {
  const { status, body } = await api("GET", `/api/state?cwd=${encodeURIComponent(projectDir)}`);
  return { status, ...(body || {}) };
}

// ---------------------------------------------------------------------------
// Tests
// ---------------------------------------------------------------------------

async function testSingleTurn() {
  section("1. Én tur: status, faser og opprydding");
  const { response, settled, from } = await promptAndSettle("[slow] Hei");
  check("prompt svarer 200", response.status === 200, JSON.stringify(response.body));
  check("turen avsluttes av seg selv", !!settled, "ingen turn_settled");
  check("avslutningsårsak er OMP sin egen terminalramme",
    settled && ["session_settled", "prompt_result", "agent_end"].includes(settled.reason), settled?.reason);

  const phases = new Set(events.slice(from).filter((e) => e.type === "turn_status" && e.active).map((e) => e.phase));
  check("klientene får fase-fremdrift", phases.size > 0, [...phases].join(","));
  check("fasen «generating» rapporteres", phases.has("generating"), [...phases].join(","));

  const after = await state();
  check("state.working er false etter turen", after.state?.working === false, JSON.stringify(after.state?.working));
  check("turn.active er false etter turen", after.turn?.active === false, JSON.stringify(after.turn));
}

async function testTwentyMessages() {
  section("2. Tjue meldinger på rad uten 409");
  let bad = 0;
  let locked = 0;
  const started = Date.now();
  for (let i = 1; i <= 20; i += 1) {
    const { response, settled } = await promptAndSettle(`[fast] Melding ${i}`);
    if (response.status !== 200) {
      bad += 1;
      console.log(`       melding ${i}: ${response.status} ${JSON.stringify(response.body?.error || "")}`);
    }
    if (!settled) locked += 1;
  }
  check("alle 20 meldinger fikk 200", bad === 0, `${bad} avvist`);
  check("alle 20 turer ble avsluttet", locked === 0, `${locked} uten turn_settled`);
  console.log(`       (${Math.round((Date.now() - started) / 100) / 10} s for 20 turer)`);
  const after = await state();
  check("sesjonen er ikke låst etter 20 turer", after.turn?.active === false && after.state?.working === false,
    JSON.stringify({ turn: after.turn, working: after.state?.working }));
}

async function testAbort() {
  section("3. Stopp midt i svaret, så ny melding");
  for (let attempt = 1; attempt <= 2; attempt += 1) {
    const from = events.length;
    const response = await prompt(attempt === 1 ? "[slow] Lang" : "[slow] Lang igjen");
    check(`forsøk ${attempt}: prompt 200`, response.status === 200, JSON.stringify(response.body));
    const delta = await waitFor((event) => event.type === "message_delta", 8000, from);
    check(`forsøk ${attempt}: svaret strømmer før vi stopper`, !!delta);
    const abort = await api("POST", "/api/abort", { cwd: projectDir });
    check(`forsøk ${attempt}: abort svarer 200`, abort.status === 200, JSON.stringify(abort.body));
    const settled = await waitSettleToken(await turnTokenOf(response), 8000);
    check(`forsøk ${attempt}: turen avsluttes av abort`, settled?.reason === "abort", settled?.reason);
    await sleep(400); // let OMP's late terminal frames arrive (stragglers)
    const next = await promptAndSettle("[fast] Ny melding etter stopp");
    check(`forsøk ${attempt}: ny melding godtas etter stopp`, next.response.status === 200,
      JSON.stringify(next.response.body));
    check(`forsøk ${attempt}: den nye turen fullfører`, !!next.settled);
  }
}

async function testAbortBeforeStart() {
  section("4. Stopp før første token");
  const from = events.length;
  const response = await prompt("[quiet] Ingen tokens");
  check("prompt 200", response.status === 200, JSON.stringify(response.body));
  const started = await waitFor((event) => event.type === "agent_start" || event.type === "turn_status", 8000, from);
  check("turen starter", !!started);
  await api("POST", "/api/abort", { cwd: projectDir });
  await sleep(500);
  const next = await promptAndSettle("[fast] Etter tidlig stopp");
  check("ny melding godtas", next.response.status === 200, JSON.stringify(next.response.body));
  check("ny tur fullfører", !!next.settled);
}

async function testLateAckStraggler() {
  section("5. Terminalramme fra forrige tur før OMP har kvittert");
  const { response, settled } = await promptAndSettle("[late-ack] Kvitter sent");
  check("prompt 200", response.status === 200, JSON.stringify(response.body));
  check("turen fullfører", !!settled);
  const settles = events.filter((event) => event.type === "turn_settled");
  const token = settled?.token;
  const forToken = settles.filter((event) => event.token === token);
  check("nøyaktig én avslutning for turen", forToken.length === 1, `${forToken.length} stk`);
  const next = await promptAndSettle("[fast] Etter sen kvittering");
  check("neste melding godtas", next.response.status === 200);
}

async function testStragglersAfterSettle() {
  section("6. Forsinkede rammer etter avsluttet tur");
  const from = events.length;
  const { response, settled } = await promptAndSettle("[straggler] Etterpå");
  check("prompt 200", response.status === 200);
  check("turen avsluttes", !!settled);
  const token = settled?.token;
  await sleep(900); // the fake sends agent_start/agent_end again here
  const lateSettle = events.filter((event) => event.type === "turn_settled" && event.token === token).length;
  check("ingen ny avslutning av samme tur", lateSettle === 1, `${lateSettle} stk`);
  const after = await state();
  check("forsinkede rammer gjenåpner ikke turen", after.turn?.active === false, JSON.stringify(after.turn));
  check("state.working forblir false", after.state?.working === false);
  const next = await promptAndSettle("[fast] Etter forsinkede rammer");
  check("neste melding godtas", next.response.status === 200, JSON.stringify(next.response.body));
}

async function testErrorFrame() {
  section("7. Feilramme fra OMP rydder turen");
  const from = events.length;
  const response = await prompt("[error] Feil");
  check("prompt 200", response.status === 200, JSON.stringify(response.body));
  const settled = await waitSettleToken(await turnTokenOf(response), 8000);
  check("turen avsluttes av feilrammen", settled?.reason === "prompt_error", settled?.reason);
  const next = await promptAndSettle("[fast] Etter feil");
  check("neste melding godtas", next.response.status === 200);
}

/**
 * A tool loop must still be stopped, but only when it is a real repetition.
 * Regression: the guard read `input`/`arguments` while OMP sends `args`, so
 * every call of the same tool looked identical and a normal project read
 * (glob, glob, read, grep) was killed after four calls.
 */
async function testToolLoopGuard() {
  section("9b. Verktøyløkke: ekte gjentakelse stoppes, vanlig lesing slipper gjennom");
  // Real loop: the same call with the same arguments four times.
  const from = events.length;
  const response = await prompt("[tool-loop] Les prosjektet");
  check("prompt 200", response.status === 200, JSON.stringify(response.body));
  const guard = await waitFor((event) => event.type === "loop_guard", 15000, from);
  check("ekte verktøyløkke stoppes", !!guard);
  check("løkkevakten navngir verktøyet", (guard?.toolName || "") === "glob", guard?.toolName);
  check("argumentene er med i varselet", String(guard?.args || "").includes("**/*.gd"), guard?.args);
  const settled = await waitSettleToken(await turnTokenOf(response), 8000);
  check("turen avsluttes som loop_guard", settled?.reason === "loop_guard", settled?.reason);

  // Same tool six times with different arguments: normal project reading.
  const manyFrom = events.length;
  const many = await promptAndSettle("[tool-many] Les prosjektet grundig", 25000);
  check("vanlig lesing fullfører", many.response.status === 200 && !!many.settled, JSON.stringify(many.response.body));
  check("ingen falsk løkke", many.settled?.reason !== "loop_guard", many.settled?.reason);
  const falseGuard = await waitFor((event) => event.type === "loop_guard", 1200, manyFrom);
  check("ingen løkkevarsel ved ulike argumenter", !falseGuard);
}

async function testTextRepetition() {
  section("9c. Tekstgjentakelse: vanlig langt svar og resonnering slipper gjennom");
  // A long answer that quotes a file listing (one line six times) is not a loop.
  const longFrom = events.length;
  const longTurn = await promptAndSettle("[text-long] Skriv en lang forklaring", 25000);
  check("langt svar med gjentatte linjer fullfører", !!longTurn.settled, JSON.stringify(longTurn.response.body));
  check("ingen løkkevarsel for vanlig tekst", !(await waitFor((event) => event.type === "loop_guard", 800, longFrom)));

  // Reasoning may repeat itself; the answer is what matters.
  const thinkFrom = events.length;
  const thinkTurn = await promptAndSettle("[think-repeat] Tenk høyt", 25000);
  check("gjentatt resonnering stopper ikke turen", !!thinkTurn.settled);
  check("ingen løkkevarsel for resonnering", !(await waitFor((event) => event.type === "loop_guard", 800, thinkFrom)));

  // A real text loop must still be stopped.
  const loopFrom = events.length;
  const response = await prompt("[text-loop] Skriv noe");
  const guard = await waitFor((event) => event.type === "loop_guard", 15000, loopFrom);
  check("ekte tekstløkke stoppes", !!guard);
  check("løkkevakten sier hva som gjentok seg", (guard?.kind || "") !== "", guard?.kind);
  await waitSettleToken(await turnTokenOf(response), 8000);
  // Let the abort echo land before the next section, the same way section 9 does.
  const after = await promptAndSettle("[fast] Etter tekstløkke");
  check("ny melding godtas etter tekstløkke", after.response.status === 200, JSON.stringify(after.response.body));
}
async function testHangDetection() {
  section("8. Heng: aktivitetsbasert gjenoppretting");
  const from = events.length;
  const response = await prompt("[quiet] Ingen output");
  check("prompt 200", response.status === 200, JSON.stringify(response.body));
  // A hang is only declared after the slow window plus the hang budget (12 s).
  const token = await turnTokenOf(response);
  const stalled = await waitStalledToken(token, 25000);
  check("heng oppdages uten fast tidsgrense", !!stalled, "ingen turn_stalled");
  check("heng-årsak rapporteres", stalled?.reason === "hang", stalled?.reason);
  const settled = await waitSettleToken(token, 5000);
  check("heng avslutter turen", settled?.reason === "hang", settled?.reason);
  const next = await promptAndSettle("[fast] Etter heng");
  check("ny melding godtas etter heng", next.response.status === 200, JSON.stringify(next.response.body));
}

async function testLoopGuard() {
  section("9. Løkkevakt avslutter turen");
  const from = events.length;
  const response = await prompt("[loop] Skriv noe");
  check("prompt 200", response.status === 200, JSON.stringify(response.body));
  const guard = await waitFor((event) => event.type === "loop_guard", 15000, from);
  check("løkkevakten slår til", !!guard);
  const settled = await waitSettleToken(await turnTokenOf(response), 5000);
  check("løkkevakten avslutter turen", settled?.reason === "loop_guard", settled?.reason);
  const next = await promptAndSettle("[fast] Etter løkkevakt");
  check("«Prøv igjen» godtas", next.response.status === 200, JSON.stringify(next.response.body));
  check("ny tur fullfører", !!next.settled);
}

async function testRetry() {
  section("10. /api/retry starter en ny tur");
  const response = await api("POST", "/api/retry", { cwd: projectDir, prompt: "[fast] Prøv igjen" });
  check("retry svarer 200", response.status === 200, JSON.stringify(response.body));
  const settled = await waitSettleToken(await turnTokenOf(response), 12000);
  check("retry-turen avsluttes", !!settled);
  const next = await promptAndSettle("[fast] Etter retry");
  check("ny melding godtas etter retry", next.response.status === 200);
}

async function testAbortEcho() {
  section("12. Forrige turs sluttsignal etter at ny tur er startet");
  // Reproduces the real race: stop → new message → OMP sends the aborted
  // turn's agent_end/session_settled a few milliseconds later. That frame used
  // to end the *new* turn instantly, and its deltas then looked like orphans.
  for (let attempt = 1; attempt <= 2; attempt += 1) {
    const from = events.length;
    const response = await prompt(`[abort-echo] Prøv ${attempt}`);
    check(`forsøk ${attempt}: prompt 200`, response.status === 200, JSON.stringify(response.body));
    const token = await turnTokenOf(response);
    const settled = await waitSettleToken(token, 10000);
    check(`forsøk ${attempt}: turen fullfører av seg selv`, settled?.reason === "session_settled" || settled?.reason === "prompt_result",
      settled?.reason);
    const streaming = events.slice(from).some((event) => event.type === "message_delta");
    check(`forsøk ${attempt}: svaret ble strømmet til klienten`, streaming);
    await sleep(300);
  }
}

async function testSettings() {
  section("11. Innstillinger fra appene");
  const current = await api("GET", "/api/settings");
  check("GET /api/settings svarer 200", current.status === 200);
  check("bare hvitelistede nøkler kan endres",
    Array.isArray(current.body?.editable) &&
    ["port", "host", "ollamaUrl", "strataUrl", "reasoningLevel", "defaultModel"]
      .every((key) => current.body.editable.includes(key)),
    JSON.stringify(current.body?.editable));
  check("tokenet lekker ikke ut", !JSON.stringify(current.body || {}).includes(TOKEN));
  check("nåværende verdier rapporteres", current.body?.values?.ollamaUrl === "http://127.0.0.1:9",
    JSON.stringify(current.body?.values));

  const unknown = await api("POST", "/api/settings", { token: "hijack" });
  check("ukjente nøkler avvises", unknown.status === 400 && /token/i.test(unknown.body?.error || ""),
    JSON.stringify(unknown.body));

  const badUrl = await api("POST", "/api/settings", { ollamaUrl: "ikke-en-adresse" });
  check("ugyldig adresse avvises", badUrl.status === 400, JSON.stringify(badUrl.body));

  const badPort = await api("POST", "/api/settings", { port: 70000 });
  check("ugyldig port avvises", badPort.status === 400, JSON.stringify(badPort.body));

  const applied = await api("POST", "/api/settings", {
    ollamaUrl: "http://127.0.0.1:11435/",
    strataUrl: "http://127.0.0.1:8081",
    reasoningLevel: "high",
    defaultModel: { provider: "test", modelId: "fake-1" },
  });
  check("gyldige innstillinger lagres", applied.status === 200 && applied.body?.ok === true, JSON.stringify(applied.body));
  check("adresse normaliseres uten skråstrek", applied.body?.values?.ollamaUrl === "http://127.0.0.1:11435",
    applied.body?.values?.ollamaUrl);
  check("resonneringsnivå tas med", applied.body?.values?.reasoningLevel === "high");
  check("standardmodell tas med", applied.body?.values?.defaultModel?.modelId === "fake-1",
    JSON.stringify(applied.body?.values?.defaultModel));

  const saved = JSON.parse(fs.readFileSync(path.join(bridgeDir, "config.json"), "utf8"));
  check("innstillingene skrives til config.json", saved.ollamaUrl === "http://127.0.0.1:11435" &&
    saved.defaultModel?.modelId === "fake-1" && saved.reasoningLevel === "high", JSON.stringify(saved.ollamaUrl));

  const portChange = await api("POST", "/api/settings", { port: 27779 });
  check("portendring krever omstart", portChange.status === 200 &&
    (portChange.body?.restartRequired || []).includes("port"), JSON.stringify(portChange.body));
  check("porten er lagret", JSON.parse(fs.readFileSync(path.join(bridgeDir, "config.json"), "utf8")).port === 27779);

  // Put the port back so the rest of the suite keeps using this bridge.
  await api("POST", "/api/settings", { port: PORT, ollamaUrl: "http://127.0.0.1:9", strataUrl: "http://127.0.0.1:9" });
}

// ---------------------------------------------------------------------------

/**
 * Regression: a long prefill produces no frames for a minute, and the app can
 * send a second prompt while it runs. The stale cleaner used to compare the OMP
 * model id ("llama.cpp/inkling-…") with the resident record ("inkling-…"), never
 * consulted the engine metrics, and then treated a GPU-bound prefill as idle —
 * so a live turn was thrown away after 50 s. A running prefill must answer the
 * second message with TURN_ACTIVE instead.
 */
async function testPrefillIsNotStale() {
  section("13. Prefill uten rammer blir ikke ryddet som fastlåst");
  const first = await prompt("[prefill] Lang kontekst");
  check("prompt 200", first.status === 200, JSON.stringify(first.body));
  const started = await waitFor((event) => event.type === "agent_start" || event.type === "turn_status", 8000, 0);
  check("turen starter", !!started);
  // Longer than TURN_SLOW_MS (2500 ms), well inside TURN_HANG_MS (12000 ms).
  await sleep(4500);
  const second = await prompt("[fast] Mens prefill jobber");
  check("andre melding avvises med TURN_ACTIVE", second.status === 409, JSON.stringify(second.body));
  check("avvisningen har kode TURN_ACTIVE", second.body?.code === "TURN_ACTIVE", String(second.body?.code));
  check("turen er fortsatt aktiv", second.body?.turn?.active === true);
  const phase = String(second.body?.turn?.phase || "");
  check("fasen er prefill", phase === "prefill", phase);
  const stale = events.filter((event) => event.type === "turn_settled" && event.reason === "stale");
  check("ingen tur ble ryddet som fastlåst", stale.length === 0, String(stale.length));
  await api("POST", "/api/abort", { cwd: projectDir });
  await sleep(800);
  const next = await promptAndSettle("[fast] Etter prefill");
  check("ny melding godtas etter Stopp", next.response.status === 200, JSON.stringify(next.response.body));
}
async function main() {
  console.log(`OMPBridge turn-tester — node ${process.version}, port ${PORT}`);
  console.log(`Testmappe: ${root}`);
  startBridge();
  let health = null;
  for (let i = 0; i < 120; i += 1) {
    try {
      const response = await fetch(`${ORIGIN}/api/health`, { headers: auth, signal: AbortSignal.timeout(1000) });
      if (response.ok) { health = await response.json(); break; }
    } catch { /* not up yet */ }
    await sleep(250);
  }
  if (!health) {
    console.log("Bridgen startet ikke. Siste logg:");
    console.log(bridgeLog.slice(-40).join("\n"));
    cleanup();
    process.exit(2);
  }
  console.log(`Bridge ${health.version} kjører (omp: ${health.omp?.available ? "funnet" : "mangler"})`);
  await subscribe();
  await sleep(300);

  try {
    await testSingleTurn();
    await testTwentyMessages();
    await testAbort();
    await testAbortBeforeStart();
    await testLateAckStraggler();
    await testStragglersAfterSettle();
    await testErrorFrame();
    await testLoopGuard();
  await testToolLoopGuard();
  await testTextRepetition();
    await testHangDetection();
    await testRetry();
    await testAbortEcho();
    await testSettings();
    await testPrefillIsNotStale();
  } catch (error) {
    console.log(`\nUventet feil i testkjøringen: ${error.stack}`);
    failures += 1;
  }

  const rejected = events.filter((event) => event.type === "error_409");
  if (rejected.length) check("ingen 409-hendelser", false, String(rejected.length));
  check("ingen ubehandlede 500-svar", !events.some((event) => event.type === "error" && /500/.test(event.message || "")));

  await stopBridge();
  console.log(`\n${failures === 0 ? "ALLE TESTER BESTÅTT" : `${failures} TEST(ER) FEILET`} ` +
    `(${results.filter((r) => r.ok).length}/${results.length})`);
  if (failures) {
    console.log("\nSiste bridgelogg:");
    console.log(bridgeLog.slice(-60).join("\n") || "(ingen stdout-logg)");
    const logFile = path.join(bridgeDir, "bridge.log");
    if (fs.existsSync(logFile)) {
      console.log("\nBridgens loggfil (siste 50 linjer):");
      console.log(fs.readFileSync(logFile, "utf8").split(/\r?\n/).slice(-50).join("\n"));
    }
    console.log(`\nFake-OMP-logg: ${fs.existsSync(fakeLog) ? fs.readFileSync(fakeLog, "utf8") : "(tom)"}`);
    console.log(`Artefakter beholdt i ${root}`);
  } else {
    cleanup();
  }
  process.exit(failures === 0 ? 0 : 1);
}

main().catch((error) => {
  console.log(error.stack || String(error));
  try { bridge?.kill("SIGKILL"); } catch {}
  process.exit(3);
});

