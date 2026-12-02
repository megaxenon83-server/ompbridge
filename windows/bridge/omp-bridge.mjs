#!/usr/bin/env node
/**
 * Nimay OMP Chat Bridge
 * ---------------
 * Exposes the real Oh My Pi (OMP) RPC surface to the Nimay OMP Chat Android app.
 *
 * OMP speaks newline-delimited JSON over stdin/stdout (`omp --mode rpc`).
 * This bridge spawns one OMP process per project folder, keeps it warm,
 * normalises its event stream and re-publishes it over HTTP + Server-Sent
 * Events, protected by a bearer token.
 *
 * No third-party dependencies: Node.js >= 20 only.
 *
 *   node omp-bridge.mjs
 *   node omp-bridge.mjs --port 7777 --host 0.0.0.0
 */
import http from "node:http";
import https from "node:https";
import fs from "node:fs";
import fsp from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import crypto from "node:crypto";
import { createRequire } from "node:module";
import { spawn, exec, execFile, execFileSync, execSync } from "node:child_process";
import { fileURLToPath } from "node:url";

import loopGuard from "./loop-guard.cjs";
import hardware from "./hardware.cjs";
import tlsModule from "./tls.cjs";
import turnModule from "./omp-turn-changes.cjs";
import workspaceModule from "./omp-workspace.cjs";
import adb from "./adb.cjs";
import localModels from "./local-models.cjs";
import machineResources from "./machine-resources.cjs";
import modelCatalogue from "./model-catalogue.cjs";
import providerCatalog from "./provider-catalog.cjs";
/* OMP Desktop turn changes */
const VERSION = "2.20.5";
const HERE = path.dirname(fileURLToPath(import.meta.url));
const turnChanges = turnModule.createTurnChanges(path.join(HERE, "turn-changes"));

/**
 * OMP answers an abort with a terminal frame (agent_end/session_settled). If the
 * user sends the next message immediately, that echo lands inside the new turn and
 * used to settle it as «agent_end» with no answer. Recording the abort lets the
 * terminal-frame handler ignore an echo that arrives before the turn has produced
 * anything.
 */
function noteAbort(runtime) {
  if (!runtime) return;
  runtime.abortEcho = { at: Date.now() };
}

function isAbortEcho(runtime) {
  const echo = runtime?.abortEcho;
  const turn = runtime?.turn;
  if (!echo || !turn) return false;
  if (Date.now() - echo.at > 3000) return false;
  if (turn.openedAt < echo.at) return false;
  return turn.chars === 0 && turn.toolCalls === 0 && turn.thinkingChars === 0;
}
function finishTurn(runtime, anchorToolId) {
  if (!turnChanges.isActive(runtime)) return;
  // A snapshot walks the whole workspace and diffs every changed file, so it is
  // not free. Live cards are still updated during a turn, just not after every
  // single tool call: that used to block the event loop and stall the live
  // stream while OMP was busy.
  if (anchorToolId) {
    const now = Date.now();
    if (runtime.lastTurnCardAt && now - runtime.lastTurnCardAt < 2500) return;
    runtime.lastTurnCardAt = now;
  }
  const finish = () => {
    try {
      const card = turnChanges.finish(runtime, runtime.sessionFile, anchorToolId);
      if (card) runtime.broadcast({ type: "turn_changes", sessionFile: runtime.sessionFile, cwd: runtime.cwd, card });
    } catch (error) { log("warn", "Endringskort: " + error.message); }
  };
  if (runtime.sessionFile) finish();
  else runtime.refreshState().then(finish, () => turnChanges.cancel(runtime));
}

// Resource monitoring state
let prevCpuTimes = null;

async function getResources() {
  // CPU
  const cpus = os.cpus();
  const cpuTimes = cpus.map((c) => c.times);
  const totalIdle = cpuTimes.reduce((sum, t) => sum + t.idle, 0);
  const totalTick = cpuTimes.reduce((sum, t) => sum + t.user + t.nice + t.sys + t.idle + t.irq, 0);

  let cpuPercent = 0;
  if (prevCpuTimes) {
    const idleDelta = totalIdle - prevCpuTimes.idle;
    const totalDelta = totalTick - prevCpuTimes.total;
    cpuPercent = totalDelta > 0 ? Math.round((1 - idleDelta / totalDelta) * 100) : 0;
  }
  prevCpuTimes = { idle: totalIdle, total: totalTick };

  // RAM
  const totalMem = os.totalmem();
  const freeMem = os.freemem();
  const usedMem = totalMem - freeMem;
  const ramPercent = Math.round((usedMem / totalMem) * 100);

  // GPU (via PowerShell performance counters — works for all vendors on Windows 10+)
  let gpuPercent = 0;
  let gpuName = "";
  let gpuMemoryTotal = 0;
  let gpuMemoryUsed = 0;

  try {
    const gpuUtil = execSync(
      'powershell -NoProfile -Command "(Get-Counter \'\\GPU Engine(*)\\Utilization Percentage\' -ErrorAction SilentlyContinue).CounterSamples | Measure-Object -Property CookedValue -Sum | Select-Object -ExpandProperty Sum"',
      { timeout: 3000, windowsHide: true }
    ).toString().trim();
    if (gpuUtil && !isNaN(parseFloat(gpuUtil))) {
      gpuPercent = Math.round(parseFloat(gpuUtil));
    }
  } catch (e) {
    // GPU counter not available
  }

  try {
    const gpuInfo = execSync(
      'powershell -NoProfile -Command "Get-CimInstance Win32_VideoController | Select-Object -First 1 Name, AdapterRAM | ConvertTo-Json"',
      { timeout: 3000, windowsHide: true }
    ).toString().trim();
    const parsed = JSON.parse(gpuInfo);
    gpuName = parsed?.Name || "";
    gpuMemoryTotal = parsed?.AdapterRAM || 0;
  } catch (e) {
    // GPU info not available
  }

  // Try nvidia-smi for more accurate GPU memory (NVIDIA only)
  try {
    const nvidiaOut = execSync(
      'nvidia-smi --query-gpu=memory.used,memory.total --format=csv,noheader,nounits',
      { timeout: 3000, windowsHide: true }
    ).toString().trim();
    const parts = nvidiaOut.split(",").map((s) => s.trim());
    if (parts.length >= 2) {
      gpuMemoryUsed = parseInt(parts[0]) * 1024 * 1024; // MB to bytes
      gpuMemoryTotal = parseInt(parts[1]) * 1024 * 1024;
    }
  } catch (e) {
    // Not NVIDIA or nvidia-smi not available
  }

  return {
    cpu: { percent: Math.max(0, Math.min(100, cpuPercent)), cores: cpus.length },
    ram: { percent: Math.max(0, Math.min(100, ramPercent)), usedBytes: usedMem, totalBytes: totalMem },
    gpu: { percent: Math.max(0, Math.min(100, gpuPercent)), name: gpuName, memoryUsedBytes: gpuMemoryUsed, memoryTotalBytes: gpuMemoryTotal },
    timestamp: Date.now(),
  };
}
/**
 * Where OMP lives. Resolved once at start-up and re-resolved after the guided
 * installation (or when the user points OMP_BIN somewhere new), so installing
 * OMP from the app does not require restarting the bridge.
 */
function resolveOmpBin() {
  // 1. Respect OMP_BIN environment variable — but only while it points at
  // something, so an uninstalled or moved copy cannot shadow a fresh install.
  const envBin = String(process.env.OMP_BIN || "").trim();
  if (envBin) {
    const parts = envBin.includes("|") ? envBin.split("|") : [envBin];
    const exists = parts.every((part) => {
      try { return !/[\\/]/.test(part) || fs.existsSync(part); } catch { return false; }
    });
    if (exists) return envBin;
    // log() is not ready during module start-up, so ignore failures here.
    try { log("warn", `OMP_BIN peker på noe som ikke finnes (${envBin}) – ser etter andre installasjoner.`); } catch {}
  }
  // 1b. Fall back to saved omp-bin.txt next to the bridge
  try {
    const saved = fs.readFileSync(path.join(HERE, "omp-bin.txt"), "utf8").trim();
    if (saved) return saved;
  } catch { /* ignore */ }
  // 1c. The copy our guided install manages
  try {
    const managed = path.join(HERE, "..", "omp", process.platform === "win32" ? "omp.exe" : "omp");
    if (fs.existsSync(managed)) return managed;
  } catch { /* ignore */ }
  // 2. Bun-based OMP (run with bun) - preferred over the broken bun shim
  const bunCliJs = path.join(os.homedir(), ".bun", "install", "global", "node_modules", "@oh-my-pi", "pi-coding-agent", "dist", "cli.js");
  try {
    if (fs.existsSync(bunCliJs)) {
      const bunExe = process.platform === "win32"
        ? path.join(os.homedir(), "AppData", "Local", "Microsoft", "WinGet", "Packages", "Oven-sh.Bun_Microsoft.Winget.Source_8wekyb3d8bbwe", "bun-windows-x64", "bun.exe")
        : "/usr/local/bin/bun";
      if (fs.existsSync(bunExe)) return bunExe + "|" + bunCliJs; // special format: exe|entry
    }
  } catch { /* ignore */ }
  // 3. Search PATH for omp / omp.exe / bun
  const pathEnv = process.env.PATH || "";
  const pathDirs = pathEnv.split(path.delimiter).filter(Boolean);
  const ompNames = process.platform === "win32" ? ["omp.exe", "omp.cmd", "omp.bat", "omp"] : ["omp"];
  for (const dir of pathDirs) {
    for (const name of ompNames) {
      const candidate = path.join(dir, name);
      try {
        if (fs.existsSync(candidate)) return candidate;
      } catch { /* ignore */ }
    }
  }
  // 4. Common npm global install locations
  const npmGlobalCandidates = [
    path.join(os.homedir(), "AppData", "Roaming", "npm", "omp.exe"),
    path.join(os.homedir(), "AppData", "Roaming", "npm", "omp.cmd"),
    path.join(os.homedir(), "AppData", "Roaming", "npm", "omp"),
    path.join(os.homedir(), ".npm-global", "bin", "omp.exe"),
    path.join(os.homedir(), ".npm-global", "bin", "omp"),
    "/usr/local/bin/omp",
    "/usr/bin/omp",
    // The vendor's own default install location on Windows
    path.join(os.homedir(), "AppData", "Local", "omp", "omp.exe"),
  ];
  for (const candidate of npmGlobalCandidates) {
    try {
      if (fs.existsSync(candidate)) return candidate;
    } catch { /* ignore */ }
  }
  // 5. Bun shim location (may be a shim that can't find node_modules)
  const bunShim = path.join(os.homedir(), ".bun", "bin", "omp.exe");
  try {
    if (fs.existsSync(bunShim)) return bunShim;
  } catch { /* ignore */ }
  // 6. Last resort: let the OS resolve "omp" via system PATH instead of a
  // hardcoded, version-specific file that may not exist after an update.
  return "omp";
}

let OMP_BIN = resolveOmpBin();
let _ompBinParts = OMP_BIN.includes("|") ? OMP_BIN.split("|") : [OMP_BIN, null];
let OMP_BIN_EXEC = _ompBinParts[0];
let OMP_BIN_ENTRY = _ompBinParts[1];
let workspace = workspaceModule.createWorkspace(HERE, OMP_BIN_EXEC, OMP_BIN_ENTRY);

/** Re-resolve OMP after an install or a settings change. */
function refreshOmpBin() {
  OMP_BIN = resolveOmpBin();
  _ompBinParts = OMP_BIN.includes("|") ? OMP_BIN.split("|") : [OMP_BIN, null];
  OMP_BIN_EXEC = _ompBinParts[0];
  OMP_BIN_ENTRY = _ompBinParts[1];
  workspace = workspaceModule.createWorkspace(HERE, OMP_BIN_EXEC, OMP_BIN_ENTRY);
  return ompStatus();
}

const OMP_INSTALL_HINT = {
  npm: "npm install -g @oh-my-pi/pi-coding-agent",
  bun: "bun install -g @oh-my-pi/pi-coding-agent",
  url: "https://github.com/can1357/oh-my-pi",
  script: "irm https://omp.sh/install.ps1 | iex",
  text: "Oh My Pi (OMP) mangler. Installer det med knappen «Installer OMP», eller pek OMP_BIN til omp.exe i Innstillinger → Avansert.",
};

function ompStatus() {
  const exe = OMP_BIN_EXEC;
  const entry = OMP_BIN_ENTRY;
  const looksLikePath = /[\\/]/.test(exe);
  const inPath = () => {
    const names = process.platform === "win32" ? ["omp.exe", "omp.cmd", "omp.bat"] : ["omp"];
    for (const dir of (process.env.PATH || "").split(path.delimiter).filter(Boolean)) {
      for (const name of names) {
        try { if (fs.existsSync(path.join(dir, name))) return path.join(dir, name); } catch {}
      }
    }
    return null;
  };
  let available = false;
  let resolved = exe;
  let source = "OMP_BIN";
  if (entry) {
    try { available = fs.existsSync(exe) && fs.existsSync(entry); } catch {}
    source = "bun";
  } else if (looksLikePath) {
    try { available = fs.existsSync(exe); } catch {}
  } else {
    const found = inPath();
    available = !!found;
    if (found) resolved = found;
    source = "PATH";
  }
  return { available, exec: resolved, entry: entry || null, source, version: available ? (ompVersionCache.version || null) : null,
    hint: available ? null : OMP_INSTALL_HINT };
}

// ---------------------------------------------------------------------------
// Guided OMP installation
//
// OMP is a 280 MB native binary, not an npm package we can bundle: the npm
// package needs Bun and pulls 60 MB of dependencies, while the vendor's own
// installer downloads a single executable from a build service that publishes
// its SHA256. This does exactly that, model and machine independent: ask the
// build service for the right binary for this architecture, stream it to a
// temporary file with progress, verify the checksum, move it into place and
// point the bridge at it. No PowerShell policy, no shell, no PATH changes.
// ---------------------------------------------------------------------------

const OMP_BUILD_URL = (process.env.OMPCHAT_OMP_BUILD_URL || "https://build.stencil.so").replace(/\/+$/, "");
const ompVersionCache = { at: 0, version: null };
let ompInstallJob = null;

function ompBuildTarget() {
  if (process.platform === "win32") return process.arch === "arm64" ? "windows-arm64" : "windows-x86_64";
  if (process.platform === "darwin") return process.arch === "arm64" ? "macos-arm64" : "macos-x64";
  return process.arch === "arm64" ? "linux-arm64" : "linux-x64";
}

function ompInstallDir() {
  if (ompInstallDirCache) return ompInstallDirCache;
  // Next to the bridge (i.e. inside the product folder) when that is writable,
  // otherwise the user's own local app data. Never Program Files.
  const candidates = [
    path.join(HERE, "..", "omp"),
    path.join(process.env.LOCALAPPDATA || path.join(HOME, "AppData", "Local"), "Nimay", "OMPBridge", "omp"),
    path.join(HOME, ".local", "share", "omp"),
  ];
  for (const candidate of candidates) {
    try {
      fs.mkdirSync(candidate, { recursive: true });
      fs.accessSync(candidate, fs.constants.W_OK);
      ompInstallDirCache = path.resolve(candidate);
      return ompInstallDirCache;
    } catch { /* try the next one */ }
  }
  ompInstallDirCache = path.join(HERE, "omp");
  return ompInstallDirCache;
}
let ompInstallDirCache = null;

/** Ask the build service which binary this machine should get. */
async function fetchOmpRelease({ version = "" } = {}) {
  const target = ompBuildTarget();
  const route = version
    ? `${OMP_BUILD_URL}/api/products/omp/versions/${encodeURIComponent(version)}/${target}`
    : `${OMP_BUILD_URL}/api/products/omp/latest/${target}?channel=stable`;
  const response = await fetch(route, { signal: AbortSignal.timeout(20000), headers: { accept: "application/json" } });
  if (!response.ok) throw new Error(`OMP-byggeserveren svarte ${response.status}. Sjekk internettforbindelsen.`);
  const data = await response.json();
  const file = data?.file || {};
  const download = String(data?.download || "");
  const sha256 = String(file.sha256 || "").toLowerCase();
  if (!download || !/^[0-9a-f]{64}$/.test(sha256)) {
    throw new Error("OMP-byggeserveren returnerte ikke en nedlasting med sjekksum.");
  }
  if (!/^https:/i.test(download) && !/^http:\/\/(127\.0\.0\.1|localhost)\b/i.test(download)) {
    throw new Error("Nedlastingsadressen fra byggeserveren er ikke HTTPS.");
  }
  return { version: String(data?.build?.version || data?.version || ""), download, sha256,
    size: Number(file.size || 0), name: String(file.name || ""), target };
}

function setOmpInstallJob(patch) {
  if (!ompInstallJob) return;
  Object.assign(ompInstallJob, patch, { at: Date.now() });
  const event = { type: "omp_install", ...ompInstallJob };
  for (const runtime of runtimes.values()) runtime.broadcast(event);
  globalBroadcast(event);
  log("info", `OMP-installasjon: ${ompInstallJob.stage}${ompInstallJob.percent != null ? ` ${ompInstallJob.percent} %` : ""}` +
    (ompInstallJob.error ? ` – ${ompInstallJob.error}` : ""));
}

async function downloadFile(url, destination, onProgress, { timeoutMs = 1800000 } = {}) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetch(url, { signal: controller.signal, redirect: "follow" });
    if (!response.ok || !response.body) throw new Error(`Nedlastingen feilet (HTTP ${response.status}).`);
    const total = Number(response.headers.get("content-length") || 0);
    const hash = crypto.createHash("sha256");
    const out = fs.createWriteStream(destination);
    let received = 0;
    try {
      for await (const chunk of response.body) {
        hash.update(chunk);
        received += chunk.length;
        if (!out.write(chunk)) await new Promise((resolve) => out.once("drain", resolve));
        onProgress?.(received, total);
      }
    } finally {
      await new Promise((resolve, reject) => out.end((error) => error ? reject(error) : resolve()));
    }
    return { sha256: hash.digest("hex"), bytes: received, total };
  } finally {
    clearTimeout(timer);
  }
}

function ompVersionOf(exe) {
  return new Promise((resolve) => {
    try {
      const child = spawn(exe, ["--version"], { windowsHide: true, stdio: ["ignore", "pipe", "ignore"] });
      let text = "";
      const timer = setTimeout(() => { try { child.kill("SIGKILL"); } catch {} resolve(null); }, 20000);
      child.stdout.setEncoding("utf8");
      child.stdout.on("data", (chunk) => { text += chunk; });
      child.on("error", () => { clearTimeout(timer); resolve(null); });
      child.on("exit", () => {
        clearTimeout(timer);
        const match = String(text).match(/(\d+\.\d+\.\d+)/);
        resolve(match ? match[1] : null);
      });
    } catch { resolve(null); }
  });
}

/**
 * Run the guided installation in the background so the HTTP call can answer at
 * once: a 280 MB download can take minutes on a slow line, and both clients
 * follow it through `omp_install` events.
 */
function startOmpInstall({ version = "", force = false } = {}) {
  if (ompInstallJob?.state === "running") return ompInstallJob;
  ompInstallJob = {
    id: crypto.randomUUID(),
    state: "running",
    stage: "resolving",
    percent: 0,
    bytes: 0,
    total: 0,
    version: version || null,
    installDir: ompInstallDir(),
    startedAt: Date.now(),
    at: Date.now(),
    error: null,
  };
  const job = ompInstallJob;
  setOmpInstallJob({});
  (async () => {
    let temporary = "";
    try {
      if (!force && ompStatus().available) {
        setOmpInstallJob({ state: "done", stage: "done", percent: 100, alreadyInstalled: true });
        return;
      }
      const release = await fetchOmpRelease({ version });
      const dir = job.installDir;
      fs.mkdirSync(dir, { recursive: true });
      const target = path.join(dir, IS_WINDOWS ? "omp.exe" : "omp");
      temporary = path.join(dir, ".omp.download" + (IS_WINDOWS ? ".exe" : ""));
      setOmpInstallJob({ stage: "downloading", version: release.version, percent: 0, bytes: 0, total: release.size });
      // Replacing a running binary fails on Windows: stop the runtimes first.
      for (const runtime of [...runtimes.values()]) {
        try { await runtime.stop(); } catch {}
      }
      let lastAt = 0;
      const { sha256, bytes } = await downloadFile(release.download, temporary, (received, total) => {
        const now = Date.now();
        const percent = total ? Math.min(99, Math.round((received / total) * 100)) : 0;
        if (now - lastAt < 500 && percent < 99) return;
        lastAt = now;
        setOmpInstallJob({ percent, bytes: received, total: total || release.size });
      });
      setOmpInstallJob({ stage: "verifying", percent: 100, bytes, sha256 });
      if (sha256 !== release.sha256) {
        throw new Error(`Sjekksummen stemte ikke (forventet ${release.sha256.slice(0, 12)}…, fikk ${sha256.slice(0, 12)}…).`);
      }
      setOmpInstallJob({ stage: "installing" });
      fs.renameSync(temporary, target);
      fs.writeFileSync(path.join(HERE, "omp-bin.txt"), target);
      refreshOmpBin();
      const reported = await ompVersionOf(target);
      ompVersionCache.version = reported || release.version;
      ompVersionCache.at = Date.now();
      const status = ompStatus();
      if (!status.available) throw new Error("OMP ble lastet ned, men bridgen fant den ikke etterpå.");
      setOmpInstallJob({ state: "done", stage: "done", percent: 100, version: reported || release.version,
        bytes, alreadyInstalled: false });
      log("info", `OMP ${reported || release.version} installert i ${target}`);
      for (const runtime of runtimes.values()) {
        runtime.broadcast({ type: "backend", status: "ready", cwd: runtime.cwd });
      }
    } catch (error) {
      try { if (temporary) fs.rmSync(temporary, { force: true }); } catch {}
      setOmpInstallJob({ state: "failed", stage: "failed", error: String(error?.message || error) });
    }
  })();
  return job;
}

function privatePeer(address) {
  if (!address) return false;
  const raw = String(address).replace(/^::ffff:/, "");
  if (raw === "::1" || raw === "127.0.0.1") return true;
  if (raw.startsWith("127.") || raw.startsWith("10.") || raw.startsWith("192.168.")) return true;
  if (raw.startsWith("169.254.")) return false;
  const m = raw.match(/^172\.(\d+)\./);
  if (m && Number(m[1]) >= 16 && Number(m[1]) <= 31) return true;
  if (/^(fc|fd|fe80)/i.test(raw)) return true;
  const cg = raw.match(/^100\.(\d+)\./);
  if (cg && Number(cg[1]) >= 64 && Number(cg[1]) <= 127) return true;
  return false;
}

function pairingAddresses() {
  const all = [];
  for (const [name, infos] of Object.entries(os.networkInterfaces())) {
    for (const info of infos || []) {
      if (!info || info.internal) continue;
      const family = info.family === 4 || info.family === "IPv4";
      if (!family) continue;
      const ip = info.address;
      if (!ip || ip.startsWith("169.254.")) continue;
      const tailscale = /^100\.(\d+)\./.test(ip);
      const lan = /^(10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.)/.test(ip);
      if (!tailscale && !lan) continue;
      all.push({ name, address: ip, kind: tailscale ? "tailscale" : "lan" });
    }
  }
  const score = (a) => (a.kind === "lan" ? 2 : 1);
  all.sort((a, b) => score(b) - score(a));
  return all;
}
const HOME = os.homedir();
let SESSIONS_ROOT = path.join(HOME, ".omp", "agent", "sessions");
let TRASH_ROOT = path.join(SESSIONS_ROOT, "_ompchat-trash");
let PROJECTS_FILE = path.join(HOME, ".omp", "agent", "omp-projects.json");

// ---------------------------------------------------------------------------
// Path helpers
//
// A stored path is only a working directory when it is absolute and exists.
// "C:" is a drive-relative stub, not a folder, and must never be shown or used
// as a project. Casing is preserved where OMP compares paths verbatim.
// ---------------------------------------------------------------------------

const IS_WINDOWS = process.platform === "win32";

function isAbsoluteDirPath(value) {
  if (typeof value !== "string") return false;
  const trimmed = value.trim();
  if (!trimmed) return false;
  if (/^[A-Za-z]:$/.test(trimmed)) return false;
  if (IS_WINDOWS) {
    return /^[A-Za-z]:[\\/]/.test(trimmed) || /^\\\\[^\\]+\\/.test(trimmed);
  }
  return trimmed.startsWith("/");
}

/** The path exactly as given (casing preserved) when it is an existing folder. */
function clientPath(value) {
  if (typeof value !== "string" || !value.trim() || value.includes("\0")) return null;
  if (process.platform === "win32") {
    // Reject device namespaces and drive-relative paths.
    if (/^[\\/]{2}[?.][\\/]/.test(value)) return null;
    if (!/^(?:[A-Za-z]:[\\/]|[\\/]{2}[^\\/]+[\\/][^\\/]+)/.test(value)) return null;
  } else if (!path.isAbsolute(value)) return null;
  return path.resolve(value);
}

function existingDir(value) {
  if (!isAbsoluteDirPath(value)) return "";
  const resolved = path.resolve(value.trim());
  try {
    if (!fs.statSync(resolved).isDirectory()) return "";
  } catch {
    return "";
  }
  try { return fs.realpathSync.native(resolved); }
  catch { return resolved; }
}

/** Canonical spelling of an existing folder (real casing on Windows). */
function canonicalDir(value) {
  return existingDir(value);
}

/** Windows paths compare case-insensitively; other platforms stay exact. */
function samePath(a, b) {
  if (!a || !b) return false;
  const left = path.resolve(String(a).trim());
  const right = path.resolve(String(b).trim());
  return IS_WINDOWS ? left.toLowerCase() === right.toLowerCase() : left === right;
}

// ---------------------------------------------------------------------------
// Config
// ---------------------------------------------------------------------------

/** Keep the pairing token readable only by this Windows account. */
function hardenConfigAcl() {
  if (process.platform !== "win32") return;
  const file = path.join(HERE, "config.json");
  if (!fs.existsSync(file)) return;
  const user = process.env.USERNAME || os.userInfo().username;
  try {
    execFileSync("icacls", [file, "/inheritance:r", "/grant:r", `${user}:F`], { windowsHide: true, stdio: "ignore" });
  } catch { /* ACL hardening is best effort; the bridge still works without it */ }
}

function readConfig() {
  const file = path.join(HERE, "config.json");
  let cfg = {};
  try {
    // Notepad and PowerShell's `Set-Content -Encoding UTF8` prepend a BOM on
    // Windows, which JSON.parse rejects. Strip it instead of silently falling
    // back to defaults (that used to rotate the pairing token).
    const raw = fs.readFileSync(file, "utf8").replace(/^\uFEFF/, "");
    cfg = JSON.parse(raw);
    hardenConfigAcl();
  } catch {
    cfg = {};
  }
  const merged = {
    port: Number(process.env.OMPCHAT_BRIDGE_PORT || cfg.port || 27778),
    host: process.env.OMPCHAT_BRIDGE_HOST || cfg.host || "0.0.0.0",
    token: process.env.OMPCHAT_BRIDGE_TOKEN || cfg.token || "",
    // TLS is on by default: a self-signed certificate is created on first start
    // and its fingerprint is delivered in the QR pairing payload. HTTP keeps
    // working on `port` for the local machine and already-paired clients.
    tls: cfg.tls !== false,
    httpsPort: Number(process.env.OMPCHAT_BRIDGE_HTTPS_PORT || cfg.httpsPort || (Number(process.env.OMPCHAT_BRIDGE_PORT || cfg.port || 27778) + 1)),
    approvalMode: cfg.approvalMode || "always-ask",
    reasoningLevel: cfg.reasoningLevel || "normal",
    // Model applied to new conversations when set from the apps.
    defaultModel: cfg.defaultModel && typeof cfg.defaultModel === "object" && cfg.defaultModel.provider && cfg.defaultModel.modelId
      ? { provider: String(cfg.defaultModel.provider), modelId: String(cfg.defaultModel.modelId) }
      : null,
    approved: Array.isArray(cfg.approved) ? cfg.approved : [],
    allowBash: cfg.allowBash !== false,
    ollamaUrl: String(cfg.ollamaUrl || process.env.OMPCHAT_OLLAMA_URL || "http://127.0.0.1:11434").replace(/\/+$/, ""),
    strataUrl: String(cfg.strataUrl || process.env.OMPCHAT_STRATA_URL || "http://127.0.0.1:8080").replace(/\/+$/, ""),
    allowPublic: cfg.allowPublic === true,
    projectRoots: Array.isArray(cfg.projectRoots) && cfg.projectRoots.length
      ? cfg.projectRoots
      : [
          path.join(HOME, "Documents"),
          path.join(HOME, "source"),
          path.join(HOME, "projects"),
        ],
    providers: cfg.providers && typeof cfg.providers === "object" ? cfg.providers : {},
    maxChildren: Number(cfg.maxChildren || 4),
    idleMinutes: Number(cfg.idleMinutes || 90),
    projectsFile: cfg.projectsFile || "",
    sessionDir: cfg.sessionDir || "",
    wol: cfg.wol || {},
    // Nimay-assistenten. Standard er stemmemotoren paa samme maskin, slik at
    // ingen adresse maa oppgis. Annet sted velges ved installasjon eller senere,
    // og da er det bare `url` som endres.
    assistant: {
      url: String(cfg.assistant?.url || process.env.NIMAY_URL || "http://127.0.0.1:8088"),
      navn: String(cfg.assistant?.navn || process.env.NIMAY_NAVN || "eier"),
      pin: String(cfg.assistant?.pin || process.env.NIMAY_PIN || ""),
      // Foretrukket: token fra paring (se `POST /assistant/pair`). Da trengs
      // ingen PIN, og ingenting hemmelig staar i klartekst i config.json.
      token: String(cfg.assistant?.token || process.env.NIMAY_TOKEN || ""),
      voice: String(cfg.assistant?.voice || (cfg.assistant && cfg.assistant.voice_id) || "kvinne_varm"),
      idleMinutes: Number(cfg.assistant?.idleMinutes || 2),
      // Modellen assistenten bruker. Lastes inn med en gang talemodus starter.
      model: String(cfg.assistant?.model || process.env.NIMAY_MODEL || "qwen3.5:4b-q8_0"),
      // Kommando som starter talemotoren hvis den ikke svarer (valgfri).
      startCommand: String(cfg.assistant?.startCommand || process.env.NIMAY_START || ""),
    },
  };
  if (!merged.token) {
    merged.token = crypto.randomBytes(24).toString("hex");
  }
  // Persist so the printed pairing QR survives restarts.
  try {
    fs.writeFileSync(file, JSON.stringify({ ...merged, token: merged.token }, null, 2), { mode: 0o600 });
  } catch (error) {
    // log() is not usable yet (logLines is declared further down), and a
    // read-only install directory must not abort the bridge: the token stays
    // in memory and pairing still works for this run.
    console.warn(`could not persist bridge config: ${error.message}`);
  }
  return merged;
}

const CONFIG = readConfig();
// Apply config overrides for session/project paths
if (CONFIG.sessionDir) SESSIONS_ROOT = path.resolve(CONFIG.sessionDir);
if (CONFIG.projectsFile) PROJECTS_FILE = path.resolve(CONFIG.projectsFile);

// --------------------------------------------------------------- assistenten
// Broen snakker med Nimay-stemmetjeneren over HTTP. Motoren kan kjore paa denne
// maskinen (standard) eller paa en annen; alt som skiller er `url` i konfig.
const ASSISTANT = {
  url: String(CONFIG.assistant.url || "http://127.0.0.1:8088").replace(/\/+$/, ""),
  navn: String(CONFIG.assistant.navn || "eier"),
  pin: String(CONFIG.assistant.pin || ""),
  token: String(CONFIG.assistant.token || ""),
  voice: String(CONFIG.assistant.voice || "kvinne_varm"),
  idleMinutes: Math.max(1, Number(CONFIG.assistant.idleMinutes) || 2),
  model: String(CONFIG.assistant.model || ""),
  numCtx: Math.max(16384, Number(CONFIG.assistant.numCtx) || 32768),
  unloadVoiceOnIdle: CONFIG.assistant?.unloadVoiceOnIdle === true,
  startCommand: String(CONFIG.assistant.startCommand || ""),
  startCwd: String(CONFIG.assistant.startCwd || ""),
};
const assistantState = { token: ASSISTANT.token, warmUntil: 0, lastUsed: 0, lastError: "", unloadedServers: [], wasRunning: [] };
let assistantIdleTimer = null;

function assistantWarm() {
  return Date.now() < assistantState.warmUntil;
}

function assistantTouch() {
  assistantState.warmUntil = Date.now() + ASSISTANT.idleMinutes * 60_000;
  assistantState.lastUsed = Date.now();
  assistantState.lastError = "";
  scheduleAssistantIdle();
}

/** Slipper assistentmodellen naar talemodus er over, saa kortet blir ledig. */
async function unloadAssistantModel() {
  if (!ASSISTANT.model) return false;
  try {
    await fetch(CONFIG.ollamaUrl + "/api/generate", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ model: ASSISTANT.model, keep_alive: 0 }),
      signal: AbortSignal.timeout(15000),
    });
    return true;
  } catch {
    return false;
  }
}

/**
 * Naar de to minuttene er ute: last ut talemotoren og gi plassen tilbake til
 * OMP-serverne vi tok den fra. Kalles av en liten vakt hvert 15. sekund.
 */
async function endAssistantIdle() {
  if (!assistantState.warmUntil || Date.now() < assistantState.warmUntil) return;
  // En paagaaende runde skal aldri avbrytes av at vinduet utloep: da lastet vi
  // ut modellen midt i svaret, og svaret tok 88 sekunder i stedet for 2.
  for (const runtime of runtimes.values()) {
    if (sessionActivity(runtime)) {
      assistantTouch();
      log("debug", "Talemodus holdes varm: en runde paagaar");
      return;
    }
  }
  assistantState.warmUntil = 0;
  if (assistantIdleTimer) {
    clearInterval(assistantIdleTimer);
    assistantIdleTimer = null;
  }
  let unloaded = false;
  // Slipp spraakmodellen forst - da blir det plass til aa beholde stemmen varm,
  // og neste talesamtale starter paa et par sekunder i stedet for tjueto.
  const modelDropped = await unloadAssistantModel();
  let keepVoice = !ASSISTANT.unloadVoiceOnIdle;
  if (keepVoice) {
    await new Promise((done) => setTimeout(done, 600));
    const used = await gpuUsedMbAny();
    const total = gpuTotalMbFast();
    if (used != null && total != null && total - used < 6000) {
      keepVoice = false;
      log("info", `Slipper stemmemodellen: OMP trenger plassen (${total - used} MiB ledig)`);
    }
  }
  if (!keepVoice) {
    try {
      unloaded = await releaseVoiceEngine("idle");
    } catch {
      // motoren kan allerede ha sluppet modellen
    }
  }
  const restarted = [];
  for (const id of assistantState.wasRunning.slice()) {
    const server = (localModels.loadManagedServers() || []).find((item) => item.id === id);
    if (!server) continue;
    try {
      await localModels.startManagedServer(server);
      restarted.push(id);
    } catch (error) {
      log("warn", `Kunne ikke starte ${id} igjen: ${error.message}`);
    }
  }
  assistantState.unloadedServers = [];
  assistantState.wasRunning = [];
  log("info", `Talemodus utloep: talemotor ${unloaded ? "lastet ut" : "var ikke lastet"}` +
    `${modelDropped ? ", assistentmodellen sluppet" : ""}` +
    `${restarted.length ? `; startet ${restarted.join(", ")}` : ""}`);
}

function scheduleAssistantIdle() {
  if (assistantIdleTimer) return;
  assistantIdleTimer = setInterval(() => { endAssistantIdle().catch(() => {}); }, 15_000);
  if (assistantIdleTimer.unref) assistantIdleTimer.unref();
}

function assistantHost() {
  try { return new URL(ASSISTANT.url).host; } catch { return ASSISTANT.url; }
}

async function assistantHealth(timeoutMs = 1500) {
  try {
    const res = await fetch(ASSISTANT.url + "/api/health", { signal: AbortSignal.timeout(timeoutMs) });
    if (!res.ok) return { reachable: false, error: `HTTP ${res.status}` };
    const data = await res.json();
    return { reachable: true, ...data };
  } catch (error) {
    return { reachable: false, error: error.message };
  }
}

async function assistantToken(force = false) {
  if (!force && assistantState.token) return assistantState.token;
  if (!ASSISTANT.pin) {
    throw new Error(ASSISTANT.token
      ? "tjenesten avviste token - par om igjen"
      : "assistenten er ikke paret");
  }
  const res = await fetch(ASSISTANT.url + "/api/login", {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({ navn: ASSISTANT.navn, pin: ASSISTANT.pin }),
    signal: AbortSignal.timeout(8000),
  });
  if (!res.ok) throw new Error(`innlogging feilet (HTTP ${res.status})`);
  const data = await res.json();
  const token = String(data.token || "");
  if (!token) throw new Error("assistenten svarte uten token");
  assistantState.token = token;
  return token;
}

async function assistantFetch(pathname, options = {}, retry = true) {
  const token = await assistantToken(false);
  const res = await fetch(ASSISTANT.url + pathname, {
    ...options,
    headers: { ...(options.headers || {}), authorization: `Bearer ${token}` },
    signal: options.signal || AbortSignal.timeout(options.timeoutMs || 120000),
  });
  if (res.status === 401 && retry) {
    assistantState.token = "";
    return assistantFetch(pathname, options, false);
  }
  return res;
}

/** Hvor mye VRAM som er i bruk akkurat na, i MiB. */
async function gpuUsedMb() {
  try {
    const snap = await getResources();
    const bytes = snap && snap.gpu ? snap.gpu.memoryUsedBytes : null;
    return bytes ? Math.round(bytes / 1048576) : null;
  } catch {
    return null;
  }
}

/**
 * Rask VRAM-avlesning. getResources() kjorer PowerShell synkront og bruker
 * 2-3 sekunder, saa den kan ikke brukes i en poll-lokke. nvidia-smi svarer
 * paa rundt 60 ms, og vi cacher i et halvt sekund.
 */
let gpuFastCache = { at: 0, mb: null };
function gpuUsedMbFast() {
  const now = Date.now();
  if (now - gpuFastCache.at < 500) return gpuFastCache.mb;
  try {
    const out = execFileSync(
      "nvidia-smi",
      ["--query-gpu=memory.used", "--format=csv,noheader,nounits"],
      { timeout: 3000, windowsHide: true },
    );
    const value = parseInt(String(out).trim().split(/\r?\n/)[0], 10);
    if (Number.isFinite(value)) {
      gpuFastCache = { at: now, mb: value };
      return value;
    }
  } catch {
    // ikke NVIDIA, eller nvidia-smi mangler
  }
  gpuFastCache = { at: now, mb: null };
  return null;
}

/**
 * Slipper stemmemodellen og sjekker at VRAM faktisk blir ledig. PyTorch gir
 * ikke alltid blokkene tilbake, selv ikke med empty_cache - da holder prosessen
 * 7 GB selv om den sier at modellen er sluppet, og OMP faar ikke plass til aa
 * svare. Da stopper vi prosessen; den startes igjen ved neste talestart.
 */
async function releaseVoiceEngine(reason) {
  const before = await gpuUsedMbAny();
  try {
    await assistantFetch("/api/unload", { method: "POST", timeoutMs: 30000 });
  } catch {
    // motoren kan allerede ha sluppet modellen
  }
  await new Promise((done) => setTimeout(done, 1200));
  const after = await gpuUsedMbAny();
  const freed = before != null && after != null ? before - after : null;
  if (freed != null && freed < 800) {
    const pid = pidOnPort(ASSISTANT.url);
    if (pid) {
      try {
        process.kill(pid);
        log("info", `Stoppet talemotoren (pid ${pid}): slapp ikke VRAM (${freed} MiB frigjort, ${reason})`);
        for (let i = 0; i < 20; i += 1) {
          await new Promise((done) => setTimeout(done, 250));
          const now = await gpuUsedMbAny();
          if (now == null || before == null || before - now >= 3000) break;
        }
        return true;
      } catch (error) {
        log("warn", `Kunne ikke stoppe talemotoren: ${error.message}`);
      }
    }
  }
  return freed == null || freed >= 800;
}

/**
 * Soerger for at talemotoren svarer for vi videresender et tale-kall.
 * Den kan ha blitt stoppet for aa gi OMP plass til spraakmodellen, og da
 * feiler transkribering og opplesing i stillhet - appen faar tomt svar og gaar
 * tilbake til «Lytter» uten at noe skjedde.
 */
async function ensureAssistantAwake() {
  const health = await assistantHealth(4000);
  if (health.reachable) return health;
  log("info", "Talemotoren svarer ikke - starter den");
  const engine = await ensureAssistantEngine();
  return engine.health;
}

/** Total VRAM i MiB, eller null hvis den ikke kan leses. */
function pidOnPort(url) {
  try {
    const port = Number(new URL(url).port || 80);
    const out = execFileSync("netstat", ["-ano", "-p", "TCP"], { timeout: 4000, windowsHide: true }).toString();
    for (const line of out.split(/\r?\n/)) {
      const parts = line.trim().split(/\s+/);
      if (parts.length < 5) continue;
      if (!parts[1].endsWith(":" + port)) continue;
      if (!/LISTENING/i.test(parts[3])) continue;
      const pid = Number(parts[4]);
      if (Number.isFinite(pid) && pid > 4) return pid;
    }
  } catch {
    // netstat utilgjengelig
  }
  return null;
}
let gpuTotalCache = { at: 0, mb: null };
function gpuTotalMbFast() {
  const now = Date.now();
  if (now - gpuTotalCache.at < 60_000) return gpuTotalCache.mb;
  try {
    const out = execFileSync(
      "nvidia-smi",
      ["--query-gpu=memory.total", "--format=csv,noheader,nounits"],
      { timeout: 3000, windowsHide: true },
    );
    const value = parseInt(String(out).trim().split(/\r?\n/)[0], 10);
    if (Number.isFinite(value)) {
      gpuTotalCache = { at: now, mb: value };
      return value;
    }
  } catch {
    // ikke NVIDIA
  }
  gpuTotalCache = { at: now, mb: null };
  return null;
}
async function gpuUsedMbAny() {
  const fast = gpuUsedMbFast();
  return fast != null ? fast : await gpuUsedMb();
}

/**
 * Fast regel: naar taleknappen trykkes skal alt som ligger i VRAM ut med en gang,
 * slik at talemotoren og assistentmodellen faar plassen. Vi bruker hver servers
 * egen utlastingsmekanisme (unloadManagedModel), som taler baade med PolyStrata
 * (/v1/unload) og Ollama (keep_alive 0) - aldri lose POST-er mot API-ene.
 */
async function releaseAllVram() {
  const released = [];
  assistantState.unloadedServers = [];
  assistantState.wasRunning = [];
  let servers = [];
  try {
    servers = localModels.loadManagedServers() || [];
  } catch {
    servers = [];
  }
  for (const server of servers) {
    try {
      // Assistentens egen modell skal bli staaende - den er en av dem vi vil ha.
      if (ASSISTANT.model && server.modelId === ASSISTANT.model) continue;
      const s0 = Date.now();
      const status = await localModels.serverStatus(server).catch(() => null);
      const s1 = Date.now();
      if (status && status.running) assistantState.wasRunning.push(server.id);
      if (status && status.loaded === false && !status.running) continue;
      try {
        await localModels.cancelManaged(server);
      } catch {
        // ingen aktiv runde aa avbryte
      }
      const s2 = Date.now();
      const ok = await localModels.unloadManagedModel(server);
      const s3 = Date.now();
      log("info", `VRAM-ut ${server.id}: status ${s1 - s0} ms, cancel ${s2 - s1} ms, unload ${s3 - s2} ms (${ok})`);
      if (ok) {
        released.push({ engine: server.engine || server.provider, model: server.modelId || server.id });
        assistantState.unloadedServers.push(server.id);
      }
    } catch (error) {
      log("warn", `Kunne ikke laste ut ${server.id}: ${error.message}`);
    }
  }
  // Ollama-modeller som ikke staar i managed-listen
  try {
    const ps = await (await fetch(CONFIG.ollamaUrl + "/api/ps", { signal: AbortSignal.timeout(1500) })).json();
    for (const item of ps.models || []) {
      const name = item.name || item.model;
      if (!name) continue;
      if (ASSISTANT.model && name === ASSISTANT.model) continue;
      try {
        await fetch(CONFIG.ollamaUrl + "/api/generate", {
          method: "POST",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({ model: name, keep_alive: 0 }),
          signal: AbortSignal.timeout(8000),
        });
        released.push({ engine: "ollama", model: name });
      } catch {
        // modellen ble kanskje allerede sluppet
      }
    }
  } catch {
    // Ollama kjoerer ikke
  }
  // Noen servere (PolyStrata har vist dette) svarer «unloaded» men beholder
  // minnet i prosessen. Da stopper vi prosessen og venter til kortet faktisk
  // er ledig - ellers faar ikke assistentmodellen plass.
  let held = await gpuUsedMbAny();
  // En server kan melde at modellen er lastet ut og likevel holde minnet.
  // Vi stopper bare servere vi faktisk provide aa laste ut, og bare naar det
  // fortsatt ligger mye i VRAM.
  const stoppable = servers.filter((server) =>
    server.control && server.control.stop && assistantState.unloadedServers.includes(server.id));
  if (held != null && held > 4000 && stoppable.length) {
    for (const server of stoppable) {
      try {
        await localModels.stopManagedServer(server);
        released.push({ engine: server.engine || server.provider, model: server.modelId || server.id, via: "stop" });
        log("info", `Stoppet ${server.id}: den holdt fortsatt ${held} MiB VRAM`);
      } catch (error) {
        log("warn", `Kunne ikke stoppe ${server.id}: ${error.message}`);
      }
    }
  }
  // Vent til nivået slutter aa falle, ikke til en fast grense: assistent-
  // modellen skal faa bli staaende, og da blir «under 4000 MiB» aldri sant.
  let previous = held;
  for (let i = 0; i < 24; i += 1) {
    await new Promise((done) => setTimeout(done, 250));
    const now = await gpuUsedMbAny();
    if (now == null) break;
    if (previous != null && now >= previous - 50) break;
    previous = now;
  }
  return released;
}

/** Stopper talemotorer som ikke er den som lytter paa porten. */
function killStaleVoiceEngines() {
  try {
    const keep = pidOnPort(ASSISTANT.url);
    const out = execFileSync("powershell", ["-NoProfile", "-Command",
      "Get-CimInstance Win32_Process -Filter \"Name='python.exe'\" | " +
      "Where-Object { $_.CommandLine -like '*nimay.voice_server*' } | " +
      "ForEach-Object { $_.ProcessId }",
    ], { timeout: 20000, windowsHide: true }).toString();
    const pids = out.split(/\s+/).map((v) => Number(v))
      .filter((v) => Number.isFinite(v) && v > 4 && v !== keep);
    if (!pids.length) return 0;
    for (const pid of pids) {
      try { process.kill(pid); } catch { /* allerede borte */ }
    }
    log("info", `Stoppet ${pids.length} ekstra talemotor(er); beholder ${keep ?? "ingen"}`);
    return pids.length;
  } catch {
    return 0;
  }
}

/** En start om gangen - ellers starter hvert kall sin egen motor. */
let engineStarting = null;

async function ensureAssistantEngine() {
  // Flere samtidige kall (start, transkribering, opplesing) skal vente paa
  // samme start. Uten dette startet hvert kall sin egen motor mens den forrige
  // fortsatt lastet - det ga seks prosesser og 13 GB brukt.
  if (engineStarting) return engineStarting;
  engineStarting = (async () => {
    // Forste helsesjekk taalmodig: talemotoren bruker minutter paa aa laste
    // stemmemodellen forste gang, og svarer ikke mens den holder paa.
  const health = await assistantHealth(20000);
  if (health.reachable) return { started: false, health };
  if (!ASSISTANT.startCommand) return { started: false, health };
  // Rydd bort motorer som ble staaende fra et tidligere startforsok.
  killStaleVoiceEngines();
  await new Promise((done) => setTimeout(done, 500));
  try {
    const child = spawn(ASSISTANT.startCommand, {
      shell: true,
      detached: true,
      stdio: "ignore",
      windowsHide: true,
      // Modulen ligger i prosjektmappen, saa vi maa starte der.
      cwd: ASSISTANT.startCwd || undefined,
    });
    child.unref();
    log("info", "Starter talemotoren");
  } catch (error) {
    return { started: false, health, error: error.message };
  }
  for (let i = 0; i < 60; i += 1) {
    await new Promise((done) => setTimeout(done, 2000));
    const next = await assistantHealth(20000);
    if (next.reachable) return { started: true, health: next };
  }
  return { started: false, health: await assistantHealth(20000) };
  })().finally(() => { engineStarting = null; });
  return engineStarting;
}

/**
 * Varmer fyllordene i bakgrunnen. Foerste gang et fyllord bes om, blir det
 * generert (2-4 s); etterpaa ligger det cachet. Ved aa be om dem naar
 * talemodus starter, slipper brukeren aa hoere at det foerste kommer sent.
 */
function warmFillers() {
  (async () => {
    for (let i = 0; i < 10; i += 1) {
      try {
        await assistantFetch("/api/filler", { method: "POST", timeoutMs: 30000 });
      } catch {
        return;
      }
    }
  })().catch(() => {});
}

/** Laster assistentmodellen (4B) slik at forste svar ikke venter paa den. */
async function ensureAssistantModel() {
  if (!ASSISTANT.model) return { model: null, loaded: null };
  // OMPs systemprompt alene er rundt 8 200 tokens. En kontekst paa 8k gir da
  // tomt svar og en app som staar i «Tenker». 32k gir plass til prompten pluss
  // en lang samtale, og passer fortsatt sammen med talemotoren i VRAM.
  const numCtx = Math.max(16384, Number(ASSISTANT.numCtx) || 32768);
  try {
    await fetch(CONFIG.ollamaUrl + "/api/generate", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({
        model: ASSISTANT.model,
        prompt: "",
        keep_alive: "10m",
        options: { num_ctx: numCtx },
      }),
      signal: AbortSignal.timeout(120000),
    });
    const ps = await (await fetch(CONFIG.ollamaUrl + "/api/ps", { signal: AbortSignal.timeout(2000) })).json();
    const loaded = (ps.models || []).some((item) => (item.name || item.model) === ASSISTANT.model);
    return { model: ASSISTANT.model, loaded };
  } catch (error) {
    return { model: ASSISTANT.model, loaded: false, error: error.message };
  }
}

async function assistantStatus() {
  const health = await assistantHealth();
  const warm = assistantWarm();
  return {
    ok: true,
    engine: {
      kind: "nimay",
      url: ASSISTANT.url,
      host: assistantHost(),
      local: /(^|\/\/)(127\.0\.0\.1|localhost|\[::1\])(:|$)/.test(ASSISTANT.url),
      voice: ASSISTANT.voice,
      // "token" er paret enhet, "pin" er innlogging, "none" betyr at ingenting er satt opp.
      auth: ASSISTANT.token ? "token" : (ASSISTANT.pin ? "pin" : "none"),
      ...health,
    },
    warm,
    warmSecondsLeft: warm ? Math.ceil((assistantState.warmUntil - Date.now()) / 1000) : 0,
    idleMinutes: ASSISTANT.idleMinutes,
    lastError: assistantState.lastError,
  };
}

/** Lagrer et paret token i config.json slik at paring bare gjores én gang. */
function saveAssistantToken(token) {
  const file = path.join(HERE, "config.json");
  let current = {};
  try {
    current = JSON.parse(fs.readFileSync(file, "utf8").replace(/^\uFEFF/, ""));
  } catch {
    current = {};
  }
  current.assistant = { ...(current.assistant || {}), token };
  fs.writeFileSync(file, JSON.stringify(current, null, 2), { mode: 0o600 });
  ASSISTANT.token = token;
  ASSISTANT.pin = "";
  assistantState.token = token;
}
TRASH_ROOT = path.join(SESSIONS_ROOT, "_ompchat-trash");

const GOTIFY_FILE = path.join(HERE, "gotify.json");
let gotifyConfig = { enabled: false, server: "", token: "", events: {} };
try {
  const raw = fs.readFileSync(GOTIFY_FILE, "utf8");
  const parsed = JSON.parse(raw);
  gotifyConfig = { enabled: !!parsed.enabled, server: String(parsed.server || ""), token: String(parsed.token || ""), events: parsed.events || {} };
} catch {}
const gotifyDedup = new Set();

function saveGotifyConfig() {
  try { fs.writeFileSync(GOTIFY_FILE, JSON.stringify(gotifyConfig, null, 2), { mode: 0o600 }); } catch (e) { log("warn", `gotify config write failed: ${e.message}`); }
}

async function sendGotify(title, message, priority, dedupKey) {
  if (!gotifyConfig.enabled || !gotifyConfig.server || !gotifyConfig.token) return false;
  if (dedupKey) {
    if (gotifyDedup.has(dedupKey)) return false;
    gotifyDedup.add(dedupKey);
    if (gotifyDedup.size > 1000) {
      // Drop the oldest half instead of just walking an iterator: the previous
      // "trim" removed nothing and the set grew forever.
      let drop = 500;
      for (const key of gotifyDedup) {
        gotifyDedup.delete(key);
        if (--drop <= 0) break;
      }
    }
  }
  try {
    const url = gotifyConfig.server.replace(/\/$/, "") + "/message";
    const body = JSON.stringify({ title: String(title || "OMP"), message: String(message || ""), priority: priority || 5 });
    const res = await fetch(url, { method: "POST", headers: { "X-Gotify-Key": gotifyConfig.token, "Content-Type": "application/json" }, body });
    return res.ok;
  } catch (e) {
    log("warn", `gotify send failed: ${e.message}`);
    return false;
  }
}

function gotifyEnabledFor(event) {
  if (!gotifyConfig.enabled) return false;
  const ev = gotifyConfig.events || {};
  if (Object.prototype.hasOwnProperty.call(ev, event)) return !!ev[event];
  return true;
}

function writeConfig() {
  try {
    const file = path.join(HERE, "config.json");
    const raw = JSON.stringify(CONFIG, null, 2);
    fs.writeFileSync(file, raw, { encoding: "utf8" });
    log("debug", "config.json oppdatert");
  } catch (error) {
    log("error", `Kunne ikke skrive config.json: ${error.message}`);
  }
}

// ---------------------------------------------------------------------------
// Logging
// ---------------------------------------------------------------------------

const LOG_LIMIT = 500;
const logLines = [];

/** Every event from every runtime, fanned out to the SSE subscribers. */
const globalSubscribers = new Set();

function globalBroadcast(event) {
  for (const subscriber of globalSubscribers) {
    try {
      subscriber(event);
    } catch {
      // dropped subscriber
    }
  }
}

function log(level, message) {
  const line = `${new Date().toISOString()} ${level.toUpperCase()} ${message}`;
  logLines.push(line);
  if (logLines.length > LOG_LIMIT) logLines.shift();
  if (process.env.OMPCHAT_BRIDGE_QUIET === "1" && level === "debug") return;
  // Skriv ogsaa til fil slik at feil kan diagnostiseres i ettertid. Loggen holdes
  // under noen hundre kB; den roteres naar den blir for stor. Katalogen kan vaere
  // skrivebeskyttet (f.eks. Program Files), saa vi faller tilbake til temp.
  try {
    const file = logFilePath();
    const stat = fs.statSync(file, { throwIfNoEntry: false });
    if (stat && stat.size > 512 * 1024) fs.writeFileSync(file, "");
    fs.appendFileSync(file, line + "\n");
  } catch {
    // skrivefeil skal ikke stoppe broen
  }
}

let cachedLogFile;
function logFilePath() {
  if (cachedLogFile) return cachedLogFile;
  const candidates = [path.join(HERE, "bridge.log"), path.join(os.tmpdir(), "omp-bridge.log")];
  for (const candidate of candidates) {
    try {
      fs.appendFileSync(candidate, "");
      cachedLogFile = candidate;
      return candidate;
    } catch { /* proev neste */ }
  }
  cachedLogFile = path.join(os.tmpdir(), "omp-bridge.log");
  return cachedLogFile;
}

function logFileTail(limit = 200) {
  return logLines.slice(-limit);
}

// ---------------------------------------------------------------------------
// Session metadata (bridge-owned title/archive state)
// ---------------------------------------------------------------------------

const META_FILE = path.join(HERE, "sessions-meta.json");
let meta = { sessions: {} };
try {
  meta = JSON.parse(fs.readFileSync(META_FILE, "utf8"));
  if (!meta.sessions) meta.sessions = {};
} catch {
  meta = { sessions: {} };
}

let metaWriteTimer = null;
function saveMeta() {
  if (metaWriteTimer) return;
  metaWriteTimer = setTimeout(async () => {
    metaWriteTimer = null;
    try {
      await fsp.writeFile(META_FILE, JSON.stringify(meta, null, 2));
    } catch (error) {
      log("warn", `sessions-meta write failed: ${error.message}`);
    }
  }, 250);
}

function metaFor(file) {
  const key = path.resolve(file);
  if (!meta.sessions[key]) meta.sessions[key] = {};
  return meta.sessions[key];
}

// ---------------------------------------------------------------------------
// Session files
// ---------------------------------------------------------------------------

const sessionCache = new Map();
const SESSION_BOUNDARY_BYTES = 64;

/** Parse complete JSONL lines into `entries` and return the bytes consumed. */
function parseJsonlText(text, entries) {
  let consumed = 0;
  let index;
  while ((index = text.indexOf("\n", consumed)) >= 0) {
    // A BOM (Notepad / `Set-Content -Encoding UTF8`) breaks JSON.parse and used
    // to cost the transcript its session record.
    const line = text.slice(consumed, index).replace(/^\uFEFF/, "").trim();
    consumed = index + 1;
    if (!line) continue;
    try {
      entries.push(JSON.parse(line));
    } catch {
      // A partially written line while OMP appends; ignore.
    }
  }
  return consumed;
}

function readJsonl(file) {
  const raw = fs.readFileSync(file, "utf8");
  const entries = [];
  parseJsonlText(raw, entries);
  return entries;
}

/** Read `length` bytes at `position`, or null when the range is unreadable. */
function readBytesAt(file, position, length) {
  if (!Number.isFinite(position) || !Number.isFinite(length) || position < 0 || length <= 0) return null;
  let handle;
  try {
    handle = fs.openSync(file, "r");
    const buffer = Buffer.allocUnsafe(length);
    const read = fs.readSync(handle, buffer, 0, length, position);
    return buffer.subarray(0, read);
  } catch {
    return null;
  } finally {
    if (handle !== undefined) {
      try { fs.closeSync(handle); } catch {}
    }
  }
}

function textOfContent(content) {
  if (typeof content === "string") return content;
  if (!Array.isArray(content)) return "";
  const parts = [];
  for (const block of content) {
    if (!block || typeof block !== "object") continue;
    if (block.type === "text" && typeof block.text === "string") parts.push(block.text);
  }
  return parts.join("\n");
}

function firstUserText(entries) {
  for (const entry of entries) {
    if (entry.type !== "message") continue;
    const message = entry.message;
    if (!message || message.role !== "user" || message.synthetic) continue;
    const text = textOfContent(message.content).replace(/\s+/g, " ").trim();
    if (text) return text;
  }
  return "";
}

function describeSession(file, entries, stat) {
  const resolved = path.resolve(file);
  let title = "";
  let cwd = "";
  let sessionId = path.basename(file, ".jsonl").split("_").pop();
  let model = "";
  let messageCount = 0;
  let toolCount = 0;
  let lastUser = "";

  for (const entry of entries) {
    switch (entry.type) {
      case "title":
        if (typeof entry.title === "string" && entry.title.trim()) title = entry.title.trim();
        break;
      case "session":
        if (entry.cwd) cwd = entry.cwd;
        if (entry.id) sessionId = entry.id;
        break;
      case "model_change":
        if (typeof entry.provider === "string" && typeof entry.modelId === "string") model = entry.provider + "/" + entry.modelId;
        else if (typeof entry.model === "string") model = entry.model;
        break;
      case "message": {
        const message = entry.message;
        if (!message) break;
        if (message.role === "user" && !message.synthetic) {
          messageCount++;
          const text = textOfContent(message.content);
          if (text) lastUser = text;
        } else if (message.role === "assistant") {
          messageCount++;
          if (Array.isArray(message.content)) {
            toolCount += message.content.filter((block) => block && block.type === "toolCall").length;
          }
          if (message.model) model = `${message.provider ? message.provider + "/" : ""}${message.model}`;
        }
        break;
      }
      default:
        break;
    }
  }

  const custom = metaFor(resolved);
  if (custom.title) title = custom.title;
  if (!title) {
    title = lastUser.replace(/\s+/g, " ").trim().slice(0, 70) || "Ny samtale";
  }

    const customMeta = metaFor(resolved);
    const projectId = customMeta.projectId || "";

  return {
    id: sessionId,
    file: resolved,
    cwd,
    title,
    model,
    messageCount,
    toolCount,
    updatedAt: stat ? stat.mtimeMs : Date.now(),
    size: stat ? stat.size : 0,
    archived: !!customMeta.archived,
    projectId,
  };
}

function listSessionFiles(root = SESSIONS_ROOT, depth = 0) {
  const out = [];
  let entries;
  try {
    entries = fs.readdirSync(root, { withFileTypes: true });
  } catch {
    return out;
  }
  for (const entry of entries) {
    if (entry.name.startsWith("_")) continue;
    const full = path.join(root, entry.name);
    if (entry.isDirectory()) {
      if (depth < 2) out.push(...listSessionFiles(full, depth + 1));
    } else if (entry.isFile() && entry.name.endsWith(".jsonl")) {
      out.push(full);
    }
  }
  return out;
}

function loadSession(file) {
  const resolved = path.resolve(file);
  const stat = fs.statSync(resolved, { throwIfNoEntry: false });
  if (!stat) return null;
  const entries = entriesFor(resolved);
  const cached = sessionCache.get(resolved);
  if (cached?.session && cached.sessionCount === entries.length) {
    // Titles and archive flags live in the sidecar metadata, not the transcript.
    const custom = metaFor(resolved);
    if (custom.title && cached.session.title !== custom.title) cached.session.title = custom.title;
    cached.session.archived = !!custom.archived;
    cached.session.projectId = custom.projectId || "";
    cached.session.updatedAt = stat.mtimeMs;
    cached.session.size = stat.size;
    return cached.session;
  }
  const session = describeSession(resolved, entries, stat);
  if (cached) {
    cached.session = session;
    cached.sessionCount = entries.length;
  }
  return session;
}

/**
 * Rename a stored session without switching the live OMP runtime to it. The
 * title lives in the first jsonl line (`{"type":"title"}`); OMP's
 * `set_session_name` can only rename the session that is currently loaded, so
 * the bridge rewrites that line when the runtime is busy elsewhere.
 */
async function writeSessionTitle(file, name) {
  const resolved = path.resolve(file);
  const raw = fs.readFileSync(resolved, "utf8");
  const lines = raw.split("\n");
  let found = false;
  for (let i = 0; i < lines.length; i += 1) {
    const line = lines[i].trim();
    if (!line) continue;
    let entry;
    try {
      entry = JSON.parse(line);
    } catch {
      continue;
    }
    if (entry && entry.type === "title") {
      entry.title = name;
      entry.source = "user";
      entry.updatedAt = new Date().toISOString();
      lines[i] = JSON.stringify(entry);
      found = true;
    }
    break;
  }
  if (!found) {
    lines.unshift(
      JSON.stringify({
        type: "title",
        v: 1,
        title: name,
        source: "user",
        updatedAt: new Date().toISOString(),
      })
    );
  }
  const temp = `${resolved}.rename.tmp`;
  fs.writeFileSync(temp, lines.join("\n"));
  // Retry rename with backoff (Windows file locking)
  let renamed = false;
  for (const delay of [0, 100, 200, 400]) {
    if (delay > 0) await new Promise(r => setTimeout(r, delay));
    try {
      fs.renameSync(temp, resolved);
      renamed = true;
      break;
    } catch (e) {
      if (delay === 400) {
        log("warn", `writeSessionTitle rename failed after retries: ${e.message}`);
      }
    }
  }
  if (!renamed) {
    try { fs.unlinkSync(temp); } catch {}
    throw new Error("Kunne ikke omdøpe sesjonsfilen (Windows-fillås)");
  }
  sessionCache.delete(resolved);
}

/**
 * Transcript entries for a session file, parsing only what is new.
 *
 * OMP appends to its session file, but the bridge used to re-read and re-parse
 * the whole JSONL whenever it changed — once per message and per state request.
 * With a 100k-token conversation that is megabytes of JSON per turn, and it grows
 * with the conversation. The cache keeps the parsed prefix and only parses the
 * appended tail; a changed prefix (for example the title rewrite) falls back to a
 * full parse.
 */
function entriesFor(file) {
  const resolved = path.resolve(file);
  const stat = fs.statSync(resolved, { throwIfNoEntry: false });
  if (!stat) return [];
  let cached = sessionCache.get(resolved);
  if (!cached) {
    // Bound the cache: it holds the whole parsed transcript per conversation and
    // used to grow forever. Evict the least recently used entry.
    if (sessionCache.size >= 250) {
      let oldestKey;
      let oldestAt = Infinity;
      for (const [key, entry] of sessionCache) {
        if (entry.lastAccess < oldestAt) { oldestAt = entry.lastAccess; oldestKey = key; }
      }
      if (oldestKey) sessionCache.delete(oldestKey);
    }
    cached = { entries: [], parsedBytes: 0, boundary: "", size: -1, mtimeMs: -1, session: null, sessionCount: -1, lastAccess: Date.now() };
    sessionCache.set(resolved, cached);
  }
  cached.lastAccess = Date.now();
  if (cached.size === stat.size && cached.mtimeMs === stat.mtimeMs) return cached.entries;
  cached.size = stat.size;
  cached.mtimeMs = stat.mtimeMs;
  cached.session = null;
  const boundaryAt = cached.parsedBytes - cached.boundary.length;
  const verified = cached.parsedBytes > 0 && cached.boundary &&
    stat.size > cached.parsedBytes &&
    readBytesAt(resolved, boundaryAt, cached.boundary.length)?.toString("latin1") === cached.boundary;
  if (verified) {
    const tail = readBytesAt(resolved, cached.parsedBytes, stat.size - cached.parsedBytes);
    const newline = tail ? tail.lastIndexOf(0x0a) : -1;
    if (newline >= 0) {
      const chunk = tail.subarray(0, newline + 1);
      parseJsonlText(chunk.toString("utf8"), cached.entries);
      cached.parsedBytes += chunk.length;
      const joined = Buffer.concat([Buffer.from(cached.boundary, "latin1"), chunk]);
      cached.boundary = joined.subarray(Math.max(0, joined.length - SESSION_BOUNDARY_BYTES)).toString("latin1");
    }
    return cached.entries;
  }
  let buffer;
  try {
    buffer = fs.readFileSync(resolved);
  } catch (error) {
    log("warn", `cannot read session ${resolved}: ${error.message}`);
    return cached.entries;
  }
  const newline = buffer.lastIndexOf(0x0a);
  const consumed = newline + 1;
  cached.entries = [];
  if (consumed > 0) parseJsonlText(buffer.subarray(0, consumed).toString("utf8"), cached.entries);
  cached.parsedBytes = consumed;
  cached.boundary = consumed > 0
    ? buffer.subarray(Math.max(0, consumed - SESSION_BOUNDARY_BYTES), consumed).toString("latin1")
    : "";
  return cached.entries;
}

function listSessions({ cwd, includeArchived = false } = {}) {
  const files = listSessionFiles();
  const sessions = [];
  for (const file of files) {
    let session;
    try {
      session = loadSession(file);
    } catch {
      continue;
    }
    if (!session) continue;
    if (!includeArchived && session.archived) continue;
    if (cwd && !samePath(session.cwd, cwd)) continue;
    sessions.push(session);
  }
  sessions.sort((a, b) => b.updatedAt - a.updatedAt);
  return sessions;
}

/** Map a stored OMP transcript (jsonl entries) into app-friendly messages. */
const appMessageCache = new WeakMap();
function toAppMessages(entries) {
  const cached = appMessageCache.get(entries);
  if (cached && cached.length === entries.length) return cached.messages;
  const messages = buildAppMessages(entries);
  appMessageCache.set(entries, { length: entries.length, messages });
  return messages;
}

function buildAppMessages(entries) {
  const messages = [];
  const commands = new Map();
  const results = new Set(entries.filter(entry => entry.type === "message" && entry.message?.role === "toolResult")
    .map(entry => entry.message.toolCallId));
  let index = 0;
  for (const entry of entries) {
    if (entry.type !== "message") continue;
    const message = entry.message;
    if (!message || !message.role) continue;
    index++;

    if (message.role === "user") {
      if (message.synthetic) continue;
      const text = textOfContent(message.content);
      const images = Array.isArray(message.content)
        ? message.content.filter((block) => block && block.type === "image").length
        : 0;
      messages.push({
        id: entry.id || `u${index}`,
        parentId: entry.parentId || "",
        role: "user",
        text,
        images,
        timestamp: message.timestamp || Date.parse(entry.timestamp) || Date.now(),
        status: "done",
      });
      continue;
    }

    if (message.role === "assistant") {
      const content = Array.isArray(message.content) ? message.content : [];
      const text = content.filter((b) => b && b.type === "text").map((b) => b.text).join("");
      const thinking = content.filter((b) => b && b.type === "thinking").map((b) => b.thinking).join("\n\n");
      const toolCalls = content
        .filter((b) => b && b.type === "toolCall")
        .map((b) => ({
          id: b.id,
          name: b.name,
          args: b.arguments,
          state: "done",
        }));
      for (const call of toolCalls) if (call.args?.command) commands.set(call.id, call.args.command);
      if (!text && !thinking && toolCalls.length === 0 && !message.errorMessage) continue;
      messages.push({
        id: entry.id || `a${index}`,
        parentId: entry.parentId || "",
        role: "assistant",
        text: text || displayModelError(message.errorMessage),
        thinking,
        segments: visibleSegments(content),
        toolCalls,
        model: message.model ? `${message.provider || ""}${message.provider ? "/" : ""}${message.model}` : "",
        timestamp: message.timestamp || Date.parse(entry.timestamp) || Date.now(),
        status: message.errorMessage ? "error" : "done",
        error: displayModelError(message.errorMessage),
        usage: message.usage || null,
      });
      for (const call of toolCalls) {
        if (!call.id || results.has(call.id)) continue;
        messages.push({
          id: call.id,
          role: "tool",
          toolCallId: call.id,
          toolName: call.name,
          command: call.args?.command,
          text: "",
          status: "no-result",
        });
      }
      continue;
    }

    if (message.role === "toolResult") {
      messages.push({
        id: entry.id || `t${index}`,
        role: "tool",
        toolCallId: message.toolCallId,
        toolName: message.toolName,
        command: commands.get(message.toolCallId),
        text: textOfContent(message.content),
        isError: !!message.isError,
        timestamp: message.timestamp || Date.parse(entry.timestamp) || Date.now(),
        status: "done",
      });
      continue;
    }

    if (message.role === "bashExecution" || message.role === "pythonExecution") {
      messages.push({
        id: entry.id || `b${index}`,
        role: "terminal",
        text: [message.command, message.output].filter(Boolean).join("\n"),
        timestamp: message.timestamp || Date.parse(entry.timestamp) || Date.now(),
        status: "done",
      });
      continue;
    }

    if (message.role === "developer") continue;
    const text = textOfContent(message.content);
    if (text) {
      messages.push({
        id: entry.id || `s${index}`,
        role: "system",
        text,
        timestamp: message.timestamp || Date.parse(entry.timestamp) || Date.now(),
        status: "done",
      });
    }
  }
  return messages;
}

// ---------------------------------------------------------------------------
// Turn lifecycle
//
// One place decides when a turn starts and when it is over. Before this the
// bridge cleared "is the session busy?" state by hand in a dozen branches
// (agent_end, prompt_result, session_settled, error frames, abort, retry, loop
// guard, watchdog), and a single missed branch left the session locked: the
// next message from the app got HTTP 409 «Vent til det aktive svaret er
// ferdig» even though the answer had arrived. Every path now ends a turn
// through settleTurn().
//
// Every turn carries a monotonically increasing token. Frames that arrive for
// a turn that is already settled (or before OMP has acknowledged the new
// prompt) are stragglers and must never resurrect runtime.working, refresh the
// activity clock or end the next turn.
// ---------------------------------------------------------------------------

const TURN_TERMINAL_FRAMES = new Set(["agent_end", "prompt_result", "session_settled"]);
const TURN_FAILURE_FRAMES = new Set(["error", "stream_stalled", "stream_error", "prompt_error"]);
const TURN_SCOPED_FRAMES = new Set([
  "agent_start", "agent_end", "turn_start", "turn_end",
  "message_start", "message_update", "message_end",
  "tool_execution_start", "tool_execution_update", "tool_stream_update", "tool_execution_end",
  "prompt_result", "session_settled",
  "error", "stream_stalled", "stream_error", "prompt_error",
]);

/** Shown in the clients while they translate the phase code themselves. */
const TURN_PHASE_LABELS = {
  starting: "Forbereder",
  preparing: "Forbereder OMP",
  loading: "Laster modellen",
  unloading: "Avlaster forrige modell",
  waiting_gpu: "Venter på ledig GPU",
  prefill: "Leser konteksten",
  reasoning: "Resonnerer",
  generating: "Skriver svaret",
  tool: "Bruker et verktøy",
  compacting: "Komprimerer konteksten",
  waiting_input: "Venter på svar fra deg",
  stalled: "Venter på motoren",
  idle: "Klar",
};

// Timeouts are activity based, not pure wall clock: a cold model can spend
// minutes loading, prefilling or reasoning without producing a token, and that
// is not a hang. A turn is only declared hung when nothing moves at all *and*
// the inference engine itself is demonstrably idle.
const TURN_SLOW_MS = Number(process.env.OMPCHAT_TURN_SLOW_MS || 45000);
const TURN_HANG_MS = Number(process.env.OMPCHAT_TURN_HANG_MS || 240000);
const TURN_STATUS_INTERVAL_MS = Number(process.env.OMPCHAT_TURN_STATUS_MS || 1200);

function turnTokenOf(runtime) {
  return runtime?.turn?.token ?? runtime?.settledToken ?? 0;
}

/**
 * The single source of truth for "this session is busy". Deliberately does not
 * consult runtime.state.isStreaming: that value is a cached snapshot from OMP
 * and a stale one is exactly what used to lock a finished session.
 */
function turnBusy(runtime) {
  if (!runtime) return false;
  if (runtime.turn) return true;
  return !!runtime.pendingUi?.size;
}

function turnInfo(runtime) {
  const turn = runtime?.turn;
  if (!turn) {
    return { active: false, token: runtime?.settledToken ?? null, phase: "idle",
      reason: runtime?.settledReason || null };
  }
  const now = Date.now();
  return {
    active: true,
    token: turn.token,
    phase: turn.phase,
    label: TURN_PHASE_LABELS[turn.phase] || "",
    detail: turn.detail || "",
    source: turn.source,
    elapsedMs: now - turn.openedAt,
    phaseElapsedMs: now - turn.phaseAt,
    quietMs: now - turn.lastActivityAt,
    chars: turn.chars,
    toolCalls: turn.toolCalls,
    // Structured progress so the clients can localise their own status line
    // instead of printing the bridge's Norwegian text.
    tool: turn.toolName || "",
    model: turn.modelName || "",
    percent: turn.percent ?? null,
    tokPerSec: turn.tokPerSec ?? null,
    generated: turn.generated || 0,
    awaitingAck: !!turn.awaitingAck,
    slow: now - turn.lastActivityAt >= TURN_SLOW_MS,
  };
}

function presentableTurnDetail(turn) {
  if (!turn) return "";
  const parts = [TURN_PHASE_LABELS[turn.phase] || ""];
  if (turn.detail) parts.push(turn.detail);
  parts.push(Math.round((Date.now() - turn.openedAt) / 1000) + " s");
  return parts.filter(Boolean).join(" · ");
}

/** Body of the 409 answer when a prompt arrives while a turn is really running. */
function turnBusyMessage(runtime) {
  const info = turnInfo(runtime);
  if (!info.active) return "Vent til det aktive svaret er ferdig.";
  const seconds = Math.round((info.elapsedMs || 0) / 1000);
  const label = TURN_PHASE_LABELS[info.phase] || "jobber";
  return `OMP ${label.toLowerCase()} fortsatt (${seconds} s). Vent til svaret er ferdig, eller trykk Stopp.`;
}

/**
 * Open a turn. Returns the turn token that every terminal signal is checked
 * against. `awaitingAck` means the prompt RPC is still in flight: OMP has not
 * accepted the work yet, so any turn-scoped frame in that window belongs to
 * the previous turn.
 */
function beginTurn(runtime, source = "prompt", extra = {}) {
  const previous = runtime.turn;
  if (previous) {
    // A new turn while one is open means the old one is being replaced (retry,
    // regenerate). Do not leave its card floating.
    try { turnChanges.invalidate(runtime); } catch {}
  }
  runtime.turnSeq = (runtime.turnSeq || 0) + 1;
  const now = Date.now();
  const token = runtime.turnSeq;
  runtime.turn = {
    token,
    source,
    openedAt: now,
    lastActivityAt: now,
    phaseAt: now,
    phase: extra.phase || "starting",
    detail: extra.detail || "",
    chars: 0,
    thinkingChars: 0,
    toolCalls: 0,
    frames: 0,
    stragglers: 0,
    sawEvent: false,
    awaitingAck: extra.awaitingAck !== false,
    prompt: extra.prompt || "",
    generated: 0,
  };
  runtime.turnStatusAt = 0;
  runtime.working = true;
  runtime.lastActivityAt = now;
  runtime.settledAt = 0;
  runtime.settledReason = "";
  runtime.drainUntil = 0;
  runtime.engineCpu = null;
  runtime.engineActivity = null;
  try { runtime.startModelMetrics?.(); } catch {}
  log("info", `Tur ${token} startet i ${runtime.cwd} (${source})`);
  publishTurnStatus(runtime, { force: true });
  return token;
}

/**
 * End the current turn, no matter why. Idempotent: calling it twice (or for a
 * runtime that never had a turn) is safe and silent.
 *
 * options.changes   "finish" (default) keeps the change card, "cancel" drops it.
 * options.broadcast false when the runtime is being torn down.
 * options.ok        what to tell the clients about the outcome.
 */
function settleTurn(runtime, reason = "settled", options = {}) {
  if (!runtime) return { settled: false, token: 0 };
  const turn = runtime.turn || null;
  const token = turn ? turn.token : (runtime.settledToken || 0);
  const durationMs = turn ? Date.now() - turn.openedAt : 0;
  const hadUi = !!runtime.pendingUi?.size;
  const hadWork = !!(turn || runtime.working || runtime.state?.isStreaming || hadUi);
  const changes = options.changes || "finish";
  // Remember forced ends: their terminal frames arrive a moment later and must
  // not be mistaken for the next turn's.
  if (changes === "cancel" || options.forced) runtime.lastForceSettleAt = Date.now();
  // Already settled (OMP's own terminal frame usually wins the race against
  // /api/abort): nothing to clear and no second terminal event for the clients.
  let hadCard = false;
  try { hadCard = turnChanges.isActive(runtime); } catch {}
  if (!hadWork && !hadCard) {
    runtime.settledReason ||= reason;
    return { settled: false, token };
  }

  runtime.turn = null;
  runtime.working = false;
  runtime.lastActivityAt = Date.now();
  runtime.settledAt = Date.now();
  runtime.settledReason = reason;
  runtime.settledToken = token;
  runtime.clientMessageId = undefined;
  runtime.promptTiming = null;
  runtime.modelPhase = null;
  if (runtime.state) runtime.state.isStreaming = false;

  if (hadUi) {
    try { runtime.pendingUi.clear(); } catch {}
    if (options.broadcast !== false) {
      runtime.broadcast({ type: "ui_cancel", cwd: runtime.cwd, targetId: "" });
    }
  }

  try { runtime.stopModelMetrics?.(); } catch {}
  releaseRuntimeGpu(runtime);

  // The turn tracker (change card) is a separate concern: a normal end keeps
  // the card so the user can see what the answer changed, a cancelled turn
  // throws it away.
  try {
    if (changes === "cancel") turnChanges.cancel(runtime);
    else finishTurn(runtime);
  } catch (error) {
    log("warn", "Endringskort ved avslutning: " + error.message);
  }

  if (turn) {
    log("info", `Tur ${turn.token} avsluttet i ${runtime.cwd}: ${reason} ` +
      `(${Math.round(durationMs / 1000)} s, ${turn.chars} tegn, ${turn.toolCalls} verktøy)`);
  }

  if (options.broadcast !== false) {
    runtime.broadcast({
      type: "turn_settled",
      cwd: runtime.cwd,
      sessionFile: runtime.sessionFile,
      token,
      reason,
      ok: options.ok !== false,
      changes,
      durationMs,
      phase: "idle",
    });
    publishTurnStatus(runtime, { force: true, settled: true });
  }
  return { settled: true, token, durationMs };
}

/** Throttled status frame so both clients can show what the model is doing. */
function publishTurnStatus(runtime, options = {}) {
  if (!runtime?.broadcast) return;
  const now = Date.now();
  const turn = runtime.turn;
  if (!turn) {
    if (!options.settled) return;
    runtime.broadcast({
      type: "turn_status", cwd: runtime.cwd, sessionFile: runtime.sessionFile,
      active: false, token: runtime.settledToken || null, phase: "idle", label: TURN_PHASE_LABELS.idle,
      reason: runtime.settledReason || null, elapsedMs: 0, quietMs: 0,
    });
    return;
  }
  if (!options.force && now - (runtime.turnStatusAt || 0) < TURN_STATUS_INTERVAL_MS) return;
  runtime.turnStatusAt = now;
  const quietMs = now - turn.lastActivityAt;
  runtime.broadcast({
    type: "turn_status",
    cwd: runtime.cwd,
    sessionFile: runtime.sessionFile,
    active: true,
    token: turn.token,
    phase: turn.phase,
    label: TURN_PHASE_LABELS[turn.phase] || "",
    detail: turn.detail || "",
    source: turn.source,
    elapsedMs: now - turn.openedAt,
    phaseElapsedMs: now - turn.phaseAt,
    quietMs,
    chars: turn.chars,
    toolCalls: turn.toolCalls,
    tool: turn.toolName || "",
    model: turn.modelName || "",
    percent: turn.percent ?? null,
    tokPerSec: turn.tokPerSec ?? null,
    generated: turn.generated || 0,
    awaitingAck: !!turn.awaitingAck,
    slow: quietMs >= TURN_SLOW_MS,
    engineBusy: !!turn.engineBusy,
  });
}

/** Mark progress: refreshes the activity clock and moves the phase. */
function noteTurnActivity(runtime, phase, detail) {
  const now = Date.now();
  runtime.lastActivityAt = now;
  const turn = runtime.turn;
  if (!turn) return;
  turn.lastActivityAt = now;
  turn.frames += 1;
  let phaseMoved = false;
  if (phase && turn.phase !== phase) {
    turn.phase = phase;
    turn.phaseAt = now;
    turn.detail = typeof detail === "string" ? detail : "";
    phaseMoved = true;
  } else if (typeof detail === "string" && detail !== turn.detail) {
    turn.detail = detail;
  }
  // A phase change is the one update a waiting user really notices, so it is
  // pushed immediately instead of waiting for the throttle window.
  publishTurnStatus(runtime, phaseMoved ? { force: true } : {});
}

/**
 * Turn-scoped frames that cannot belong to the open turn.
 *
 * Three cases:
 *  - no turn is open: the frame is the tail of a turn we already settled;
 *  - the turn is still waiting for OMP to accept the prompt (awaitingAck), so
 *    every frame in that window is from the previous turn;
 *  - the turn was force-settled (stop, loop guard, hang) moments ago and a
 *    terminal frame arrives before this turn produced anything of its own.
 *    That is the previous turn's goodbye: OMP sends it a few milliseconds after
 *    the abort returns, and honouring it used to end the *new* turn instantly.
 *    A real turn always emits agent_start/message_start before its terminal
 *    frame, so "nothing seen yet" plus a recent forced settle is unambiguous.
 */
const TURN_DRAIN_MS = 10000;
function turnFrameIsStraggler(runtime, frame) {
  if (!TURN_SCOPED_FRAMES.has(frame.type)) return false;
  const turn = runtime.turn;
  const terminal = TURN_TERMINAL_FRAMES.has(frame.type) || TURN_FAILURE_FRAMES.has(frame.type);
  if (!turn) {
    runtime.stragglerFrames = (runtime.stragglerFrames || 0) + 1;
    if (runtime.stragglerFrames % 25 === 1) {
      log("debug", `Ignorerte ramme «${frame.type}» uten aktiv tur (${runtime.stragglerFrames} totalt)`);
    }
    return true;
  }
  if (turn.awaitingAck && Date.now() - turn.openedAt < 95000 && terminal) {
    turn.stragglers += 1;
    return true;
  }
  if (terminal && !turn.sawEvent && Date.now() - (runtime.lastForceSettleAt || 0) < TURN_DRAIN_MS) {
    turn.stragglers += 1;
    log("info", `Ignorerte «${frame.type}» fra forrige tur ${turn.token} (tvunget avslutning for ${Math.round((Date.now() - runtime.lastForceSettleAt) / 1000)} s siden)`);
    return true;
  }
  return false;
}

// ---------------------------------------------------------------------------
// OMP RPC child
// ---------------------------------------------------------------------------

let rpcSequence = 0;

class OmpRuntime {
  constructor(cwd) {
    this.cwd = path.resolve(cwd);
    this.child = null;
    this.buffer = "";
    this.pending = new Map();
    // Interactive requests (tool approvals, questions) that OMP is waiting on.
    // Kept so a reconnecting app can answer instead of leaving OMP blocked.
    this.pendingUi = new Map();
    this.working = false;
    this.subscribers = new Set();
    this.ready = false;
    this.sessionFile = "";
    this.sessionId = "";
    this.sessionTitle = "";
    this.lastUsed = Date.now();
    this.models = [];
    this.state = null;
    this.restarting = false;
    this.stderrTail = [];
    this.readyPromise = null;
    this.readyResolve = null;
    this.lastPrompt = "";
    this.loopText = "";
    this.loopGuard = null;
    this.lastLoopCheckAt = 0;
    this.contextWarnLevel = null;
    this.contextDigest = "";
  }

  async start() {
    if (this.child && this.ready) return;
    if (this.readyPromise) return this.readyPromise;
    this.readyPromise = new Promise((resolve, reject) => {
      this.readyResolve = resolve;
      this.readyReject = reject;
    });
    const args = OMP_BIN_ENTRY
      ? [OMP_BIN_ENTRY, "--mode", "rpc", "--cwd", this.cwd, "--session-dir", SESSIONS_ROOT]
      : ["--mode", "rpc", "--cwd", this.cwd, "--session-dir", SESSIONS_ROOT];
    args.push("--config", path.join(HERE, "omp-recovery.yml"));
    const mode = this.chatProfile?.mode || "build";
    const restricted = mode !== "build";
    let resources;
    try {
      resources = restricted
        ? { signature: workspace.signature(this.cwd, this.workspaceSession), skills: [], blocked: [], args: [], env: {} }
        : await workspace.spawnOptions(this.cwd, this.workspaceSession);
    } catch (error) {
      const pending = this.readyPromise;
      this.readyPromise = null;
      this.readyReject?.(error);
      return pending;
    }
    this.workspaceSignature = resources.signature;
    this.loadedSkills = restricted ? [] : resources.skills;
    this.blockedSkills = resources.blocked;
    const options = JSON.parse(resources.env.OMP_BRIDGE_RESOURCE_OPTIONS || "{}");
    const recoveryGuidance = "If OMP detects repetitive reasoning, use a different approach. Consult official documentation with available read or search tools when uncertain. Reuse completed tool results.";
    if (restricted) {
      args.push("--append-system-prompt", recoveryGuidance);
      const disabled = new Set(workspace.settings(this.cwd).disabledTools || []);
      const requested = mode === "plan" ? ["web_search", "read", "grep", "glob"] : ["web_search"];
      options.allowedTools = requested.filter(name => !disabled.has(name));
      args.push("--no-skills", "--no-extensions", options.allowedTools.length
        ? "--tools=" + options.allowedTools.join(",") : "--no-tools");
      args.push("--system-prompt", mode === "plan"
        ? "Research using read-only tools and propose a plan. Never edit files or execute the plan. Cite sources for web research."
        : "Answer conversationally. Use web search for current facts and cite sources. Do not change the workspace.");
    } else {
      args.push(...resources.args);
      if (!args.includes(path.join(HERE, "workspace-extension.mjs"))) args.push("--extension", path.join(HERE, "workspace-extension.mjs"));
      const host = CONFIG.host.includes(":") ? "[::1]" : "127.0.0.1";
      this.resourceCapability = crypto.randomBytes(32).toString("hex");
      options.resourceRequests = { url: "http://" + host + ":" + CONFIG.port + "/internal/build-skill",
        capability: this.resourceCapability };
      if (this.chatProfile?.light) args.push("--no-context-files");
      args.push("--append-system-prompt", "In Build, use available enabled tools. If an inactive tool or catalog skill is essential, use omp_request_resource for explicit user approval. Tell the user exactly which tools were enabled or skills installed. Never bypass a rejected resource request."
        + " " + recoveryGuidance + (this.chatProfile?.light ? " Keep context compact. Read relevant files only and keep responses concise." : ""));
    }
    if (restricted) args.push("--extension", path.join(HERE, "workspace-extension.mjs"));
    resources.env.OMP_BRIDGE_RESOURCE_OPTIONS = JSON.stringify(options);
    // OMP-moduser: always-ask | always-ask-cached | write | yolo ("write" =
    // spør ved sletting/store endringer; "yolo" = godkjenn alt automatisk).
    this.approvalMode = CONFIG.approvalMode;
    if (this.approvalMode === "deny") {
      args.push("--no-tools", "--no-extensions", "--no-skills");
      for (let index = args.length - 1; index >= 0; index--) {
        if (args[index].startsWith("--tools=")) args.splice(index, 1);
        else if (args[index] === "--extension") args.splice(index, 2);
      }
      options.allowedTools = [];
      delete options.resourceRequests;
      resources.env.OMP_BRIDGE_RESOURCE_OPTIONS = JSON.stringify(options);
      args.push("--extension", path.join(HERE, "workspace-extension.mjs"));
    } else if (CONFIG.approvalMode && CONFIG.approvalMode !== "default") {
      args.push("--approval-mode", CONFIG.approvalMode);
    }
    log("info", `spawning omp rpc for ${this.cwd} (approval=${CONFIG.approvalMode}) using ${OMP_BIN_EXEC}`);
    const child = spawn(OMP_BIN_EXEC, args, {
      cwd: this.cwd,
      env: { ...process.env, ...resources.env,
        NO_COLOR: "1", FORCE_COLOR: "0" },
      windowsHide: true,
      stdio: ["pipe", "pipe", "pipe"],
    });
    this.child = child;

    child.stdout.setEncoding("utf8");
    child.stdout.on("data", (chunk) => this.onStdout(chunk));
    child.stderr.setEncoding("utf8");
    child.stderr.on("data", (chunk) => {
      const text = chunk.trim();
      if (!text) return;
      this.stderrTail.push(text);
      if (this.stderrTail.length > 40) this.stderrTail.shift();
      log("debug", `[${path.basename(this.cwd)}] stderr: ${text.slice(0, 400)}`);
    });
    child.on("exit", (code, signal) => {
      log("warn", `omp rpc exited for ${this.cwd} (code=${code} signal=${signal})`);
      // Only tear down this runtime if the exiting process is still the current
      // one: a timed-out start used to leave its child behind, and that orphan's
      // exit then rejected the pending RPCs of the replacement process.
      if (this.child !== child) return;
      this.ready = false;
      this.child = null;
      this.readyPromise = null;
      for (const [, entry] of this.pending) {
        entry.reject(new Error("OMP-prosessen avsluttet"));
      }
      this.pending.clear();
      const lostTurn = !!this.turn;
      settleTurn(this, "backend_exit", { changes: "cancel", ok: false });
      if (lostTurn) this.broadcast({ type: "session_settled", cwd: this.cwd });
      this.broadcast({ type: "backend", status: "offline", cwd: this.cwd, error: this.stderrTail.slice(-3).join("\n") });
      if (gotifyEnabledFor("omp_error")) sendGotify("OMP frakoblet", `OMP-prosessen stoppet på ${this.cwd}`, 7, `offline:${this.cwd}`).catch(() => {});
    });
    child.on("error", (error) => {
      log("error", `omp spawn failed: ${error.message}`);
      if (this.child !== child) return;
      this.ready = false;
      this.child = null;
      this.readyPromise = null;
      this.broadcast({ type: "backend", status: "offline", cwd: this.cwd, error: error.message });
      if (gotifyEnabledFor("omp_error")) sendGotify("OMP frakoblet", `OMP-prosessen stoppet: ${error.message}`, 7, `offline:${this.cwd}:${error.message}`).catch(() => {});
      this.readyReject?.(error);
    });

    try {
      await Promise.race([
        this.readyPromise,
        new Promise((_, reject) => setTimeout(() => reject(new Error("OMP svarte ikke innen 180 sekunder (modellinnlasting kan ta tid)")), 180000)),
      ]);
    } catch (error) {
      // Do not leak the process we gave up on: it would keep running unsupervised
      // and block the next start.
      if (this.child === child) this.child = null;
      try { child.kill("SIGKILL"); } catch {}
      this.readyPromise = null;
      throw error;
    }
    return this;
  }

  onStdout(chunk) {
    this.buffer += chunk;
    let start = 0;
    let index;
    while ((index = this.buffer.indexOf("\n", start)) >= 0) {
      const line = this.buffer.slice(start, index).trim();
      start = index + 1;
      if (!line) continue;
      let frame;
      try {
        frame = JSON.parse(line);
      } catch {
        continue;
      }
      try {
        this.rpcReceivedAt = Date.now();
        this.ompEventAt = typeof frame.timestamp === "number" ? frame.timestamp : undefined;
        this.onFrame(frame);
      } catch (error) {
        log("warn", `frame handler failed: ${error.message}`);
      } finally {
        this.rpcReceivedAt = undefined;
        this.ompEventAt = undefined;
      }
    }
    // Drop the consumed prefix once, instead of copying the remaining buffer for
    // every line (which made big frames quadratic).
    if (start) this.buffer = this.buffer.slice(start);
  }

  onFrame(frame) {
    if (frame.type === "command_output" && this.commandOutput) {
      this.commandOutput.push(frame.text || "");
      return;
    }
    this.lastUsed = Date.now();
    if (frame.type === "agent_end" && frame.isTerminal === false) return;
    if (this.recoveringThought && ["agent_end", "prompt_result", "session_settled"].includes(frame.type)) {
      (this.recoveryTerminalFrames ||= []).push(frame);
      return;
    }
    if (frame.type === "auto_retry_start" || frame.type === "auto_retry_end") {
      const starts = frame.type === "auto_retry_start";
      if (starts) this.recoveringThought ||= /thinking.loop/i.test(frame.errorMessage || "");
      if (this.recoveringThought) {
        log("info", `OMP recovery: ${frame.type} attempt=${frame.attempt} success=${frame.success} detail=${String(frame.errorMessage || frame.finalError || "").replace(/\s+/g, " ").slice(0, 500)}`);
        this.broadcast({ type: frame.type, recovery: true, attempt: frame.attempt, maxAttempts: frame.maxAttempts,
          success: frame.success, cwd: this.cwd, sessionFile: this.sessionFile });
      }
      if (!starts) {
        this.recoveringThought = false;
        const terminalFrames = this.recoveryTerminalFrames || [];
        this.recoveryTerminalFrames = [];
        for (const terminalFrame of terminalFrames) this.onFrame(terminalFrame);
      }
      return;
    }
    // Late frames from an already settled turn must not touch the lifecycle.
    // The cached OMP state is still refreshed so /api/state stays honest.
    if (turnFrameIsStraggler(this, frame)) {
      if (TURN_TERMINAL_FRAMES.has(frame.type) || TURN_FAILURE_FRAMES.has(frame.type)) {
        this.refreshState?.().catch(() => {});
      }
      return;
    }
    // This turn has now produced a frame of its own, so later terminal frames
    // really do belong to it.
    if (this.turn && TURN_SCOPED_FRAMES.has(frame.type)) this.turn.sawEvent = true;
    const changed = turnChanges.observe(this, frame);
    if (frame.type === "tool_execution_end" && frame.toolName === "todo" &&
        !frame.isError && Array.isArray(frame.result?.details?.phases)) {
      this.broadcast({ type: "todo_phases", cwd: this.cwd, sessionFile: this.sessionFile, phases: frame.result.details.phases });
    }
    if (frame.type === "agent_start") {
      this.working = true;
      this.modelPhase = null;
      this.startModelMetrics();
      noteTurnActivity(this, "prefill", "");
    }
    if (TURN_FAILURE_FRAMES.has(frame.type)) {
      // A stalled local stream usually means a hung generation on the managed server;
      // cancel it so the next turn is not queued behind a dead request.
      noteLocalStall(this).catch(() => {});
      // The engine has given up on the turn; do not keep the session locked.
      settleTurn(this, frame.type, { changes: "finish", ok: false });
    }
    if (TURN_TERMINAL_FRAMES.has(frame.type)) {
      if (isAbortEcho(this)) {
        log("debug", `Ignorerte ${frame.type}: ekko av en avbrutt tur, ikke denne.`);
      } else {
        settleTurn(this, frame.type, { ok: frame.type !== "agent_end" || frame.stopReason !== "error" });
      }
    }
    switch (frame.type) {
      case "ready": {
        this.ready = true;
        this.broadcast({ type: "ready", cwd: this.cwd, protocolVersion: frame.protocolVersion });
        this.readyResolve?.(this);
        // Route the interactive `ask` tool to the host (our app).
        this.rpc("set_ask_dialog", { enabled: true }).catch((error) =>
          log("debug", `set_ask_dialog failed: ${error.message}`),
        );
        this.rpc("get_available_models")
          .then((models) => {
            this.models = models?.models || [];
            this.broadcast({ type: "models", cwd: this.cwd, models: publicModels(this.models) });
          })
          .catch(() => {});
        this.refreshState().catch(() => {});
        return;
      }
      case "response": {
        const waiter = frame.id ? this.pending.get(frame.id) : undefined;
        if (waiter) {
          this.pending.delete(frame.id);
          clearTimeout(waiter.timer);
          if (frame.success) waiter.resolve(frame.data);
          else waiter.reject(new Error(frame.error || `RPC ${frame.command} feilet`));
        } else if (!frame.success) {
          log("warn", `uncorrelated rpc error: ${frame.command}: ${frame.error}`);
        }
        return;
      }
      case "extension_ui_request": {
        this.onUiRequest(frame);
        return;
      }
      case "available_commands_update":
        return;
      case "session_info_update": {
        if (frame.sessionId) this.sessionId = frame.sessionId;
        if (typeof frame.title === "string") this.sessionTitle = frame.title;
        // user renamed the stored session while the runtime was idle. The
        // bridge owns user-set names, so keep them and push them back into the
        // runtime instead of letting the default title win.
        const stored = this.sessionFile ? metaFor(this.sessionFile).title : "";
        if (stored && stored !== this.sessionTitle) {
          this.sessionTitle = stored;
          this.rpc("set_session_name", { name: stored }).catch((error) =>
            log("debug", `title sync failed: ${error.message}`)
          );
        }
        this.broadcast({ type: "session_info", cwd: this.cwd, id: this.sessionId, title: this.sessionTitle });
        return;
      }
      case "config_update": {
        this.broadcast({ type: "config", cwd: this.cwd, model: frame.model ? publicModel(frame.model) : undefined });
        return;
      }
      case "rpc_frame_error": {
        this.broadcast({ type: "rpc_error", cwd: this.cwd, error: frame.error, originalType: frame.originalType });
        return;
      }
      default:
        break;
    }

    if (frame.type === "message_update") {
      const event = frame.assistantMessageEvent;
      if (!event) return;
      if (this.promptTiming && (event.type === "text_delta" || event.type === "thinking_delta") && event.delta) {
        const timing = this.promptTiming;
        this.promptTiming = null;
        log("info", `first output in ${Date.now() - timing.started}ms; preparation ${timing.prepared - timing.started}ms; after sending to OMP ${Date.now() - timing.prepared}ms`);
      }
      const map = {
        text_delta: "message_delta",
        thinking_delta: "message_delta",
        toolcall_start: "tool_call_start",
        toolcall_delta: "tool_call_delta",
        toolcall_end: "tool_call_end",
      };
      const type = map[event.type];
      if (!type) return;
      const kind = event.type === "thinking_delta" ? "thinking" : "text";
      if (event.partial?.content) this.assistantBlocks = event.partial.content.slice();
      else if (type === "message_delta" && typeof event.delta === "string") {
        this.assistantBlocks ||= [];
        const index = Number.isInteger(event.contentIndex) ? event.contentIndex : this.assistantBlocks.length ? this.assistantBlocks.length - 1 : 0;
        const field = kind === "thinking" ? "thinking" : "text";
        const previous = this.assistantBlocks[index];
        this.assistantBlocks[index] = { type: kind, [field]: (previous?.[field] || "") + event.delta };
      }
      if (type === "message_delta" && kind === "text" && typeof event.delta === "string" && event.delta) {
        this.loopText = ((this.loopText || "") + event.delta).slice(-20000);
        const now = Date.now();
        if (now - (this.lastLoopCheckAt || 0) > 2500) {
          this.lastLoopCheckAt = now;
          const hit = findRepetition(this.loopText);
          if (hit) loopAbort(this, hit);
        }
      }
      const snapshot = this.snapshotDue(type, event)
        ? summariseAssistant(event.partial || { content: this.assistantBlocks })
        : undefined;
      const deltaChars = typeof event.delta === "string" ? event.delta.length : 0;
      if (this.turn) {
        if (kind === "thinking") this.turn.thinkingChars += deltaChars;
        else this.turn.chars += deltaChars;
      }
      noteTurnActivity(this, kind === "thinking" ? "reasoning" : "generating");
      this.broadcast({
        type,
        cwd: this.cwd,
        messageId: frame.messageId,
        kind: event.type === "thinking_delta" ? "thinking" : "text",
        delta: event.delta,
        contentIndex: event.contentIndex,
        toolCall: event.toolCall,
        partial: snapshot,
      });
      return;
    }

    if (frame.type === "message_start" || frame.type === "message_end") {
      if (frame.message?.role === "assistant") {
        this.assistantBlocks = [];
        if (frame.type === "message_start") {
          this.partialAt = 0;
          this.partialChars = 0;
          this.streamedChars = 0;
        }
      }
      this.broadcast({
        type: frame.type,
        cwd: this.cwd,
        messageId: frame.messageId,
        role: frame.message?.role,
        message: frame.type === "message_end" ? {
          ...summariseMessage(frame.message, frame.messageId),
          ...(frame.message?.role === "user" && !frame.message.synthetic && this.clientMessageId
            ? { clientMessageId: this.clientMessageId } : {}),
        } : undefined,
        role: frame.message?.role,
      });
      if (frame.type === "message_end" && frame.message?.role === "user" && !frame.message.synthetic) this.clientMessageId = undefined;
      if (frame.type === "message_start" && frame.message?.role === "assistant") {
        this.broadcast({ type: "streaming", cwd: this.cwd, active: true });
        noteTurnActivity(this, "prefill", "");
      } else if (frame.type === "message_end" && frame.message?.role === "assistant") {
        noteTurnActivity(this, "thinking", "");
        // A loop that arrives faster than the 2.5 s interval would never be seen
        // while streaming, so the finished message is checked as well.
        if (!this.loopGuard || Date.now() - this.loopGuard.at >= 15000) {
          const hit = findRepetition(this.loopText || "");
          if (hit) loopAbort(this, hit);
        }
      } else if (frame.type === "message_end" && frame.message?.role === "user") {
        noteTurnActivity(this, "prefill", "");
      }
      return;
    }

    if (frame.type === "tool_execution_start" || frame.type === "tool_execution_update" || frame.type === "tool_stream_update" || frame.type === "tool_execution_end") {
      const type = {
        tool_execution_start: "tool_start",
        tool_execution_update: "tool_update",
        tool_stream_update: "tool_stream",
        tool_execution_end: "tool_end",
      }[frame.type];
      this.broadcast({
        type,
        cwd: this.cwd,
        toolCallId: frame.toolCallId,
        toolName: frame.toolName,
        args: frame.args,
        intent: frame.intent,
        partial: frame.partialResult ?? frame.update,
        result: frame.result,
        isError: frame.isError,
      });
      if (changed && frame.toolCallId) finishTurn(this, frame.toolCallId);
      if (frame.type === "tool_execution_start" && this.turn) {
        this.turn.toolCalls += 1;
        this.turn.toolName = String(frame.toolName || "");
        // Count each call once: OMP can emit several events for one call, and a
        // duplicate event must not look like the model repeating itself.
        const callId = String(frame.toolCallId || "");
        this.seenToolIds ||= new Set();
        if (!callId || !this.seenToolIds.has(callId)) {
          if (callId) this.seenToolIds.add(callId);
          this.toolCalls = (this.toolCalls || []).concat(toolLoopKey(frame.toolName, frame.args)).slice(-6);
          const toolHit = toolLoopHit(this.toolCalls);
          if (toolHit) {
            noteLoopAbortDetail(this, frame);
            loopAbort(this, toolHit);
          }
        }
      }
      if (frame.type === "tool_execution_end" && this.turn) this.turn.toolName = "";
      noteTurnActivity(this,
        frame.type === "tool_execution_end" ? "thinking" : "tool",
        frame.type === "tool_execution_end" ? "" : String(frame.toolName || ""));
      return;
    }

    if (frame.type === "agent_start" || frame.type === "agent_end" || frame.type === "turn_start" || frame.type === "turn_end") {
      this.broadcast({ type: frame.type, cwd: this.cwd });
      if (frame.type === "agent_end") {
        this.pendingUi.clear();
        this.broadcast({ type: "ui_cancel", cwd: this.cwd, targetId: "" });
        this.broadcast({ type: "streaming", cwd: this.cwd, active: false });
        this.refreshState().catch(() => {});
      }
      return;
    }

    if (frame.type === "prompt_result") {
      this.broadcast({
        type: "prompt_result",
        cwd: this.cwd,
        status: frame.status,
        error: displayModelError(frame.error),
        sessionSettled: frame.sessionSettled,
      });
      this.pendingUi.clear();
      this.broadcast({ type: "streaming", cwd: this.cwd, active: false });
      this.refreshState().catch(() => {});
      return;
    }

    if (frame.type === "session_settled") {
      this.pendingUi.clear();
      this.broadcast({ type: "session_settled", cwd: this.cwd });
      if (gotifyEnabledFor("task_done")) sendGotify("Oppgave fullført", `OMP fullførte en oppgave i ${this.cwd}`, 4, `settled:${this.cwd}:${Date.now()}`).catch(() => {});
      return;
    }

    if (frame.type === "notice") {
      this.broadcast({ type: "notice", cwd: this.cwd, notice: frame });
      return;
    }

    if (frame.type === "host_tool_call" || frame.type === "host_uri_request") {
      // We publish no host tools/URIs; answer so OMP never hangs.
      this.write({ type: frame.type === "host_tool_call" ? "host_tool_result" : "host_uri_result", id: frame.id, isError: true, error: "Host tools are not available in Nimay OMP Chat" });
      return;
    }
  }

  async localCommand(message) {
    if (this.commandOutput) throw new Error("En OMP-administrasjonskommando pågår.");
    this.commandOutput = [];
    const token = this.turn ? null : beginTurn(this, "command", { awaitingAck: true });
    try {
      const result = await this.rpc("prompt", { message });
      if (token && this.turn?.token === token) this.turn.awaitingAck = false;
      if (result?.agentInvoked !== false) throw new Error("OMP returnerte ikke et lokalt kommandosvar.");
      return this.commandOutput.join("\n");
    } finally {
      this.commandOutput = null;
      if (token) settleTurn(this, "command_done", { changes: "keep", broadcast: false });
    }
  }

  onUiRequest(frame) {
    const method = frame.method;
    if (method === "cancel") {
      if (frame.targetId) this.pendingUi.delete(frame.targetId);
      this.broadcast({ type: "ui_cancel", cwd: this.cwd, targetId: frame.targetId });
      return;
    }
    if (method === "notify") {
      this.broadcast({ type: "notice", cwd: this.cwd, message: frame.message, level: frame.notifyType });
      return;
    }
    if (method === "setTitle") {
      if (frame.title) {
        this.sessionTitle = frame.title;
        this.broadcast({ type: "session_info", cwd: this.cwd, id: this.sessionId, title: frame.title });
      }
      return;
    }
    if (method === "setStatus" || method === "setWidget" || method === "set_editor_text" || method === "open_url") {
      this.broadcast({ type: "ui_passive", cwd: this.cwd, method, frame });
      return;
    }
    // Only binary confirmations and explicit allow/deny choices are eligible.
    const choices = Array.isArray(frame.options) ? frame.options.filter(option => typeof option === "string") : [];
    const allowOption = choices.some(option => /^(deny|reject|decline|no|avvis|nei|ikke tillat)\b/i.test(option))
      ? choices.find(option => /^(allow once|approve once|allow|approve|yes|tillat|godkjenn|ja)$/i.test(option))
      : undefined;
    const approval = CONFIG.approvalMode === "yolo" && nativeToolApproval(frame);
    if (approval) {
      this.write({ type: "extension_ui_response", id: frame.id, value: approval });
      return;
    }
    // "Alltid tillat" records a scoped entry instead of flipping the whole
    // bridge into yolo, so one approval cannot auto-approve every future tool.
    const scoped = (CONFIG.approved || []).find(item => item.method === method && item.title === frame.title);
    if (scoped) {
      if (method === "confirm") {
        this.write({ type: "extension_ui_response", id: frame.id, confirmed: true });
        return;
      }
      if (method === "select" && (scoped.value || allowOption)) {
        this.write({ type: "extension_ui_response", id: frame.id, value: scoped.value || allowOption });
        return;
      }
    }
    const request = {
      type: "ui_request",
      cwd: this.cwd,
      id: frame.id,
      method,
      title: frame.title,
      message: frame.message,
      options: frame.options,
      optionDetails: frame.optionDetails,
      placeholder: frame.placeholder,
      prefill: frame.prefill,
      questions: frame.questions,
      timeout: frame.timeout,
      allowOption,
      allowAlways: (method === "confirm" || (method === "select" && !!allowOption))
        && CONFIG.approvalMode !== "yolo" && CONFIG.approvalMode !== "deny"
        && !/enhetsstyring|enable tool for this run|install and enable project skill/i.test(frame.title || ""),
      sessionFile: this.sessionFile,
    };
    this.pendingUi.set(frame.id, request);
    this.broadcast(request);
    if (frame.title !== "Enhetsstyring · godkjenning" && gotifyEnabledFor("approval") && (method === "select" || method === "confirm")) {
      sendGotify("Godkjenning nødvendig", `${frame.title || "OMP"}: ${frame.message || ""}`.trim(), 7, `approval:${this.cwd}:${frame.id}`).catch(() => {});
    }
    if (gotifyEnabledFor("agent_waiting") && (method === "input" || method === "editor" || method === "ask")) {
      sendGotify("Agent venter på svar", `${frame.title || "OMP"} venter på input`, 5, `waiting:${this.cwd}:${frame.id}`).catch(() => {});
    }
  }

  write(frame) {
    if (!this.child || !this.child.stdin.writable) return false;
    this.child.stdin.write(JSON.stringify(frame) + "\n");
    return true;
  }

  rpc(type, params = {}, timeoutMs = 30000) {
    const id = `b${++rpcSequence}`;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(id);
        reject(new Error(`Tidsavbrudd: ${type}`));
      }, timeoutMs);
      this.pending.set(id, { resolve, reject, timer });
      const frame = { type, id, ...params };
      if (!this.write(frame)) {
        clearTimeout(timer);
        this.pending.delete(id);
        reject(new Error("OMP er ikke tilkoblet"));
      }
    });
  }

  async refreshState() {
    if (!this.ready) return null;
    const state = await this.rpc("get_state");
    if (!state) return null;
    this.state = state;
    if (state.sessionFile) this.sessionFile = state.sessionFile;
    if (state.sessionId) this.sessionId = state.sessionId;
    if (state.sessionName) this.sessionTitle = state.sessionName;
    this.broadcast({ type: "state", cwd: this.cwd, state: publicState(state, this.working) });
    return state;
  }

  /**
   * Decide whether to attach a full snapshot of the streaming message.
   *
   * The clients rebuild the live bubble from the snapshot, but sending one with
   * every token is quadratic: a 20k-character answer pushed tens of megabytes
   * through the bridge and forced a client re-render per copy. Deltas are enough
   * between snapshots, so snapshots are rate limited and get sparser as the
   * answer grows. Tool-call boundaries always include one, because the clients
   * read the tool call from it.
   */
  snapshotDue(type, event) {
    const chars = typeof event.delta === "string" ? event.delta.length : 0;
    this.partialChars = (this.partialChars || 0) + chars;
    this.streamedChars = (this.streamedChars || 0) + chars;
    if (type !== "message_delta") return true;
    const interval = this.streamedChars < 16384 ? 150 : this.streamedChars < 65536 ? 500 : 2000;
    if (this.partialAt && Date.now() - this.partialAt < interval && this.partialChars < 4096) return false;
    this.partialAt = Date.now();
    this.partialChars = 0;
    return true;
  }

  broadcast(event) {
    const payload = { sessionFile: this.sessionFile || undefined, ...event, ts: Date.now(),
      ...(this.rpcReceivedAt && { trace: { ompAt: this.ompEventAt, bridgeReceivedAt: this.rpcReceivedAt } }) };
    for (const subscriber of this.subscribers) {
      try {
        subscriber(payload);
      } catch {
        // dropped subscriber
      }
    }
    globalBroadcast(payload);
  }

  /**
   * Forward the local model server's own live metrics while a turn runs, so the
   * clients can show prefill/context progress, cache reuse and tok/s instead of
   * a generic "thinking" label. Reads the server the bridge already manages; if
   * it exposes no /metrics the poll simply stays silent.
   */
  startModelMetrics() {
    this.stopModelMetrics();
    if (process.env.OMPCHAT_BRIDGE_METRICS === "0") return;
    const resident = localModels.readResident();
    const model = this.state?.model;
    // The resident record can lag a switch-on-request: prefer the origin of the model this
    // turn actually uses, so tok/s keeps flowing for every installed model.
    let target = resident?.origin && resident.id ? resident : null;
    if (model?.id && model.baseUrl) {
      try {
        const origin = new URL(model.baseUrl).origin;
        if (!target || target.id !== model.id) target = { id: model.id, origin };
      } catch {}
    }
    if (!target?.origin || !target.id) return;
    let last = "";
    const poll = async () => {
      try {
        // Only report the model this runtime is actually using, so a
        // concurrently running conversation cannot inherit another model's
        // numbers.
        const current = this.state?.model;
        if (current?.id && current.id !== target.id) return;
        const response = await fetch(target.origin + "/metrics", { signal: AbortSignal.timeout(2500) });
        if (!response.ok) return;
        const data = await response.json();
        const live = data?.live || {};
        const request = Array.isArray(data?.requests) ? data.requests[0] : null;
        const cache = data?.conversation_cache || {};
        const payload = {
          type: "model_metrics",
          cwd: this.cwd,
          sessionFile: this.sessionFile,
          engine: target.mode || target.engine || "llama.cpp",
          live: {
            state: live.state ?? null,
            phase: live.phase ?? null,
            queued: live.queued ?? 0,
            prompt_tokens: live.prompt_tokens ?? null,
            prompt_read: live.prompt_read ?? null,
            prompt_total: live.prompt_total ?? null,
            generated: live.generated ?? null,
            max_tokens: live.max_tokens ?? null,
            elapsed_s: live.elapsed_s ?? null,
            tok_s: live.tok_s ?? null,
            tok_s_mean: live.tok_s_mean ?? null,
            prefill_tok_s_mean: live.prefill_tok_s_mean ?? null,
            reused: live.reused ?? null,
          },
          request: request ? {
            prompt_tokens: request.prompt_tokens ?? null,
            reused: request.reused ?? null,
            prompt_ms: request.prompt_ms ?? null,
            decode_ms: request.decode_ms ?? null,
            first_engine_token_s: request.first_engine_token_s ?? null,
            hit_rate: request.hit_rate ?? null,
            duration_s: request.duration_s ?? null,
          } : null,
          cache: { parked: cache.parked ?? 0, bytes: cache.bytes ?? 0, evictions: cache.evictions ?? 0, restores: cache.restores ?? 0 },
        };
        const signature = JSON.stringify([payload.live, payload.request, payload.cache]);
        if (signature === last) return;
        last = signature;
        // The engine's own numbers are the strongest "is it really working?"
        // signal: prefill can run for minutes without a single token reaching us.
        if (this.turn) {
          const engineState = String(live.state || "").toLowerCase();
          const busy = engineState && engineState !== "idle" && engineState !== "ready";
          this.turn.engineBusy = !!busy;
          if (Number.isFinite(Number(live.generated))) this.turn.generated = Number(live.generated);
          if (Number.isFinite(Number(live.tok_s)) && Number(live.tok_s) > 0) this.turn.tokPerSec = Math.round(Number(live.tok_s));
          if (Number.isFinite(Number(live.prompt_read)) && Number.isFinite(Number(live.prompt_total)) && Number(live.prompt_total) > 0) {
            this.turn.percent = Math.min(100, Math.round((Number(live.prompt_read) / Number(live.prompt_total)) * 100));
          }
          if (busy) {
            const phase = /prefill/.test(engineState) ? "prefill"
              : /load|start|warm/.test(engineState) ? "loading"
              : this.turn.phase === "tool" ? "tool" : "generating";
            noteTurnActivity(this, phase, live.tok_s ? Math.round(Number(live.tok_s)) + " tok/s" : "");
          }
        }
        this.broadcast(payload);
      } catch {
        // The model server has no metrics endpoint; nothing to forward.
      }
    };
    this.modelMetricsTimer = setInterval(poll, 1000);
    void poll();
  }

  stopModelMetrics() {
    if (this.modelMetricsTimer) {
      clearInterval(this.modelMetricsTimer);
      this.modelMetricsTimer = null;
    }
  }

  subscribe(fn) {
    this.subscribers.add(fn);
    return () => this.subscribers.delete(fn);
  }

  async stop() {
    settleTurn(this, "stopped", { changes: "cancel", broadcast: true });
    this.subscribers.clear();
    if (this.modelPreparation) this.modelPreparation.cancelled = true;
    if (!this.child) return;
    try {
      this.child.stdin.end();
    } catch {}
    const child = this.child;
    this.child = null;
    this.ready = false;
    await new Promise((resolve) => {
      const timer = setTimeout(() => {
        try {
          child.kill("SIGKILL");
        } catch {}
        resolve();
      }, 2000);
      child.once("exit", () => {
        clearTimeout(timer);
        resolve();
      });
    });
  }
}

function displayModelError(error) {
  const message = typeof error === "string" ? error : error?.message || "";
  return /thinking.loop/i.test(message) ? "OMP oppdaget gjentakende resonnering." : message;
}

/** Providers that run on this machine and never need an API key. */
const LOCAL_MODEL_PROVIDERS = new Set(["ollama", "llama.cpp", "llamacpp", "strata", "lmstudio", "lm-studio", "local"]);

// -------------------------------------------------------------------------
// OMP provider keys
// -------------------------------------------------------------------------
// OMP stores provider keys in its own SQLite database (`auth_credentials`,
// a JSON blob `{ key, source }`). The bridge must read them so a key the user
// already added in OMP also works through the apps instead of being reported
// as missing. Read-only, cached by mtime, and the key never leaves this file
// through the API — only whether it exists.
const OMP_AUTH_DB = process.env.OMP_AUTH_DB || path.join(os.homedir(), ".omp", "agent", "agent.db");
let ompAuthCache = { at: 0, mtimeMs: -1, keys: new Map() };

function ompAuthKeys() {
  try {
    if (!fs.existsSync(OMP_AUTH_DB)) return new Map();
    const stat = fs.statSync(OMP_AUTH_DB);
    if (ompAuthCache.mtimeMs === stat.mtimeMs && Date.now() - ompAuthCache.at < 30000) return ompAuthCache.keys;
    // node:sqlite exists from Node 22.5; on older runtimes this silently
    // degrades to 'keys only from the bridge config'.
    const { DatabaseSync } = requireSqlite();
    if (!DatabaseSync) return new Map();
    const db = new DatabaseSync(OMP_AUTH_DB, { readOnly: true });
    const rows = db.prepare("SELECT provider, data FROM auth_credentials").all();
    db.close();
    const keys = new Map();
    for (const row of rows) {
      const provider = String(row.provider || "").toLowerCase();
      if (!provider) continue;
      let parsed = null;
      try { parsed = JSON.parse(String(row.data || "")); } catch { parsed = null; }
      const key = String(parsed?.key || parsed?.apiKey || "").trim();
      if (key) keys.set(provider, key);
    }
    ompAuthCache = { at: Date.now(), mtimeMs: stat.mtimeMs, keys };
    return keys;
  } catch (error) {
    log("debug", `OMP-nøkler kunne ikke leses: ${error?.message || error}`);
    return new Map();
  }
}

const nodeRequire = createRequire(import.meta.url);

function requireSqlite() {
  try {
    return nodeRequire("node:sqlite");
  } catch {
    return {};
  }
}

/** True when a provider can authenticate: local, bridge config or OMP's store. */

function providerHasKey(provider) {
  const name = String(provider || "").toLowerCase();
  if (!name) return false;
  if (LOCAL_MODEL_PROVIDERS.has(name)) return true;
  const saved = (CONFIG.providers || {})[name] || {};
  if (saved.apiKey || saved.key) return true;
  return ompAuthKeys().has(name);
}

/** Which store the key comes from; shown to the user, never the key itself. */
function providerKeySource(provider) {
  const name = String(provider || "").toLowerCase();
  if (LOCAL_MODEL_PROVIDERS.has(name)) return "local";
  const saved = (CONFIG.providers || {})[name] || {};
  if (saved.apiKey || saved.key) return "bridge";
  if (ompAuthKeys().has(name)) return "omp";
  return "";
}

function publicModel(model) {
  if (!model) return null;
  const provider = model.provider;
  // A cloud model without a key would fail on every send. Say so up front so
  // the apps can mark it (or offer to add the key) instead of letting the user
  // pick a dead end.
  const usable = providerHasKey(provider);
  return {
    id: model.id,
    name: model.name || model.id,
    provider: provider,
    api: model.api,
    reasoning: !!model.reasoning,
    input: model.input || ["text"],
    contextWindow: model.contextWindow ?? null,
    maxTokens: model.maxTokens ?? null,
    cost: model.cost || null,
    thinking: model.thinking || null,
    usable: usable,
    requiresKey: !usable,
    keySource: providerKeySource(provider),
    local: LOCAL_MODEL_PROVIDERS.has(String(provider || "").toLowerCase()),
  };
}

function publicModels(models) {
  return (models || []).map(publicModel).filter(Boolean);
}

function publicState(state, working = false) {
  if (!state) return null;
  return {
    sessionId: state.sessionId,
    sessionFile: state.sessionFile,
    sessionName: state.sessionName || "",
    model: publicModel(state.model),
    thinkingLevel: state.thinkingLevel,
    isStreaming: !!state.isStreaming,
    working: !!(working || state.isStreaming || state.isCompacting),
    isCompacting: !!state.isCompacting,
    messageCount: state.messageCount || 0,
    queuedMessageCount: state.queuedMessageCount || 0,
    isSettled: !!state.isSettled,
    todoPhases: state.todoPhases || [],
    tokensPerSecond: state.tokensPerSecond ?? null,
    contextUsage: state.contextUsage || null,
    fastModeEnabled: !!state.fastModeEnabled,
    slowModeSupported: !!state.slowModeSupported,
    steeringMode: state.steeringMode || "one-at-a-time",
    followUpMode: state.followUpMode || "one-at-a-time",
  };
}

function nativeToolApproval(request) {
  if (request.method !== "select" || !/^Allow tool: [^\r\n]+/i.test(request.title || "")) return undefined;
  const choices = Array.isArray(request.options) ? request.options : [];
  return choices.some(option => /^deny$/i.test(option)) ? choices.find(option => /^approve$/i.test(option)) : undefined;
}

function visibleSegments(content) {
  if (!Array.isArray(content)) return [];
  return content.flatMap(block => {
    if (block?.type === "text" && typeof block.text === "string") return [{ type: "text", text: block.text }];
    if (block?.type === "thinking" && !block.redacted && typeof block.thinking === "string") {
      return [{ type: "thinking", text: block.thinking }];
    }
    return [];
  });
}

function summariseAssistant(message) {
  if (!message) return null;
  const content = Array.isArray(message.content) ? message.content : [];
  return {
    text: content.filter((b) => b && b.type === "text").map((b) => b.text).join(""),
    segments: visibleSegments(content),
    model: message.model ? `${message.provider || ""}${message.provider ? "/" : ""}${message.model}` : "",
    stopReason: message.stopReason,
    error: displayModelError(message.errorMessage),
  };
}

function summariseMessage(message, messageId) {
  if (!message) return null;
  const base = {
    id: messageId || `m${Date.now()}`,
    role: message.role,
    timestamp: message.timestamp || Date.now(),
  };
  if (message.role === "user") {
    return {
      ...base,
      synthetic: !!message.synthetic,
      text: textOfContent(message.content),
      images: Array.isArray(message.content) ? message.content.filter((b) => b && b.type === "image").length : 0,
      status: "done",
    };
  }
  if (message.role === "assistant") {
    const summary = summariseAssistant(message);
    return {
      ...base,
      ...summary,
      duration: message.duration, ttft: message.ttft,
      timings: message.timings || (message.eval_duration > 0 ? {
        predicted_n: message.eval_count, predicted_ms: message.eval_duration / 1e6,
        prompt_ms: message.prompt_eval_duration == null ? undefined : message.prompt_eval_duration / 1e6,
        prompt_per_second: message.prompt_eval_duration > 0 ? message.prompt_eval_count * 1e9 / message.prompt_eval_duration : undefined
      } : undefined),
      toolCalls: (Array.isArray(message.content) ? message.content : [])
        .filter((b) => b && b.type === "toolCall")
        .map((b) => ({ id: b.id, name: b.name, args: b.arguments, state: "queued" })),
      usage: message.usage || null,
      status: message.errorMessage ? "error" : "done",
    };
  }
  if (message.role === "toolResult") {
    return {
      ...base,
      toolCallId: message.toolCallId,
      toolName: message.toolName,
      text: textOfContent(message.content),
      isError: !!message.isError,
      status: "done",
    };
  }
  return { ...base, text: textOfContent(message.content), status: "done" };
}

// ---------------------------------------------------------------------------
// Runtime pool
// ---------------------------------------------------------------------------

const runtimes = new Map();
const modelJobs = new Map();
const profileFile = path.join(HERE, "chat-profiles.json");
const chatProfiles = new Map(Object.entries(readJsonFile(profileFile) || {}));
const defaultChatProfile = { mode: "build", light: false };
let localCatalog;
let localCatalogExpires = 0;
let localDiscovery;

function isLocalModel(model) {
  if (!model) return false;
  if (["ollama", "llama.cpp", "llamacpp", "strata"].includes(String(model.provider || "").toLowerCase())) return true;
  return /^https?:\/\/(?:localhost|127\.0\.0\.1|\[::1\])(?=[:/]|$)/i.test(String(model.baseUrl || model.origin || ""));
}

async function prepareChatModel(runtime, model = runtime.state?.model, { selection = false } = {}) {
  const preparation = { cancelled: false, queued: false };
  const operationId = crypto.randomUUID();
  let sequence = 0;
  let phaseName = "";
  let phaseItem = model;
  let phaseStartedAt = Date.now();
  // Ollama and llama.cpp do not report load progress, so the percentage is an honest estimate:
  // it advances with the phase deadline and jumps to 100 only when the engine confirms the model.
  const phaseEstimate = (phase) => phase === "starting" || phase === "stopping" ? 8000
    : phase === "unloading" || phase === "unloaded" ? 4000 : 22000;
  const detailFor = (phase, item) => {
    const nm = item?.name || item?.modelId || item?.id || "modellen";
    const engine = item?.label || (item?.mode === "ollama" ? "Ollama" : "llama.cpp");
    switch (phase) {
      case "unloading": case "unloaded": return `Avlaster ${nm} …`;
      case "starting": case "stopping": return `Starter ${engine} …`;
      case "loading": return `Laster ${nm} i ${engine} …`;
      case "waiting": return "Venter på ledig GPU …";
      case "ready": return "Modell klar";
      case "cloud": return "Skyen er klar";
      case "failed": return "Kunne ikke klargjøre modellen";
      default: return `${nm} …`;
    }
  };
  const progress = (phase, item = model) => {
    if (phase !== phaseName) { phaseName = phase; phaseItem = item; phaseStartedAt = Date.now(); }
    const elapsed = Date.now() - phaseStartedAt;
    const percent = phase === "ready" || phase === "cloud" ? 100
      : phase === "failed" ? null
      : Math.min(95, Math.round((elapsed / phaseEstimate(phase)) * 100));
    runtime.modelPhase = { type: "model_preparing", cwd: runtime.cwd, sessionFile: runtime.sessionFile,
      operationId, sequence: ++sequence, phase, name: item?.name || item?.modelId || item?.id || item?.provider,
      engine: item?.label || (item?.mode === "ollama" ? "Ollama" : item?.managed || item?.command ? "llama.cpp" : undefined),
      detail: detailFor(phase, item), percent, elapsedMs: elapsed };
    runtime.broadcast(runtime.modelPhase);
    if (runtime.turn) {
      // Loading or unloading a model is real work, not a hang: it keeps the
      // turn's activity clock fresh and gives the clients a truthful phase.
      const turnPhase = phase === "waiting" ? "waiting_gpu"
        : phase === "loading" ? "loading"
        : phase === "unloading" || phase === "unloaded" ? "unloading"
        : phase === "ready" || phase === "cloud" ? "preparing" : "preparing";
      runtime.turn.modelName = item?.name || item?.modelId || item?.id || "";
      runtime.turn.percent = percent;
      noteTurnActivity(runtime, turnPhase,
        detailFor(phase, item) + (percent != null ? ` ${percent} %` : ""));
    }
  };
  const ticker = setInterval(() => { if (phaseName && phaseName !== "ready" && phaseName !== "failed") progress(phaseName, phaseItem); }, 700);
  runtime.modelPreparation = preparation;
  let lease;
  let retained = false;
  let memorySwitched = true;
  try {
    if (!model) return;
    let next;
    if (localModels.managedForModel(model)) next = { ...model, managed: true };
    else if (!model.baseUrl || /^https?:\/\/(?:localhost|127\.0\.0\.1|\[::1\])(?=[:/]|$)/i.test(model.baseUrl)) {
      if (Date.now() >= localCatalogExpires) {
        localDiscovery ??= localModels.discoverLocal().then(catalog => {
          localCatalog = catalog;
          localCatalogExpires = Date.now() + 8000;
        }).finally(() => { localDiscovery = undefined; });
        await localDiscovery;
      }
      next = localModels.matchLocal(model, localCatalog);
    }
    if (preparation.cancelled) throw new Error("Oppgaven ble avbrutt.");
    if (!next && isLocalModel(model)) {
      const label = model.name || model.id || model.modelId || "modellen";
      throw new Error(`Serveren for ${label} kjører ikke. Start den på PC-en, eller velg en skymodell.`);
    }
    if (!next && !selection) return;
    while (!lease) {
      try { lease = await localModels.acquireGpu({ model: next?.name || next?.id || "", session: runtime.sessionFile || "", cwd: runtime.cwd || "" }); break; }
      catch (error) {
        if (error.code !== 'GPU_BUSY') throw error;
        // A cloud inference does not need to take the GPU away from a local turn.
        if (!next) {
          if (selection) { progress("cloud", model); memorySwitched = false; }
          return;
        }
        if (selection) {
          const lease = error.lease || localModels.gpuLeaseInfo?.();
          const who = lease?.model ? `${lease.model}` : "en lokal modell";
          const mins = lease?.startedAt ? Math.max(1, Math.round((Date.now() - Number(lease.startedAt)) / 60000)) : 0;
          throw new Error(`En lokal modell jobber allerede (${who}${mins ? ", " + mins + " min" : ""}). Vent til den er ferdig, velg en skymodell, eller frigjør GPU-en i modellvalget.`);
        }
      }
      if (!preparation.queued) {
        preparation.queued = true;
        progress("waiting", next);
      }
      if (preparation.cancelled) throw new Error("Oppgaven ble avbrutt.");
      await new Promise(resolve => setTimeout(resolve, 150));
    }
    if (preparation.cancelled) throw new Error("Oppgaven ble avbrutt.");
    const previous = localModels.readResident();
    const same = previous && next && (next.managed
      ? previous.managed && previous.provider === next.provider && previous.id === next.id
      : previous.origin === next.origin && previous.id === next.id);
    if (same && !(selection && next.mode === 'ollama')) {
      if (next.managed) { await localModels.ensureManaged(next, progress); progress("ready", next); }
    } else {
      const swap = await localModels.swapMemory(same ? null : previous, next, { warmOllama: selection, onProgress: progress });
      if (next) localModels.saveResident(next);
      else if (swap?.previousUnloaded !== false) localModels.saveResident(null);
      // else: the previous local model is still loaded; keep it as the resident model so the apps show the truth.
      memorySwitched = swap?.previousUnloaded !== false;
    }
    if (next && !selection && !preparation.cancelled) {
      runtime.releaseGpu = lease;
      retained = true;
    }
    if (!next && selection) progress("cloud", model);
    return { memorySwitched };
  } catch (error) {
    progress("failed", model);
    throw error;
  } finally {
    // The ticker used to outlive the preparation: every prompt left an interval
    // behind that kept broadcasting "model_preparing" forever, which is what
    // made both clients show a stale "Laster …95 %" overlay for good.
    clearInterval(ticker);
    runtime.modelPhase = null;
    if (!retained) lease?.();
    runtime.modelPreparation = undefined;
    if (preparation.cancelled) throw new Error("Oppgaven ble avbrutt.");
  }
}

/** A turn that stops producing frames must not lock the session forever. */
const localStallLog = new Map();

/** Cancel hung local generations after repeated stream stalls; unload after three in ten minutes. */
async function noteLocalStall(runtime) {
  try {
    const resident = localModels.readResident();
    const managed = resident ? localModels.managedForModel(resident) : null;
    if (!managed) return;
    const key = managed.id || managed.modelId || "local";
    const now = Date.now();
    const events = (localStallLog.get(key) || []).filter((at) => now - at < 10 * 60 * 1000);
    events.push(now);
    localStallLog.set(key, events);
    log("warn", `Strømmstopp på ${key} (${events.length} på 10 min) – avbryter hengende forespørsel.`);
    await localModels.cancelManaged(managed);
    if (events.length >= 3) {
      localStallLog.set(key, []);
      await localModels.unloadManagedModel(managed);
      runtime?.broadcast?.({
        type: "notice",
        message: "Modellen låste seg gjentatte ganger. Serveren er lastet ut – neste melding laster den på nytt.",
      });
    }
  } catch (error) {
    log("debug", `noteLocalStall: ${error.message}`);
  }
}

/** Requests the server still runs while no turn is active are orphans from a stalled stream. */
async function cancelOrphanRequests() {
  const servers = localModels.loadManagedServers();
  for (const server of servers) {
    if (!server || !server.port) continue;
    try {
      const status = await (await fetch(`http://127.0.0.1:${server.port}/v1/status`, { signal: AbortSignal.timeout(3000) })).json();
      const inFlight = Number(status?.activity?.in_flight || 0);
      if (inFlight <= 0) continue;
      const activeTurn = [...runtimes.values()].some((runtime) => runtime.working || runtime.state?.isStreaming);
      if (activeTurn) continue;
      log("warn", `Avbryter ${inFlight} hengende forespørsel(er) på ${server.id || server.modelId} (ingen aktiv tur).`);
      await localModels.cancelManaged(server);
    } catch {}
  }
}


let hardwareCache = null;

const classifyGpu = (name) => hardware.classifyGpu(name);

async function detectHardware() {
  if (hardwareCache && Date.now() - hardwareCache.at < 60000) return hardwareCache.value;
  const gpus = [];
  if (process.platform === "win32") {
    try {
      const script = "Get-CimInstance Win32_VideoController | Select-Object Name,AdapterRAM,DriverVersion | ConvertTo-Json -Compress";
      const { stdout } = await new Promise((resolve, reject) => {
        execFile("powershell", ["-NoProfile", "-NonInteractive", "-Command", script], { windowsHide: true, timeout: 8000 },
          (error, stdout) => error ? reject(error) : resolve({ stdout }));
      });
      const parsed = JSON.parse(stdout || "[]");
      const list = Array.isArray(parsed) ? parsed : [parsed];
      for (const item of list) {
        if (!item || !item.Name) continue;
        if (/microsoft basic|remote display|virtual/i.test(item.Name)) continue;
        gpus.push({
          vendor: classifyGpu(item.Name),
          name: String(item.Name).trim(),
          vramMiB: item.AdapterRAM ? Math.round(Number(item.AdapterRAM) / (1024 * 1024)) : null,
          driver: item.DriverVersion || null,
        });
      }
    } catch (error) { log("debug", `GPU-oppslag feilet: ${error.message}`); }
  }
  try {
    const { stdout } = await new Promise((resolve, reject) => {
      execFile("nvidia-smi", ["--query-gpu=name,memory.total", "--format=csv,noheader,nounits"], { windowsHide: true, timeout: 6000 },
        (error, stdout) => error ? reject(error) : resolve({ stdout }));
    });
    const lines = String(stdout || "").trim().split(/\r?\n/).filter(Boolean);
    for (const line of lines) {
      const [name, memory] = line.split(",").map((part) => part.trim());
      const existing = gpus.find((gpu) => gpu.vendor === "nvidia" && gpu.name.replace(/^nvidia /i, "").toLowerCase() === name.replace(/^nvidia /i, "").toLowerCase());
      if (existing) { existing.vramMiB = Number(memory) || existing.vramMiB; continue; }
      gpus.push({ vendor: "nvidia", name, vramMiB: Number(memory) || null, driver: null });
    }
  } catch { /* nvidia-smi is optional */ }
  // Virtual/remote adapters cannot run models, so they neither count as a GPU
  // nor influence the engine recommendation.
  const usable = hardware.usableGpus(gpus);
  const vendors = new Set(usable.map((gpu) => gpu.vendor));
  const cpu = os.cpus()?.[0]?.model || "ukjent CPU";
  const ramGb = Math.round(os.totalmem() / (1024 ** 3) * 10) / 10;
  const recommended = hardware.recommendEngine([...vendors]);
  const value = { os: process.platform, arch: process.arch, cpu, cores: os.cpus()?.length || null, ramGb,
    gpus: usable, ignoredGpus: gpus.length - usable.length, vendors: [...vendors], recommended, at: Date.now() };
  hardwareCache = { at: Date.now(), value };
  return value;
}

function startOrphanGuard() {
  const timer = setInterval(() => { cancelOrphanRequests().catch(() => {}); }, 30000);
  timer.unref?.();
  const contextTimer = setInterval(() => {
    for (const runtime of runtimes.values()) checkContextWarnings(runtime);
  }, 15000);
  contextTimer.unref?.();
}
const REASONING_BUDGETS = { low: 512, normal: 1024, high: 2048 };
const REASONING_EFFORT = { low: "low", normal: "medium", high: "high" };

/** A model that repeats the same block or line forever is looping, not writing code. */
const { findRepetition, findNearDuplicate: nearDuplicateWindow, toolLoopHit, toolLoopKey } = loopGuard;

function findNearDuplicate(runtime, text) {
  const words = loopGuard.normalizeWords(text);
  if (words.length < 420) return null;
  if (words.length - (runtime.dupAt || 0) < 200) return null;
  runtime.dupAt = words.length;
  const current = words.slice(-200);
  const previous = words.slice(-400, -200);
  const result = nearDuplicateWindow(previous, current);
  if (result.hit) {
    runtime.nearDupStreak = (runtime.nearDupStreak || 0) + 1;
    if (runtime.nearDupStreak >= 2) return result.hit;
  } else {
    runtime.nearDupStreak = 0;
  }
  return null;
}

/** Remembers *which* call repeated, so the log and the banner can say it. */
function noteLoopAbortDetail(runtime, frame) {
  runtime.loopSampleTool = String(frame?.toolName || "");
  try {
    runtime.loopSampleArgs = JSON.stringify(frame?.args ?? {}).slice(0, 160);
  } catch {
    runtime.loopSampleArgs = "";
  }
}
function loopAbort(runtime, hit) {
  if (runtime.loopGuard && Date.now() - runtime.loopGuard.at < 15000) return;
  runtime.loopGuard = { at: Date.now(), kind: hit.kind, count: hit.count };
  if (runtime.loopSampleTool) {
    log("warn", `Gjentatt verktøy: ${runtime.loopSampleTool} ${runtime.loopSampleArgs || ""}`.trim());
  }
  log("warn", `Løkke oppdaget (${hit.kind} x${hit.count}) i ${runtime.cwd} – avbryter svaret.`);
  settleTurn(runtime, "loop_guard", { changes: "cancel", ok: false });
  noteAbort(runtime); try { runtime.rpc("abort", {}, 15000); } catch {}
  runtime.broadcast({
    type: "loop_guard",
    cwd: runtime.cwd,
    sessionFile: runtime.sessionFile,
    kind: hit.kind,
    count: hit.count,
    sample: hit.sample,
    toolName: runtime.loopSampleTool || "",
    args: runtime.loopSampleArgs || "",
    canRetry: !!runtime.lastPrompt,
    prompt: runtime.lastPrompt,
    message: hit.kind === "verktøy"
      ? "Modellen gjentok samme verktøykall uten å komme videre, så kjøringen ble stoppet. Prøv igjen med en tydeligere beskjed."
      : "Modellen begynte å gjenta seg, så svaret ble stoppet. Prøv igjen – gjerne med en kortere beskjed.",
  });
  runtime.loopSampleTool = "";
  runtime.loopSampleArgs = "";
}

function checkContextWarnings(runtime) {
  const usage = runtime?.state?.contextUsage;
  if (!usage || !usage.contextWindow || !usage.tokens) return;
  const percent = Math.round((usage.tokens / usage.contextWindow) * 100);
  const level = percent >= 90 ? "critical" : percent >= 75 ? "warning" : null;
  if (!level) { runtime.contextWarnLevel = null; return; }
  if (runtime.contextWarnLevel === level) return;
  runtime.contextWarnLevel = level;
  runtime.broadcast({
    type: "context_usage",
    cwd: runtime.cwd,
    level,
    tokens: usage.tokens,
    window: usage.contextWindow,
    percent,
    canCompact: true,
    message: level === "critical"
      ? `Konteksten er ${percent}% full (${usage.tokens} av ${usage.contextWindow} tokens). Komprimer eller start en ny samtale.`
      : `Konteksten er ${percent}% full. Du kan komprimere for å beholde oversikten.`,
  });
}

async function applyReasoningLevel(level) {
  const resident = localModels.readResident();
  const managed = resident ? localModels.managedForModel(resident) : null;
  if (!managed || !managed.port) return false;
  try {
    const response = await fetch(`http://127.0.0.1:${managed.port}/settings`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ defaults: { reasoning_budget_tokens: REASONING_BUDGETS[level], reasoning_effort: REASONING_EFFORT[level] } }),
      signal: AbortSignal.timeout(8000),
    });
    return response.ok;
  } catch (error) {
    log("warn", `Kunne ikke sette resonneringsbudsjett: ${error.message}`);
    return false;
  }
}

function scheduleContextDigest(runtime) {
  setImmediate(async () => {
    try {
      await runtime.rpc("new_session", {}, 60000);
      log("info", "Kontekst komprimert: ny samtale med sammendrag klart for neste melding.");
    } catch (error) {
      log("warn", `Kunne ikke starte ny samtale etter komprimering: ${error.message}`);
    }
  });
}

function compactDigest(entries, runtime) {
  const clean = (value, max) => String(value || "").replace(/\s+/g, " ").trim().slice(0, max);
  const users = entries.filter((e) => e.role === "user" && (e.text || "").trim()).slice(-30);
  const assistants = entries.filter((e) => e.role === "assistant" && (e.text || "").trim()).slice(-30);
  const files = new Set();
  for (const entry of entries) {
    const matches = String(entry.text || "").match(/[A-Za-z]:\\[^\s"']+|\/[\w./-]{6,}/g) || [];
    for (const match of matches.slice(0, 6)) files.add(match.replace(/[.,;:]+$/, ""));
  }
  const decisions = [];
  for (const entry of assistants) {
    for (const sentence of String(entry.text).split(/(?<=[.!?])\s+/)) {
      if (/\b(besluttet|valgte|bruker vi|vi går for|konkluder|avklart|bestemt)\b/i.test(sentence)) {
        decisions.push("• " + clean(sentence, 180));
      }
      if (decisions.length >= 8) break;
    }
    if (decisions.length >= 8) break;
  }
  const remaining = [];
  try {
    const phases = runtime?.state?.todoPhases || [];
    for (const phase of phases) {
      for (const task of (phase.tasks || phase.items || [])) {
        const title = task?.title || task?.text || "";
        const status = task?.status || (task?.done ? "ferdig" : "gjenstår");
        if (title) remaining.push(`• [${status}] ${clean(title, 140)}`);
      }
      if (remaining.length >= 15) break;
    }
  } catch { /* todos are optional */ }
  const toolNames = [...new Set(entries.map((e) => e.toolName).filter(Boolean))].slice(-12);
  const lines = ["Kontekst fra tidligere samtale (komprimert):"];
  if (users.length) lines.push("Mål og beskjeder:", ...users.map((e) => "• " + clean(e.text, 200)));
  if (decisions.length) lines.push("Beslutninger:", ...decisions);
  if (files.size) lines.push("Filer nevnt: " + [...files].slice(0, 30).join(", "));
  if (toolNames.length) lines.push("Verktøy brukt: " + toolNames.join(", "));
  if (remaining.length) lines.push("Gjenstående oppgaver:", ...remaining);
  if (assistants.length) lines.push("Siste arbeid:", ...assistants.slice(-8).map((e) => "• " + clean(e.text, 160)));
  return lines.join("\n").slice(-8000);
}

/**
 * There is no fixed time limit for a turn any more. A cold model can spend
 * minutes loading, prefilling a 100K-token context or reasoning before it
 * produces its first token, and aborting it for that reason was the second
 * half of the stuck-session problem. Instead the watchdog looks for *activity*:
 * OMP frames, the model server's own metrics, and the inference engine's CPU
 * time. Only when every one of those signals is quiet do we call it a hang.
 */
function startTurnWatchdog() {
  const timer = setInterval(() => { watchdogTick().catch(() => {}); }, 5000);
  if (timer.unref) timer.unref();
  return timer;
}

async function watchdogTick() {
  for (const runtime of runtimes.values()) {
    const turn = runtime.turn;
    if (!turn) continue;
    // A pending approval/question means OMP is waiting for the user, not hung.
    if (runtime.pendingUi?.size) {
      if (turn.phase !== "waiting_input") noteTurnActivity(runtime, "waiting_input", "");
      else publishTurnStatus(runtime);
      continue;
    }
    if (!turn.awaitingAck && turn.phase === "tool") {
      // A tool can legitimately run for many minutes (a build, a download).
      noteTurnActivity(runtime, "tool");
      continue;
    }
    const quiet = Date.now() - turn.lastActivityAt;
    if (quiet < TURN_SLOW_MS) { publishTurnStatus(runtime); continue; }
    if (turn.awaitingAck) { publishTurnStatus(runtime, { force: true }); continue; }
    const engine = await engineActivity(runtime);
    if (engine.busy) {
      // The engine is demonstrably working: restart the clock instead of
      // interrupting a model that is just slow.
      if (quiet >= TURN_HANG_MS) {
        turn.lastActivityAt = Date.now();
        log("info", `Tur ${turn.token} har vært stille i ${Math.round(quiet / 1000)} s, men motoren jobber (${engine.source}). Fortsetter.`);
      }
      turn.engineBusy = true;
      publishTurnStatus(runtime, { force: true });
      continue;
    }
    turn.engineBusy = false;
    if (quiet < TURN_HANG_MS) { publishTurnStatus(runtime, { force: true }); continue; }
    log("warn", `Tur ${turn.token} henger i ${runtime.cwd}: ${Math.round(quiet / 1000)} s uten frames og motoren er ledig (fase ${turn.phase}).`);
    const idleMs = quiet;
    settleTurn(runtime, "hang", { changes: "cancel", ok: false });
    runtime.broadcast({
      type: "turn_stalled", cwd: runtime.cwd, sessionFile: runtime.sessionFile,
      token: turn.token, idleMs, reason: "hang", autoCleared: true,
      canRetry: !!runtime.lastPrompt, prompt: runtime.lastPrompt,
      message: "OMP sluttet å svare. Turen er avsluttet slik at du kan prøve igjen.",
    });
    noteAbort(runtime); try { await runtime.rpc("abort", {}, 10000); } catch {}
    runtime.refreshState?.().catch(() => {});
  }
}

const enginePidCache = new Map();

/** Which local inference server can we ask about this turn? */
function engineOriginFor(runtime) {
  const model = runtime.state?.model || {};
  const base = String(model.baseUrl || "").trim();
  if (base && /^https?:\/\/(?:localhost|127\.0\.0\.1|\[::1\])(?=[:/]|$)/i.test(base)) {
    return base.replace(/\/v1\/?$/i, "");
  }
  if (isLocalModel(model)) {
    if (/ollama/i.test(String(model.provider || ""))) return CONFIG.ollamaUrl || "";
    const resident = localModels.readResident();
    if (resident?.origin) return resident.origin;
  }
  const resident = localModels.readResident();
  if (resident?.origin) return resident.origin;
  return "";
}

function enginePidOnPort(origin) {
  const cached = enginePidCache.get(origin);
  if (cached && Date.now() - cached.at < 300000) return cached.pid;
  const pid = pidOnPort(origin);
  enginePidCache.set(origin, { pid, at: Date.now() });
  return pid;
}

function processCpuMs(pid) {
  return new Promise((resolve) => {
    const script = `(Get-Process -Id ${Number(pid)} -ErrorAction SilentlyContinue).TotalProcessorTime.TotalMilliseconds`;
    execFile("powershell", ["-NoProfile", "-NonInteractive", "-Command", script],
      { windowsHide: true, timeout: 5000 }, (error, stdout) => {
        if (error) return resolve(null);
        const value = parseFloat(String(stdout).trim());
        resolve(Number.isFinite(value) ? value : null);
      });
  });
}

/**
 * Is the inference engine actually working? Three independent signals, cheapest
 * first: the server's metrics endpoint, its CPU time, and an established socket
 * to it. Result is cached briefly because the watchdog and the prompt gate ask
 * the same question.
 */
const normalizeModelId = (id) => String(id || "").trim().split("/").pop().toLowerCase();

async function engineActivity(runtime) {
  const cached = runtime.engineActivity;
  if (cached && Date.now() - cached.at < 3000) return cached;
  const result = { at: Date.now(), busy: false, source: "none", detail: "" };

  const resident = localModels.readResident();
  const model = runtime.state?.model;
  // The model id that OMP reports carries the provider ("llama.cpp/inkling-…")
  // while the resident record stores the bare id. A literal comparison silently
  // disabled the /metrics probe, and during a GPU-bound prefill the CPU check
  // then called the engine idle and a live turn was cleared as stale.
  const residentMatches = resident?.origin
    && (!model?.id || !resident.id || normalizeModelId(model.id) === normalizeModelId(resident.id));
  if (residentMatches) {
    try {
      const response = await fetch(resident.origin + "/metrics", { signal: AbortSignal.timeout(1500) });
      if (response.ok) {
        const data = await response.json();
        const live = data?.live || {};
        const state = String(live.state || "").toLowerCase();
        if (state && state !== "idle" && state !== "ready") {
          result.busy = true;
          result.source = "metrics";
          result.detail = state;
        }
      }
    } catch { /* server without metrics */ }
  }

  if (!result.busy) {
    const origin = engineOriginFor(runtime);
    const pid = origin ? enginePidOnPort(origin) : null;
    if (pid) {
      const cpu = await processCpuMs(pid);
      if (cpu != null) {
        const previous = runtime.engineCpu;
        runtime.engineCpu = { pid, cpu, at: Date.now() };
        if (previous && previous.pid === pid && Date.now() - previous.at < 60000) {
          const elapsed = Date.now() - previous.at;
          const percent = elapsed > 0 ? ((cpu - previous.cpu) / elapsed) * 100 : 0;
          if (percent > 3) {
            result.busy = true;
            result.source = "cpu";
            result.detail = Math.round(percent) + "% CPU";
          }
        }
      }
    }
  }
  runtime.engineActivity = result;
  return result;
}

/**
 * A turn that produced nothing for a while must not block a new prompt. The
 * old version used a flat 20 seconds; now silence only counts when the engine
 * is idle too, and the wait is long enough that a cold prefill survives.
 */
async function clearStaleTurn(runtime, minQuietMs = TURN_SLOW_MS) {
  if (!runtime) return false;
  const turn = runtime.turn;
  if (!turn) {
    // The change tracker can outlive its turn (app closed mid-answer). Drop it
    // instead of blocking the session with it.
    if (turnChanges.isActive(runtime)) {
      try { turnChanges.cancel(runtime); } catch {}
    }
    return false;
  }
  if (turn.awaitingAck || runtime.pendingUi?.size) return false;
  const quiet = Date.now() - turn.lastActivityAt;
  // Prefill and model loading produce no frames for as long as they take. A
  // session with hundreds of messages can spend a minute there, so these phases
  // only count as stale when even the hang threshold has passed.
  const silentByDesign = turn.phase === "prefill" || turn.phase === "loading" || turn.phase === "model";
  const threshold = silentByDesign ? Math.max(minQuietMs, TURN_HANG_MS) : minQuietMs;
  if (quiet < threshold) return false;
  const engine = await engineActivity(runtime);
  if (engine.busy) {
    turn.engineBusy = true;
    turn.lastActivityAt = Date.now();
    log("info", `Tur ${turn.token} har vært stille i ${Math.round(quiet / 1000)} s, men motoren jobber (${engine.source}).`);
    return false;
  }
  log("warn", `Rydder fastlåst tur ${turn.token} i ${runtime.cwd} (${Math.round(quiet / 1000)} s uten aktivitet, fase ${turn.phase}, motor ${engine.source}).`);
  const target = { idleMs: quiet };
  settleTurn(runtime, "stale", { changes: "finish", forced: true, ok: false });
  runtime.broadcast({ type: "turn_stalled", cwd: runtime.cwd, sessionFile: runtime.sessionFile,
    token: turn.token, idleMs: target.idleMs, reason: "stale", autoCleared: true,
    canRetry: !!runtime.lastPrompt, prompt: runtime.lastPrompt });
  noteAbort(runtime); try { await runtime.rpc("abort", {}, 15000); } catch {}
  try { await runtime.refreshState(); } catch {}
  return true;
}

function releaseRuntimeGpu(runtime) {
  const release = runtime.releaseGpu;
  runtime.releaseGpu = undefined;
  release?.();
}
const refreshingWorkspaces = new Map();
const skillActions = new Set(['catalog', 'skill-library', 'preview-skill', 'install-skill', 'set-skill',
  'rollback-skill', 'remove-skill', 'write-lock', 'save-pack']);

function sessionActivity(runtime) {
  if (!runtime?.ready || !runtime.sessionFile) return null;
  if (runtime.pendingUi.size) return "waiting";
  return runtime.turn ? "working" : null;
}
/* OMP shared chat management */
const managingProjects = new Set();
const creatingProjects = new Set();
const managedProjectKey = cwd => IS_WINDOWS ? runtimeKey(cwd).toLowerCase() : runtimeKey(cwd);

function managedChatFile(value, root) {
  try {
    const file = fs.realpathSync(value);
    const relative = path.relative(fs.realpathSync(root), file);
    if (!relative || relative === ".." || relative.startsWith(".." + path.sep) || path.isAbsolute(relative) ||
        !file.toLowerCase().endsWith(".jsonl") || !fs.statSync(file).isFile()) return "";
    return file;
  } catch { return ""; }
}

async function manageChat(res, file, action) {
  const session = loadSession(file);
  if (!session) return json(res, 404, { error: "Fant ikke samtalen." });
  const key = session.cwd ? managedProjectKey(session.cwd) : "";
  const assigned = [...runtimes].filter(([, runtime]) => samePath(runtime.sessionFile, file));
  const tuiActive = !!ompActive && (Date.now() - ompActive.reportedAt < 120000) &&
    samePath(ompActive.sessionFile, file);
  if (managingProjects.has(key) || tuiActive || assigned.some(([, runtime]) => runtime.state?.isStreaming ||
      runtime.restarting || runtime.pending.size || runtime.pendingUi.size || turnChanges.isActive(runtime))) {
    return json(res, 409, { error: "Samtalen er i bruk. Vent til OMP er ferdig og prøv igjen." });
  }
  managingProjects.add(key);
  try {
    for (const [runtimeId, runtime] of assigned) {
      await runtime.stop();
      if (runtimes.get(runtimeId) === runtime) runtimes.delete(runtimeId);
    }
    return await action();
  } finally { managingProjects.delete(key); }
}

// Siste rapporterte aktive OMP-terminalsesjon (fra en valgfri extension).
// Dette er IKKE Bridge-runtimen; det er brukerens faktiske TUI-valg.
let ompActive = null;

function runtimeKey(cwd) {
  return existingDir(cwd) || path.resolve(cwd);
}

function runtimeForSession(cwd, file) {
  if (!file) return runtimes.get(runtimeKey(cwd));
  return [...runtimes.values()].find(runtime => samePath(runtime.cwd, cwd) &&
    (samePath(runtime.sessionFile, file) || samePath(runtime.workspaceSession, file)));
}

/**
 * Kaster hvis et loefte ikke blir innfridd innen fristen. En runtime som har
 * hengt seg (prosessen er dod uten at broen har merket det) svarte aldri, og
 * appen ble staaende i «Tenker» uten en eneste feilmelding.
 */
function withTimeout(promise, ms, label) {
  let timer;
  const frist = new Promise((_, reject) => {
    timer = setTimeout(() => reject(new Error(`${label} svarte ikke innen ${Math.round(ms / 1000)} s`)), ms);
  });
  return Promise.race([promise, frist]).finally(() => clearTimeout(timer));
}

/**
 * Wait for work that reports its own progress (model loading, GPU queue) using
 * *inactivity* instead of a fixed deadline: a 30B model on a slow disk may
 * legitimately take several minutes, but a preparation that stops reporting
 * progress for two minutes is dead. The fixed 45 s limit used to kill prompts
 * on slow machines that were still loading perfectly well.
 */
function withProgressTimeout(promise, progress, { idleMs = 120000, maxMs = 900000, label = "Oppgaven" } = {}) {
  let timer;
  const watch = new Promise((_, reject) => {
    const started = Date.now();
    let last = typeof progress === "function" ? progress() : 0;
    let changedAt = started;
    timer = setInterval(() => {
      const now = Date.now();
      const value = typeof progress === "function" ? progress() : 0;
      if (value !== last) { last = value; changedAt = now; }
      if (now - changedAt > idleMs) {
        clearInterval(timer);
        reject(new Error(`${label} stoppet: ingen fremdrift på ${Math.round(idleMs / 1000)} s.`));
      } else if (now - started > maxMs) {
        clearInterval(timer);
        reject(new Error(`${label} tok mer enn ${Math.round(maxMs / 1000)} s.`));
      }
    }, 1000);
    timer.unref?.();
  });
  return Promise.race([promise, watch]).finally(() => clearInterval(timer));
}

async function getRuntime(cwd, { create = true, sessionFile, chatProfile, newSession = false } = {}) {
  if (managingProjects.has(managedProjectKey(cwd))) throw new Error("En samtale oppdateres. Prøv igjen om et øyeblikk.");
  const folder = runtimeKey(cwd);
  const selected = runtimeForSession(folder, sessionFile);
  const primary = runtimes.get(folder);
  const isolate = newSession && !!primary || sessionFile && !selected && !!primary;
  const key = selected && !newSession ? selected.mapKey : isolate ? folder + '\\0' + (sessionFile || crypto.randomUUID()) : folder;
  if (refreshingWorkspaces.has(key)) return refreshingWorkspaces.get(key);
  let runtime = runtimes.get(key);
  if (!runtime && !create) return null;
  const catalogueRevision = modelCatalogue.catalogueRevision(process.env.PI_CODING_AGENT_DIR || OMP_AGENT_DIR);
  const intended = sessionFile ?? runtime?.sessionFile;
  const profile = chatProfile ?? (intended ? chatProfiles.get(managedProjectKey(intended)) : undefined) ?? defaultChatProfile;
  const profileChanged = JSON.stringify(profile) !== JSON.stringify(runtime?.chatProfile);
  if (runtime?.ready && (profileChanged || runtime.approvalMode !== CONFIG.approvalMode || runtime.catalogueRevision !== catalogueRevision || runtime.workspaceSignature !== workspace.signature(cwd, intended)) &&
      !runtime.working && !runtime.modelPreparation && !runtime.modelSelectionPending && !runtime.pendingUi.size && !runtime.pending.size && !runtime.state?.isStreaming && !turnChanges.isActive(runtime)) {
    const previous = runtime;
    const refresh = (async () => {
      await previous.stop();
      const replacement = new OmpRuntime(folder);
      replacement.mapKey = key;
      replacement.workspaceSession = intended;
      replacement.chatProfile = profile;
      replacement.catalogueRevision = catalogueRevision;
      runtimes.set(key, replacement);
      await replacement.start();
      if (intended && fs.existsSync(intended)) {
        const switched = await replacement.rpc('switch_session', { sessionPath: intended });
        if (!switched?.cancelled) await replacement.refreshState();
      }
      return replacement;
    })().finally(() => refreshingWorkspaces.delete(key));
    refreshingWorkspaces.set(key, refresh);
    return refresh;
  }
  if (!runtime) {
    const stat = fs.statSync(folder, { throwIfNoEntry: false });
    if (!stat || !stat.isDirectory()) throw new Error(`Prosjektmappen finnes ikke: ${key}`);
    runtime = new OmpRuntime(folder);
    runtime.mapKey = key;
    runtime.workspaceSession = intended;
    runtime.chatProfile = profile;
    runtime.catalogueRevision = catalogueRevision;
    runtimes.set(key, runtime);
  }
  await runtime.start();
  if (intended && runtime.workspaceSession === intended && !runtime.sessionFile && fs.existsSync(intended)) {
    const switched = await runtime.rpc('switch_session', { sessionPath: intended });
    if (!switched?.cancelled) await runtime.refreshState();
  }
  runtime.lastUsed = Date.now();
  await evictIdle(runtime);
  return runtime;
}

async function evictIdle(keep) {
  const canEvict = runtime => runtime !== keep && !runtime.working && !runtime.modelPreparation &&
    !runtime.modelSelectionPending && !runtime.pending.size && !runtime.pendingUi.size && !runtime.state?.isStreaming;
  const idleMs = CONFIG.idleMinutes * 60 * 1000;
  const alive = [...runtimes.values()];
  if (alive.length <= CONFIG.maxChildren) {
    for (const runtime of alive) {
      if (alive.length > 1 && Date.now() - runtime.lastUsed > idleMs && runtime.subscribers.size === 0 && canEvict(runtime)) {
        log("info", `evicting idle runtime ${runtime.cwd}`);
        runtimes.delete(runtime.mapKey);
        await runtime.stop();
      }
    }
    return;
  }
  alive.sort((a, b) => a.lastUsed - b.lastUsed);
  while (runtimes.size > CONFIG.maxChildren) {
    const victim = alive.shift();
    if (!victim) break;
    if (!canEvict(victim)) continue;
    runtimes.delete(victim.mapKey);
    await victim.stop();
  }
}

// ---------------------------------------------------------------------------
// HTTP helpers
// ---------------------------------------------------------------------------

// ---------------------------------------------------------------------------
// Filbehandler-hjelpere (liste/overføring/sikkerhet)
// ---------------------------------------------------------------------------

const fsJobs = new Map();

function byteTask(from, to, onProgress, cancelled) {
  const isCancelled = typeof cancelled === "function" ? cancelled : () => false;
  return new Promise((resolve, reject) => {
    let bytes = 0;
    let settled = false;
    const read = fs.createReadStream(from, { highWaterMark: 1024 * 1024 });
    const write = fs.createWriteStream(to);
    const fail = (error) => {
      if (settled) return;
      settled = true;
      read.destroy();
      write.destroy();
      reject(error);
    };
    read.on("data", (chunk) => {
      // A cancel request must stop the copy, not just announce it.
      if (isCancelled()) return fail(new Error("Avbrutt"));
      bytes += chunk.length;
      onProgress(bytes, from);
    });
    read.on("error", fail);
    write.on("error", fail);
    write.on("finish", () => {
      if (settled) return;
      settled = true;
      resolve();
    });
    read.pipe(write);
  });
}

async function copyRecursiveFs(from, to, progress, cancelled) {
  const stat = fs.statSync(from);
  if (!stat.isDirectory()) {
    // En enkeltfil rapporterer total = filstørrelse, så prosent kan vises.
    const size = stat.size;
    return byteTask(from, to, (bytes) => progress(size, bytes), cancelled);
  }
  fs.mkdirSync(to, { recursive: true });
  const stack = [[from, to]];
  let total = 0, done = 0;
  const sizes = [];
  while (stack.length) {
    const [src, dst] = stack.pop();
    let entries = [];
    try { entries = fs.readdirSync(src, { withFileTypes: true }); } catch { continue; }
    fs.mkdirSync(dst, { recursive: true });
    for (const entry of entries) {
      const s = path.join(src, entry.name);
      const d = path.join(dst, entry.name);
      if (entry.isDirectory()) stack.push([s, d]);
      else {
        let sz = 0;
        try { sz = fs.statSync(s).size; } catch {}
        total += sz;
        sizes.push([s, d, sz]);
      }
    }
  }
  for (const [s, d, sz] of sizes) {
    if (typeof cancelled === "function" && cancelled()) throw new Error("Avbrutt");
    fs.mkdirSync(path.dirname(d), { recursive: true });
    await byteTask(s, d, (bytes) => progress(total, done + bytes), cancelled).then(() => {
      done += sz;
      progress(total, done);
    });
  }
  progress(total, done);
}

function runFsJob(id) {
  const job = fsJobs.get(id);
  if (!job) return;
  const cancelled = () => job.cancelled === true;
  setImmediate(() => {
    broadcastFsJob(job, "running");
    copyRecursiveFs(job.from, job.to, (total, done) => {
      job.total = total; job.done = done;
      broadcastFsJob(job, "running");
    }, cancelled)
      .then(() => {
        if (cancelled()) {
          job.finished = true;
          broadcastFsJob(job, "cancelled");
          return;
        }
        job.finished = true; job.done = job.total || job.done;
        broadcastFsJob(job, "done");
        // A cancelled move must never delete the source.
        if (job.op === "move" && fs.existsSync(job.to)) {
          fs.rmSync(job.from, { recursive: true, force: true });
        }
      })
      .catch((error) => {
        job.finished = true;
        job.error = error.message;
        broadcastFsJob(job, cancelled() ? "cancelled" : "error");
      });
  });
}

function broadcastFsJob(job, stage) {
  // Statusen lagres på jobben slik at POST /api/fs/job kan svare med den også.
  job.stage = stage;
  globalBroadcast({
    type: "fs_job",
    id: job.id,
    stage,
    op: job.op,
    from: job.from,
    to: job.to,
    bytes: job.done,
    total: job.total,
    error: job.error || "",
    cwd: "",
    ts: Date.now(),
  });
}

function fsMime(p) {
  const ext = p.slice(p.lastIndexOf(".") + 1).toLowerCase();
  const types = {
    jpg: "image/jpeg", jpeg: "image/jpeg", png: "image/png", gif: "image/gif",
    webp: "image/webp", svg: "image/svg+xml", bmp: "image/bmp",
    pdf: "application/pdf", txt: "text/plain", md: "text/plain", json: "application/json",
    zip: "application/zip", mp3: "audio/mpeg", wav: "audio/wav", m4a: "audio/mp4",
    mp4: "video/mp4", mkv: "video/x-matroska", apk: "application/vnd.android.package-archive",
    exe: "application/x-msdownload",
  };
  return types[ext] || "application/octet-stream";
}

/** Systemstier som (nesten) aldri skal kunne slettes fra telefonen. */
function protectedFsPath(p) {
  // Compare inside the volume root: `path.resolve` always yields
  // "c:\windows\system32", so guards written as "\windows" never matched and the
  // delete endpoint's protection was dead on Windows.
  const full = path.resolve(String(p));
  if (IS_WINDOWS) {
    const relative = path.relative(path.parse(full).root, full).toLowerCase();
    const guards = ["windows", "program files", "program files (x86)", "programdata", "boot",
      "$recycle.bin", "system volume information", "users\\default", "users\\public"];
    if (!relative || relative === ".." || relative.startsWith(".." + path.sep)) return true;
    if (guards.some(guard => relative === guard || relative.startsWith(guard + path.sep) ||
        relative.startsWith(guard + "/"))) return true;
    return samePath(full, HERE) || samePath(full, SESSIONS_ROOT);
  }
  const guards = ["/etc", "/bin", "/sbin", "/usr", "/lib", "/boot", "/sys", "/proc", "/dev", "/var/log"];
  return guards.some(guard => full === guard || full.startsWith(guard + "/"));
}

function normalizedFs(p) {
  return String(p).replace(/\\/g, "/");
}

// --------------------------------------------------------------- diagnostics

const BOOT_AT = Date.now();

function uptimeSeconds() {
  return Math.round((Date.now() - BOOT_AT) / 1000);
}

function tcpListening(port, timeoutMs = 700) {
  return new Promise((resolve) => {
    import("node:net").then(({ default: net }) => {
      const socket = net.connect({ host: "127.0.0.1", port: Number(port) });
      let settled = false;
      const done = (value) => {
        if (settled) return;
        settled = true;
        try { socket.destroy(); } catch {}
        resolve(value);
      };
      socket.setTimeout(timeoutMs, () => done(false));
      socket.once("connect", () => done(true));
      socket.once("error", () => done(false));
    }).catch(() => resolve(false));
  });
}

function folderSize(dir, cap = 40000) {
  let bytes = 0;
  let files = 0;
  const stack = [dir];
  while (stack.length) {
    const current = stack.pop();
    let entries = [];
    try { entries = fs.readdirSync(current, { withFileTypes: true }); } catch { continue; }
    for (const entry of entries) {
      const full = path.join(current, entry.name);
      if (entry.isDirectory()) { stack.push(full); continue; }
      if (!entry.isFile()) continue;
      try { bytes += fs.statSync(full).size; } catch {}
      files += 1;
      if (files >= cap) return { bytes, files, truncated: true };
    }
  }
  return { bytes, files, truncated: false };
}

function diskFreeBytes(dir) {
  try {
    const stats = fs.statfsSync(dir);
    return Math.round(stats.bavail * stats.bsize);
  } catch { return null; }
}

function powershellPath() {
  const root = process.env.SystemRoot || "C:\\Windows";
  const full = path.join(root, "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
  return fs.existsSync(full) ? full : "powershell.exe";
}

/** Every omp.exe on the machine, with the project folder it runs in. */
function listOmpAgents() {
  return new Promise((resolve) => {
    const script = "Get-CimInstance Win32_Process -Filter \"Name='omp.exe'\" | Select-Object ProcessId,ParentProcessId,CommandLine | ConvertTo-Json -Compress";
    execFile(powershellPath(), ["-NoProfile", "-NonInteractive", "-Command", script],
      { windowsHide: true, timeout: 8000 }, (error, stdout) => {
        if (error || !stdout) return resolve([]);
        try {
          const parsed = JSON.parse(stdout);
          const list = Array.isArray(parsed) ? parsed : [parsed];
          return resolve(list.map((item) => {
            const command = String(item.CommandLine || "");
            // The argument may be quoted or a single path token. Matching greedily
            // ran on into the next quoted flag and produced a bogus cwd.
            const match = command.match(/--cwd\s+(?:"([^"]+)"|(\S+))/);
            const cwd = match ? String(match[1] || match[2] || '').trim() : "";
            const worker = /__omp_worker_daemon/.test(command);
            const bridgeOwned = /workspace-extension\.mjs|omp-recovery\.yml|OMPBridge[\\/]bridge/.test(command);
            return {
              pid: Number(item.ProcessId),
              ppid: Number(item.ParentProcessId || 0),
              cwd,
              worker,
              bridgeOwned,
            };
          }));
        } catch { resolve([]); }
      });
  });
}

/**
 * One definition of which omp.exe processes belong to the bridge, shared by the
 * doctor and «Rydd opp» so they can never disagree again.
 *
 * ours    — a live runtime child, a child of this process, an OMP worker daemon,
 *           or an agent whose cwd matches a live runtime.
 * orphan  — ours, but no runtime needs it (a leftover after a restart or a
 *           duplicate agent for the same folder).
 * foreign — started by the user (OMP Desktop, a terminal); never touched and
 *           never reported as a problem.
 */
async function ompAgentDiagnosis() {
  const agents = await listOmpAgents();
  const live = [...runtimes.values()];
  const protectedPids = new Set(live.map((runtime) => Number(runtime.child?.pid || 0)).filter(Boolean));
  const orphans = [];
  const inUse = [];
  const foreign = [];
  for (const agent of agents) {
    // A bridge agent always carries one of the bridge's own config paths; that is
    // what separates it from an OMP session the user started themselves.
    const byBridgeSignature = agent.bridgeOwned === true;
    const oursByPid = protectedPids.has(agent.pid) || agent.ppid === process.pid || protectedPids.has(agent.ppid) || byBridgeSignature;
    const ours = oursByPid || agent.worker;
    const inUseByPid = protectedPids.has(agent.pid) || (agent.worker && protectedPids.has(agent.ppid));
    if (!ours) {
      foreign.push(agent);
    } else if (inUseByPid) {
      inUse.push(agent);
    } else {
      orphans.push(agent);
    }
  }
  return { agents, orphans, inUse, foreign, protectedPids };
}

// -------------------------------------------------------------------------
// Windows firewall
// -------------------------------------------------------------------------
// The installer installs per user, so it cannot add a firewall rule (that needs
// elevation) and it silently skips the attempt. On a fresh Windows machine —
// where the firewall is on, unlike this one — the phone would then never reach
// the bridge over the network while localhost still worked, which is exactly the
// kind of thing only a clean install shows. The doctor reports it and the Drift
// screen can add the rule with one UAC prompt.
let firewallCache = { at: 0, state: null };

async function firewallState() {
  if (firewallCache.state && Date.now() - firewallCache.at < 30000) return firewallCache.state;
  const ports = [CONFIG.port, CONFIG.httpsPort].filter(Boolean).map(String);
  const script = [
    "$profiles = @(Get-NetFirewallProfile -ErrorAction SilentlyContinue | ForEach-Object { @{ Name = $_.Name; Enabled = ($_.Enabled -ne 'False') } })",
    "$rules = @(Get-NetFirewallRule -ErrorAction SilentlyContinue | Where-Object { $_.Enabled -eq 'True' -and $_.Direction -eq 'Inbound' -and $_.Action -eq 'Allow' } | ForEach-Object { $filter = ($_ | Get-NetFirewallPortFilter -ErrorAction SilentlyContinue); $ports = @($filter.LocalPort); foreach ($port in $ports) { if (" + ("@(" + ports.map((item) => "'" + item + "'").join(",") + ")") + " -contains [string]$port) { $_.DisplayName } } } | Select-Object -Unique)",
    "ConvertTo-Json -Compress -Depth 4 -InputObject @{ profiles = $profiles; rules = $rules }"
  ].join("; ");
  return await new Promise((resolve) => {
    execFile(powershellPath(), ["-NoProfile", "-NonInteractive", "-Command", script],
      { windowsHide: true, timeout: 5000 }, (error, stdout) => {
        if (error || !stdout) return resolve({ known: false, enabled: false, rules: [] });
        try {
          const data = JSON.parse(stdout);
          const rawProfiles = data.profiles;
          const profiles = Array.isArray(rawProfiles)
            ? rawProfiles
            : (rawProfiles?.value ? rawProfiles.value : (rawProfiles ? [rawProfiles] : []));
          const enabled = profiles.some((profile) => profile && (profile.Enabled === true || Number(profile.Enabled) === 1));
          const rules = (Array.isArray(data.rules) ? data.rules : (data.rules ? [data.rules] : [])).filter(Boolean);
          firewallCache = { at: Date.now(), state: { known: true, enabled, rules } };
          return resolve(firewallCache.state);
        } catch {
          resolve({ known: false, enabled: false, rules: [] });
        }
      });
  });
}

/** Adds the inbound rule with a single UAC prompt; the user has to accept it. */
function addFirewallRule() {
  return new Promise((resolve) => {
    const ports = [CONFIG.port, CONFIG.httpsPort].filter(Boolean).join(",");
    const inner = "netsh advfirewall firewall add rule name=\"Chat OMP OMP Bridge\" dir=in action=allow protocol=TCP localport=" + ports + " profile=private,domain";
    const script = "Start-Process -FilePath 'netsh.exe' -ArgumentList '" + inner.replace(/^netsh advfirewall firewall add rule /, "") + "' -Verb RunAs -Wait";
    execFile(powershellPath(), ["-NoProfile", "-NonInteractive", "-Command", script],
      { windowsHide: true, timeout: 60000 }, (error) => {
        if (error) return resolve({ ok: false, error: String(error.message || error).slice(0, 200) });
        resolve({ ok: true });
      });
  });
}
/** The checks behind Settings → Drift. Each one says what is wrong and how to fix it. */
async function doctorChecks() {
  const checks = [];
  const push = (id, ok, label, detail, hint) => checks.push({
    id, ok, label, detail: detail || "", hint: ok ? "" : (hint || ""),
  });

  const httpUp = await tcpListening(CONFIG.port);
  push("http", httpUp, "HTTP-port " + CONFIG.port, httpUp ? "lytter" : "ingen lytter",
    "Start bridgen på nytt fra Drift, eller bruk «Start OMP Bridge» i Start-menyen.");

  if (CONFIG.httpsPort) {
    const tlsUp = await tcpListening(CONFIG.httpsPort);
    push("tls", tlsUp, "HTTPS-port " + CONFIG.httpsPort, tlsUp ? "lytter" : "ingen lytter",
      "Sjekk brannmuren, eller start bridgen på nytt.");
  }

  if (tlsMaterial && tlsMaterial.parsed) {
    const days = Math.round((Date.parse(tlsMaterial.parsed.validTo) - Date.now()) / 86400000);
    push("cert", days > 14, "TLS-sertifikat", days + " dager igjen",
      "Slett bridge\\tls og start på nytt for et nytt sertifikat (alle telefoner må pares på nytt).");
  }

  const omp = ompStatus();
  push("omp", !!omp.available, "OMP-binær", omp.available ? (omp.exec || "funnet") : "mangler",
    "Bruk «Installer OMP» i appen, eller pek OMP_BIN til omp.exe.");

  let sessionsWritable = false;
  try {
    fs.mkdirSync(SESSIONS_ROOT, { recursive: true });
    const probe = path.join(SESSIONS_ROOT, ".doctor-" + process.pid);
    fs.writeFileSync(probe, "ok");
    fs.rmSync(probe, { force: true });
    sessionsWritable = true;
  } catch {}
  push("sessions", sessionsWritable, "Samtalemappen", sessionsWritable ? SESSIONS_ROOT : "ikke skrivbar",
    "Sjekk rettighetene til " + SESSIONS_ROOT + ".");

  const free = diskFreeBytes(process.env.LOCALAPPDATA || "C:\\");
  const freeGb = free == null ? null : free / 1073741824;
  push("disk", free == null ? true : freeGb > 2, "Ledig diskplass",
    freeGb == null ? "ukjent" : freeGb.toFixed(1) + " GB", "Frigjør plass; logger og modeller trenger rom.");

  const firewall = await firewallState();
  if (!firewall.known) {
    // No PowerShell answer (locked-down machine, tests): stay quiet instead of
    // claiming a problem we cannot verify.
    push("firewall", true, "Brannmur", "kunne ikke sjekkes", "");
  } else {
    const covered = firewall.rules.length > 0;
    push("firewall", !firewall.enabled || covered, "Brannmur",
      !firewall.enabled ? "avslått på denne PC-en"
        : covered ? firewall.rules[0]
        : "ingen regel for " + CONFIG.port + " – telefonen kan bli avvist",
      "Legg til regelen med én gang: trykk «Åpne brannmuren» i Drift, eller kjør som administrator: netsh advfirewall firewall add rule name=\"Chat OMP OMP Bridge\" dir=in action=allow protocol=TCP localport=" + [CONFIG.port, CONFIG.httpsPort].filter(Boolean).join(","));
  }
  const diagnosis = await ompAgentDiagnosis();
  push("agents", diagnosis.orphans.length === 0, "OMP-agenter",
    diagnosis.orphans.length === 0
      ? diagnosis.inUse.length + " aktive" + (diagnosis.foreign.length ? " · " + diagnosis.foreign.length + " andre" : "")
      : diagnosis.orphans.length + " foreldreløse",
    "Kjør «Rydd opp» i Drift for å avslutte dem.");

  push("token", String(CONFIG.token || "").length === 64, "Paringsnøkkel",
    String(CONFIG.token || "").length + " tegn", "Slett bridge\\config.json og start på nytt (alle må pares på nytt).");

  const resident = localModels.readResident();
  push("resident", true, "Resident modell", resident && resident.id ? resident.id : "ingen", "");

  return checks;
}

function configForDiagnostics() {
  const copy = JSON.parse(JSON.stringify(CONFIG || {}));
  copy.token = "<skjult>";
  if (copy.providers) {
    for (const key of Object.keys(copy.providers)) {
      if (copy.providers[key] && typeof copy.providers[key] === "object") {
        copy.providers[key].apiKey = "<skjult>";
        copy.providers[key].key = "<skjult>";
      }
    }
  }
  return copy;
}

async function releaseInfo() {
  const response = await fetch("https://api.github.com/repos/megaxenon83-server/ompbridge/releases/latest", {
    headers: { "user-agent": "omp-bridge/" + VERSION, accept: "application/vnd.github+json" },
    signal: AbortSignal.timeout(7000),
  });
  if (!response.ok) throw new Error("HTTP " + response.status);
  const data = await response.json();
  const assets = Array.isArray(data.assets) ? data.assets : [];
  const apk = assets.map((asset) => String(asset.name || "")).find((name) => /^Chat-OMP-OMP-Native-[\d.]+\.apk$/.test(name));
  const desktop = assets.map((asset) => String(asset.name || "")).find((name) => /^OMP-Desktop-Setup-[\d.]+-win-x64\.exe$/.test(name));
  return {
    tag: data.tag_name || "",
    name: data.name || "",
    publishedAt: data.published_at || "",
    apk: apk || "",
    desktop: desktop || "",
    bridge_current: VERSION,
    outdated: String(data.tag_name || "").replace(/^omp-bridge-/, "") !== VERSION,
  };
}

/**
 * Secrets must never leave the machine through a log or diagnostics call: the
 * bridge log contains the pairing payload (token) and provider keys. Quoted
 * values after a secret keyword are always scrubbed; unquoted ones only when
 * they are long enough to be a real token, so ordinary prose survives.
 */
function redactSecrets(text) {
  return String(text || "")
    .replace(/(token=)[A-Za-z0-9._-]+/gi, "$1<skjult>")
    .replace(/(fp=)[A-Za-z0-9]+/gi, "$1<skjult>")
    .replace(/("(?:apiKey|api_key|key|token|credential|password)"\s*:\s*")[^"]*(")/gi, "$1<skjult>$2")
    .replace(/(Bearer\s+)[A-Za-z0-9._-]+/gi, "$1<skjult>")
    .replace(/(gh[pousr]_[A-Za-z0-9]{10,})/g, "<skjult>")
    .replace(/(sk-[A-Za-z0-9]{10,})/g, "<skjult>")
    .replace(/((?:apiKey|api_key|apikey|secret|token|credential|password)["']?\s*[:=]?\s*)(["'])([^"']{6,})\2/gi, "$1$2<skjult>$2")
    .replace(/((?:apiKey|api_key|apikey|secret|token|credential|password)["']?\s*[:=]\s*)([A-Za-z0-9._-]{16,})/gi, "$1<skjult>");
}

function readLogTail(file, { lines = 200, level = "" } = {}) {
  if (!file || !fs.existsSync(file)) return { file, exists: false, total: 0, lines: [] };
  const all = fs.readFileSync(file, "utf8").split(/\r?\n/).filter(Boolean);
  const wanted = String(level || "").toUpperCase();
  const filtered = wanted
    ? all.filter((line) => new RegExp("\\s" + wanted + "\\s").test(line))
    : all;
  const limit = Math.max(1, Math.min(2000, Number(lines) || 200));
  return {
    file,
    exists: true,
    total: all.length,
    returned: Math.min(limit, filtered.length),
    lines: filtered.slice(-limit).map((line) => redactSecrets(line)),
  };
}

function json(res, status, body) {
  const payload = JSON.stringify(body);
  res.writeHead(status, {
    "content-type": "application/json; charset=utf-8",
    "content-length": Buffer.byteLength(payload),
    "cache-control": "no-store",
  });
  res.end(payload);
}

function readBody(req, limitBytes = 64 * 1024 * 1024) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let size = 0;
    req.on("data", (chunk) => {
      size += chunk.length;
      if (size > limitBytes) {
        reject(new Error("Forespørselen er for stor"));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on("end", () => {
      if (!chunks.length) return resolve({});
      try {
        resolve(JSON.parse(Buffer.concat(chunks).toString("utf8")));
      } catch (error) {
        reject(new Error(`Ugyldig JSON: ${error.message}`));
      }
    });
    req.on("error", reject);
  });
}

function bearer(req) {
  const header = req.headers.authorization || "";
  if (header.toLowerCase().startsWith("bearer ")) return header.slice(7).trim();
  const url = new URL(req.url, "http://localhost");
  return url.searchParams.get("token") || "";
}

function authorised(req) {
  const token = Buffer.from(bearer(req));
  const expected = Buffer.from(CONFIG.token);
  return expected.length > 0 && token.length === expected.length && crypto.timingSafeEqual(token, expected);
}

const rate = new Map();
function rateLimited(req) {
  const key = req.socket.remoteAddress || "unknown";
  const now = Date.now();
  const entry = rate.get(key) || { count: 0, window: now };
  if (now - entry.window > 10000) {
    entry.count = 0;
    entry.window = now;
  }
  entry.count++;
  rate.set(key, entry);
  return entry.count > 400;
}

// ---------------------------------------------------------------------------
// Enhetshandlinger for Rutiner (fase 16a): de samme ADB-kommandoene som
// workspace-extension.mjs bruker for OMP-verktøyet omp_device, eksponert over
// HTTP slik at appen kan kjøre rutiner uten å gå via OMP.
// ---------------------------------------------------------------------------

const DEVICE_KEYS = {
  enter: "66", escape: "111", tab: "61", up: "19", down: "20", left: "21", right: "22",
  backspace: "67", delete: "67", back: "4", home: "3", space: "62", power: "26", recent: "187",
};
const DEVICE_PACKAGE = /^[a-zA-Z][a-zA-Z\d_]*(?:\.[a-zA-Z][a-zA-Z\d_]*)+$/;
const DEVICE_COMPONENT = /^[a-zA-Z][\w.]+\/[\w.$]+$/;
const DEVICE_LAUNCH = ["-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER"];
let deviceHandle = null;

async function deviceForAction() {
  // Rutiner kan ha mange steg; ikke kjør `adb devices` for hvert eneste.
  if (!deviceHandle || Date.now() - deviceHandle.at > 10000) {
    const handle = await adb.device();
    deviceHandle = { at: Date.now(), serial: handle.serial, run: handle.run };
  }
  return deviceHandle;
}

function deviceWords(value, max = 200) {
  const text = String(value ?? "").trim();
  if (!text) throw new Error("Mangler tekst.");
  if (text.length > max) throw new Error(`For lang tekst (maks ${max} tegn).`);
  return text;
}

function deviceXmlText(value) {
  return String(value || "")
    .replaceAll("&lt;", "<")
    .replaceAll("&gt;", ">")
    .replaceAll("&quot;", '"')
    .replaceAll("&apos;", "'")
    .replaceAll("&#39;", "'")
    .replaceAll("&amp;", "&");
}

async function deviceUiNodes(device) {
  const file = "/sdcard/_omp_ui.xml";
  await device.run(["shell", "uiautomator", "dump", file], { timeout: 20000 });
  const { stdout } = await device.run(["shell", "cat", file], { timeout: 15000, maxBuffer: 8 * 1024 * 1024 });
  const nodes = [];
  for (const tag of stdout.match(/<node\b[^>]*>/g) || []) {
    const attr = (name) => new RegExp(`\\b${name}="([^"]*)"`).exec(tag)?.[1];
    const bounds = /bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"/.exec(tag);
    if (!bounds) continue;
    nodes.push({
      text: deviceXmlText(attr("text")),
      desc: deviceXmlText(attr("content-desc")),
      cls: attr("class") || "",
      clickable: attr("clickable") === "true",
      x1: Number(bounds[1]), y1: Number(bounds[2]),
      x2: Number(bounds[3]), y2: Number(bounds[4]),
    });
  }
  return nodes;
}

function deviceFindNode(nodes, query) {
  const needle = query.toLowerCase();
  const label = (node) => `${node.text} ${node.desc}`.trim().toLowerCase();
  const text = (node) => (node.text || "").toLowerCase();
  const desc = (node) => (node.desc || "").toLowerCase();
  return nodes.find((node) => text(node) === needle)
    || nodes.find((node) => desc(node) === needle)
    || nodes.find((node) => text(node).includes(needle))
    || nodes.find((node) => desc(node).includes(needle))
    || nodes.find((node) => label(node).includes(needle));
}

async function deviceAction(input) {
  if ((input.device || "android") !== "android") throw new Error("Bare Android støttes av dette endepunktet.");
  const action = String(input.action || "").trim();
  const device = await deviceForAction();
  const result = { ok: true, device: device.serial, action };

  if (action === "screen") {
    const { stdout } = await device.run(["exec-out", "screencap", "-p"], { encoding: "buffer" });
    if (stdout.length < 24 || stdout.readUInt32BE(0) !== 0x89504e47) throw new Error("Android gav ikke et skjermbilde.");
    return {
      ...result,
      image: stdout.toString("base64"),
      width: stdout.readUInt32BE(16),
      height: stdout.readUInt32BE(20),
    };
  }

  if (action === "apps") {
    const { stdout } = await device.run(["shell", "cmd", "package", "query-activities", "--brief", ...DEVICE_LAUNCH]);
    const apps = [...new Set(stdout.split(/\r?\n/).map((line) => line.trim()).filter((line) => DEVICE_COMPONENT.test(line))
      .map((line) => line.split("/")[0]))].sort();
    return { ...result, apps };
  }

  if (action === "open") {
    const target = String(input.package || "").trim();
    const url = String(input.url || "").trim();
    if (target) {
      if (!DEVICE_PACKAGE.test(target)) throw new Error("Ugyldig package-navn.");
      const { stdout } = await device.run(["shell", "cmd", "package", "resolve-activity", "--brief", ...DEVICE_LAUNCH, target]);
      const component = stdout.trim().split(/\r?\n/).at(-1);
      if (!DEVICE_COMPONENT.test(component) || !component.startsWith(target + "/")) {
        throw new Error("Fant ingen startaktivitet for " + target);
      }
      const started = await device.run(["shell", "am", "start", "-W", "-n", component]);
      if (/^Error\b/m.test(started.stdout) || !/Status: ok/.test(started.stdout)) {
        throw new Error("Android bekreftet ikke at appen åpnet.");
      }
      return { ...result, opened: target, component };
    }
    if (url) {
      if (!/^https?:\/\/[^\s]+$/i.test(url) || url.length > 2000) throw new Error("Ugyldig nettadresse.");
      const started = await device.run(["shell", "am", "start", "-W", "-a", "android.intent.action.VIEW", "-d", url]);
      if (/^Error\b/m.test(started.stdout)) throw new Error("Android avviste nettadressen.");
      return { ...result, opened: url };
    }
    throw new Error("Handlingen «open» trenger package eller url.");
  }

  if (action === "tap") {
    const hasPoint = Number.isFinite(Number(input.x)) && Number.isFinite(Number(input.y));
    if (hasPoint) {
      const x = Number(input.x);
      const y = Number(input.y);
      if (x < 0 || x >= 1 || y < 0 || y >= 1) throw new Error("Punktet må være relativt (0–1).");
      const { stdout } = await device.run(["exec-out", "screencap", "-p"], { encoding: "buffer" });
      if (stdout.length < 24) throw new Error("Android gav ikke et skjermbilde.");
      const px = Math.floor(x * stdout.readUInt32BE(16));
      const py = Math.floor(y * stdout.readUInt32BE(20));
      await device.run(["shell", "input", "tap", String(px), String(py)]);
      return { ...result, x: px, y: py };
    }
    const query = deviceWords(input.text);
    const nodes = await deviceUiNodes(device);
    const node = deviceFindNode(nodes, query);
    if (!node) throw new Error(`Fant ikke «${query}» på skjermen.`);
    const x = Math.round((node.x1 + node.x2) / 2);
    const y = Math.round((node.y1 + node.y2) / 2);
    await device.run(["shell", "input", "tap", String(x), String(y)]);
    return { ...result, tapped: node.text || node.desc, x, y };
  }

  if (action === "type") {
    const text = deviceWords(input.text, 500);
    if (!/^[a-z0-9 _.,@!?+-]+$/i.test(text)) {
      throw new Error("Android-inndata støtter bokstaver A–Z, tall og enkel tegnsetting.");
    }
    await device.run(["shell", "input", "text", text.replaceAll(" ", "%s")]);
    return { ...result, typed: text.length };
  }

  if (action === "key") {
    const key = String(input.key || "").trim().toLowerCase();
    if (!Object.hasOwn(DEVICE_KEYS, key)) throw new Error("Ukjent tast: " + key);
    await device.run(["shell", "input", "keyevent", DEVICE_KEYS[key]]);
    return { ...result, key };
  }

  if (action === "check") {
    const query = deviceWords(input.text);
    const nodes = await deviceUiNodes(device);
    const needle = query.toLowerCase();
    const matches = nodes
      .filter((node) => `${node.text} ${node.desc}`.toLowerCase().includes(needle))
      .map((node) => node.text || node.desc)
      .filter(Boolean)
      .slice(0, 5);
    return { ...result, found: matches.length > 0, query, matches };
  }

  if (action === "foreground") {
    const { stdout } = await device.run(["shell", "dumpsys", "window"]);
    const focus = /mCurrentFocus=([^\r\n]+)/.exec(stdout)?.[1]?.trim() || "";
    return { ...result, title: focus };
  }

  throw new Error("Ukjent handling: " + (action || "(tom)"));
}

// ---------------------------------------------------------------------------
// HTTP routes
// ---------------------------------------------------------------------------

function networkInterfaces() {
  const out = [];
  const seen = new Set();
  for (const [name, addresses] of Object.entries(os.networkInterfaces())) {
    if (!addresses) continue;
    const lowerName = name.toLowerCase();
    // Ekskluder loopback, VPN, Tailscale og virtuelle adaptere
    if (lowerName.includes("loopback") || lowerName.includes("pseudo") ||
        lowerName.includes("tailscale") || lowerName.includes("virtual") ||
        lowerName.includes("vpn") || lowerName.includes("tap") ||
        lowerName.includes("tun") || lowerName.includes("hyper-v") ||
        lowerName.includes("vmware") || lowerName.includes("virtualbox") ||
        lowerName.includes("docker") || lowerName.includes("wsl")) {
      continue;
    }
    for (const addr of addresses) {
      if (!addr || addr.family !== "IPv4" || addr.internal) continue;
      const mac = (addr.mac || "").trim().toUpperCase();
      if (!mac || mac === "00:00:00:00:00:00") continue;
      // Ekskluder multicast MAC (første byte's siste bit = 1)
      const firstByte = parseInt(mac.split(":")[0], 16);
      if (isNaN(firstByte) || (firstByte & 1) !== 0) continue;
      // Normaliser MAC
      const normalizedMac = mac.replace(/-/g, ":");
      if (seen.has(normalizedMac)) continue;
      seen.add(normalizedMac);
      const isWifi = lowerName.includes("wi-fi") || lowerName.includes("wireless") ||
                     lowerName.includes("wlan") || lowerName.includes("wifi");
      const isEthernet = lowerName.includes("ethernet") || lowerName.includes("eth") ||
                         lowerName.includes("lan") || lowerName.includes("gbe") ||
                         lowerName.includes("realtek") || lowerName.includes("intel");
      out.push({
        name: name,
        mac: normalizedMac,
        ip: addr.address,
        type: isWifi ? "wifi" : (isEthernet ? "ethernet" : "other"),
        wolCapable: isEthernet && !isWifi,
      });
    }
  }
  // Prioriter Ethernet-adaptere først
  out.sort((a, b) => {
    if (a.wolCapable && !b.wolCapable) return -1;
    if (!a.wolCapable && b.wolCapable) return 1;
    return a.name.localeCompare(b.name);
  });
  return out;
}

function lanAddresses() {
  return networkInterfaces().map((i) => i.ip).filter(Boolean);
}

function lanAddressesOrdered() {
  const ordered = pairingAddresses().map((entry) => entry.address);
  return ordered.length ? ordered : lanAddresses();
}

function projects() {
  // Only folders that actually contain OMP sessions belong in the overview.
  // Valid but empty folders are still selectable through /api/folders; they are
  // not projects until a conversation exists in them.
  const seen = new Map();
  for (const session of listSessions({ includeArchived: true })) {
    if (!session.cwd) continue;
    const canonical = canonicalDir(session.cwd);
    const fallback = isAbsoluteDirPath(session.cwd) ? path.resolve(session.cwd) : "";
    const display = canonical || fallback;
    if (!display) continue;
    const key = IS_WINDOWS ? display.toLowerCase() : display;
    const entry = seen.get(key) || {
      path: display,
      name: path.basename(display) || display,
      sessionCount: 0,
      lastActive: 0,
      exists: !!canonical,
    };
    entry.sessionCount++;
    entry.lastActive = Math.max(entry.lastActive, session.updatedAt);
    seen.set(key, entry);
  }
  return [...seen.values()].sort((a, b) => b.lastActive - a.lastActive || a.name.localeCompare(b.name));
}


function loadProjects() {
  try {
    const raw = fs.readFileSync(PROJECTS_FILE, "utf8");
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

function saveProjects(list) {
  try {
    fs.mkdirSync(path.dirname(PROJECTS_FILE), { recursive: true });
    fs.writeFileSync(PROJECTS_FILE, JSON.stringify(list, null, 2));
  } catch (e) {
    log("error", `saveProjects failed: ${e.message}`);
  }
}

function registeredProjects() {
  const list = loadProjects();
  // Merge with auto-discovered projects from sessions
  const auto = projects();
  const result = [...list];
  const knownPaths = new Set(list.map((p) => (IS_WINDOWS ? p.path.toLowerCase() : p.path)));
  const BLOCKED_AUTO = ["C:\\Windows", "C:\\Program Files", "C:\\Program Files (x86)", "C:\\ProgramData"];
  function isBlockedAuto(p) {
    const norm = path.resolve(p).toLowerCase();
    return BLOCKED_AUTO.some(b => {
      const blocked = b.toLowerCase();
      return norm === blocked || norm.startsWith(blocked + path.sep.toLowerCase());
    });
  }
  for (const ap of auto) {
    if (isBlockedAuto(ap.path)) continue;
    const key = IS_WINDOWS ? ap.path.toLowerCase() : ap.path;
    if (!knownPaths.has(key)) {
      result.push({
        id: `auto-${Buffer.from(ap.path).toString("base64").slice(0, 12)}`,
        name: ap.name,
        path: ap.path,
        hidden: false,
        createdAt: ap.lastActive || Date.now(),
        auto: true,
        sessionCount: ap.sessionCount,
      });
    }
  }
  return result;
}

function serveEvents(req, res) {
  const url = new URL(req.url, "http://localhost");
  const cwdParam = url.searchParams.get("cwd");
  const cwd = cwdParam ? runtimeKey(cwdParam) : null;
  if (process.env.OMP_BRIDGE_TRACE_EVENTS === "1") log("info", `SSE open ${req.headers["user-agent"] || "unknown"}`);
  req.socket.setNoDelay(true);
  res.writeHead(200, {
    "content-type": "text/event-stream; charset=utf-8",
    "cache-control": "no-cache, no-transform",
    connection: "keep-alive",
    "x-accel-buffering": "no",
  });
  res.flushHeaders();
  res.write(`: connected ${new Date().toISOString()}\n\n`);

  const STREAMABLE = new Set(["message_delta", "tool_call_delta", "tool_update", "tool_stream"]);
  let slow = false;
  res.on("drain", () => { slow = false; });
  const write = (event) => {
    try {
      // A slow client (weak Wi-Fi, backgrounded phone) must not make the bridge
      // buffer every token in memory. Progress frames are dropped while the
      // socket is congested; the throttled partial snapshot and the terminal
      // message_end/state resync the client, so nothing essential is lost.
      if (slow && STREAMABLE.has(event.type)) return;
      const trace = event.trace && { ...event.trace, bridgeSentAt: Date.now() };
      if (!res.write(`data: ${JSON.stringify(trace ? { ...event, trace } : event)}\n\n`)) slow = true;
      if (trace && process.env.OMP_BRIDGE_TRACE_EVENTS === "1" && !["state", "message_delta"].includes(event.type)) {
        log("info", `live ${event.type} ${JSON.stringify(trace)}`);
      }
    } catch {}
  };

  // Attach to everything, filtered by project; runtimes may be created later.
  const file = new URL(req.url, "http://localhost").searchParams.get("file");
  const subscriber = (event) => {
    if (cwd && event.cwd && !samePath(event.cwd, cwd)) return;
    if (file && !samePath(event.sessionFile, file)) return;
    write(event);
  };
  globalSubscribers.add(subscriber);

  const runtime = cwd ? runtimeForSession(cwd, file) : null;
  write({
    type: "hello",
    cwd,
    sessionFile: runtime?.sessionFile || "",
    sessionId: runtime?.sessionId || "",
    version: VERSION,
    state: runtime ? publicState(runtime.state, !!runtime.turn) : null,
    // Reconnecting while a turn runs must show the real phase instead of a
    // generic spinner: this is what the app falls back to after a phone slept.
    turn: runtime ? turnInfo(runtime) : null,
    ts: Date.now(),
  });

  // OMP blocks until a pending approval/question is answered. If the app was
  // closed or reconnected while one was open, hand it out again instead of
  // leaving the runtime stuck forever.
  if (runtime) {
    for (const pending of runtime.pendingUi.values()) write(pending);
    if (runtime.modelPhase?.sessionFile && samePath(runtime.sessionFile, runtime.modelPhase.sessionFile)) write(runtime.modelPhase);
  }

  const heartbeat = setInterval(() => {
    try {
      res.write(`: ping ${Date.now()}\n\n`);
    } catch {}
  }, 15000);

  const cleanup = () => {
    clearInterval(heartbeat);
    globalSubscribers.delete(subscriber);
  };
  req.on("close", cleanup);
  req.on("error", cleanup);
}

// ---------------------------------------------------------------------------
// ---------------------------------------------------------------------------


/** Catalogue of engines the installer can provide. Sizes are downloads. */

function readJsonFile(file) {
  try {
    return JSON.parse(fs.readFileSync(file, "utf8").replace(/^\uFEFF/, ""));
  } catch {
    return null;
  }
}














function apkFile() {
  const candidates = [
    path.join(HERE, "..", "apk", "Nimay OMP Chat.apk"),
    path.join(HERE, "..", "Nimay OMP Chat.apk"),
  ];
  for (const candidate of candidates) {
    try {
      if (fs.statSync(candidate).size > 1024 * 1024) return candidate;
    } catch {}
  }
  return null;
}

function serveApkLanding(res) {
  const file = apkFile();
  const size = file ? (fs.statSync(file).size / 1024 / 1024).toFixed(1) : null;
  const body = `<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Nimay OMP Chat</title>
<style>body{background:#080F1E;color:#F1F7FF;font-family:system-ui,sans-serif;margin:0;padding:32px;display:flex;flex-direction:column;gap:18px;max-width:520px}
h1{font-size:22px;margin:0}p{color:#A2B4CF;line-height:1.5;margin:0}
a{display:block;text-align:center;background:#168BFF;color:#fff;text-decoration:none;padding:16px;border-radius:16px;font-weight:600}</style>
<h1>Nimay OMP Chat</h1>
${file ? `<p>Last ned Android-appen (${size} MB) direkte fra denne PC-en.</p><a href="/apk/Nimay OMP Chat.apk" download>Last ned Nimay OMP Chat.apk</a>` : "<p>APK er ikke tilgjengelig i denne installasjonen.</p>"}`;
  res.writeHead(200, { "content-type": "text/html; charset=utf-8", "content-length": Buffer.byteLength(body) });
  res.end(body);
}

const OMP_AGENT_DIR = path.join(HOME, ".omp", "agent");
const MODELS_YML = path.join(OMP_AGENT_DIR, "models.yml");
const CONFIG_YML = path.join(OMP_AGENT_DIR, "config.yml");

function readTextFileSafe(file) {
  try { return fs.readFileSync(file, "utf8"); } catch { return ""; }
}
function writeTextFileSafe(file, text) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, text, "utf8");
}

// Minimal YAML helpers for OMP provider config (subset: nested maps, string/bool/number scalars).
function parseYamlSimple(text) {
  const lines = String(text || "").replace(/\r\n/g, "\n").split("\n");
  const root = {};
  const stack = [{ indent: -1, obj: root }];
  for (let i = 0; i < lines.length; i++) {
    const raw = lines[i];
    if (!raw.trim() || raw.trim().startsWith("#")) continue;
    const indent = raw.match(/^ */)[0].length;
    const line = raw.trim();
    const m = line.match(/^([^:#][^:]*?):\s*(.*)$/);
    if (!m) continue;
    const key = m[1].trim();
    let val = m[2];
    while (stack.length > 1 && indent <= stack[stack.length - 1].indent) stack.pop();
    const parent = stack[stack.length - 1].obj;
    if (val === "" || val === null || val === undefined) {
      // lookahead: array or object
      let j = i + 1;
      while (j < lines.length && (!lines[j].trim() || lines[j].trim().startsWith("#"))) j++;
      const next = j < lines.length ? lines[j] : "";
      const nextIndent = next.match(/^ */)[0].length;
      if (next.trim().startsWith("- ") && nextIndent > indent) {
        const arr = [];
        parent[key] = arr;
        i = j - 1;
        // parse simple string array items
        for (let k = j; k < lines.length; k++) {
          const r2 = lines[k];
          if (!r2.trim() || r2.trim().startsWith("#")) { i = k; continue; }
          const ind2 = r2.match(/^ */)[0].length;
          const t2 = r2.trim();
          if (ind2 <= indent) break;
          if (ind2 === nextIndent && t2.startsWith("- ")) {
            arr.push(parseYamlScalar(t2.slice(2).trim()));
            i = k;
          } else {
            break;
          }
        }
      } else {
        const obj = {};
        parent[key] = obj;
        stack.push({ indent, obj });
      }
    } else {
      parent[key] = parseYamlScalar(val);
    }
  }
  return root;
}
function parseYamlScalar(v) {
  if (v == null) return "";
  let s = String(v).trim();
  if ((s.startsWith('"') && s.endsWith('"')) || (s.startsWith("'") && s.endsWith("'"))) {
    s = s.slice(1, -1);
  }
  if (s === "true") return true;
  if (s === "false") return false;
  if (s === "null" || s === "~") return null;
  if (/^-?\d+$/.test(s)) return Number(s);
  return s;
}
function yamlQuote(s) {
  const str = String(s ?? "");
  if (str === "" || /[:#\n\r\[\]\{\},&*?|<>=!%@`]/.test(str) || /^\s|\s$/.test(str) || /^(true|false|null|~|-?\d+)$/.test(str)) {
    return JSON.stringify(str);
  }
  return str;
}
function yamlScalar(v) {
  if (typeof v === "boolean") return v ? "true" : "false";
  if (typeof v === "number" && Number.isFinite(v)) return String(v);
  if (v === null || v === undefined) return "null";
  return yamlQuote(v);
}
function dumpYamlValue(value, indent) {
  const pad = " ".repeat(indent);
  if (Array.isArray(value)) {
    if (value.length === 0) return " []";
    return "\n" + value.map((v) => pad + "  - " + yamlScalar(v)).join("\n");
  }
  if (value && typeof value === "object") {
    const keys = Object.keys(value);
    if (keys.length === 0) return " {}";
    return "\n" + keys.map((k) => {
      const v = value[k];
      if (v && typeof v === "object" && !Array.isArray(v)) {
        return pad + "  " + k + ":" + dumpYamlValue(v, indent + 2);
      }
      if (Array.isArray(v)) {
        return pad + "  " + k + ":" + dumpYamlValue(v, indent + 2);
      }
      return pad + "  " + k + ": " + yamlScalar(v);
    }).join("\n");
  }
  return " " + yamlScalar(value);
}
function dumpYamlRoot(obj) {
  const keys = Object.keys(obj || {});
  if (keys.length === 0) return "";
  return keys.map((k) => k + ":" + dumpYamlValue(obj[k], 0)).join("\n") + "\n";
}

function loadModelsYaml() {
  const text = readTextFileSafe(MODELS_YML);
  const data = text.trim() ? parseYamlSimple(text) : {};
  if (!data || typeof data !== "object") return {};
  return data;
}
function saveModelsYaml(data) {
  writeTextFileSafe(MODELS_YML, dumpYamlRoot(data || {}));
}
function loadConfigYaml() {
  const text = readTextFileSafe(CONFIG_YML);
  const data = text.trim() ? parseYamlSimple(text) : {};
  if (!data || typeof data !== "object") return {};
  return data;
}
function saveConfigYaml(data) {
  // config.yml can contain complex keys we don't model; to be safe, only use when we can roundtrip providers-related edits.
  // For now we avoid rewriting config.yml except simple provider baseUrl overrides if needed.
  writeTextFileSafe(CONFIG_YML, dumpYamlRoot(data || {}));
}

function normalizeProviderId(id) {
  return String(id || "").trim().toLowerCase().replace(/[^a-z0-9._-]+/g, "-").replace(/^-+|-+$/g, "");
}
function appProviderToOmp(provider) {
  const out = {};
  const baseUrl = String(provider.baseUrl || provider.baseURL || "").trim();
  if (baseUrl) out.baseUrl = baseUrl;
  const key = String(provider.apiKey || "").trim();
  if (key) out.apiKey = key;
  const kind = String(provider.kind || provider.type || "openai").trim().toLowerCase();
  const authType = String(provider.authType || "bearer").trim().toLowerCase();
  // Map to OMP fields (best-effort, compatible with openai-completions style custom providers)
  if (kind === "anthropic" || provider.api === "anthropic-messages") {
    out.api = "anthropic-messages";
    out.authHeader = true;
  } else {
    out.api = provider.api || "openai-completions";
    if (authType === "header") out.authHeader = true;
    else if (authType === "none") out.authHeader = false;
    else out.authHeader = out.authHeader ?? true;
  }
  if (Array.isArray(provider.models) && provider.models.length) out.models = provider.models.filter(Boolean);
  if (provider.discovery && typeof provider.discovery === "object") out.discovery = provider.discovery;
  return out;
}
function ompProviderToApp(id, entry) {
  const e = entry && typeof entry === "object" ? entry : {};
  const baseUrl = String(e.baseUrl || e.baseURL || "");
  const api = String(e.api || "");
  let authType = "bearer";
  let headerName = "";
  if (api === "anthropic-messages") {
    authType = "header";
    headerName = "x-api-key";
  } else if (e.authHeader === true) {
    authType = "bearer"; // openai-completions with authHeader true typically uses Authorization bearer in many setups; keep simple
  } else if (e.authHeader === false) {
    authType = "none";
  }
  const models = Array.isArray(e.models) ? e.models.map(String) : [];
  return {
    id,
    name: String(e.name || id),
    kind: api === "anthropic-messages" ? "anthropic" : "openai",
    baseUrl,
    authType,
    headerName,
    apiKey: "",
    keyHint: (() => {
      const key = String(e.apiKey || "");
      return key ? (key.length > 8 ? key.slice(0, 3) + "…" + key.slice(-4) : "…") : "";
    })(),
    models,
    enabled: e.enabled !== false,
    source: "omp",
    api: api || "openai-completions",
    hasKey: !!String(e.apiKey || "").trim(),
  };
}
function ompAuthArgs(extra) {
  return OMP_BIN_ENTRY ? [OMP_BIN_ENTRY, "auth", ...extra] : ["auth", ...extra];
}
function runOmpAuth(extra) {
  return new Promise((resolve, reject) => {
    const child = spawn(OMP_BIN_EXEC, ompAuthArgs(extra), { windowsHide: true, env: process.env });
    let out = "";
    let err = "";
    child.stdout.on("data", (chunk) => { out += chunk; });
    child.stderr.on("data", (chunk) => { err += chunk; });
    child.on("error", reject);
    child.on("close", (code) => {
      if (code === 0) resolve(out);
      else reject(new Error(err.trim() || out.trim() || "omp auth " + extra[0] + " feilet (" + code + ")"));
    });
  });
}
async function exportOmpCredentials() {
  const raw = await runOmpAuth(["export"]);
  const data = JSON.parse(raw || "{}");
  if (!Array.isArray(data.credentials)) data.credentials = [];
  return data;
}
async function importOmpCredentials(data) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "omp-auth-"));
  const file = path.join(dir, "credentials.json");
  try {
    fs.writeFileSync(file, JSON.stringify(data), { mode: 0o600 });
    await runOmpAuth(["import", file]);
  } finally {
    try { fs.unlinkSync(file); } catch {}
    try { fs.rmdirSync(dir); } catch {}
  }
}
function credentialHint(key) {
  const value = String(key || "");
  if (!value) return "";
  return value.length > 8 ? value.slice(0, 3) + "…" + value.slice(-4) : "…";
}
function publicCredential(entry) {
  const credential = entry && typeof entry.credential === "object" ? entry.credential : {};
  const key = String(credential.key || "");
  return {
    provider: String(entry?.provider || ""),
    type: String(credential.type || "api_key"),
    hasKey: !!key,
    hint: credentialHint(key),
  };
}
function listOmpProviders() {
  const data = loadModelsYaml();
  const providers = (data.providers && typeof data.providers === "object") ? data.providers : {};
  return Object.keys(providers).map((id) => ompProviderToApp(id, providers[id]));
}
function upsertOmpProvider(input) {
  const id = normalizeProviderId(input.id || input.name);
  if (!id) throw new Error("Mangler provider-id");
  const data = loadModelsYaml();
  if (!data.providers || typeof data.providers !== "object") data.providers = {};
  const existing = (data.providers[id] && typeof data.providers[id] === "object") ? data.providers[id] : {};
  const mapped = appProviderToOmp(input);
  // preserve fields we don't manage (e.g. discovery) unless overwritten
  const merged = { ...existing, ...mapped };
  if (!String(input.apiKey || "").trim() && existing.apiKey && input.keepKey) merged.apiKey = existing.apiKey;
  if (String(input.apiKey || "") === "" && input.clearKey) delete merged.apiKey;
  data.providers[id] = merged;
  saveModelsYaml(data);
  return ompProviderToApp(id, merged);
}
function deleteOmpProvider(idRaw) {
  const id = normalizeProviderId(idRaw);
  const data = loadModelsYaml();
  if (data.providers && typeof data.providers === "object" && data.providers[id]) {
    delete data.providers[id];
    saveModelsYaml(data);
    return true;
  }
  return false;
}


async function handle(req, res) {
  const url = new URL(req.url, "http://localhost");
  const route = `${req.method} ${url.pathname}`;
  const peer = req.socket.remoteAddress;
  if (!CONFIG.allowPublic && peer && !privatePeer(peer)) {
    log("warn", `Avviste ${peer}: bridgen er begrenset til lokale nettverk.`);
    return json(res, 403, {
      error: "Bare lokale nettverk har tilgang til bridgen. Sett allowPublic=true i config.json hvis du virkelig vil åpne den.",
      code: "PUBLIC_ACCESS_DENIED",
    });
  }

  // Public APK distribution (no token: the phone has none before pairing).
  if (req.method === "GET" && (url.pathname === "/apk" || url.pathname === "/apk/")) {
    return serveApkLanding(res);
  }
  if ((req.method === "GET" || req.method === "HEAD") && url.pathname === "/apk/Nimay OMP Chat.apk") {
    const file = apkFile();
    if (!file) {
      res.writeHead(404, { "content-type": "text/plain; charset=utf-8" });
      return res.end("APK mangler.");
    }
    const stat = fs.statSync(file);
    const headers = {
      "content-type": "application/vnd.android.package-archive",
      "content-length": stat.size,
      "content-disposition": 'attachment; filename="Nimay OMP Chat.apk"',
      "cache-control": "no-store",
    };
    res.writeHead(200, headers);
    if (req.method === "HEAD") return res.end();
    return fs.createReadStream(file).pipe(res);
  }

  if (route === "GET /api/ping") {
    return json(res, 200, {
      ok: true,
      name: "omp-bridge",
      version: VERSION,
      protocol: 2,
      authRequired: true,
      pairing: true,
      hosts: lanAddresses(),
      port: CONFIG.port,
    });
  }

  if (route === "POST /internal/build-skill") {
    const address = req.socket.remoteAddress;
    const capability = req.headers["x-omp-resource-capability"];
    const runtime = ["127.0.0.1", "::1", "::ffff:127.0.0.1"].includes(address)
      && typeof capability === "string" && capability.length === 64
      && [...runtimes.values()].find(item => item.working && item.resourceCapability === capability);
    if (!runtime) return json(res, 403, { error: "Build resource request denied." });
    try {
      const body = await readBody(req);
      if (body.preview === true) {
        return json(res, 200, await workspace.skillAction(runtime.cwd, {
          action: "preview-skill", target: body.target, scope: "project"
        }, runtime));
      }
      const result = await workspace.skillAction(runtime.cwd, {
        action: "install-skill", target: body.target, scope: "project", restoreEnabled: true
      }, runtime);
      return json(res, 200, result);
    } catch (error) { return json(res, 400, { error: error.message }); }
  }

  if (!authorised(req)) {
    return json(res, 401, { error: "Ugyldig eller manglende token" });
  }
  if (rateLimited(req)) {
    return json(res, 429, { error: "For mange forespørsler" });
  }

  try {

    switch (route) {
      // ---------------------------------------------------------- assistenten
      case "GET /assistant/status": {
        return json(res, 200, await assistantStatus());
      }

      case "POST /assistant/pair": {
        // Paring med engangskode fra Nimay. Ingen PIN over nettverket, og
        // tokenet lagres slik at dette bare gjores én gang per maskin.
        const body = await readBody(req);
        const code = String(body.code || "").trim().toUpperCase();
        if (!code) return json(res, 400, { error: "Mangler paringskode" });
        let claim;
        try {
          claim = await fetch(ASSISTANT.url + "/api/pair/claim", {
            method: "POST",
            headers: { "content-type": "application/json" },
            body: JSON.stringify({ code, enhet: "omp-bridge" }),
            signal: AbortSignal.timeout(10000),
          });
        } catch (error) {
          return json(res, 503, { error: `Fikk ikke kontakt med assistenten: ${error.message}` });
        }
        const data = await claim.json().catch(() => ({}));
        if (!claim.ok || !data.token) {
          return json(res, claim.status || 400, { error: data.detail || "Paring feilet" });
        }
        saveAssistantToken(String(data.token));
        log("info", `Assistenten paret som ${data.navn || "enhet"}`);
        return json(res, 200, { ok: true, navn: String(data.navn || ""), ...(await assistantStatus()) });
      }

      case "POST /assistant/start": {
        // Fast regel: alt som ligger i VRAM ut foerst, saa talemotor og
        // assistentmodell inn. Brukeren skal ikke trenge aa gjore noe.
        const beforeMb = await gpuUsedMbAny();
        const t0 = Date.now();
        const released = await releaseAllVram();
        const tRelease = Date.now();
        await new Promise((done) => setTimeout(done, 400));
        const engine = await ensureAssistantEngine();
        const tEngine = Date.now();
        // Vi varmer ikke assistentmodellen her. OMP laster den selv naar
        // samtalen byttes til den, med sin egen kontekst - og da blir det én
        // lasting i stedet for to. Det sparer 8-9 sekunder paa hvert start.
        const model = { model: ASSISTANT.model || null, loaded: null, warmed: false };
        const tModel = Date.now();
        const afterMb = await gpuUsedMbAny();
        log("info", `Talemodus tider: vram-ut ${tRelease - t0} ms, talemotor ${tEngine - tRelease} ms, ` +
          `modell ${tModel - tEngine} ms, totalt ${tModel - t0} ms`);
        if (!engine.health.reachable) {
          assistantState.lastError = engine.health.error || "utilgjengelig";
          return json(res, 503, {
            ...(await assistantStatus()),
            ok: false,
            released,
            model,
            engineStarted: engine.started,
            vram: { beforeMb, afterMb },
            error: `Assistenten svarer ikke på ${ASSISTANT.url}`,
          });
        }
        assistantTouch();
        // Fyllordene varmes ikke lenger ved start: ti genereringer presset VRAM
        // til taket samtidig som spraakmodellen skulle inn. Forste fyllord
        // genereres naar det trengs, og caches i broen etterpaa.
        const names = released.map((item) => `${item.engine}:${item.model}`).join(", ") || "ingen";
        log("info", `Talemodus: lastet ut ${names}; talemotor ${engine.started ? "startet" : "var oppe"}; ` +
          `modell ${model.model || "-"} ${model.loaded ? "lastet" : "ikke lastet"}; VRAM ${beforeMb ?? "?"} -> ${afterMb ?? "?"} MiB`);
        return json(res, 200, {
          ...(await assistantStatus()),
          released,
          model,
          engineStarted: engine.started,
          vram: { beforeMb, afterMb },
        });
      }

      case "POST /assistant/stop": {
        assistantState.warmUntil = 0;
        // Slipp stemmemodellen og gi plassen tilbake med en gang.
        try {
          await releaseVoiceEngine("stop");
        } catch {
          // allerede lastet ut
        }
        await unloadAssistantModel();
        // Gi plassen tilbake: start de serverne som var i bruk foer talemodus tok over.
        const restarted = [];
        for (const id of assistantState.wasRunning.slice()) {
          const server = (localModels.loadManagedServers() || []).find((item) => item.id === id);
          if (!server) continue;
          try {
            await localModels.startManagedServer(server);
            restarted.push(id);
          } catch (error) {
            log("warn", `Kunne ikke starte ${id} igjen: ${error.message}`);
          }
        }
        assistantState.unloadedServers = [];
        log("info", `Assistenten satt til kald${restarted.length ? `; startet ${restarted.join(", ")}` : ""}`);
        return json(res, 200, {
          ...(await assistantStatus()),
          ok: true,
          restarted,
          engineUnloaded: false,
        });
      }

      case "POST /assistant/filler": {
        // Kort tenkelyd i hennes stemme. Den genereres én gang og caches her:
        // hver generering tar flere sekunder og presser VRAM til taket, og et
        // fyllord skal ikke koste mer enn selve svaret.
        if (assistantState.fillerAudio) {
          assistantTouch();
          return json(res, 200, {
            ok: true,
            audio: assistantState.fillerAudio,
            bytes: Buffer.from(assistantState.fillerAudio, "base64").length,
            filler: assistantState.fillerName || "",
            cached: true,
          });
        }
        let sound;
        try {
          sound = await assistantFetch("/api/filler", { method: "POST", timeoutMs: 60000 });
        } catch (error) {
          assistantState.lastError = error.message;
          return json(res, 503, { error: `Assistenten svarte ikke: ${error.message}` });
        }
        if (!sound.ok) {
          assistantState.lastError = `HTTP ${sound.status}`;
          return json(res, 502, { error: `Tenkelyd feilet (HTTP ${sound.status})` });
        }
        const clip = Buffer.from(await sound.arrayBuffer());
        assistantTouch();
        assistantState.fillerAudio = clip.toString("base64");
        assistantState.fillerName = sound.headers.get("x-nimay-filler") || "";
        return json(res, 200, {
          ok: true,
          audio: assistantState.fillerAudio,
          bytes: clip.length,
          filler: assistantState.fillerName,
        });
      }

      case "POST /assistant/say": {
        await ensureAssistantAwake();
        const body = await readBody(req, 4 * 1024 * 1024);
        const text = String(body.text || "").trim();
        if (!text) return json(res, 400, { error: "Mangler text" });
        if (text.length > 4000) return json(res, 400, { error: "For lang tekst (maks 4000 tegn)" });
        const voice = String(body.voice || ASSISTANT.voice);
        const started = Date.now();
        let spoken;
        try {
          spoken = await assistantFetch("/api/speak", {
            method: "POST",
            headers: { "content-type": "application/json" },
            body: JSON.stringify({ text, voice_id: voice }),
            timeoutMs: 180000,
          });
        } catch (error) {
          assistantState.lastError = error.message;
          return json(res, 503, { error: `Assistenten svarte ikke: ${error.message}` });
        }
        if (!spoken.ok) {
          const detail = await spoken.text().catch(() => "");
          assistantState.lastError = `HTTP ${spoken.status}`;
          return json(res, 502, { error: `Opplesing feilet (HTTP ${spoken.status})`, detail: detail.slice(0, 300) });
        }
        const audio = Buffer.from(await spoken.arrayBuffer());
        assistantTouch();
        log("info", `Opplesing: ${text.length} tegn -> ${Math.round(audio.length / 1024)} kB paa ${Date.now() - started} ms`);
        // Nimay svarer med WAV uten X-Sample-Rate paa denne ruten; les den fra
        // headeren saa klienten slipper aa tolke WAV selv.
        const rate = audio.length > 28 && audio.toString("ascii", 0, 4) === "RIFF"
          ? audio.readUInt32LE(24)
          : Number(spoken.headers.get("x-sample-rate")) || null;
        return json(res, 200, {
          ok: true,
          voice,
          audio: audio.toString("base64"),
          bytes: audio.length,
          sampleRate: rate,
          ms: Date.now() - started,
        });
      }

      case "POST /assistant/transcribe": {
        await ensureAssistantAwake();
        const body = await readBody(req, 32 * 1024 * 1024);
        const raw = String(body.audio || "").replace(/^data:[^;]+;base64,/, "");
        if (!raw) return json(res, 400, { error: "Mangler audio (base64 WAV)" });
        const started = Date.now();
        let heard;
        try {
          heard = await assistantFetch("/api/stt", {
            method: "POST",
            headers: { "content-type": "application/octet-stream" },
            body: Buffer.from(raw, "base64"),
            timeoutMs: 240000,
          });
        } catch (error) {
          assistantState.lastError = error.message;
          return json(res, 503, { error: `Assistenten svarte ikke: ${error.message}` });
        }
        if (!heard.ok) {
          const detail = await heard.text().catch(() => "");
          assistantState.lastError = `HTTP ${heard.status}`;
          return json(res, 502, { error: `Transkribering feilet (HTTP ${heard.status})`, detail: detail.slice(0, 300) });
        }
        const data = await heard.json().catch(() => ({}));
        assistantTouch();
        const heardText = String(data.text ?? data.tekst ?? "");
        log("info", `Talelyd: ${Math.round(Buffer.from(raw, "base64").length / 1024)} kB inn, ` +
          `${heardText.length} tegn ut paa ${Date.now() - started} ms: «${heardText.slice(0, 80)}»`);
        // Nimay bruker norsk nokkel ("tekst"). Broen eksponerer "text" slik
        // resten av API-et gjoer, og beholder originalen i tillegg.
        return json(res, 200, {
          ok: true,
          ...data,
          text: String(data.text ?? data.tekst ?? ""),
          ms: Date.now() - started,
        });
      }

      case "GET /api/health": {
        {
          const omp = ompStatus();
          return json(res, 200, {
            ok: true,
            version: VERSION,
            port: CONFIG.port,
            host: CONFIG.host,
            allowPublic: CONFIG.allowPublic,
            omp: {
              ...omp,
              // Everything a client needs to offer the guided install instead
              // of sending the user to a terminal.
              install: {
                supported: true,
                dir: ompInstallDir(),
                target: ompBuildTarget(),
                running: ompInstallJob?.state === "running",
                job: ompInstallJob ? { ...ompInstallJob } : null,
              },
            },
            ollamaUrl: CONFIG.ollamaUrl,
            strataUrl: CONFIG.strataUrl,
          });
        }
        return json(res, 200, {
          ok: true,
          version: VERSION,
          omp: OMP_BIN_EXEC,
          approvalMode: CONFIG.approvalMode,
          allowBash: CONFIG.allowBash,
          sharedChatManagement: true,
          sharedWorkspace: true,
          runtimes: [...runtimes.values()].map((r) => ({
            cwd: r.cwd,
            ready: r.ready,
            sessionFile: r.sessionFile,
            sessionId: r.sessionId,
            streaming: !!r.state?.isStreaming,
            lastUsed: r.lastUsed,
          })),
        });
      }

      case "GET /api/machine/resources": {
        const stats = await machineResources.read();
        const resident = localModels.readResident();
        const managed = localModels.managedForModel(resident);
        async function check(url) {
          try { return await fetch(url, { signal: AbortSignal.timeout(650), redirect: "error" }); }
          catch { return null; }
        }
        const statusEndpoint = resident?.mode === "strata" ? "/v1/status" : resident?.mode === "router" ? "/v1/models" : null;
        const [service, ollama] = await Promise.all([managed ? check(managed.healthUrl) :
          statusEndpoint && resident.origin ? check(resident.origin + statusEndpoint) : null, check(CONFIG.ollamaUrl + "/api/ps")]);
        const loaded = ollama?.ok ? await ollama.json().catch(() => null) : null;
        const models = (loaded?.models || []).map(item => ({ name: item.name || item.model, engine: "Ollama" }));
        if (managed && service?.ok) models.push({ name: resident.name || resident.id, engine: "llama.cpp" });
        if (!managed && statusEndpoint && service?.ok) {
          const state = await service.json().catch(() => null);
          const active = resident.mode === "strata" ? state?.loaded === true :
            state?.data?.some(item => item.id === resident.id && (item.status?.value || item.status) === "loaded");
          if (active) models.push({ name: resident.name || resident.id, engine: resident.label });
        }
        return json(res, 200, { ...stats, models });
      }
      case "GET /api/resources": {
        try {
          const resources = await getResources();
          return json(res, 200, resources);
        } catch (e) {
          return json(res, 500, { error: "Kunne ikke hente ressurser", detail: String(e?.message || e) });
        }
      }

      case "GET /api/projects":
        return json(res, 200, { projects: projects() });

      case "GET /api/projects/registry": {
        return json(res, 200, { projects: registeredProjects(), sharedWorkspace: true });
      }

      case "POST /api/projects/hide": {
        const body = await readBody(req);
        const id = String(body.id || "");
        const list = loadProjects();
        // Accept either form: the desktop hides by path, Android hides by id.
        let project = id
          ? list.find(item => item.id === id)
          : typeof body.path === "string" && path.isAbsolute(body.path)
            ? list.find(item => samePath(item.path, body.path))
            : undefined;
        if (!project && id) {
          // Projects discovered from the session folders only exist in memory,
          // so hiding one has to store the folder for the next listing.
          const discovered = registeredProjects().find(item => item.id === id);
          if (discovered) {
            project = { id: "proj-" + crypto.randomUUID(), name: discovered.name, path: discovered.path,
              hidden: true, auto: false, createdAt: Date.now() };
            list.push(project);
            saveProjects(list);
            return json(res, 200, { ok: true, project });
          }
        }
        if (!project) return json(res, 404, { error: "Fant ikke prosjektet." });
        project.hidden = true;
        saveProjects(list);
        return json(res, 200, { ok: true, project });
      }

      case "POST /api/projects/register": {
        const body = await readBody(req);
        const dir = existingDir(body.path);
        if (!dir || samePath(dir, path.parse(dir).root) ||
            (process.env.SystemRoot && (samePath(dir, process.env.SystemRoot) ||
              managedProjectKey(dir).startsWith(managedProjectKey(process.env.SystemRoot) + path.sep)))) {
          return json(res, 400, { error: "Velg en eksisterende prosjektmappe på PC-en." });
        }
        const list = loadProjects();
        let project = list.find(item => samePath(item.path, dir));
        if (!project) {
          project = { id: "proj-" + crypto.randomUUID(), name: path.basename(dir), path: dir,
            hidden: false, auto: false, createdAt: Date.now() };
          list.push(project);
          saveProjects(list);
        } else if (project.hidden && body.show === true) {
          project.hidden = false;
          saveProjects(list);
        }
        return json(res, 200, { project });
      }

      case "GET /api/adb/status":
        return json(res, 200, await adb.status(url.searchParams.get("identity")));
      case "POST /api/adb/install":
        return json(res, 200, await adb.install());

      // Rutiner (fase 16a): samme ADB-handlinger som OMP-verktøyet omp_device,
      // men over HTTP slik at appen kan kjøre dem uten OMP.
      case "POST /api/device/action": {
        const body = await readBody(req);
        try {
          return json(res, 200, await deviceAction(body));
        } catch (error) {
          return json(res, 400, { error: error.message });
        }
      }

      case "GET /api/omp/workspace/resources":
      case "POST /api/omp/workspace/resources":
      case "GET /api/omp/workspace/plugins":
      case "POST /api/omp/workspace/plugins": {
        const request = req.method === "POST" ? await readBody(req) : null;
        const cwd = existingDir(request?.cwd || url.searchParams.get("cwd"));
        if (!cwd) return json(res, 400, { error: "Velg et prosjekt først." });
        const plugins = url.pathname.endsWith("/plugins");
        const inputFile = plugins && (request?.file || url.searchParams.get('file'));
        const session = inputFile ? managedChatFile(inputFile, SESSIONS_ROOT) : '';
        if (inputFile && (!session || !samePath(loadSession(session)?.cwd, cwd))) {
          return json(res, 400, { error: 'Samtalen finnes ikke i dette prosjektet.' });
        }
        if (plugins && !request) return json(res, 200, await workspace.plugins(cwd, {}, session));
        if (plugins && ['set-skill-scope', 'test-skill'].includes(request?.action)) {
          try {
            const runtime = request.action === 'test-skill' ? await getRuntime(cwd, { sessionFile: session }) : null;
            if (runtime && (runtime.working || runtime.pendingUi.size || runtime.state?.isStreaming ||
                runtime.workspaceSignature !== workspace.signature(cwd, session))) {
              return json(res, 409, { error: 'Vent til OMP er ferdig før du tester skillen.' });
            }
            return json(res, 200, await workspace.skillScope(cwd, session, request, runtime));
          } catch (error) { return json(res, 400, { error: error.message }); }
        }
        if (plugins && skillActions.has(request?.action)) {
          try {
            let runtime = runtimes.get(runtimeKey(cwd));
            if (request.action === 'skill-library' && (!runtime || (runtime.ready && !runtime.working && !runtime.pendingUi.size))) {
              runtime = await getRuntime(cwd);
              const { commands = [] } = await runtime.rpc('get_available_commands');
              const loaded = new Set(commands.filter(command => command.source === 'skill').map(command => command.name.replace(/^skill:/, '')));
              runtime.loadedSkills = runtime.loadedSkills.filter(item => loaded.has(item.name));
            }
            const known = (request.action === 'skill-library' || request.action === 'remove-skill')
              ? [...loadProjects().map(item => item.path).filter(Boolean), ...runtimes.keys()] : undefined;
            return json(res, 200, await workspace.skillAction(cwd, request, runtime, known));
          }
          catch (error) { return json(res, 400, { error: error.message }); }
        }
        if (!plugins && request?.kind === 'skill' && typeof request.enabled === 'boolean' && workspace.isManagedSkill(cwd, request.name)) {
          try { return json(res, 200, await workspace.skillAction(cwd, {
            action: 'set-skill', name: request.name, scope: 'project', enabled: request.enabled
          }, runtimes.get(runtimeKey(cwd)))); }
          catch (error) { return json(res, 400, { error: error.message }); }
        }
        const runtime = await getRuntime(cwd);
        const key = managedProjectKey(cwd);
        if (managingProjects.has(key) || sessionActivity(runtime) || runtime.state?.isStreaming || turnChanges.isActive(runtime)) {
          return json(res, 409, { error: "Vent til OMP er ferdig i dette prosjektet." });
        }
        managingProjects.add(key);
        try {
          const agent = process.env.PI_CODING_AGENT_DIR || OMP_AGENT_DIR;
          if (!request) return json(res, 200, await workspace.resources(runtime, agent));
          if (plugins && request.action === 'test') return json(res, 200, await workspace.testPlugin(runtime, request.target));
          const result = plugins ? await workspace.plugins(cwd, request) : await workspace.toggle(runtime, request, agent);
          await runtime.stop();
          if (runtimes.get(runtimeKey(cwd)) === runtime) runtimes.delete(runtimeKey(cwd));
          workspace.pruneOverlays(cwd);
          return json(res, 200, result || { ok: true });
        } catch (error) {
          return json(res, 400, { error: error.message });
        } finally { managingProjects.delete(key); }
      }

      case "POST /api/projects/create": {
        const body = await readBody(req);
        const name = String(body.name || "").trim();
        if (!name) return json(res, 400, { error: "Mangler prosjektnavn" });
        // Support both full path and root+name
        let dir;
        if (body.path) {
          dir = path.resolve(body.path);
        } else {
          const root = body.root ? path.resolve(body.root) : path.join(HOME, "Documents", "OMP", "Prosjekter");
          dir = path.join(root, name);
        }
        // Safety: allow any absolute path outside critical system directories
        if (!path.isAbsolute(dir)) return json(res, 400, { error: "Stien ma vaere absolutt" });
        if (dir.includes("..") ) return json(res, 400, { error: "Ugyldig sti (path traversal)" });
        // Resolve symlinks/junctions to prevent bypassing system dir blocks
        try { if (fs.existsSync(dir)) dir = fs.realpathSync(dir); } catch {}
        const blocked = ["C:\\Windows", "C:\\Program Files", "C:\\Program Files (x86)", "C:\\ProgramData"];
        if (blocked.some(b => dir.toLowerCase().startsWith(b.toLowerCase()))) return json(res, 400, { error: "Kan ikke bruke systemmapper som prosjektmappe" });
        // Check if already a project on this PC
        const existing = loadProjects().find(p => p.path === dir);
        if (existing) return json(res, 409, { error: "Mappen er allerede et prosjekt", project: existing });
        /* OMP automatic Git for new projects */
        let git = "unchanged";
        const key = managedProjectKey(dir);
        if (creatingProjects.has(key)) return json(res, 409, { error: "Prosjektmappen opprettes allerede." });
        if (!fs.existsSync(dir)) {
          try { fs.mkdirSync(dir, { recursive: true }); } catch (e) {
            return json(res, 500, { error: "Kunne ikke opprette mappe: " + e.message });
          }
          creatingProjects.add(key);
          try {
            const repo = await runGit(dir, ["rev-parse", "--git-dir"], 5000);
            if (repo.code === 0) git = "inherited";
            else if (/not a git repository/i.test(repo.stderr)) {
              const init = await runGit(dir, ["init"], 10000);
              git = init.code === 0 ? "initialized" : "unavailable";
            } else git = "unavailable";
          } finally { creatingProjects.delete(key); }
          if (git === "unavailable") log("warn", "Kunne ikke starte Git-sporing for ny prosjektmappe.");
        }
        const list = loadProjects();
        const registered = list.find(project => samePath(project.path, dir));
        if (registered) return json(res, 200, { ok: true, project: registered, git });
        const proj = { id: `proj-${Date.now()}`, name, path: dir, hidden: false, createdAt: Date.now(), auto: false };
        list.push(proj);
        saveProjects(list);
        return json(res, 200, { ok: true, project: proj, git });
      }

      case "POST /api/projects/rename": {
        const body = await readBody(req);
        const id = String(body.id || "");
        const name = String(body.name || "").trim();
        const pathHint = typeof body.path === "string" && path.isAbsolute(body.path) ? existingDir(body.path) : "";
        if ((!id && !pathHint) || !name) return json(res, 400, { error: "Mangler id eller name" });
        const list = loadProjects();
        const proj = id ? list.find((p) => p.id === id) : list.find((p) => samePath(p.path, pathHint));
        if (!proj) return json(res, 404, { error: "Fant ikke prosjektet" });
        proj.name = name;
        saveProjects(list);
        return json(res, 200, { ok: true, project: proj });
      }


      case "POST /api/projects/unhide": {
        const body = await readBody(req);
        const id = String(body.id || "");
        if (!id) return json(res, 400, { error: "Mangler id" });
        const list = loadProjects();
        const proj = list.find((p) => p.id === id);
        if (proj) { proj.hidden = false; saveProjects(list); }
        return json(res, 200, { ok: true });
      }

      case "DELETE /api/projects": {
        const url2 = new URL(req.url, "http://localhost");
        const id = url2.searchParams.get("id") || "";
        const pathHint = existingDir(url2.searchParams.get("path") || "");
        const physical = url2.searchParams.get("physical") === "1";
        if (!id && !pathHint) return json(res, 400, { error: "Mangler id" });
        const list = loadProjects();
        const idx = id ? list.findIndex((p) => p.id === id) : list.findIndex((p) => samePath(p.path, pathHint));
        if (idx === -1) return json(res, 404, { error: "Fant ikke prosjektet" });
        const proj = list[idx];
        if (physical && proj.path && proj.path.startsWith(HOME)) {
          // Safety: never delete system dirs
          const forbidden = ["C:\\Windows", "C:\\System32", HOME];
          // Only allow if path is under Documents/OMP or similar project root
          if (!proj.path.includes("OMP") && !proj.path.includes("Prosjekter") && !proj.path.includes("projects")) {
            return json(res, 403, { error: "Fysisk sletting ikke tillatt for denne mappen" });
          }
          try { fs.rmSync(proj.path, { recursive: true, force: true }); } catch (e) {
            return json(res, 500, { error: `Kunne ikke slette mappe: ${e.message}` });
          }
        }
        list.splice(idx, 1);
        saveProjects(list);
        return json(res, 200, { ok: true });
      }

      case "POST /api/projects/move-session": {
        const body = await readBody(req);
        const sessionFile = managedChatFile(body.file, SESSIONS_ROOT);
        const projectId = String(body.projectId || "");
        if (!sessionFile || !projectId) return json(res, 404, { error: "Fant ikke samtalen" });
        const list = loadProjects();
        const proj = list.find((p) => p.id === projectId);
        if (!proj) return json(res, 404, { error: "Fant ikke prosjektet" });
        try {
          const raw = fs.readFileSync(sessionFile, "utf8");
          const lines = raw.split(/\r?\n/);
          const updated = lines.map((line) => {
            try {
              const obj = JSON.parse(line);
              if (obj.type === "session" && obj.cwd) {
                obj.cwd = proj.path;
                return JSON.stringify(obj);
              }
            } catch {}
            return line;
          });
          fs.writeFileSync(sessionFile, updated.join("\n"));
          const metaObj = metaFor(sessionFile);
          metaObj.projectId = projectId;
          saveMeta();
          return json(res, 200, { ok: true, projectId, path: proj.path });
        } catch (e) {
          return json(res, 500, { error: "Kunne ikke flytte samtale: " + e.message });
        }
      }


      case "GET /api/folders/validate": {
        const raw = url.searchParams.get("path") || "";
        const dir = canonicalDir(raw);
        return json(res, 200, {
          valid: !!dir,
          path: dir || raw,
          name: dir ? (path.basename(dir) || dir) : "",
        });
      }

      case "GET /api/folders": {
        const raw = url.searchParams.get("path") || HOME;
        const dir = canonicalDir(raw);
        if (!dir) return json(res, 400, { error: "Mappen finnes ikke" });
        let entries = [];
        try {
          entries = fs.readdirSync(dir, { withFileTypes: true });
        } catch (error) {
          return json(res, 400, { error: `Kunne ikke lese mappen: ${error.message}` });
        }
        const dirs = entries
          .filter((entry) => entry.isDirectory() && !entry.name.startsWith(".") && !entry.name.startsWith("$"))
          .map((entry) => ({ path: path.join(dir, entry.name), name: entry.name }))
          .sort((a, b) => a.name.localeCompare(b.name));
        return json(res, 200, { path: dir, parent: path.dirname(dir), dirs });
      }

      case "POST /api/omp/active": {
        const body = await readBody(req);
        ompActive = {
          instanceId: String(body.instanceId || ""),
          sessionId: String(body.sessionId || ""),
          sessionFile: body.sessionFile ? path.resolve(body.sessionFile) : "",
          cwd: body.cwd ? path.resolve(body.cwd) : "",
          reportedAt: Date.now(),
        };
        // Let Android discover the change without aggressive polling by also
        // logging it; SSE broadcast is not available on this endpoint today.
        log("info", `omp active reported: ${ompActive.sessionId} (${ompActive.instanceId || "unknown"})`);
        return json(res, 200, { ok: true, ...ompActive });
      }

      case "GET /api/network/interfaces": {
        const interfaces = networkInterfaces();
        return json(res, 200, { interfaces });
      }
      case "POST /api/wol/config": {
        if (!["127.0.0.1", "::1", "::ffff:127.0.0.1"].includes(req.socket.remoteAddress)) {
          return json(res, 403, { error: "Wake-on-LAN oppsett krever lokal tilkobling." });
        }
        const { relayUrl, relayToken, mac, allowShutdown } = await readBody(req);
        if (typeof relayUrl !== "string" || !/^http:\/\/(?:10\.|192\.168\.|172\.(?:1[6-9]|2\d|3[01])\.)[\d.]+:27779$/.test(relayUrl) ||
            typeof relayToken !== "string" || !/^[A-Za-z0-9_-]{43}$/.test(relayToken) ||
            typeof mac !== "string" || !/^(?:[\da-f]{2}:){5}[\da-f]{2}$/i.test(mac) || typeof allowShutdown !== "boolean") {
          return json(res, 400, { error: "Ugyldig Wake-on-LAN oppsett." });
        }
        const own = Object.values(os.networkInterfaces())
          .flat()
          .filter((entry) => entry && entry.mac && entry.mac !== "00:00:00:00:00:00")
          .map((entry) => entry.mac.toLowerCase());
        if (own.includes(mac.toLowerCase())) {
          return json(res, 400, {
            error: "Det er denne PC-ens egen nettverksadresse. Wake-on-LAN skal peke på den andre maskinen.",
          });
        }
        const previous = CONFIG.wol;
        CONFIG.wol = { relayUrl, relayToken, mac, allowShutdown };
        try {
          const file = path.join(HERE, "config.json");
          const temp = file + ".wol-tmp";
          fs.writeFileSync(temp, JSON.stringify(CONFIG, null, 2), { mode: 0o600 });
          fs.renameSync(temp, file);
        } catch (error) {
          CONFIG.wol = previous;
          throw error;
        }
        return json(res, 200, { ok: true });
      }
      case "GET /api/wol/pairing": {
        if (!["127.0.0.1", "::1", "::ffff:127.0.0.1"].includes(req.socket.remoteAddress)) {
          return json(res, 403, { error: "Wake-on-LAN oppsett krever lokal paring." });
        }
        const address = url.searchParams.get("address");
        const adapters = Object.entries(os.networkInterfaces())
          .filter(([name]) => !/tailscale|wireguard|wintun|vpn|virtual|vmware|vethernet|loopback/i.test(name))
          .flatMap(([, entries]) => entries ?? [])
          .filter(entry => entry.family === "IPv4" && !entry.internal && entry.mac !== "00:00:00:00:00:00");
        const mac = String(CONFIG.wol.mac || adapters.find(entry => entry.address === address)?.mac
          || (adapters.length === 1 ? adapters[0].mac : ""));
        const relayToken = String(CONFIG.wol.relayToken || "");
        let relay;
        try { relay = new URL(CONFIG.wol.relayUrl); } catch {}
        const validRelay = relay && !relay.username && !relay.password &&
          (relay.protocol === "https:" || (relay.protocol === "http:" &&
          /^(?:10\.|192\.168\.|172\.(?:1[6-9]|2\d|3[01])\.)[\d.]+$/.test(relay.hostname)));
        const ownMacs = Object.values(os.networkInterfaces())
          .flat()
          .filter((entry) => entry && entry.mac && entry.mac !== "00:00:00:00:00:00")
          .map((entry) => entry.mac.toLowerCase());
        const pointsAtSelf = !!mac && ownMacs.includes(mac.toLowerCase());
        return json(res, 200, {
          pointsAtSelf,
          ...(pointsAtSelf ? { warning: "Wake-on-LAN peker på denne PC-en selv." } : {}),
          mac: /^(?:[\da-f]{2}:){5}[\da-f]{2}$/i.test(mac) ? mac : "",
          ...(validRelay && /^[A-Za-z0-9_-]{32,128}$/.test(relayToken) ? { relayUrl: relay.origin, relayToken } : {}),
          allowShutdown: CONFIG.wol.allowShutdown === true,
        });
      }
      case "GET /api/active": {
        // En nylig rapportert OMP-terminalsesjon er mer autoritativ enn
        // Bridge-runtimen. Rapporter eldre enn 2 minutter regnes som foreldet.
        if (ompActive && Date.now() - ompActive.reportedAt < 120000 && ompActive.sessionFile) {
          return json(res, 200, {
            sessionFile: ompActive.sessionFile,
            sessionId: ompActive.sessionId,
            cwd: ompActive.cwd,
            streaming: false,
            lastUsed: ompActive.reportedAt,
            source: "omp-tui",
            instanceId: ompActive.instanceId,
            reportedAt: ompActive.reportedAt,
          });
        }
        const runtime = [...runtimes.values()]
          .filter((entry) => entry.sessionFile)
          .sort((a, b) => b.lastUsed - a.lastUsed)[0];
        if (!runtime) return json(res, 404, { error: "Ingen aktiv Bridge-samtale" });
        return json(res, 200, {
          sessionFile: runtime.sessionFile,
          sessionId: runtime.sessionId,
          cwd: runtime.cwd,
          streaming: !!runtime.state?.isStreaming,
          lastUsed: runtime.lastUsed,
          source: "bridge-runtime",
          instanceId: "",
          reportedAt: runtime.lastUsed,
        });
      }

      case "GET /api/sessions": {
        const cwd = url.searchParams.get("cwd");
        const includeArchived = url.searchParams.get("archived") === "1";
        const q = (url.searchParams.get("q") || "").trim();
        const limitRaw = url.searchParams.get("limit");
        const offset = Math.max(0, Number(url.searchParams.get("offset") || 0));
        const content = url.searchParams.get("content") === "1";
        const limit = limitRaw ? Math.max(1, Math.min(200, Number(limitRaw))) : null;
        let sessions = listSessions({ cwd: cwd || undefined, includeArchived });
        if (q) {
          const low = q.toLowerCase();
          const matched = [];
          const matchedFiles = new Set();
          // 1) Billig metadata-søk (tittel, mappe).
          for (const session of sessions) {
            const haystack = `${session.title || ""} ${session.cwd || ""}`.toLowerCase();
            if (haystack.includes(low)) {
              matched.push(session);
              matchedFiles.add(session.file);
            }
          }
          // 2) Valgfritt innholdssøk, kun hvis vi trenger flere resultater og
          //    brukeren eksplisitt ber om det.
          if (content && matched.length < (offset + (limit || sessions.length))) {
            for (const session of sessions) {
              if (matchedFiles.has(session.file)) continue;
              let hit = false;
              let snippet = "";
              try {
                for (const entry of entriesFor(session.file)) {
                  if (entry.type !== "message" || !entry.message) continue;
                  const text = textOfContent(entry.message.content);
                  if (text && text.toLowerCase().includes(low)) {
                    hit = true;
                    snippet = text.replace(/\s+/g, " ").trim().slice(0, 140);
                    break;
                  }
                }
              } catch {}
              if (hit) {
                session.snippet = snippet;
                matched.push(session);
                matchedFiles.add(session.file);
              }
              if (matched.length >= offset + (limit || sessions.length) + 20) break;
            }
          }
          sessions = matched;
        }
        sessions.sort((a, b) => b.updatedAt - a.updatedAt);
        const total = sessions.length;
        const sliced = limit == null
          ? sessions.slice(offset)
          : sessions.slice(offset, offset + limit);
        const activityByFile = new Map();
        for (const runtime of runtimes.values()) {
          const activity = sessionActivity(runtime);
          if (activity) activityByFile.set(IS_WINDOWS ? runtime.sessionFile.toLowerCase() : runtime.sessionFile, activity);
        }
        return json(res, 200, {
          sessions: sliced.map(session => ({
            ...session,
            activity: activityByFile.get(IS_WINDOWS ? session.file.toLowerCase() : session.file) || null,
          })),
          total,
        });
      }

      case "GET /api/omp/turns":
      case "POST /api/omp/turn-check":
      case "GET /api/omp/turn-diff":
      case "POST /api/omp/turn-undo": {
        const body = req.method === "POST" ? await readBody(req) : null;
        const supplied = body?.file || url.searchParams.get("file");
        if (typeof supplied !== "string" || !path.isAbsolute(supplied)) {
          return json(res, 400, { error: "Velg en delt tråd." });
        }
        let file, relative;
        try {
          file = fs.realpathSync(supplied);
          relative = path.relative(fs.realpathSync(SESSIONS_ROOT), file);
        } catch { return json(res, 404, { error: "Fant ikke den delte tråden." }); }
        if (!relative || relative === ".." || relative.startsWith(".." + path.sep) || path.isAbsolute(relative) ||
            !file.toLowerCase().endsWith(".jsonl") || !fs.statSync(file).isFile()) {
          return json(res, 404, { error: "Fant ikke den delte tråden." });
        }
        if (route === "GET /api/omp/turns") {
          return json(res, 200, {
            cards: turnChanges.list(file), todos: turnModule.todoFromEntries(entriesFor(file)), checks: turnChanges.checks(file)
          });
        }
        /* OMP shared project checks */
        if (route === "POST /api/omp/turn-check") {
          const userTurns = toAppMessages(entriesFor(file)).filter(item => item.role === "user").length;
          if (body.check?.userIndex > userTurns) return json(res, 400, { error: "Fant ikke svaret for denne testkjøringen." });
          try { return json(res, 200, { check: turnChanges.saveCheck(file, body.check) }); }
          catch (error) { return json(res, 400, { error: error.message }); }
        }
        try {
          if (route === "GET /api/omp/turn-diff") {
            return json(res, 200, turnChanges.diff(file, url.searchParams.get("id"), url.searchParams.get("path")));
          }
          const session = loadSession(file);
          if (!session?.cwd) return json(res, 404, { error: "Fant ikke arbeidsmappen til tråden." });
          const runtime = runtimeForSession(session.cwd, file);
          if ([...runtimes.values()].some(item => samePath(item.cwd, session.cwd) && (item.working || item.state?.isStreaming || item.pendingUi.size))) {
            return json(res, 409, { error: "Vent til prosjektet er ledig før du angrer." });
          }
          const card = turnChanges.undo(file, session.cwd, body.id);
          runtime?.broadcast({ type: "turn_changes", cwd: session.cwd, sessionFile: file, card });
          return json(res, 200, { card });
        } catch (error) { return json(res, 409, { error: error.message }); }
      }

      case "GET /api/session/messages": {
        const file = managedChatFile(url.searchParams.get("file"), SESSIONS_ROOT);
        if (!file) return json(res, 404, { error: "Fant ikke samtalen" });
        const resolved = file;
        const entries = entriesFor(resolved);
        const session = loadSession(resolved);
        const runtime = session?.cwd ? runtimeForSession(session.cwd, resolved) : undefined;
        const selectedModel = runtime?.sessionFile && samePath(runtime.sessionFile, resolved)
          ? publicModel(runtime.state?.model) : null;
        const modelKey = session?.model || "";
        const separator = modelKey.indexOf("/");
        const savedModel = separator > 0 ? { provider: modelKey.slice(0, separator), id: modelKey.slice(separator + 1) } : null;
        return json(res, 200, { session, messages: toAppMessages(entries), model: selectedModel || savedModel,
          chatProfile: chatProfiles.get(managedProjectKey(resolved)) || defaultChatProfile });
      }

      case "POST /api/sessions/open": {
        const body = await readBody(req);
        const file = managedChatFile(body.file, SESSIONS_ROOT);
        if (!file) return json(res, 404, { error: "Fant ikke samtalen" });
        const session = loadSession(file);
        const messages = toAppMessages(entriesFor(file));
        // An explicit cwd from the app is only used when the stored one is
        // unusable. The agent never runs in a folder that is missing, and a
        // different folder is never guessed: history stays readable instead.
        const recordedDir = existingDir(session.cwd);
        const requestedDir = existingDir(body.cwd);
        const cwd = recordedDir || requestedDir;
        if (!cwd) {
          return json(res, 200, {
            session,
            messages,
            readOnly: true,
            reason: session.cwd
              ? `Arbeidsmappen finnes ikke: ${session.cwd}`
              : "Samtalen mangler arbeidsmappe",
            cwd: "",
            state: null,
          });
        }
        try {
          const runtime = await getRuntime(cwd, { sessionFile: file });
          if (sessionActivity(runtime)) {
            const isCurrent = samePath(runtime.sessionFile, file);
            return json(res, 200, {
              session, messages, cwd: runtime.cwd, readOnly: !isCurrent,
              state: isCurrent ? { ...publicState(runtime.state), isStreaming: true } : null,
              reason: isCurrent ? undefined : "OMP jobber i en annen samtale i denne mappen.",
            });
          }
          const result = samePath(runtime.sessionFile, file)
            ? null
            : await runtime.rpc("switch_session", { sessionPath: file }, 60000);
          if (result?.cancelled) {
            // OMP refused because the session is bound to a working folder the
            // runtime does not match. Do not pretend the switch succeeded.
            return json(res, 200, {
              session,
              messages,
              readOnly: true,
              reason: "OMP avviste samtalen fordi den er knyttet til en annen arbeidsmappe.",
              cwd: "",
              state: null,
            });
          }
          const state = await runtime.refreshState();
          if (!samePath(runtime.sessionFile, file)) {
            return json(res, 409, { error: "OMP beholdt ikke den valgte samtalen." });
          }
          const entries = entriesFor(runtime.sessionFile);
          return json(res, 200, {
            session: loadSession(runtime.sessionFile) || session,
            state: publicState(state),
            messages: toAppMessages(entries),
            cwd: runtime.cwd,
            readOnly: false,
          });
        } catch (error) {
          log("warn", `open ${file} failed: ${error?.message || error}`);
          return json(res, 200, {
            session,
            messages,
            readOnly: true,
            reason: String(error?.message || error),
            cwd: "",
            state: null,
          });
        }
      }

      case "POST /api/sessions/new": {
        const body = await readBody(req);
        const cwd = existingDir(body.cwd);
        if (!cwd) {
          return json(res, 400, {
            error: "Prosjektmappen finnes ikke eller er ikke en mappe. Velg en gyldig mappe.",
          });
        }
        const runtime = await getRuntime(cwd, { sessionFile: '', newSession: body.isolated === true });
        if (sessionActivity(runtime)) return json(res, 409, { error: "OMP jobber allerede i denne mappen." });
        await runtime.rpc("new_session", body.parentSession ? { parentSession: body.parentSession } : {}, 60000);
        // A default model chosen in the apps applies to every new conversation.
        if (CONFIG.defaultModel?.provider && CONFIG.defaultModel?.modelId) {
          try {
            const models = runtime.models.length ? runtime.models : (await runtime.rpc("get_available_models"))?.models || [];
            runtime.models = models;
            const wanted = models.find((item) => item.provider === CONFIG.defaultModel.provider && item.id === CONFIG.defaultModel.modelId);
            if (wanted) {
              await runtime.rpc("set_model", { provider: wanted.provider, modelId: wanted.id }, 60000);
              await prepareChatModel(runtime, wanted, { selection: true });
            } else {
              log("info", `Standardmodellen ${CONFIG.defaultModel.provider}/${CONFIG.defaultModel.modelId} finnes ikke i OMP lenger.`);
            }
          } catch (error) {
            log("warn", `Kunne ikke sette standardmodellen: ${error.message}`);
          }
        }
        const state = await runtime.refreshState();
        const file = runtime.sessionFile;
        // Wait for session file to actually exist and be readable on disk
        if (file) {
          let attempts = 0;
          while (attempts < 10) {
            const stat = fs.statSync(path.resolve(file), { throwIfNoEntry: false });
            if (stat) {
              try { readJsonl(path.resolve(file)); break; } catch {}
            }
            await new Promise(r => setTimeout(r, 200));
            attempts++;
          }
        }
        const session = file ? loadSession(file) : null;
        // Auto-assign projectId based on cwd matching registered project paths
        if (file) {
          try {
            const list = loadProjects();
            const normCwd = IS_WINDOWS ? cwd.toLowerCase() : cwd;
            const proj = list.find((p) => (IS_WINDOWS ? p.path.toLowerCase() : p.path) === normCwd);
            if (proj && session && session.projectId !== proj.id) {
              const resp = await fetch("http://127.0.0.1:" + CONFIG.port + "/api/projects/move-session", {
                method: "POST",
                headers: { "Content-Type": "application/json", "Authorization": "Bearer " + CONFIG.token },
                body: JSON.stringify({ file, projectId: proj.id }),
              });
              if (resp.ok && session) {
                session.projectId = proj.id;
              }
            }
          } catch { /* best effort */ }
        }

        return json(res, 200, { session, sessionFile: file, state: publicState(state), messages: [], cwd: runtime.cwd });
      }

      case "POST /api/sessions/name": {
        const body = await readBody(req);
        const file = managedChatFile(body.file, SESSIONS_ROOT);
        const name = String(body.name || "").trim();
        if (!file || !name) return json(res, 404, { error: "Fant ikke samtalen." });
        metaFor(file).title = name;
        saveMeta();
        const runtime = runtimes.get(runtimeKey(body.cwd || loadSession(file)?.cwd || ""));
        let renamed = false;
        if (runtime && path.resolve(runtime.sessionFile || "") === file) {
          try {
            await runtime.rpc("set_session_name", { name });
            runtime.sessionTitle = name;
            renamed = true;
          } catch (error) {
            log("debug", `set_session_name failed: ${error.message}`);
          }
        }
        if (!renamed) {
          try {
            await writeSessionTitle(file, name);
          } catch (error) {
            log("warn", `writeSessionTitle failed: ${error.message}`);
            return json(res, 200, { ok: true, renamed: false, session: loadSession(file) });
          }
        }
        const savedTitle = metaFor(file).title;
        const titleConfirmed = savedTitle === name;
        return json(res, 200, { ok: true, renamed: true, titleConfirmed, session: loadSession(file) });
      }

      case "POST /api/sessions/archive": {
        const body = await readBody(req);
        const file = managedChatFile(body.file, SESSIONS_ROOT);
        if (!file || managedChatFile(file, TRASH_ROOT)) return json(res, 404, { error: "Fant ikke samtalen." });
        return await manageChat(res, file, () => {
          metaFor(file).archived = body.archived !== false;
          saveMeta();
          sessionCache.delete(file);
          return json(res, 200, { ok: true, archived: metaFor(file).archived });
        });
      }

      case "DELETE /api/session": {
        const resolved = managedChatFile(url.searchParams.get("file"), SESSIONS_ROOT);
        if (!resolved || managedChatFile(resolved, TRASH_ROOT)) return json(res, 404, { error: "Fant ikke samtalen." });
        return await manageChat(res, resolved, async () => {
          const stamp = new Date().toISOString().replace(/[:.]/g, "-");
          const id = `${stamp}-${path.basename(path.dirname(resolved))}`;
          const target = path.join(TRASH_ROOT, id);
          await fsp.mkdir(target, { recursive: true });
          await fsp.rename(resolved, path.join(target, path.basename(resolved)));
          const dossier = resolved.replace(/\.jsonl$/, "");
          if (fs.existsSync(dossier) && fs.statSync(dossier).isDirectory()) {
            await fsp.rename(dossier, path.join(target, path.basename(dossier)));
          }
          // Bevar metadata for gjenoppretting.
          const session = loadSession(path.join(target, path.basename(resolved)));
          const metaObj = {
            originalFile: resolved,
            originalDir: path.dirname(resolved),
            sessionId: session?.id || "",
            cwd: session?.cwd || "",
            title: session?.title || "",
            archived: !!metaFor(resolved).archived,
            deletedAt: Date.now(),
          };
          await fsp.writeFile(path.join(target, "meta.json"), JSON.stringify(metaObj, null, 2));
          delete meta.sessions[resolved];
          saveMeta();
          sessionCache.delete(resolved);
          return json(res, 200, { ok: true, movedTo: target, trashId: id });
        });
      }

      case "GET /api/trash": {
        const items = [];
        if (fs.existsSync(TRASH_ROOT)) {
          for (const entry of fs.readdirSync(TRASH_ROOT, { withFileTypes: true })) {
            if (!entry.isDirectory()) continue;
            const dir = path.join(TRASH_ROOT, entry.name);
            let metaObj = null;
            try { metaObj = JSON.parse(fs.readFileSync(path.join(dir, "meta.json"), "utf8")); } catch {}
            const jsonl = fs.readdirSync(dir).find((name) => name.endsWith(".jsonl"));
            if (!jsonl) continue;
            const file = path.join(dir, jsonl);
            const session = loadSession(file);
            const stat = fs.statSync(file);
            items.push({
              trashId: entry.name,
              file,
              originalFile: metaObj?.originalFile || "",
              originalDir: metaObj?.originalDir || "",
              sessionId: metaObj?.sessionId || session?.id || "",
              cwd: metaObj?.cwd || session?.cwd || "",
              title: metaObj?.title || session?.title || path.basename(file, ".jsonl"),
              archived: !!metaObj?.archived,
              deletedAt: metaObj?.deletedAt || stat.mtimeMs,
              messageCount: session?.messageCount || 0,
              size: stat.size,
            });
          }
        }
        items.sort((a, b) => b.deletedAt - a.deletedAt);
        return json(res, 200, { items });
      }

      case "POST /api/trash/restore": {
        const body = await readBody(req);
        const file = managedChatFile(body.file, TRASH_ROOT);
        if (!file || !fs.existsSync(file)) return json(res, 404, { error: "Fant ikke samtalen i papirkurven" });
        const dir = path.dirname(file);
        let metaObj = null;
        try { metaObj = JSON.parse(fs.readFileSync(path.join(dir, "meta.json"), "utf8")); } catch {}
        const originalDir = metaObj?.originalDir || path.dirname(metaObj?.originalFile || "");
        const targetDir = originalDir && fs.existsSync(originalDir) ? originalDir : SESSIONS_ROOT;
        await fsp.mkdir(targetDir, { recursive: true });
        const base = path.basename(file);
        let target = path.join(targetDir, base);
        if (fs.existsSync(target)) {
          const stamp = new Date().toISOString().replace(/[:.]/g, "-");
          target = path.join(targetDir, `${path.basename(base, ".jsonl")}-${stamp}.jsonl`);
        }
        await fsp.rename(file, target);
        const dossier = file.replace(/\.jsonl$/, "");
        if (fs.existsSync(dossier) && fs.statSync(dossier).isDirectory()) {
          const targetDossier = target.replace(/\.jsonl$/, "");
          if (!fs.existsSync(targetDossier)) await fsp.rename(dossier, targetDossier);
        }
        // Rydd opp meta/trash-mappe hvis tom.
        try {
          const remaining = fs.readdirSync(dir);
          if (remaining.length === 0) await fsp.rmdir(dir);
          else {
            // fjern meta.json hvis den finnes
            const metaPath = path.join(dir, "meta.json");
            if (fs.existsSync(metaPath)) await fsp.unlink(metaPath);
          }
        } catch {}
        if (metaObj?.originalFile) {
          // behold meta for gjenopprettet fil hvis ønskelig (ikke nødvendig)
        }
        sessionCache.delete(file);
        return json(res, 200, { ok: true, file: target });
      }
      case "GET /api/state": {
        const cwd = existingDir(url.searchParams.get("cwd") || "");
        if (!cwd) {
          // A missing folder is not an error the app should crash on; it must
          // keep the last valid folder and show no invented project.
          return json(res, 200, { state: null, sessionFile: "", cwdMissing: true });
        }
        const file = url.searchParams.get("file");
        const runtime = file ? runtimeForSession(cwd, file) : await getRuntime(cwd);
        if (!runtime) return json(res, 200, { state: null, sessionFile: "" });
        const pending = runtime.pendingUi.values().next();
        // While OMP waits for an approval/question the RPC loop is blocked, so
        // get_state would time out. Answer with the cached state and the pending
        // request instead of failing the whole call.
        let state = runtime.state;
        if (pending.done) {
          state = await runtime.refreshState();
        }
        return json(res, 200, {
          // `working` comes from the bridge's own turn, not from a cached OMP
          // snapshot: a stale isStreaming flag used to keep both clients showing
          // a spinner long after the answer had arrived.
          state: publicState(state, !!runtime.turn),
          turn: turnInfo(runtime),
          chatProfile: runtime.chatProfile,
          sessionFile: runtime.sessionFile,
          request: pending.done ? null : pending.value,
        });
      }

      case "GET /api/models": {
        const cwd = url.searchParams.get("cwd");
        if (!cwd) return json(res, 400, { error: "Mangler cwd" });
        const runtime = await getRuntime(cwd);
        // A pending approval blocks every RPC, including get_available_models;
        // answer from the cache instead of making the app wait a minute.
        if (!runtime.models.length && runtime.pendingUi.size === 0) {
          const result = await runtime.rpc("get_available_models");
          runtime.models = result?.models || [];
        }
        const listed = publicModels(runtime.models);
        // A local model can be listed by OMP while the server actually serves a
        // different one (two ids, one server). Say which is live so the apps can
        // mark the other as «lastes ved bruk» instead of failing on send.
        await Promise.all(listed.map(async (entry) => {
          if (!entry.local) return;
          const source = runtime.models.find(item => item.provider === entry.provider && item.id === entry.id) || {};
          const info = await localModels.servedInfo({ provider: entry.provider, id: entry.id, baseUrl: source.baseUrl || source.origin });
          if (!info.known) return;
          entry.served = info.served;
          entry.servedBy = info.servedId;
          entry.serverLabel = info.label;
          if (!info.served) entry.fallbackId = info.servedId;
        }));
        return json(res, 200, { models: listed });
      }

      case "POST /api/model": {
        const body = await readBody(req);
        if (!body.cwd || !body.provider || !body.modelId) return json(res, 400, { error: "Mangler cwd/provider/modelId" });
        const cwd = existingDir(body.cwd);
        if (!cwd) return json(res, 400, { error: "Arbeidsmappen finnes ikke." });
        const target = body.file ? loadSession(path.resolve(body.file)) ||
          (runtimeForSession(cwd, body.file) && { file: path.resolve(body.file), cwd }) : null;
        if (body.file && (!target || !samePath(existingDir(target.cwd), cwd))) {
          return json(res, 409, { error: "Fant ikke samtalen i denne mappen." });
        }
        if (body.stageOnly === true) {
          const runtime = await getRuntime(cwd);
          const models = runtime.models.length ? runtime.models : (await runtime.rpc("get_available_models"))?.models || [];
          const candidate = models.find(item => item.provider === body.provider && item.id === body.modelId);
          if (!candidate) return json(res, 404, { error: "Modellen finnes ikke i OMP." });
          return json(res, 200, { model: publicModel(candidate), memorySwitched: false });
        }
        const runtime = await getRuntime(cwd, { sessionFile: body.file });
        if (runtime.turn && await clearStaleTurn(runtime)) { /* stale turn cleared */ }
        if (runtime.turn || runtime.pendingUi.size || runtime.modelPreparation || runtime.modelSelectionPending) {
          return json(res, 409, { error: runtime.turn
            ? turnBusyMessage(runtime)
            : "Vent til det aktive svaret eller modellbyttet er ferdig.",
            code: "TURN_ACTIVE", turn: turnInfo(runtime) });
        }
        runtime.modelSelectionPending = true;
        const cancelSelection = () => {
          if (runtime.modelPreparation) runtime.modelPreparation.cancelled = true;
        };
        res.once("close", cancelSelection);
        let previous;
        try {
          if (!runtime.models.length) runtime.models = (await runtime.rpc("get_available_models"))?.models || [];
          let candidate = runtime.models.find(item => item.provider === body.provider && item.id === body.modelId);
          if (!candidate) return json(res, 404, { error: "Modellen finnes ikke i OMP." });
          let notice = "";
          const served = await localModels.servedInfo(candidate);
          if (served.known && !served.served) {
            const fallback = runtime.models.find(item => item.provider === candidate.provider
              && localModels.sameModelId(item.id, served.servedId));
            if (fallback) {
              notice = served.label + " kjører " + served.servedId + ", ikke " + candidate.id + ".";
              log("info", "Modellbytte: " + notice);
              candidate = fallback;
              body.modelId = fallback.id;
            }
          }
          if (target && !samePath(runtime.sessionFile, target.file)) {
            await runtime.rpc("switch_session", { sessionPath: target.file }, 60000);
            await runtime.refreshState();
            if (!samePath(runtime.sessionFile, target.file)) return json(res, 409, { error: "OMP beholdt ikke samtalen." });
          }
          previous = runtime.state?.model;
          const model = await runtime.rpc("set_model", { provider: body.provider, modelId: body.modelId }, 60000);
          await runtime.refreshState();
          // Forbered den modellen vi faktisk valgte. runtime.state kan henge etter
          // ett oeyeblikk, og da lastet vi den forrige modellen (gpt-oss) mens
          // svaret sa at byttet var gjort.
          const active = candidate
            || (runtime.state?.model && runtime.state.model.id === body.modelId ? runtime.state.model : null)
            || model;
          const prepared = await prepareChatModel(runtime, active, { selection: true });
          const answer = { model: publicModel(active),
            memorySwitched: prepared?.memorySwitched !== false };
          if (notice) answer.notice = notice;
          return json(res, 200, answer);
        } catch (error) {
          if (previous) {
            await runtime.rpc("set_model", { provider: previous.provider, modelId: previous.id }, 60000).catch(() => {});
            await runtime.refreshState().catch(() => {});
          }
          throw error;
        } finally {
          res.off("close", cancelSelection);
          runtime.modelSelectionPending = false;
        }
      }

      case "GET /api/omp/install": {
        let release = null;
        if (url.searchParams.get("check") === "1") {
          try { release = await fetchOmpRelease(); } catch (error) { release = { error: String(error?.message || error) }; }
        }
        return json(res, 200, {
          ok: true,
          omp: ompStatus(),
          installDir: ompInstallDir(),
          target: ompBuildTarget(),
          running: ompInstallJob?.state === "running",
          job: ompInstallJob,
          release,
          hint: OMP_INSTALL_HINT,
        });
      }

      case "POST /api/omp/install": {
        const body = await readBody(req).catch(() => ({}));
        if (ompInstallJob?.state === "running") {
          return json(res, 200, { ok: true, running: true, job: ompInstallJob });
        }
        const version = String(body?.version || "").trim();
        if (version && !/^v?\d+\.\d+(\.\d+)?$/.test(version)) {
          return json(res, 400, { ok: false, error: "Ugyldig versjon. Bruk for eksempel v19.4.0 eller la feltet stå tomt." });
        }
        const job = startOmpInstall({ version, force: body?.force === true });
        return json(res, 200, { ok: true, job, installDir: job.installDir, target: ompBuildTarget() });
      }

      case "GET /api/omp/keys": {
        // Presence and origin only: the apps must never receive a provider key.
        const fromOmp = ompAuthKeys();
        const names = new Set([...fromOmp.keys(), ...Object.keys(CONFIG.providers || {})]);
        const providers = [...names].sort().map((provider) => ({
          provider,
          source: providerKeySource(provider),
          hasKey: providerHasKey(provider),
        }));
        return json(res, 200, { ok: true, providers, ompDatabase: OMP_AUTH_DB });
      }

      case "GET /api/omp/providers": {
        try {
          return json(res, 200, { ok: true, providers: listOmpProviders(), files: { models: MODELS_YML, config: CONFIG_YML } });
        } catch (error) {
          return json(res, 500, { ok: false, error: String(error?.message || error) });
        }
      }

      case "POST /api/omp/providers": {
        try {
          const body = await readBody(req);
          const provider = body.provider && typeof body.provider === "object" ? body.provider : body;
          const saved = upsertOmpProvider(provider || {});
          return json(res, 200, { ok: true, provider: saved, providers: listOmpProviders() });
        } catch (error) {
          return json(res, 400, { ok: false, error: String(error?.message || error) });
        }
      }

      case "DELETE /api/omp/providers": {
        try {
          let id = url.searchParams.get("id") || "";
          if (!id) {
            try { const b = await readBody(req); id = b.id || ""; } catch { id = ""; }
          }
          const removed = deleteOmpProvider(id);
          return json(res, 200, { ok: removed, providers: listOmpProviders() });
        } catch (error) {
          return json(res, 400, { ok: false, error: String(error?.message || error) });
        }
      }
      case "GET /api/omp/credentials": {
        try {
          const data = await exportOmpCredentials();
          return json(res, 200, { ok: true, credentials: data.credentials.map(publicCredential) });
        } catch (error) {
          return json(res, 500, { ok: false, error: String(error?.message || error) });
        }
      }
      case "POST /api/omp/credentials": {
        try {
          const body = await readBody(req);
          const provider = normalizeProviderId(body.provider || body.id || "");
          const apiKey = String(body.apiKey || body.key || "").trim();
          if (!provider || !apiKey) return json(res, 400, { ok: false, error: "Mangler provider eller nøkkel." });
          const data = await exportOmpCredentials();
          const existing = data.credentials.find(item => String(item.provider || "") === provider);
          const credential = existing && typeof existing.credential === "object"
            ? { ...existing.credential }
            : { type: "api_key", source: "login" };
          credential.key = apiKey;
          data.credentials = data.credentials.filter(item => String(item.provider || "") !== provider);
          data.credentials.push({ provider, credential });
          await importOmpCredentials(data);
          const after = await exportOmpCredentials();
          const found = after.credentials.find(item => String(item.provider || "") === provider);
          return json(res, 200, { ok: true, credential: found ? publicCredential(found) : null });
        } catch (error) {
          return json(res, 400, { ok: false, error: String(error?.message || error) });
        }
      }
      case "DELETE /api/omp/credentials": {
        try {
          let id = url.searchParams.get("id") || "";
          if (!id) {
            try { const b = await readBody(req); id = b.id || b.provider || ""; } catch { id = ""; }
          }
          const provider = normalizeProviderId(id);
          if (!provider) return json(res, 400, { ok: false, error: "Mangler provider." });
          const dbFile = path.join(HOME, ".omp", "agent", "agent.db");
          const { DatabaseSync } = await import("node:sqlite");
          const db = new DatabaseSync(dbFile);
          try {
            db.prepare("DELETE FROM auth_credentials WHERE provider = ?").run(provider);
          } finally {
            db.close();
          }
          return json(res, 200, { ok: true });
        } catch (error) {
          return json(res, 400, { ok: false, error: String(error?.message || error) });
        }
      }      case "GET /api/local/models": {
        try {
          const managed = await localModels.managedStatus();
          const discovered = await localModels.discoverLocal().catch(() => []);
          const seen = new Set(managed.map((m) => m.modelId || m.id));
          const extra = (discovered || [])
            .filter((d) => d && d.id && !seen.has(d.id))
            .map((d) => {
              let port = null;
              try { port = d.origin ? Number(new URL(d.origin).port) || null : null; } catch {}
              return {
                id: String(d.id),
                name: String(d.label || d.id),
                provider: String(d.provider || d.engine || "local"),
                modelId: String(d.id),
                port,
                running: true,
                resident: false,
                discovered: true,
                origin: d.origin || "",
              };
            });
          return json(res, 200, { ok: true, models: [...managed, ...extra] });
        } catch (error) {
          return json(res, 500, { ok: false, error: String(error?.message || error) });
        }
      }
      case "GET /api/providers": {
        const configured = CONFIG.providers || {};
        return json(res, 200, {
          ok: true,
          providers: providerCatalog.map(entry => {
            const saved = configured[entry.id] || {};
            return {
              ...entry,
              baseUrl: saved.baseUrl || entry.baseUrl,
              model: saved.model || "",
              configured: !!(saved.apiKey && saved.apiKey.length),
            };
          }),
        });
      }
      case "POST /api/providers/save": {
        const body = await readBody(req);
        const id = String(body.id || "");
        const entry = providerCatalog.find(p => p.id === id);
        if (!entry) return json(res, 404, { error: "Ukjent leverandør" });
        CONFIG.providers = CONFIG.providers || {};
        const current = CONFIG.providers[id] || {};
        const apiKey = typeof body.apiKey === "string" && body.apiKey.length ? body.apiKey : (current.apiKey || "");
        CONFIG.providers[id] = {
          apiKey,
          baseUrl: String(body.baseUrl || current.baseUrl || entry.baseUrl || ""),
          model: String(body.model || current.model || ""),
          updatedAt: Date.now(),
        };
        writeConfig();
        log("info", `Leverandør ${id} oppdatert`);
        return json(res, 200, { ok: true });
      }
      case "POST /api/providers/models":
      case "POST /api/providers/test": {
        const body = await readBody(req);
        const id = String(body.id || "");
        const entry = providerCatalog.find(p => p.id === id);
        const saved = (CONFIG.providers || {})[id] || {};
        const baseUrl = String(saved.baseUrl || entry?.baseUrl || "").replace(/\/$/, "");
        if (!baseUrl) return json(res, 400, { ok: false, error: "Mangler base-URL", models: [] });
        const headers = { "Content-Type": "application/json" };
        if (saved.apiKey) {
          if (entry?.auth === "x-api-key") {
            headers["x-api-key"] = saved.apiKey;
            headers["anthropic-version"] = "2023-06-01";
          } else {
            headers["Authorization"] = "Bearer " + saved.apiKey;
          }
        }
        try {
          const resp = await fetch(baseUrl + "/models", { headers, signal: AbortSignal.timeout(12000) });
          if (!resp.ok) return json(res, 200, { ok: false, error: `HTTP ${resp.status}`, models: [] });
          const data = await resp.json().catch(() => ({}));
          const list = Array.isArray(data?.data) ? data.data : Array.isArray(data?.models) ? data.models : [];
          const models = list.map(m => String(m.id || m.name || "")).filter(Boolean).sort();
          return json(res, 200, { ok: true, models });
        } catch (error) {
          return json(res, 200, { ok: false, error: String(error?.message || error), models: [] });
        }
      }      case "GET /api/local/gpu": {
        const lease = localModels.gpuLeaseInfo?.() || null;
        const stale = lease ? Date.now() - Number(lease.heartbeatAt || 0) > 30000 : false;
        return json(res, 200, { ok: true, lease, stale, resident: localModels.readResident() || null });
      }
      case "POST /api/local/gpu/release": {
        try {
          const result = await localModels.forceReleaseGpu();
          return json(res, 200, { ok: true, ...result });
        } catch (error) {
          return json(res, 500, { ok: false, error: String(error?.message || error) });
        }
      }      case "POST /api/assistant": {
        const body = await readBody(req);
        const query = String(body.query || "").trim();
        if (!query) return json(res, 400, { error: "Skriv hva du trenger." });
        const q = query.toLowerCase();
        const wantsVision = /vision|bilde|image|multimodal/.test(q);
        const wantsCoding = /kod|programmer|code|coding|utvikl/.test(q);
        const wantsChat = /chat|samtale|prat/.test(q);
        const wantsSmall = /liten|rask|lett|small|fast/.test(q);
        let vramMb = 0;
        try {
          const gpu = machineResources?.gpu?.() || machineResources?.readGpu?.() || null;
          vramMb = Number(gpu?.vramTotalMb || gpu?.totalMb || 0);
        } catch {}
        const searchTerm = wantsCoding ? "coder" : wantsVision ? "vision" : wantsChat ? "chat" : query;
        const results = [];
        const pushUnique = (name, source, installable, tags) => {
          if (!name || results.some(r => r.name === name)) return;
          results.push({ name, source, installable, tags: tags || [] });
        };
        try {
          const resp = await fetch("https://ollama.com/search?q=" + encodeURIComponent(searchTerm), { signal: AbortSignal.timeout(8000) });
          if (resp.ok) {
            const html = await resp.text();
            for (const m of html.matchAll(/href="\/library\/([a-z0-9._-]+)"/gi)) pushUnique(m[1], "ollama", true, []);
          }
        } catch {}
        try {
          const resp = await fetch("https://huggingface.co/api/models?search=" + encodeURIComponent(searchTerm) +
            "&limit=10&sort=downloads&direction=-1", { signal: AbortSignal.timeout(8000) });
          if (resp.ok) {
            const data = await resp.json();
            for (const m of Array.isArray(data) ? data : []) pushUnique(m.id, "huggingface", false, Array.isArray(m.tags) ? m.tags : []);
          }
        } catch {}
        const scored = results.map(r => {
          let score = 0;
          const text = (r.name + " " + r.tags.join(" ")).toLowerCase();
          if (wantsCoding && /code|coder|coding/.test(text)) score += 3;
          if (wantsChat && /chat|instruct/.test(text)) score += 2;
          if (wantsVision && /vision|vl|image/.test(text)) score += 3;
          if (wantsSmall && /(1b|1\.5b|3b|mini|small)/.test(text)) score += 2;
          return { ...r, score };
        }).sort((a, b2) => b2.score - a.score).slice(0, 3);
        const kind = wantsVision ? "vision" : wantsCoding ? "koding" : wantsChat ? "chat" : "generelt bruk";
        const reply = scored.length
          ? `Til ${kind} fant jeg ${scored.length} kandidat${scored.length === 1 ? "" : "er"}` +
            (vramMb ? ` (GPU: ${Math.round(vramMb / 1024)} GB VRAM).` : ".") +
            " Ollama-treff kan lastes ned med ett klikk; Hugging Face-treff trenger serveroppsett."
          : "Fant ingen treff. Prøv et mer konkret navn, f.eks. «qwen coder» eller «llama 3 8b».";
        return json(res, 200, { ok: true, reply, suggestions: scored, vramMb });
      }      case "POST /api/models/gguf/install": {
        const body = await readBody(req);
        const repo = String(body.repo || "").trim();
        if (!repo || !/^[\w.-]+\/[\w.-]+$/.test(repo)) return json(res, 400, { error: "Forventet «eier/repo» fra Hugging Face." });
        const findServer = () => {
          const dir = path.join(os.homedir(), ".omp", "llama");
          const hits = [];
          const walk = (folder) => {
            if (!fs.existsSync(folder)) return;
            for (const entry of fs.readdirSync(folder, { withFileTypes: true })) {
              const full = path.join(folder, entry.name);
              if (entry.isDirectory()) walk(full);
              else if (/llama-server\.exe$/i.test(entry.name)) hits.push(full);
            }
          };
          walk(dir);
          return hits[0] || "";
        };
        const exe = process.env.LLAMA_SERVER || findServer();
        if (!exe) return json(res, 409, { error: "llama-server.exe er ikke installert. Kjør «Installer llama.cpp» først." });
        const id = crypto.randomBytes(5).toString("hex");
        const job = { id, name: repo, state: "running", percent: 0, error: "", started: Date.now() };
        modelJobs.set(id, job);
        (async () => {
          try {
            const info = await (await fetch("https://huggingface.co/api/models/" + repo, { signal: AbortSignal.timeout(20000) })).json();
            const files = (info.siblings || []).map(s => s.rfilename).filter(f => /\.gguf$/i.test(f));
            if (!files.length) throw new Error("Fant ingen .gguf-filer i repoet.");
            const pick = String(body.file || "") || files.find(f => /q4_k_m/i.test(f)) || files.sort((a, b) => a.length - b.length)[0];
            if (!files.includes(pick)) throw new Error("Fant ikke filen " + pick);
            const dir = path.join(os.homedir(), ".omp", "models");
            fs.mkdirSync(dir, { recursive: true });
            const target = path.join(dir, (repo + "-" + pick).replace(/[^\w.-]+/g, "_"));
            const resp = await fetch("https://huggingface.co/" + repo + "/resolve/main/" + encodeURIComponent(pick), { signal: AbortSignal.timeout(1800000) });
            if (!resp.ok) throw new Error("Nedlasting feilet: HTTP " + resp.status);
            const total = Number(resp.headers.get("content-length") || 0);
            const out = fs.createWriteStream(target);
            let received = 0;
            for await (const chunk of resp.body) {
              out.write(chunk);
              received += chunk.length;
              if (total) job.percent = Math.min(90, Math.round(received / total * 90));
            }
            await new Promise(resolve => out.end(resolve));
            const port = 8090 + Math.floor(Math.random() * 40);
            const label = repo.split("/")[1] || repo;
            const modelId = label.toLowerCase().replace(/[^a-z0-9.-]+/g, "-");
            const entry = {
              id: "gguf-" + modelId,
              label,
              engine: "llama.cpp",
              provider: "llama.cpp",
              providerAliases: ["llama.cpp", "strata"],
              modelId,
              port,
              command: exe,
              args: ["-m", target, "-c", "8192", "--host", "127.0.0.1", "--port", String(port)],
              cwd: path.dirname(exe),
              healthUrl: "http://127.0.0.1:" + port + "/v1/models",
            };
            const file = process.env.OMP_DESKTOP_MANAGED_SERVERS || path.join(os.homedir(), ".omp", "agent", "managed-servers.json");
            const raw = fs.existsSync(file) ? JSON.parse(fs.readFileSync(file, "utf8").replace(/^\uFEFF/, "")) : { servers: [] };
            raw.servers = (Array.isArray(raw.servers) ? raw.servers : []).filter(s => s.id !== entry.id);
            raw.servers.push(entry);
            fs.mkdirSync(path.dirname(file), { recursive: true });
            fs.writeFileSync(file, JSON.stringify(raw, null, 2), "utf8");
            job.state = "done";
            job.percent = 100;
            job.server = entry;
            try { await localModels.startManagedServer(entry); } catch (error) { job.error = String(error?.message || error); }
          } catch (error) {
            job.state = "failed";
            job.error = String(error?.message || error);
          }
        })();
        return json(res, 200, { ok: true, id });
      }      case "POST /api/llama/install": {
        const id = crypto.randomBytes(5).toString("hex");
        const job = { id, name: "llama.cpp", state: "running", percent: 0, error: "", started: Date.now() };
        modelJobs.set(id, job);
        (async () => {
          try {
            const listResp = await fetch("https://api.github.com/repos/ggml-org/llama.cpp/releases?per_page=10", {
              headers: { "User-Agent": "omp-bridge" }, signal: AbortSignal.timeout(20000)
            });
            const releases = await listResp.json();
            let asset = null;
            for (const release of Array.isArray(releases) ? releases : []) {
              const win = (release.assets || []).find(a => /bin-win-cpu-x64\.zip$/i.test(a.name || ""))
                || (release.assets || []).find(a => /bin-win-vulkan-x64\.zip$/i.test(a.name || ""))
                || (release.assets || []).find(a => /bin-win.*x64\.zip$/i.test(a.name || ""));
              if (win) { asset = win; break; }
            }
            if (!asset) throw new Error("Fant ingen Windows-x64-binær i llama.cpp-releases.");
            const dir = path.join(os.homedir(), ".omp", "llama");
            fs.mkdirSync(dir, { recursive: true });
            const zipPath = path.join(dir, "llama.zip");
            const resp = await fetch(asset.browser_download_url, { signal: AbortSignal.timeout(600000) });
            if (!resp.ok) throw new Error("Nedlasting feilet: HTTP " + resp.status);
            const total = Number(resp.headers.get("content-length") || 0);
            const file = fs.createWriteStream(zipPath);
            let received = 0;
            for await (const chunk of resp.body) {
              file.write(chunk);
              received += chunk.length;
              if (total) job.percent = Math.min(95, Math.round(received / total * 100));
            }
            await new Promise(resolve => file.end(resolve));
            await new Promise((resolve, reject) => {
              const child = spawn("powershell", ["-NoProfile", "-Command",
                `Expand-Archive -LiteralPath '${zipPath}' -DestinationPath '${dir}' -Force`], { windowsHide: true });
              child.on("close", code => code === 0 ? resolve() : reject(new Error("Uttrekking feilet")));
              child.on("error", reject);
            });
            try { fs.rmSync(zipPath, { force: true }); } catch {}
            const found = [];
            const walk = (folder) => {
              for (const entry of fs.readdirSync(folder, { withFileTypes: true })) {
                const full = path.join(folder, entry.name);
                if (entry.isDirectory()) walk(full);
                else if (/llama-server\.exe$/i.test(entry.name)) found.push(full);
              }
            };
            walk(dir);
            if (!found.length) throw new Error("llama-server.exe ble ikke funnet etter uttrekking.");
            job.state = "done";
            job.percent = 100;
            job.path = found[0];
          } catch (error) {
            job.state = "failed";
            job.error = String(error?.message || error);
          }
        })();
        return json(res, 200, { ok: true, id });
      }      case "POST /api/assistant/chat": {
        const body = await readBody(req);
        const history = Array.isArray(body.messages) ? body.messages : [];
        const resident = localModels.readResident();
        let base = "", model = "";
        if (resident) {
          const managed = localModels.managedForModel?.(resident);
          base = String(resident.baseUrl || (managed && managed.baseUrl) || "").replace(/\/$/, "");
          model = String(resident.id || resident.modelId || "");
          if (base && !base.endsWith("/v1")) base += "/v1";
        }
        const system = {
          role: "system",
          content: "Du er OMP-modellrådgiveren. Du hjelper brukeren å velge og installere lokale modeller på denne PC-en. " +
            "Svar kort og konkret på norsk. Anbefal modeller som passer i VRAM, og forklar om Ollama eller llama.cpp er enklest. " +
            "Ikke finn på modellnavn; bruk de du kjenner fra Ollama-biblioteket eller Hugging Face."
        };
        if (base && model) {
          try {
            const resp = await fetch(base + "/chat/completions", {
              method: "POST",
              headers: { "Content-Type": "application/json" },
              body: JSON.stringify({ model, messages: [system, ...history].slice(-10), max_tokens: 500, stream: false }),
              signal: AbortSignal.timeout(120000)
            });
            if (resp.ok) {
              const data = await resp.json();
              const reply = data?.choices?.[0]?.message?.content || "";
              if (reply.trim()) return json(res, 200, { ok: true, reply: reply.trim(), engine: model });
            }
          } catch {}
        }
        const last = String(history.filter(m => m.role === "user").slice(-1)[0]?.content || "");
        const fallback = last
          ? `Jeg kan ikke nå en lokal modell akkurat nå, men søk etter «${last}» i modellvinduet — Ollama-treff kan lastes ned med ett klikk.`
          : "Last en modell først (Ollama eller llama.cpp), så kan jeg svare mer utfyllende.";
        return json(res, 200, { ok: true, reply: fallback, engine: "" });
      }      case "GET /api/models/search": {
        const q = new URL(req.url, "http://localhost").searchParams.get("q") || "";
        const query = q.trim();
        if (!query) return json(res, 200, { ok: true, results: [] });
        const results = [];
        try {
          const resp = await fetch("https://huggingface.co/api/models?search=" + encodeURIComponent(query) +
            "&limit=12&sort=downloads&direction=-1", { signal: AbortSignal.timeout(8000) });
          if (resp.ok) {
            const data = await resp.json();
            for (const m of Array.isArray(data) ? data : []) {
              const tags = Array.isArray(m.tags) ? m.tags : [];
              results.push({
                name: m.id,
                source: "huggingface",
                downloads: Number(m.downloads || 0),
                gguf: tags.includes("gguf"),
                installable: false,
              });
            }
          }
        } catch {}
        try {
          const resp = await fetch("https://ollama.com/search?q=" + encodeURIComponent(query), { signal: AbortSignal.timeout(8000) });
          if (resp.ok) {
            const html = await resp.text();
            const names = [];
              if (!names.includes(match[1])) names.push(match[1]);
            for (const name of names.slice(0, 12)) {
              results.push({ name, source: "ollama", downloads: 0, gguf: true, installable: true });
            }
          }
        } catch {}
        results.sort((a, b2) => Number(b2.installable) - Number(a.installable));
        return json(res, 200, { ok: true, results: results.slice(0, 20) });
      }      case "GET /api/models/installed": {
        const models = [];
        try {
          const resp = await fetch(CONFIG.ollamaUrl + "/api/tags", { signal: AbortSignal.timeout(4000) });
          if (resp.ok) {
            const data = await resp.json();
            for (const m of data.models || []) {
              models.push({ name: m.name, size: Number(m.size || 0), engine: "ollama", modified: m.modified_at || "" });
            }
          }
        } catch {}
        try {
          const servers = await localModels.listServers();
          for (const server of servers) {
            models.push({
              name: server.name || server.id || server.provider,
              size: 0,
              engine: server.provider || "llama.cpp",
              modified: "",
              server: server.id || "",
            });
          }
        } catch {}
        return json(res, 200, { ok: true, models });
      }
      case "POST /api/models/pull": {
        const body = await readBody(req);
        const name = String(body.name || "").trim();
        if (!name) return json(res, 400, { error: "Mangler modellnavn" });
        const id = crypto.randomBytes(5).toString("hex");
        const job = { id, name, state: "running", percent: 0, error: "", started: Date.now() };
        modelJobs.set(id, job);
        try {
          const child = spawn("ollama", ["pull", name], { windowsHide: true });
          child.stdout.on("data", chunk => {
            const text = String(chunk);
            const matches = text.match(/(\d{1,3})%/g);
            if (matches && matches.length) job.percent = Number(matches[matches.length - 1].replace("%", ""));
            if (/success/i.test(text)) job.percent = 100;
          });
          child.stderr.on("data", chunk => { job.error = String(chunk).slice(0, 400); });
          child.on("close", code => {
            job.state = code === 0 ? "done" : "failed";
            if (code === 0) job.percent = 100;
            if (!job.error && code !== 0) job.error = `ollama pull avsluttet med kode ${code}`;
          });
          child.on("error", error => { job.state = "failed"; job.error = String(error?.message || error); });
        } catch (error) {
          job.state = "failed";
          job.error = String(error?.message || error);
        }
        return json(res, 200, { ok: true, id });
      }
      case "GET /api/models/job": {
        const q = new URL(req.url, "http://localhost").searchParams;
        const job = modelJobs.get(String(q.get("id") || ""));
        return json(res, 200, { ok: !!job, job: job || null });
      }
      case "POST /api/models/delete": {
        const body = await readBody(req);
        const name = String(body.name || "").trim();
        if (!name) return json(res, 400, { error: "Mangler modellnavn" });
        const code = await new Promise(resolve => {
          const child = spawn("ollama", ["rm", name], { windowsHide: true });
          child.on("close", value => resolve(value));
          child.on("error", () => resolve(-1));
        });
        if (code === 0) return json(res, 200, { ok: true, removed: "ollama" });
        if (code === 0) return json(res, 200, { ok: true, removed: "ollama" });
        // Not an Ollama model: remove a managed llama.cpp server registration (and stop it) if it matches.
        try {
          const file = process.env.OMP_DESKTOP_MANAGED_SERVERS || path.join(os.homedir(), ".omp", "agent", "managed-servers.json");
          const raw = JSON.parse(fs.readFileSync(file, "utf8").replace(/^\uFEFF/, ""));
          const servers = Array.isArray(raw.servers) ? raw.servers : [];
          const matches = servers.filter(s => [s.id, s.name, s.modelId, s.label].filter(Boolean).includes(name));
          if (matches.length) {
            for (const server of matches) { try { await localModels.stopManagedServer(server); } catch {} }
            raw.servers = servers.filter(s => !matches.includes(s));
            fs.writeFileSync(file, JSON.stringify(raw, null, 2), "utf8");
            return json(res, 200, { ok: true, removed: "server", count: matches.length });
          }
        } catch (error) {
          return json(res, 200, { ok: false, error: String(error?.message || error) });
        }
        return json(res, 200, { ok: false, error: "Fant ikke modellen (verken Ollama eller registrert server)." });
      }      case "GET /api/logs": {
        try {
          const url = new URL(req.url, "http://127.0.0.1");
          const lines = Number(url.searchParams.get("lines") || 200);
          const level = String(url.searchParams.get("level") || "");
          const want = String(url.searchParams.get("source") || "bridge").toLowerCase();
          const sources = {
            bridge: path.join(HERE, "bridge.log"),
            stderr: path.join(HERE, "bridge.stderr.log"),
            stdout: path.join(HERE, "bridge.stdout.log"),
          };
          if (want === "all") {
            return json(res, 200, {
              ok: true,
              files: Object.fromEntries(Object.entries(sources).map(([key, file]) => [key, readLogTail(file, { lines, level })])),
            });
          }
          const file = sources[want];
          if (!file) return json(res, 400, { ok: false, error: "Ukjent loggkilde. Bruk bridge, stderr, stdout eller all." });
          const result = readLogTail(file, { lines, level });
          return json(res, 200, { ok: true, source: want, ...result });
        } catch (error) {
          return json(res, 500, { ok: false, error: String(error?.message || error) });
        }
      }
      case "POST /api/local/servers/restart": {
        try {
          const body = await readBody(req);
          const servers = localModels.loadManagedServers();
          const server = servers.find((item) => (item.id || (item.provider ? item.provider + "/" + item.modelId : String(item.port))) === String(body.id || ""));
          if (!server) return json(res, 404, { ok: false, error: "Fant ikke serveren." });
          if (server.service) return json(res, 400, { ok: false, error: "Dette er en tjeneste som kjÃ¸rer selv." });
          await localModels.stopManagedServer(server).catch(() => {});
          await new Promise((resolve) => setTimeout(resolve, 600));
          await localModels.startManagedServer(server, () => {});
          return json(res, 200, { ok: true, server: await localModels.serverStatus(server) });
        } catch (error) {
          return json(res, 409, { ok: false, error: String(error?.message || error) });
        }
      }
      case "POST /api/bridge/restart": {
        try {
          const body = await readBody(req);
          // Restarting ourselves has to happen in another process: spawn the
          // launcher detached, answer the caller first, then exit. Clients poll
          // /api/health until it is back.
          const appDir = path.resolve(HERE, "..");
          const script = path.join(appDir, "Bridge.ps1");
          if (!fs.existsSync(script)) {
            return json(res, 409, { ok: false, error: "Omstart krever en installert bridge (Bridge.ps1 mangler)." });
          }
          const restartCommand = ["-NoProfile", "-ExecutionPolicy", "Bypass", "-File", script, "-Action", "Restart", "-InstallDir", appDir];
          const { spawn } = await import("node:child_process");
          // powershell.exe is not always on PATH (tests, services, restricted envs).
          const powershell = process.env.SystemRoot
            ? path.join(process.env.SystemRoot, "System32", "WindowsPowerShell", "v1.0", "powershell.exe")
            : "powershell.exe";
          const launcher = fs.existsSync(powershell) ? powershell : "powershell.exe";
          log("info", "Restart bedt om av appen" + (body?.reason ? " (" + String(body.reason).slice(0, 60) + ")" : ""));
          const child = spawn(launcher, restartCommand, { cwd: appDir, detached: true, stdio: "ignore", windowsHide: true });
          child.on("error", (error) => log("warn", "Kunne ikke starte omstart: " + error.message));
          child.unref();
          json(res, 200, { ok: true, restarting: true, message: "Bridgen starter pÃ¥ nytt." });
          setTimeout(() => { try { process.exit(0); } catch {} }, 800);
          return true;
        } catch (error) {
          return json(res, 500, { ok: false, error: String(error?.message || error) });
        }
      }
      case "POST /api/firewall/allow": {
        if (!["127.0.0.1", "::1", "::ffff:127.0.0.1"].includes(req.socket.remoteAddress)) {
          return json(res, 403, { error: "Brannmurregelen må legges til fra PC-en selv." });
        }
        const body = await readBody(req);
        if (body.confirm !== true) return json(res, 400, { error: "Krever bekreftelse." });
        const result = await addFirewallRule();
        if (!result.ok) return json(res, 409, { error: "Windows avviste forespørselen: " + (result.error || "ukjent grunn") });
        firewallCache = { at: 0, state: null };
        log("info", "Brannmurregel for " + CONFIG.port + " lagt til.");
        return json(res, 200, { ok: true });
      }
      case "GET /api/doctor": {
        try {
          const checks = await doctorChecks();
          return json(res, 200, {
            ok: checks.every((check) => check.ok),
            uptimeSeconds: uptimeSeconds(),
            version: VERSION,
            checks,
            at: Date.now(),
          });
        } catch (error) {
          return json(res, 500, { ok: false, error: String(error?.message || error) });
        }
      }
      case "GET /api/network": {
        try {
          const candidates = pairingAddresses();
          const preferred = candidates[0]?.address || "127.0.0.1";
          const addresses = lanAddresses();
          return json(res, 200, {
            ok: true,
            hostname: os.hostname(),
            port: CONFIG.port,
            httpsPort: CONFIG.httpsPort || null,
            hosts: addresses,
            candidates,
            tailscale: addresses.some((address) => /^100\.(6[4-9]|[7-9]\d|1[0-1]\d|12[0-7])\./.test(String(address))),
            payload: "omp2://" + preferred + ":" + CONFIG.port + "?token=" + CONFIG.token,
            securePayload: securePairingPayload(preferred),
            tls: !!tlsMaterial,
            fingerprint: tlsMaterial ? tlsMaterial.fingerprint : null,
          });
        } catch (error) {
          return json(res, 500, { ok: false, error: String(error?.message || error) });
        }
      }
      case "GET /api/diagnostics/disk": {
        try {
          const localAppData = process.env.LOCALAPPDATA || process.cwd();
          const targets = [
            { id: "sessions", label: "Samtaler", dir: SESSIONS_ROOT },
            { id: "omp", label: "OMP-binær", dir: path.join(localAppData, "omp") },
            { id: "ollama", label: "Ollama-modeller", dir: path.join(os.homedir(), ".ollama", "models") },
            { id: "bridge", label: "Bridge-logger", dir: HERE },
            { id: "models", label: "Bridge-modeller", dir: path.join(HERE, "models") },
          ];
          const items = targets.map((target) => {
            const exists = fs.existsSync(target.dir);
            const size = exists && fs.statSync(target.dir).isDirectory() ? folderSize(target.dir) : { bytes: 0, files: 0, truncated: false };
            return { ...target, exists, ...size };
          });
          const free = diskFreeBytes(localAppData);
          return json(res, 200, { ok: true, freeBytes: free, items, at: Date.now() });
        } catch (error) {
          return json(res, 500, { ok: false, error: String(error?.message || error) });
        }
      }
      case "GET /api/update/check": {
        try {
          return json(res, 200, { ok: true, ...(await releaseInfo()), at: Date.now() });
        } catch (error) {
          return json(res, 200, { ok: false, offline: true, error: String(error?.message || error) });
        }
      }
      case "GET /api/diagnostics/bundle": {
        try {
          const servers = await localModels.listServers().catch(() => []);
          const payload = {
            generatedAt: new Date().toISOString(),
            bridge: {
              version: VERSION,
              uptimeSeconds: uptimeSeconds(),
              port: CONFIG.port,
              httpsPort: CONFIG.httpsPort || null,
              platform: process.platform,
              arch: process.arch,
              node: process.version,
            },
            hardware: await detectHardware().catch(() => null),
            doctor: await doctorChecks().catch(() => []),
            servers,
            resident: localModels.readResident() || null,
            config: configForDiagnostics(),
            logs: {
              bridge: readLogTail(path.join(HERE, "bridge.log"), { lines: 400 }),
              stderr: readLogTail(path.join(HERE, "bridge.stderr.log"), { lines: 200 }),
            },
          };
          const stamp = new Date().toISOString().replace(/[:.]/g, "-");
          const body = JSON.stringify(payload, null, 2);
          res.writeHead(200, {
            "content-type": "application/json; charset=utf-8",
            "content-disposition": "attachment; filename=\"omp-diagnostics-" + stamp + ".json\"",
          });
          res.end(body);
          return true;
        } catch (error) {
          return json(res, 500, { ok: false, error: String(error?.message || error) });
        }
      }
      case "POST /api/maintenance/stop-all": {
        const stopped = [];
        for (const runtime of runtimes.values()) {
          if (!runtime.turn && !runtime.modelPreparation) continue;
          try {
            if (runtime.modelPreparation) runtime.modelPreparation.cancelled = true;
            for (const id of [...(runtime.pendingUi || new Map()).keys()]) {
              try { runtime.write({ type: "extension_ui_response", id, cancelled: true }); } catch {}
            }
            runtime.pendingUi?.clear();
            noteAbort(runtime); await runtime.rpc("abort", {}, 15000).catch(() => {});
            settleTurn(runtime, "abort_all", { changes: "cancel", ok: false });
            runtime.broadcast({ type: "ui_cancel", cwd: runtime.cwd, targetId: "" });
            stopped.push(runtime.cwd);
          } catch (error) {
            log("warn", "stop-all feilet for " + runtime.cwd + ": " + error.message);
          }
        }
        await localModels.cancelActive().catch(() => {});
        log("info", "Stopp alle: " + stopped.length + " kjøring(er) avbrutt");
        return json(res, 200, { ok: true, stopped, at: Date.now() });
      }
      case "POST /api/maintenance/cleanup": {
        try {
          const diagnosis = await ompAgentDiagnosis();
          const removed = [];
          for (const agent of diagnosis.orphans) {
            try {
              process.kill(agent.pid, "SIGKILL");
              removed.push({ pid: agent.pid, cwd: agent.cwd });
            } catch {}
          }
          if (removed.length) log("info", "Ryddet " + removed.length + " foreldreløs(e) OMP-agent(er)");
          return json(res, 200, {
            ok: true,
            removed,
            kept: diagnosis.inUse.length,
            foreign: diagnosis.foreign.length,
            at: Date.now(),
          });
        } catch (error) {
          return json(res, 500, { ok: false, error: String(error?.message || error) });
        }
      }
      case "GET /api/local/servers": {
        try {
          return json(res, 200, { ok: true, servers: await localModels.listServers() });
        } catch (error) {
          return json(res, 500, { ok: false, error: String(error?.message || error) });
        }
      }
      case "POST /api/local/servers/start": {
        try {
          const body = await readBody(req);
          const servers = localModels.loadManagedServers();
          const server = servers.find((item) => (item.id || (item.provider ? item.provider + "/" + item.modelId : String(item.port))) === String(body.id || ""));
          if (!server) return json(res, 404, { ok: false, error: "Fant ikke serveren." });
          if (server.service) return json(res, 400, { ok: false, error: "Dette er en tjeneste som kjører selv." });
          await localModels.startManagedServer(server, () => {});
          return json(res, 200, { ok: true, server: await localModels.serverStatus(server) });
        } catch (error) {
          return json(res, 409, { ok: false, error: String(error?.message || error) });
        }
      }
      case "POST /api/local/servers/stop": {
        try {
          const body = await readBody(req);
          const servers = localModels.loadManagedServers();
          const server = servers.find((item) => (item.id || (item.provider ? item.provider + "/" + item.modelId : String(item.port))) === String(body.id || ""));
          if (!server) return json(res, 404, { ok: false, error: "Fant ikke serveren." });
          await localModels.stopManagedServer(server);
          return json(res, 200, { ok: true, server: await localModels.serverStatus(server) });
        } catch (error) {
          return json(res, 409, { ok: false, error: String(error?.message || error) });
        }
      }
      case "POST /api/local/models/unload": {
        try {
          const body = await readBody(req);
          const servers = localModels.loadManagedServers();
          const server = servers.find((item) => (item.id || (item.provider ? item.provider + "/" + item.modelId : String(item.port))) === String(body.id || ""));
          if (!server) return json(res, 404, { ok: false, error: "Fant ikke serveren." });
          await localModels.unloadManagedModel(server);
          return json(res, 200, { ok: true, server: await localModels.serverStatus(server) });
        } catch (error) {
          return json(res, 409, { ok: false, error: String(error?.message || error) });
        }
      }      case "POST /api/local/models/start":
      case "POST /api/local/models/switch": {
        try {
          const body = await readBody(req);
          const servers = localModels.loadManagedServers();
          const id = String(body.id || "");
          const server = servers.find((item) => (item.id || (item.provider ? item.provider + "/" + item.modelId : String(item.port))) === id);
          if (!server) return json(res, 404, { ok: false, error: "Fant ikke modellen." });
          await localModels.ensureManaged({ provider: server.provider, id: server.modelId, baseUrl: server.healthUrl }, () => {});
          return json(res, 200, { ok: true });
        } catch (error) {
          return json(res, 409, { ok: false, error: String(error?.message || error) });
        }
      }
      case "POST /api/local/models/stop": {
        try {
          const body = await readBody(req);
          const servers = localModels.loadManagedServers();
          const id = String(body.id || "");
          const server = servers.find((item) => (item.id || (item.provider ? item.provider + "/" + item.modelId : String(item.port))) === id);
          if (!server) return json(res, 404, { ok: false, error: "Fant ikke modellen." });
          await localModels.cancelActive({ provider: server.provider, id: server.modelId }).catch(() => {});
          await localModels.stopManagedServer(server);
          return json(res, 200, { ok: true });
        } catch (error) {
          return json(res, 409, { ok: false, error: String(error?.message || error) });
        }
      }      case "POST /api/prompt": {
        const started = Date.now();
        const body = await readBody(req);
        {
          const txt = String(body.text || "");
          const fil = String(body.file || "").split(/[\\/]/).pop() || "uten fil";
          log("info", `Melding inn: ${txt.trim().length} tegn fra appen (${fil})`);
        }
        const omp = ompStatus();
        if (!omp.available) {
          return json(res, 409, {
            error: OMP_INSTALL_HINT.text,
            code: "OMP_MISSING",
            hint: OMP_INSTALL_HINT,
            omp,
          });
        }
        const cwd = existingDir(body.cwd);
        if (!cwd) return json(res, 400, { error: "Arbeidsmappen finnes ikke. Velg en gyldig mappe." });
        if (typeof body.text !== "string" || !body.text.trim()) return json(res, 400, { error: "Tom melding" });
        // Never run a prompt in a folder the selected conversation does not
        // belong to. A mismatched cwd is a client bug, not a silent fallback.
        let target = null;
        if (body.file) {
          const resolvedFile = path.resolve(body.file);
          target = loadSession(resolvedFile) || (runtimeForSession(cwd, resolvedFile) && { file: resolvedFile, cwd });
          // Race condition: new session file may not be flushed to disk yet.
          // Retry with exponential backoff.
          if (!target) {
            for (const delay of [300, 600, 1200]) {
              await new Promise(r => setTimeout(r, delay));
              target = loadSession(resolvedFile);
              if (target) break;
            }
          }
          if (!target) return json(res, 404, { error: "Fant ikke samtalen" });
          if (target.cwd && !samePath(existingDir(target.cwd), cwd)) {
            return json(res, 409, {
              error: "Samtalen tilhører en annen arbeidsmappe. Åpne den på nytt fra listen.",
            });
          }
        }
        let runtime = await withTimeout(getRuntime(cwd, { sessionFile: target?.file }), 180000, "OMP-runtimen");
        // Cloud models without a key would otherwise hang until the provider times out.
        {
          const localProviders = new Set(["ollama", "llama.cpp", "llamacpp", "strata", "lmstudio"]);
          const runtimeModel = runtime.state?.model || {};
          const runtimeProvider = String(runtimeModel.provider || "").toLowerCase();
          if (runtimeProvider && !localProviders.has(runtimeProvider) && !providerHasKey(runtimeProvider)) {
            return json(res, 409, { error: `Modellen ${runtimeModel.id || ""} krever API-nøkkel for ${runtimeProvider}. Legg den inn i Innstillinger → Leverandører, eller i OMP.` });
          }
        }
        const usageGuard = runtime.state?.contextUsage || {};
        const ctxTokens = Number(usageGuard.tokens || 0);
        const ctxWindow = Number(usageGuard.contextWindow || 0);
        if (ctxWindow > 0 && ctxTokens > ctxWindow) {
          return json(res, 409, { error: `Konteksten er full (${Math.round(ctxTokens / 1000)}K av ${Math.round(ctxWindow / 1000)}K). Start en ny samtale for å fortsette.` });
        }
        if (runtime.modelSelectionPending) return json(res, 409, { error: "Vent til modellbyttet er ferdig." });
        // Only a turn that is demonstrably alive may reject a new message. The
        // old gate consulted runtime.working, OMP's cached isStreaming flag and
        // the change tracker in three different places, and a stale value in
        // any of them locked a session that had already finished.
        if (runtime.turn && await clearStaleTurn(runtime)) { /* stale turn cleared */ }
        const activity = runtime.turn ? "working" : runtime.pendingUi.size ? "waiting" : null;
        if (activity && (!body.streamingBehavior || (target && !samePath(body.file, runtime.sessionFile)))) {
          log("warn", `Avviste melding (409): ${turnInfo(runtime).phase}, ${Math.round((turnInfo(runtime).elapsedMs || 0) / 1000)} s`);
          return json(res, 409, { error: runtime.pendingUi.size && !runtime.turn
            ? "OMP venter på svar på et spørsmål. Svar eller avbryt først."
            : turnBusyMessage(runtime),
            code: "TURN_ACTIVE", turn: turnInfo(runtime) });
        }
        if (target && !samePath(body.file, runtime.sessionFile)) {
          const switched = await runtime.rpc("switch_session", { sessionPath: path.resolve(body.file) }, 60000);
          if (switched?.cancelled) {
            return json(res, 409, {
              error: "OMP avviste samtalen fordi arbeidsmappen er forskjellig.",
            });
          }
          await runtime.refreshState();
        }
        if (!activity && body.chatProfile) {
          const current = runtime.chatProfile || defaultChatProfile;
          const mode = body.chatProfile.mode ?? current.mode;
          const light = body.chatProfile.light ?? current.light;
          if (!["chat", "plan", "build"].includes(mode) || typeof light !== "boolean") {
            return json(res, 400, { error: "Ugyldig arbeidsmodus." });
          }
          const original = runtime.state?.model;
          const activeSession = runtime.sessionFile;
          const profileKey = activeSession && managedProjectKey(activeSession);
          const profile = { mode, light };
          const previousProfile = profileKey && chatProfiles.get(profileKey);
          // Background state polling must see the new choice while the runtime reconnects.
          if (profileKey) chatProfiles.set(profileKey, profile);
          try {
            for (let attempt = 0; attempt < 8; attempt++) {
              runtime = await getRuntime(cwd, { sessionFile: activeSession, chatProfile: profile });
              if (runtime.chatProfile?.mode === mode && runtime.chatProfile?.light === light) break;
              if (runtime.working || runtime.pendingUi.size) break;
              await new Promise(resolve => setTimeout(resolve, 125));
            }
            if (runtime.chatProfile?.mode !== mode || runtime.chatProfile?.light !== light) {
              throw new Error("Kunne ikke bytte arbeidsmodus mens OMP jobber.");
            }
            if (original && (runtime.state?.model?.id !== original.id || runtime.state?.model?.provider !== original.provider)) {
              await runtime.rpc("set_model", { provider: original.provider, modelId: original.id });
              await runtime.refreshState();
            }
          } catch (error) {
            if (profileKey && chatProfiles.get(profileKey) === profile) {
              if (previousProfile) chatProfiles.set(profileKey, previousProfile);
              else chatProfiles.delete(profileKey);
            }
            throw error;
          }
          if (profileKey) {
            fs.writeFileSync(profileFile + ".tmp", JSON.stringify(Object.fromEntries(chatProfiles)));
            fs.renameSync(profileFile + ".tmp", profileFile);
          }
        }
        if (Array.isArray(body.attachments) && body.attachments.length) {
          await saveAttachments(runtime.cwd, body.attachments);
        }
        const images = Array.isArray(body.images) ? body.images : [];
        // A queued follow-up (streamingBehavior) rides on the turn that is
        // already running; anything else opens a new turn.
        let inProgress = !!runtime.turn;
        if (inProgress && !body.streamingBehavior) {
          log("warn", `Avviste melding (409): tur ${runtime.turn.token} er fortsatt åpen (${runtime.turn.phase})`);
          return json(res, 409, { error: turnBusyMessage(runtime), code: "TURN_ACTIVE", turn: turnInfo(runtime) });
        }
        let turnToken = null;
        if (inProgress) {
          turnChanges.invalidate(runtime);
          noteTurnActivity(runtime, runtime.turn.phase);
        } else {
          try {
            const old = runtime.sessionFile ? toAppMessages(entriesFor(runtime.sessionFile)) : [];
            turnChanges.start(runtime, runtime.cwd, old.filter(item => item.role === "user").length);
          } catch (error) { log("warn", "Endringskort: " + error.message); }
          turnToken = beginTurn(runtime, "prompt", { prompt: String(body.text || "").slice(0, 400) });
        }
        let ack;
        const cancelWait = () => { if (runtime.modelPreparation) runtime.modelPreparation.cancelled = true; };
        res.once("close", cancelWait);
        try {
          if (!inProgress) {
            const start = Date.now();
            // Klargjoringen kan henge hvis runtime-prosessen er dod. Da gir vi
            // heller en tydelig feil enn aa la appen staa i «Tenker» i det uendelige.
            // Grensen er aktivitetsbasert: saa lenge modellen rapporterer
            // fremdrift (lasting, GPU-kø, prosent) venter vi.
            try {
              await withProgressTimeout(prepareChatModel(runtime), () => runtime.modelPhase?.sequence || 0,
                { idleMs: 120000, maxMs: 900000, label: "Modellklargjøringen" });
            } catch (error) {
              log("warn", `Klargjøring feilet: ${error.message} - restarter OMP`);
              try { await runtime.stop(); } catch { /* allerede stoppet */ }
              runtime.ready = false;
              throw error;
            }
            const thinking = body.thinking;
            const model = runtime.state?.model;
            if (thinking && model?.provider === thinking.provider && model?.id === thinking.id &&
                ['off', 'minimal', 'low', 'medium', 'high', 'xhigh', 'max', 'on'].includes(thinking.level)) {
              await runtime.rpc('set_thinking_level', { level: thinking.level });
            }
            log("info", `model ready in ${Date.now() - start}ms (${runtime.state?.model?.provider || "default"})`);
            runtime.promptTiming = { started, prepared: Date.now() };
            if (runtime.turn?.token === turnToken) noteTurnActivity(runtime, "preparing", "");
          }
          if (target && !samePath(runtime.sessionFile, target.file)) {
            throw new Error("OMP beholdt ikke den valgte samtalen. Åpne den på nytt før du sender.");
          }
          if (!inProgress && typeof body.clientMessageId === "string" && /^[a-f0-9-]{36}$/i.test(body.clientMessageId)) {
            runtime.clientMessageId = body.clientMessageId;
          }
          const outbound = (runtime.contextDigest ? runtime.contextDigest + "\n\n" : "") + body.text;
          runtime.contextDigest = "";
          runtime.lastPrompt = String(body.text || "");
          runtime.loopText = "";
          runtime.dupAt = 0;
          runtime.nearDupStreak = 0;
          runtime.toolCalls = [];
          runtime.seenToolIds = new Set();
          runtime.loopGuard = null;
          runtime.lastLoopCheckAt = 0;
          ack = await runtime.rpc("prompt", { message: outbound, ...(images.length ? { images } : {}), ...(body.streamingBehavior ? { streamingBehavior: body.streamingBehavior } : {}) }, 60000);
          // OMP has accepted the prompt: from here on its frames belong to this
          // turn, so terminal frames are no longer treated as stragglers.
          if (runtime.turn?.token === turnToken) {
            runtime.turn.awaitingAck = false;
            noteTurnActivity(runtime, "prefill", "");
          }
          log("info", `Melding sendt til OMP etter ${Date.now() - started} ms (agentInvoked=${ack?.agentInvoked !== false})`);
          if (ack?.agentInvoked === false && !inProgress) {
            // A local slash command or a message OMP only stored: no agent turn
            // will run, so do not leave the session marked as busy.
            settleTurn(runtime, "not_invoked", { changes: "keep" });
          }
        } catch (error) {
          // Any failure (spawn timeout, model preparation, aborted socket) must
          // release the turn: a locked session used to answer 409 forever.
          settleTurn(runtime, "prompt_failed", { changes: "cancel", ok: false });
          throw error;
        } finally {
          res.off("close", cancelWait);
        }
        if (runtime.turn?.token === turnToken) { runtime.turn.awaitingAck = false; }
        runtime.lastUsed = Date.now();
        return json(res, 200, { ok: true, ack, sessionFile: runtime.sessionFile,
          chatProfile: runtime.chatProfile, turn: turnInfo(runtime) });
      }

      case "POST /api/poweroff": {
        // Krev eksplisitt bekreftelse fra klienten.
        const body = await readBody(req);
        if (body.confirm !== true) return json(res, 400, { error: "Bekreftelse mangler" });
        if (CONFIG.wol.allowShutdown !== true) return json(res, 403, { error: "Fjernavslåing er ikke aktivert på PC-en." });
        if ([...runtimes.values()].some(sessionActivity)) {
          return json(res, 409, { error: "Vent til aktive OMP-samtaler er ferdige." });
        }
        if (!IS_WINDOWS) return json(res, 501, { error: "Fjernavslåing krever Windows." });
        const executable = path.join(process.env.SystemRoot || "C:\\Windows", "System32", "shutdown.exe");
        try {
          await new Promise((resolve, reject) => {
            execFile(executable, ["/s", "/t", "0"], { windowsHide: true }, error => error ? reject(error) : resolve());
          });
          return json(res, 200, { ok: true });
        } catch (error) {
          return json(res, 500, { error: String(error?.message || error) });
        }
      }

      case "POST /api/retry": {
        const body = await readBody(req);
        const runtime = runtimes.get(runtimeKey(body.cwd || ""));
        if (!runtime) return json(res, 409, { error: "Ingen aktiv samtale å prøve på nytt." });
        const prompt = String(body.prompt || runtime.lastPrompt || "").trim();
        if (!prompt) return json(res, 400, { error: "Fant ikke forrige melding." });
        if (runtime.turn) {
          if (!await clearStaleTurn(runtime)) {
            return json(res, 409, { error: turnBusyMessage(runtime), code: "TURN_ACTIVE", turn: turnInfo(runtime) });
          }
        }
        try { turnChanges.start(runtime, runtime.cwd, 0); } catch {}
        runtime.loopGuard = null;
        runtime.loopText = "";
        runtime.lastLoopCheckAt = 0;
        runtime.promptTiming = { started: Date.now(), prepared: Date.now() };
        const token = beginTurn(runtime, "retry", { prompt });
        try {
          const ack = await runtime.rpc("prompt", { message: prompt + "\n\n(Prøv igjen: ikke gjenta samme tekst eller resonnement; gå videre til løsningen.)" }, 60000);
          if (runtime.turn?.token === token) {
            runtime.turn.awaitingAck = false;
            noteTurnActivity(runtime, "prefill", "");
          }
          if (ack?.agentInvoked === false) settleTurn(runtime, "not_invoked", { changes: "keep" });
          return json(res, 200, { ok: true, turn: turnInfo(runtime) });
        } catch (error) {
          settleTurn(runtime, "retry_failed", { changes: "cancel", ok: false });
          return json(res, 500, { error: error.message });
        }
      }

      case "POST /api/context/compact": {
        const body = await readBody(req);
        const runtime = runtimes.get(runtimeKey(body.cwd || ""));
        if (!runtime) return json(res, 409, { error: "Ingen aktiv samtale i denne mappen." });
        const entries = runtime.sessionFile ? toAppMessages(entriesFor(runtime.sessionFile)) : [];
        const digest = compactDigest(entries, runtime);
        runtime.contextDigest = digest;
        scheduleContextDigest(runtime);
        return json(res, 200, { ok: true, digest, messages: entries.length });
      }

      case "GET /api/machine/hardware": {
        try {
          return json(res, 200, await detectHardware());
        } catch (error) {
          return json(res, 500, { error: error.message });
        }
      }

      case "GET /api/settings": {
        return json(res, 200, {
          ok: true,
          version: VERSION,
          values: {
            port: CONFIG.port,
            host: CONFIG.host,
            ollamaUrl: CONFIG.ollamaUrl,
            strataUrl: CONFIG.strataUrl,
            reasoningLevel: CONFIG.reasoningLevel || "normal",
            defaultModel: CONFIG.defaultModel || null,
            approvalMode: CONFIG.approvalMode,
            allowPublic: CONFIG.allowPublic,
            // Read-only context so the clients can show where the bridge lives.
            installDir: ompInstallDir(),
            omp: ompStatus(),
          },
          // Only these keys can be changed from the apps; the rest (token,
          // providers, WOL) stay in config.json on the PC.
          editable: ["port", "host", "ollamaUrl", "strataUrl", "reasoningLevel", "defaultModel"],
          restartRequired: [],
        });
      }

      case "POST /api/settings": {
        const body = await readBody(req);
        if (!body || typeof body !== "object") return json(res, 400, { ok: false, error: "Ugyldig kropp." });
        const allowed = new Set(["port", "host", "ollamaUrl", "strataUrl", "reasoningLevel", "defaultModel"]);
        const unknown = Object.keys(body).filter((key) => !allowed.has(key));
        if (unknown.length) {
          return json(res, 400, { ok: false, error: `Kan ikke endres herfra: ${unknown.join(", ")}.` });
        }
        const changed = [];
        const restartRequired = [];
        const next = {};
        const url = (value, label) => {
          const text = String(value || "").trim();
          let parsed;
          try { parsed = new URL(text); } catch { throw new Error(`${label} må være en full adresse, for eksempel http://127.0.0.1:11434`); }
          if (!/^https?:$/.test(parsed.protocol)) throw new Error(`${label} må starte med http:// eller https://`);
          if (text.length > 300) throw new Error(`${label} er for lang.`);
          return text.replace(/\/+$/, "");
        };
        try {
          if ("ollamaUrl" in body) { next.ollamaUrl = url(body.ollamaUrl, "Ollama-adressen"); }
          if ("strataUrl" in body) { next.strataUrl = url(body.strataUrl, "Strata-adressen"); }
          if ("port" in body) {
            const port = Number(body.port);
            if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error("Porten må være et tall mellom 1 og 65535.");
            if (port < 1024 && port !== 80 && port !== 443) throw new Error("Bruk en port over 1023 (ellers kreves administrator).");
            next.port = port;
          }
          if ("host" in body) {
            const host = String(body.host || "").trim();
            if (!/^[A-Za-z0-9.:_-]{1,64}$/.test(host)) throw new Error("Ugyldig vertsadresse.");
            next.host = host;
          }
          if ("reasoningLevel" in body) {
            const level = String(body.reasoningLevel || "").toLowerCase();
            if (!Object.prototype.hasOwnProperty.call(REASONING_BUDGETS, level)) throw new Error("Resonneringsnivå må være low, normal eller high.");
            next.reasoningLevel = level;
          }
          if ("defaultModel" in body) {
            const value = body.defaultModel;
            if (value == null) next.defaultModel = null;
            else {
              const provider = String(value.provider || "").trim();
              const modelId = String(value.modelId || value.id || "").trim();
              if (!provider || !modelId) throw new Error("Standardmodellen må ha både leverandør og modell-id.");
              if (provider.length > 100 || modelId.length > 200) throw new Error("Standardmodellen er for lang.");
              next.defaultModel = { provider, modelId };
            }
          }
        } catch (error) {
          return json(res, 400, { ok: false, error: String(error?.message || error) });
        }
        for (const [key, value] of Object.entries(next)) {
          if (JSON.stringify(CONFIG[key]) === JSON.stringify(value)) continue;
          CONFIG[key] = value;
          changed.push(key);
          // The server socket is bound at start-up, so a new port or host only
          // takes effect after a restart. Everything else applies at once.
          if (key === "port" || key === "host") restartRequired.push(key);
        }
        if (changed.length) {
          try { writeConfig(); } catch (error) {
            return json(res, 500, { ok: false, error: `Kunne ikke lagre innstillingene: ${error.message}` });
          }
          log("info", `Innstillinger endret: ${changed.join(", ")}${restartRequired.length ? ` (krever omstart: ${restartRequired.join(", ")})` : ""}`);
          if (changed.includes("reasoningLevel")) {
            const applied = await applyReasoningLevel(CONFIG.reasoningLevel).catch(() => false);
            for (const runtime of runtimes.values()) {
              runtime.broadcast({ type: "reasoning", cwd: runtime.cwd, level: CONFIG.reasoningLevel, applied, budgets: REASONING_BUDGETS });
            }
          }
          if (changed.some((key) => key === "ollamaUrl" || key === "strataUrl")) {
            // Local server discovery caches the old URLs for a few seconds.
            localCatalogExpires = 0;
            localCatalog = null;
          }
          for (const runtime of runtimes.values()) {
            runtime.broadcast({ type: "settings", cwd: runtime.cwd, changed });
          }
        }
        return json(res, 200, {
          ok: true,
          changed,
          restartRequired,
          values: {
            port: CONFIG.port,
            host: CONFIG.host,
            ollamaUrl: CONFIG.ollamaUrl,
            strataUrl: CONFIG.strataUrl,
            reasoningLevel: CONFIG.reasoningLevel || "normal",
            defaultModel: CONFIG.defaultModel || null,
          },
        });
      }

      case "GET /api/reasoning": {
        return json(res, 200, { level: CONFIG.reasoningLevel || "normal", budgets: REASONING_BUDGETS });
      }

      case "POST /api/reasoning": {
        const body = await readBody(req);
        const level = String(body.level || "").toLowerCase();
        if (!Object.prototype.hasOwnProperty.call(REASONING_BUDGETS, level)) {
          return json(res, 400, { error: "level må være low, normal eller high" });
        }
        CONFIG.reasoningLevel = level;
        try { writeConfig(); } catch {}
        const applied = await applyReasoningLevel(level);
        for (const runtime of runtimes.values()) {
          runtime.broadcast({ type: "reasoning", cwd: runtime.cwd, level, applied, budgets: REASONING_BUDGETS });
        }
        return json(res, 200, { ok: true, level, applied, budgets: REASONING_BUDGETS });
      }

      case "POST /api/abort": {
        const body = await readBody(req);
        if (!body.cwd) return json(res, 400, { error: "Mangler cwd" });
        // Stop must work even when the app is showing a different session in the
        // same project: aborting the project's runtime is what frees the model.
        const runtime = (body.file && runtimeForSession(body.cwd, body.file)) || runtimes.get(runtimeKey(body.cwd));
        if (!runtime) {
          return json(res, 409, { error: "Den valgte samtalen har ingen aktiv oppgave i denne arbeidsmappen." });
        }
        if (runtime.modelPreparation) {
          runtime.modelPreparation.cancelled = true;
          settleTurn(runtime, "abort_preparing", { changes: "cancel", ok: false });
          return json(res, 200, { ok: true });
        }
        // OMP cannot process `abort` while it waits for an interactive answer,
        // so cancel anything pending first: that unblocks the RPC loop and lets
        // the abort through instead of timing out.
        for (const id of [...runtime.pendingUi.keys()]) {
          runtime.write({ type: "extension_ui_response", id, cancelled: true });
        }
        runtime.pendingUi.clear();
        runtime.broadcast({ type: "ui_cancel", cwd: runtime.cwd, targetId: "" });
        // OMP's abort ends its own turn, but the provider request can outlive it and keep PolyStrata's model lock.
        // Stop the local turn too, so the stop button really frees the session.
        const localCancelled = await localModels.cancelActive(runtime.state?.model).catch((error) => {
          log("warn", `local cancel failed for ${runtime.cwd}: ${error.message}`);
          return false;
        });
        try {
          noteAbort(runtime); await runtime.rpc("abort", {}, 30000);
        } catch (error) {
          // Still wedged: stop the child so the next request spawns a fresh
          // OMP process instead of piling up timeouts.
          log("warn", `abort feilet for ${runtime.cwd}: ${error.message}`);
          settleTurn(runtime, "abort_failed", { changes: "cancel", ok: false });
          await runtime.stop();
          return json(res, 200, { ok: true, restarted: true });
        }
        // The turn is cancelled: do not let the old session lock block a model switch, even if the agent_end
        // frame is still on its way. settleTurn also bumps the token, so that
        // late agent_end from the aborted turn is ignored as a straggler.
        settleTurn(runtime, "abort", { changes: "cancel" });
        runtime.refreshState().catch(() => {});
        return json(res, 200, { ok: true, localCancelled, turn: turnInfo(runtime) });
      }

      case "POST /api/regenerate": {
        const body = await readBody(req);
        if (!body.cwd || !body.entryId || typeof body.text !== "string") {
          return json(res, 400, { error: "Mangler cwd/entryId/text" });
        }
        const runtime = await getRuntime(body.cwd, { sessionFile: body.file });
        if (runtime.turn || runtime.modelSelectionPending || runtime.pendingUi.size) {
          if (runtime.turn && await clearStaleTurn(runtime)) { /* cleared */ }
          else return json(res, 409, { error: turnBusyMessage(runtime), code: "TURN_ACTIVE", turn: turnInfo(runtime) });
        }
        if (body.file && path.resolve(body.file) !== path.resolve(runtime.sessionFile || "")) {
          await runtime.rpc("switch_session", { sessionPath: path.resolve(body.file) }, 60000);
          await runtime.refreshState();
        }
        // `branch` restores the conversation to just before the selected entry;
        // re-prompting the same message is OMP's own way of regenerating.
        const branch = await runtime.rpc("branch", { entryId: body.entryId }, 60000);
        if (branch?.cancelled) return json(res, 409, { error: "OMP avbrøt branching" });
        const message = body.text || branch?.text || "";
        if (!message.trim()) return json(res, 400, { error: "Tom melding etter branching" });
        try { turnChanges.start(runtime, runtime.cwd, 0); } catch {}
        const token = beginTurn(runtime, "regenerate", { prompt: message.slice(0, 400) });
        let ack;
        try {
          await prepareChatModel(runtime);
          ack = await runtime.rpc("prompt", { message }, 60000);
          if (runtime.turn?.token === token) {
            runtime.turn.awaitingAck = false;
            noteTurnActivity(runtime, "prefill", "");
          }
          if (ack?.agentInvoked === false) settleTurn(runtime, "not_invoked", { changes: "keep" });
        } catch (error) {
          settleTurn(runtime, "regenerate_failed", { changes: "cancel", ok: false });
          throw error;
        }
        await runtime.refreshState();
        return json(res, 200, { ok: true, ack, sessionFile: runtime.sessionFile, branched: true, turn: turnInfo(runtime) });
      }

      case "POST /api/ask": {
        const body = await readBody(req);
        if (!body.cwd || !body.id) return json(res, 400, { error: "Mangler cwd/id" });
        const runtime = [...runtimes.values()].find(item => samePath(item.cwd, body.cwd) && item.pendingUi.has(body.id));
        const pending = runtime?.pendingUi.get(body.id);
        if (!pending) return json(res, 409, { error: "Forespørselen er allerede besvart." });
        if (body.allowAlways === true) {
          if (!pending.allowAlways || !["confirm", "select"].includes(pending.method)) return json(res, 400, { error: "Denne handlingen krever egen godkjenning." });
          // Scoped: remember only this exact prompt, not "everything".
          CONFIG.approved ||= [];
          if (!CONFIG.approved.some(item => item.method === pending.method && item.title === pending.title)) {
            CONFIG.approved.push({ method: pending.method, title: pending.title, value: pending.allowOption });
          }
          writeConfig();
          if (pending.method === "confirm") body.confirmed = true;
          else body.value = pending.allowOption;
        }
        let frame;
        if (body.cancelled) {
          frame = { type: "extension_ui_response", id: body.id, cancelled: true, timedOut: !!body.timedOut };
        } else if (Array.isArray(body.answers)) {
          frame = { type: "extension_ui_response", id: body.id, answers: body.answers };
        } else if (typeof body.confirmed === "boolean") {
          frame = { type: "extension_ui_response", id: body.id, confirmed: body.confirmed };
        } else {
          frame = { type: "extension_ui_response", id: body.id, value: String(body.value ?? "") };
        }
        runtime.write(frame);
        runtime.pendingUi.delete(body.id);
        runtime.broadcast({ type: "ui_cancel", cwd: runtime.cwd, targetId: body.id });
        return json(res, 200, { ok: true });
      }

      case "POST /api/bash": {
        if (!CONFIG.allowBash || CONFIG.approvalMode === "deny") return json(res, 403, { error: "Terminal er deaktivert i bridge-konfigurasjonen" });
        const body = await readBody(req);
        if (!body.cwd || typeof body.command !== "string" || !body.command.trim()) {
          return json(res, 400, { error: "Mangler cwd/command" });
        }
        const runtime = await getRuntime(body.cwd);
        const result = await runtime.rpc("bash", { command: body.command }, 120000);
        return json(res, 200, { result });
      }

      case "POST /api/upload": {
        const body = await readBody(req);
        if (!body.cwd || !Array.isArray(body.files)) return json(res, 400, { error: "Mangler cwd/files" });
        const saved = await saveAttachments(body.cwd, body.files);
        return json(res, 200, { files: saved });
      }

      case "GET /api/events":
        return serveEvents(req, res);

      case "GET /api/diagnostics": {
        return json(res, 200, {
          version: VERSION,
          node: process.version,
          platform: process.platform,
          sessionsRoot: SESSIONS_ROOT,
          approvalMode: CONFIG.approvalMode,
          allowBash: CONFIG.allowBash,
          hosts: lanAddresses(),
          port: CONFIG.port,
          log: logFileTail(),
        });
      }

      case "GET /api/pairing": {
        const candidates = pairingAddresses();
        const preferred = candidates[0]?.address || "127.0.0.1";
        return json(res, 200, {
          payload: `omp2://${preferred}:${CONFIG.port}?token=${CONFIG.token}`,
          // New clients prefer the pinned TLS payload; `payload` is kept for
          // clients that only understand the plain-HTTP link.
          securePayload: securePairingPayload(preferred),
          tls: !!tlsMaterial,
          httpsPort: tlsMaterial ? CONFIG.httpsPort : null,
          fingerprint: tlsMaterial ? tlsMaterial.fingerprint : null,
          hosts: candidates.map((entry) => entry.address),
          candidates,
          hostname: os.hostname(),
          port: CONFIG.port,
          token: CONFIG.token,
          allowPublic: CONFIG.allowPublic,
        });
      }

      // ---------------------------------------------------------------------------
      // Godkjenningsmodus (approval mode)
      // ---------------------------------------------------------------------------

      case "GET /api/approval":
        return json(res, 200, { approvalMode: CONFIG.approvalMode });

      case "POST /api/approval": {
        const body = await readBody(req);
        if (!["deny", "write", "yolo", "always-ask", "always-ask-cached"].includes(body.mode)) {
          return json(res, 400, { error: "Ugyldig godkjenningsmodus." });
        }
        CONFIG.approvalMode = body.mode;
        writeConfig();
        if (body.mode === "yolo") {
          for (const runtime of runtimes.values()) {
            for (const [id, pending] of runtime.pendingUi) {
              const value = nativeToolApproval(pending);
              if (!value) continue;
              try {
                runtime.write({ type: "extension_ui_response", id, value });
                runtime.pendingUi.delete(id);
                runtime.broadcast({ type: "ui_cancel", cwd: runtime.cwd, targetId: id });
              } catch {}
            }
          }
        }
        return json(res, 200, { ok: true, approvalMode: CONFIG.approvalMode });
      }

      // ---------------------------------------------------------------------------
      // ---------------------------------------------------------------------------


      // ---------------------------------------------------------------------------
      // ---------------------------------------------------------------------------











      case "POST /api/terminal/create": {
        const body = await readBody(req);
        const cwd = body.cwd ? path.resolve(String(body.cwd)) : os.homedir();
        const cols = Number(body.cols) || 80;
        const rows = Number(body.rows) || 24;
        const session = createTerminalSession(cwd, cols, rows);
        log("info", `Terminal opprettet: ${session.id} (${cwd})`);
        return json(res, 200, { ok: true, id: session.id, cwd: session.cwd, pid: session.pty ? session.pty.pid : (session.child ? session.child.pid : null) });
      }

      case "POST /api/terminal/kill": {
        const body = await readBody(req);
        const id = String(body.id || "");
        const ok = killTerminalSession(id);
        log("info", `Terminal avsluttet: ${id} (${ok})`);
        return json(res, 200, { ok });
      }

      case "GET /api/terminal/list": {
        const list = [];
        for (const [id, s] of terminalSessions) {
          list.push({ id, cwd: s.cwd, alive: s.alive, pid: s.pty ? s.pty.pid : (s.child ? s.child.pid : null), createdAt: s.createdAt });
        }
        return json(res, 200, { ok: true, sessions: list });
      }

      // =========================================================================
      // =========================================================================
      // Git + filredigering (Etappe 6)
      // =========================================================================

      case "GET /api/git/status": {
        const q = new URL(req.url, "http://localhost").searchParams;
        const cwd = clientPath(q.get("path") || "");
        if (!cwd) return json(res, 400, { error: "Kun absolutte stier" });
        const r = await runGit(cwd, ["status", "--porcelain=v2", "-b"], 30000);
        if (r.code !== 0) return json(res, 500, { error: (r.stderr || r.stdout || "git status feilet").trim() });
        const parsed = parseGitStatus(r.stdout);
        return json(res, 200, { ok: true, ...parsed });
      }

      case "GET /api/git/diff": {
        const q = new URL(req.url, "http://localhost").searchParams;
        const cwd = clientPath(q.get("path") || "");
        if (!cwd) return json(res, 400, { error: "Kun absolutte stier" });
        const file = q.get("file") || "";
        const staged = q.get("staged") === "1";
        const args = ["diff"];
        if (staged) args.push("--cached");
        if (file) args.push("--", file);
        const r = await runGit(cwd, args, 60000);
        return json(res, 200, { ok: true, diff: r.stdout, error: r.stderr.trim() });
      }

      case "GET /api/git/log": {
        const q = new URL(req.url, "http://localhost").searchParams;
        const cwd = clientPath(q.get("path") || "");
        if (!cwd) return json(res, 400, { error: "Kun absolutte stier" });
        const limit = Math.min(50, Number(q.get("limit") || 20) || 20);
        const r = await runGit(cwd, ["log", `-${limit}`, "--pretty=format:%H%x1f%an%x1f%ad%x1f%s", "--date=iso"], 30000);
        if (r.code !== 0) return json(res, 500, { error: (r.stderr || "git log feilet").trim() });
        const commits = r.stdout.split(/\r?\n/).filter(Boolean).map((line) => {
          const [hash, author, date, ...msg] = line.split("\x1f");
          return { hash, author, date, message: msg.join("\x1f") };
        });
        return json(res, 200, { ok: true, commits });
      }

      case "GET /api/git/branches": {
        const q = new URL(req.url, "http://localhost").searchParams;
        const cwd = clientPath(q.get("path") || "");
        if (!cwd) return json(res, 400, { error: "Kun absolutte stier" });
        const r = await runGit(cwd, ["branch", "-a", "--format=%(refname:short)"], 30000);
        if (r.code !== 0) return json(res, 500, { error: (r.stderr || "git branch feilet").trim() });
        const branches = r.stdout.split(/\r?\n/).map((b) => b.trim()).filter(Boolean);
        const head = await runGit(cwd, ["rev-parse", "--abbrev-ref", "HEAD"], 10000);
        return json(res, 200, { ok: true, branches, current: (head.stdout || "").trim() });
      }

      case "POST /api/git/stage": {
        const body = await readBody(req);
        const cwd = clientPath(body.cwd || "");
        if (!cwd) return json(res, 400, { error: "Kun absolutte stier" });
        const files = Array.isArray(body.files) ? body.files : [];
        const args = ["add", "--", ...files.map(String)];
        const r = await runGit(cwd, args, 60000);
        if (r.code !== 0) return json(res, 500, { error: (r.stderr || "git add feilet").trim() });
        return json(res, 200, { ok: true });
      }

      case "POST /api/git/unstage": {
        const body = await readBody(req);
        const cwd = clientPath(body.cwd || "");
        if (!cwd) return json(res, 400, { error: "Kun absolutte stier" });
        const files = Array.isArray(body.files) ? body.files : [];
        const args = ["reset", "HEAD", "--", ...files.map(String)];
        const r = await runGit(cwd, args, 60000);
        if (r.code !== 0) return json(res, 500, { error: (r.stderr || "git reset feilet").trim() });
        return json(res, 200, { ok: true });
      }

      case "POST /api/git/commit": {
        const body = await readBody(req);
        const cwd = clientPath(body.cwd || "");
        if (!cwd) return json(res, 400, { error: "Kun absolutte stier" });
        const message = String(body.message || "").trim();
        if (!message) return json(res, 400, { error: "Commit-melding mangler" });
        const r = await runGit(cwd, ["commit", "-m", message], 120000);
        if (r.code !== 0) return json(res, 500, { error: (r.stderr || r.stdout || "git commit feilet").trim() });
        return json(res, 200, { ok: true, output: r.stdout.trim() });
      }

      case "POST /api/git/checkout": {
        const body = await readBody(req);
        const cwd = clientPath(body.cwd || "");
        if (!cwd) return json(res, 400, { error: "Kun absolutte stier" });
        const branch = String(body.branch || "").trim();
        if (!branch) return json(res, 400, { error: "Branch mangler" });
        const r = await runGit(cwd, ["checkout", branch], 60000);
        if (r.code !== 0) return json(res, 500, { error: (r.stderr || "git checkout feilet").trim() });
        return json(res, 200, { ok: true, output: (r.stdout + r.stderr).trim() });
      }

      case "POST /api/git/pull": {
        const body = await readBody(req);
        const cwd = clientPath(body.cwd || "");
        if (!cwd) return json(res, 400, { error: "Kun absolutte stier" });
        const r = await runGit(cwd, ["pull"], 300000);
        return json(res, r.code === 0 ? 200 : 500, { ok: r.code === 0, output: (r.stdout + r.stderr).trim() });
      }

      case "POST /api/git/push": {
        const body = await readBody(req);
        const cwd = clientPath(body.cwd || "");
        if (!cwd) return json(res, 400, { error: "Kun absolutte stier" });
        const r = await runGit(cwd, ["push"], 300000);
        return json(res, r.code === 0 ? 200 : 500, { ok: r.code === 0, output: (r.stdout + r.stderr).trim() });
      }

      case "POST /api/git/fetch": {
        const body = await readBody(req);
        const cwd = clientPath(body.cwd || "");
        if (!cwd) return json(res, 400, { error: "Kun absolutte stier" });
        const r = await runGit(cwd, ["fetch", "--all"], 120000);
        return json(res, r.code === 0 ? 200 : 500, { ok: r.code === 0, output: (r.stdout + r.stderr).trim() });
      }

      case "GET /api/files/read": {
        const q = new URL(req.url, "http://localhost").searchParams;
        const p = clientPath(q.get("path") || "");
        if (!p) return json(res, 400, { error: "Kun absolutte stier" });
        try {
          const st = fs.statSync(p);
          if (!st.isFile()) return json(res, 400, { error: "Ikke en fil" });
          const content = fs.readFileSync(p, "utf8");
          return json(res, 200, { ok: true, path: p, content, size: st.size, mtime: Math.round(st.mtimeMs) });
        } catch (error) {
          return json(res, 500, { error: error.message });
        }
      }

      case "POST /api/files/write": {
        const body = await readBody(req);
        const p = clientPath(body.path || "");
        if (!p) return json(res, 400, { error: "Kun absolutte stier" });
        const expectedMtime = body.expectedMtime ? Number(body.expectedMtime) : null;
        try {
          if (expectedMtime !== null) {
            try {
              const st = fs.statSync(p);
              if (Math.round(st.mtimeMs) !== expectedMtime) {
                return json(res, 409, { error: "Filen er endret av en annen prosess", conflict: true, mtime: Math.round(st.mtimeMs) });
              }
            } catch {}
          }
          fs.writeFileSync(p, String(body.content ?? ""), "utf8");
          const st = fs.statSync(p);
          return json(res, 200, { ok: true, path: p, mtime: Math.round(st.mtimeMs), size: st.size });
        } catch (error) {
          return json(res, 500, { error: error.message });
        }
      }

      case "GET /api/gotify/config": {
        const masked = gotifyConfig.token ? (gotifyConfig.token.slice(0, 4) + "..." + gotifyConfig.token.slice(-4)) : "";
        return json(res, 200, { ok: true, enabled: gotifyConfig.enabled, server: gotifyConfig.server, tokenMasked: masked, hasToken: !!gotifyConfig.token, events: gotifyConfig.events || {} });
      }

      case "POST /api/gotify/config": {
        const body = await readBody(req);
        if (typeof body.enabled === "boolean") gotifyConfig.enabled = body.enabled;
        if (typeof body.server === "string") gotifyConfig.server = body.server.trim();
        if (typeof body.token === "string" && body.token.trim() && body.token !== "***") gotifyConfig.token = body.token.trim();
        if (body.events && typeof body.events === "object") gotifyConfig.events = body.events;
        saveGotifyConfig();
        log("info", `Gotify config updated: enabled=${gotifyConfig.enabled}`);
        return json(res, 200, { ok: true, enabled: gotifyConfig.enabled });
      }

      case "POST /api/gotify/test": {
        const ok = await sendGotify("Nimay OMP — test", "Gotify-tilkobling fungerer.", 5, null);
        return json(res, ok ? 200 : 500, { ok });
      }

      // Filbehandler (teleton <-> PC): liste, mapper, metadetra, streaming
      // =========================================================================

      case "GET /api/fs/list":
      case "GET /api/fs/storage":
      case "GET /api/fs/tree":
      case "GET /api/fs/search":
      case "GET /api/files/download":
      case "GET /api/files/hash":
      case "GET /api/files/upload-status": {
        const q = new URL(req.url, "http://localhost").searchParams;
        const raw = q.get("path") || "";
        const p = path.resolve(raw === "" ? "." : raw);

        // Roots/drives listing
        if (route === "GET /api/fs/list" && (raw === "" || raw === "/")) {
          const out = [];
          if (process.platform === "win32") {
            const systemDrive = path.parse(HOME).root;
            const drives = await new Promise(resolve => {
              const fsutil = path.join(process.env.SystemRoot || "C:\\Windows", "System32", "fsutil.exe");
              execFile(fsutil, ["fsinfo", "drives"], { timeout: 3000, windowsHide: true }, (error, stdout) => {
                resolve(error ? [] : (stdout.match(/[A-Z]:\\/gi) || []));
              });
            });
            for (const drive of new Set([systemDrive, ...drives].filter(Boolean))) {
              out.push({ name: drive, path: drive, type: "dir", size: 0 });
            }
          } else {
            out.push({ name: "/", type: "dir", size: 0 });
            try {
              for (const extra of ["/home", "/media", "/mnt"]) {
                try { fs.statSync(extra); out.push({ name: extra, type: "dir", size: 0 }); } catch {}
              }
            } catch {}
          }
          const __home = os.homedir();
          const __places = [];
          const __cands = process.platform === "win32"
            ? [["Hjem", __home], ["Skrivebord", path.join(__home, "Desktop")], ["Dokumenter", path.join(__home, "Documents")], ["Nedlastinger", path.join(__home, "Downloads")], ["Bilder", path.join(__home, "Pictures")], ["Musikk", path.join(__home, "Music")], ["Videoer", path.join(__home, "Videos")]]
            : [["Hjem", __home], ["Skrivebord", path.join(__home, "Desktop")], ["Dokumenter", path.join(__home, "Documents")], ["Nedlastinger", path.join(__home, "Downloads")], ["Bilder", path.join(__home, "Pictures")], ["Musikk", path.join(__home, "Music")], ["Videoer", path.join(__home, "Videos")]];
          for (const [__label, __dir] of __cands) { try { if (fs.statSync(__dir).isDirectory()) __places.push({ label: __label, path: __dir }); } catch {} }
          return json(res, 200, { ok: true, path: raw, roots: true, entries: out, places: __places, defaultPath: __home, platform: process.platform });
        }

        // Storage info (total / free) best effort
        if (route === "GET /api/fs/storage") {
          let free = null, total = null;
          try {
            if (fs.statfsSync && typeof fs.statfsSync === "function") {
              const sf = fs.statfsSync(p);
              free = Number(sf.bfree) * Number(sf.bsize);
              total = Number(sf.blocks) * Number(sf.bsize);
            }
          } catch {}
          return json(res, 200, { ok: true, path: p, free, total });
        }

        // Recursive search within the folder (simple walk, bounded by time and hits)
        if (route === "GET /api/fs/search") {
          const query = (q.get("query") || "").toLowerCase();
          const maxHits = Math.min(200, Number(q.get("max") || 50) || 50);
          const hits = [];
          const startedAt = Date.now();
          const walk = (dir, depth) => {
            if (hits.length >= maxHits || Date.now() - startedAt > 2500) return;
            let entries = [];
            try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch { return; }
            for (const entry of entries) {
              if (hits.length >= maxHits || Date.now() - startedAt > 2500) return;
              const full = path.join(dir, entry.name);
              if (entry.name.toLowerCase().includes(query) && query !== "") {
                try {
                  const st = fs.statSync(full);
                  hits.push({
                    name: entry.name,
                    type: st.isDirectory() ? "dir" : "file",
                    size: st.size,
                    mtime: Math.round(st.mtimeMs),
                    relative: full.replace(normalizedFs(p), "").replace(/^[\\/]+/, ""),
                  });
                } catch {}
              }
              if (entry.isDirectory() && depth > 0) walk(full, depth - 1);
            }
          };
          walk(p, q.get("depth") ? Number(q.get("depth")) : 5);
          return json(res, 200, { ok: true, path: p, entries: hits, truncated: Date.now() - startedAt > 2500 });
        }

        const stat = (() => { try { return fs.statSync(p); } catch { return null; } })();
        if (!stat) return json(res, 404, { error: `Fant ikke ${p}` });

        // PC -> telefon: binær nedlasting med HTTP Range (store filer, gjenopptak).
        if (route === "GET /api/files/download") {
          if (!stat.isFile()) return json(res, 400, { error: "Kan ikke laste ned en mappe" });
          const total = Number(stat.size);
          let start = 0;
          let end = total - 1;
          let status = 200;
          const rangeHeader = req.headers.range || "";
          if (rangeHeader.startsWith("bytes=")) {
            const m = rangeHeader.match(/bytes=(\d*)-(\d*)/);
            if (m) {
              if (m[1] !== "") start = parseInt(m[1], 10);
              if (m[2] !== "") end = parseInt(m[2], 10);
              status = 206;
            }
          }
          if (start >= total || end < start) return json(res, 416, { error: "Ugyldig rekkevidde", size: total });
          const headers = {
            "content-type": fsMime(p),
            "accept-ranges": "bytes",
            "cache-control": "no-store",
            "content-disposition": `attachment; filename="${path.basename(p).replace(/"/g, "")}"`,
            "x-file-sha256": "",
          };
          if (status === 200) headers["content-length"] = total;
          else headers["content-range"] = `bytes ${start}-${end}/${total}`;
          res.writeHead(status, headers);
          if (req.method === "HEAD") return res.end();
          const stream = fs.createReadStream(p, { start, end });
          stream.on("error", () => { try { res.destroy(); } catch {} });
          stream.pipe(res);
          return undefined;
        }

        // Filintegritet: beregn sha256 for sammenligning etter overføring
        if (route === "GET /api/files/hash") {
          const hash = crypto.createHash("sha256");
          await new Promise((resolve, reject) => {
            const stream = fs.createReadStream(p, { highWaterMark: 1024 * 1024 });
            stream.on("data", (chunk) => hash.update(chunk));
            stream.on("error", reject);
            stream.on("end", resolve);
          });
          return json(res, 200, { ok: true, path: p, size: stat.size, sha256: hash.digest("hex") });
        }

        // PC-side upload status (for gjenopptak): hvor langt er .tmp-filen?
        if (route === "GET /api/files/upload-status") {
          const name = path.basename(q.get("name") || "");
          if (!name || /[\\/:*?"<>|]/.test(name)) return json(res, 400, { error: "Ugyldig navn" });
          const tmp = path.join(p, name + ".ompdownload");
          let size = 0;
          try { size = fs.statSync(tmp).size; } catch {}
          return json(res, 200, { ok: true, size, sha256: "" });
        }

        // Mappeinnhold (uten totals numerisk)
        if (route === "GET /api/fs/list") {
          if (!stat.isDirectory()) return json(res, 400, { error: "Ikke en mappe" });
          const entries = fs.readdirSync(p, { withFileTypes: true }).map((entry) => {
            let size = 0;
            try { if (entry.isFile()) size = fs.statSync(path.join(p, entry.name)).size; } catch {}
            let mtime = 0;
            try { mtime = Math.round(fs.statSync(path.join(p, entry.name)).mtimeMs); } catch {}
            return { name: entry.name, path: path.join(p, entry.name), type: entry.isDirectory() ? "dir" : "file", size, mtime };
          });
          return json(res, 200, { ok: true, path: p, entries });
        }

        // Fil- og mappe-informasjon for (enkel bruk) / ("GET /api/fs/tree" alias)
        if (route === "GET /api/fs/tree") {
          return json(res, 200, {
            ok: true,
            path: p,
            type: stat.isDirectory() ? "dir" : "file",
            size: stat.size,
            mtime: Math.round(stat.mtimeMs),
          });
        }
      }

      case "POST /api/fs/mkdir":
      case "POST /api/fs/rename":
      case "POST /api/fs/delete":
      case "POST /api/fs/copy":
      case "POST /api/fs/move": {
        const body = await readBody(req);
        if (route === "POST /api/fs/mkdir") {
          const dir = path.resolve(String(body.path || ""));
          if (!path.isAbsolute(dir)) return json(res, 400, { error: "Kun absolutte stier" });
          fs.mkdirSync(dir, { recursive: true });
          log("info", `Opprettet mappe ${dir}`);
          return json(res, 200, { ok: true, path: dir });
        }
        if (route === "POST /api/fs/rename") {
          const from = path.resolve(String(body.from || ""));
          const to = path.resolve(String(body.to || ""));
          if (!path.isAbsolute(from) || !path.isAbsolute(to)) return json(res, 400, { error: "Kun absolutte stier" });
          if (!fs.existsSync(from)) return json(res, 404, { error: `Fant ikke ${from}` });
          if (fs.existsSync(to)) return json(res, 409, { error: `Finnes allerede: ${to}` });
          fs.renameSync(from, to);
          return json(res, 200, { ok: true, from, to });
        }
        if (route === "POST /api/fs/delete") {
          const target = path.resolve(String(body.path || ""));
          if (!path.isAbsolute(target)) return json(res, 400, { error: "Kun absolutte stier" });
          if (protectedFsPath(target)) return json(res, 403, { error: "Stien er beskyttet (system-mappe)" });
          if (!fs.existsSync(target)) return json(res, 404, { error: `Fant ikke ${target}` });
          const root = path.parse(target).root;
          if (target === root) return json(res, 403, { error: "Kan ikke slette roten" });
          try {
            fs.rmSync(target, { recursive: true, force: false });
          } catch (error) {
            return json(res, 500, { error: error.message });
          }
          log("info", `Slettet ${target}`);
          return json(res, 200, { ok: true });
        }
        // copy / move kjører i bakgrunnen med fremskritt (SSE fs_job)
        const op = route.endsWith("/copy") ? "copy" : "move";
        const from = path.resolve(String(body.from || ""));
        const to = path.resolve(String(body.to || ""));
        if (!path.isAbsolute(from) || !path.isAbsolute(to)) return json(res, 400, { error: "Kun absolutte stier" });
        if (from === to) return json(res, 400, { error: "Kilde og mål er identisk" });
        if (!fs.existsSync(from)) return json(res, 404, { error: `Fant ikke ${from}` });
        // `to` kan være en mappe (kopier inn i den) eller en full målsti.
        let target = to;
        if (fs.existsSync(to) && fs.statSync(to).isDirectory()) {
          target = path.join(to, path.basename(from));
        }
        if (from === target) return json(res, 400, { error: "Kilde og mål er identisk" });
        if (fs.existsSync(target)) return json(res, 409, { error: `Finnes allerede: ${target}` });
        if (fs.statSync(from).isDirectory()) fs.mkdirSync(target, { recursive: true });
        const id = crypto.randomBytes(6).toString("hex");
        fsJobs.set(id, { id, op, from, to: target, bytes: 0, total: 0, done: 0, error: "", started: Date.now() });
        runFsJob(id);
        return json(res, 200, { ok: true, id, op, from, to: target });
      }

      case "POST /api/fs/job": {
        const body = await readBody(req);
        const id = String(body.id || "");
        if (body.action === "cancel") {
          const job = fsJobs.get(id);
          if (job) { job.cancelled = true; }
          return json(res, 200, { ok: true });
        }
        const job = fsJobs.get(id);
        if (!job) return json(res, 404, { error: "Ukjent jobb" });
        return json(res, 200, { ok: true, job: { ...job } });
      }

      case "POST /api/files/upload": {
        // Telefon -> PC: rå byte-kropp (application/octet-stream), chunk-visning:
        // /api/files/upload?path=<target-dir>&name=<fil>.<ext>&offset=<N>&finalize=1
        const url = new URL(req.url, "http://localhost");
        const p = path.resolve(url.searchParams.get("path") || "");
        const name = path.basename(url.searchParams.get("name") || "");
        const offset = Number(url.searchParams.get("offset") || 0) || 0;
        const finalize = url.searchParams.get("finalize") === "1";
        if (!path.isAbsolute(p)) return json(res, 400, { error: "Kun absolutte stier" });
        if (!fs.existsSync(p)) return json(res, 404, { error: `Fant ikke ${p}` });
        if (!name || /[\\/:*?"<>|]/.test(name)) return json(res, 400, { error: "Ugyldig navn" });
        fs.mkdirSync(p, { recursive: true });
        const tmp = p + path.sep + name + ".ompdownload";
        if (offset === 0) {
          try { fs.rmSync(tmp, { force: true }); } catch {}
        }
        const hash = crypto.createHash("sha256");
        let written = 0;
        // Append at offset: hash the retained prefix so the digest covers the
        // whole file, and only resume when the temporary file really is at
        // `offset` bytes.
        const resume = offset > 0 && (fs.statSync(tmp, { throwIfNoEntry: false })?.size ?? -1) === offset;
        if (offset > 0 && !resume) {
          return json(res, 409, { error: "Midlertidig fil mangler for gjenopptak; start på ny" });
        }
        if (resume) hash.update(fs.readFileSync(tmp));
        // One stream, with an error handler: the previous version opened an
        // "r+" stream on a file it had just deleted, and the unhandled ENOENT
        // killed the whole bridge process.
        await new Promise((resolve, reject) => {
          const out = fs.createWriteStream(tmp, resume ? { flags: "r+", start: offset } : { flags: "w" });
          const fail = (error) => {
            try { out.destroy(); } catch {}
            reject(error);
          };
          out.on("error", fail);
          req.on("data", (chunk) => { written += chunk.length; hash.update(chunk); out.write(chunk); });
          req.on("end", () => out.end(resolve));
          req.on("error", fail);
          req.on("aborted", () => fail(new Error("Opplastingen ble avbrutt.")));
        });
        const size = fs.statSync(tmp).size;
        if (finalize) {
          const final = path.join(p, name);
          const overwrite = url.searchParams.get("overwrite") === "1";
          if (fs.existsSync(final) && !overwrite) {
            return json(res, 409, { error: "Finnes allerede", size, sha256: hash.digest("hex") });
          }
          fs.renameSync(tmp, final);
          log("info", `Fil mottatt: ${final} (${size} byte)`);
          return json(res, 200, { ok: true, path: final, size, sha256: hash.digest("hex"), verified: true });
        }
        return json(res, 200, { ok: true, path: tmp, size, sha256: hash.digest("hex"), offset });
      }

      default:
        return json(res, 404, { error: `Ukjent endepunkt: ${route}` });
    }
  } catch (error) {
    log("error", `${route}: ${error.message}`);
    return json(res, 500, { error: error.message });
  }
}

async function saveAttachments(cwd, files) {
  const dir = path.join(cwd, ".ompchat", "uploads");
  await fsp.mkdir(dir, { recursive: true });
  const saved = [];
  for (const file of files) {
    const name = String(file.name || "fil").replace(/[^a-zA-Z0-9._-]+/g, "_").slice(-80) || "fil";
    const unique = `${Date.now()}-${crypto.randomBytes(3).toString("hex")}-${name}`;
    const target = path.join(dir, unique);
    const data = String(file.data || "").replace(/^data:[^;]+;base64,/, "");
    await fsp.writeFile(target, Buffer.from(data, "base64"));
    saved.push({
      name,
      path: target,
      relative: path.relative(cwd, target).replace(/\\/g, "/"),
      bytes: fs.statSync(target).size,
    });
  }
  return saved;
}

// ---------------------------------------------------------------------------
// Server
// ---------------------------------------------------------------------------

// ===========================================================================
// Terminal (PTY over WebSocket) — Etappe 4
// ===========================================================================

const terminalSessions = new Map();

let nodePty = null;
try { nodePty = require("node-pty"); } catch (e) { nodePty = null; }

function terminalShellCommand(cwd) {
  if (process.platform === "win32") {
    return { command: "powershell.exe", args: ["-NoLogo", "-NoProfile"] };
  }
  // Use `script` to allocate a real PTY on Linux.
  if (fs.existsSync("/usr/bin/script")) {
    return { command: "/usr/bin/script", args: ["-q", "-c", "bash -i", "/dev/null"] };
  }
  return { command: "bash", args: ["-i"] };
}

function createTerminalSession(cwd, cols, rows) {
  const id = crypto.randomBytes(6).toString("hex");
  const c = cols || 80;
  const r = rows || 24;
  const workdir = cwd || os.homedir();
  const session = {
    id, child: null, pty: null, cwd: workdir, cols: c, rows: r,
    createdAt: Date.now(), alive: true, buffer: "",
    sockets: new Set(), usePty: false,
  };

  const push = (data) => {
    const text = Buffer.isBuffer(data) ? data.toString("utf8") : String(data);
    session.buffer += text;
    if (session.buffer.length > 200000) session.buffer = session.buffer.slice(-100000);
    for (const ws of session.sockets) {
      try { wsSendText(ws, text); } catch {}
    }
  };

  if (nodePty) {
    try {
      const shell = process.platform === "win32" ? "powershell.exe" : "bash";
      const args = process.platform === "win32" ? [] : ["-i"];
      const pty = nodePty.spawn(shell, args, {
        name: "xterm-256color",
        cols: c, rows: r,
        cwd: workdir,
        env: { ...process.env, TERM: "xterm-256color", COLORTERM: "truecolor" },
      });
      session.pty = pty;
      session.usePty = true;
      pty.onData(push);
      pty.onExit(({ exitCode }) => {
        session.alive = false;
        const msg = `\r\n[prosess avsluttet med kode ${exitCode}]\r\n`;
        session.buffer += msg;
        for (const ws of session.sockets) {
          try { wsSendText(ws, msg); wsClose(ws, 1000); } catch {}
        }
        terminalSessions.delete(id);
      });
      terminalSessions.set(id, session);
      return session;
    } catch (e) {
      nodePty = null;
    }
  }

  const { command, args } = terminalShellCommand(workdir);
  const child = spawn(command, args, {
    cwd: workdir,
    env: { ...process.env, TERM: "xterm-256color", COLORTERM: "truecolor" },
    stdio: ["pipe", "pipe", "pipe"],
  });
  session.child = child;
  child.stdout.on("data", push);
  child.stderr.on("data", push);
  child.on("exit", (code) => {
    session.alive = false;
    const msg = `\r\n[prosess avsluttet med kode ${code}]\r\n`;
    session.buffer += msg;
    for (const ws of session.sockets) {
      try { wsSendText(ws, msg); wsClose(ws, 1000); } catch {}
    }
    terminalSessions.delete(id);
  });
  child.on("error", (err) => {
    session.alive = false;
    const msg = `\r\n[feil: ${err.message}]\r\n`;
    session.buffer += msg;
    for (const ws of session.sockets) {
      try { wsSendText(ws, msg); wsClose(ws, 1011); } catch {}
    }
    terminalSessions.delete(id);
  });
  terminalSessions.set(id, session);
  return session;
}

function killTerminalSession(id) {
  const s = terminalSessions.get(id);
  if (!s) return false;
  try { if (s.pty) s.pty.kill(); else if (s.child) s.child.kill(); } catch {}
  s.alive = false;
  terminalSessions.delete(id);
  return true;
}

// ---- Minimal WebSocket (RFC 6455) implementation ----
function wsAcceptKey(key) {
  return crypto.createHash("sha1").update(key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").digest("base64");
}

function wsParseFrame(buf) {
  if (buf.length < 2) return null;
  const first = buf[0];
  const fin = (first & 0x80) === 0x80;
  const opcode = first & 0x0f;
  const second = buf[1];
  const masked = (second & 0x80) === 0x80;
  let payloadLen = second & 0x7f;
  let offset = 2;
  if (payloadLen === 126) {
    if (buf.length < 4) return null;
    payloadLen = buf.readUInt16BE(2);
    offset = 4;
  } else if (payloadLen === 127) {
    if (buf.length < 10) return null;
    payloadLen = Number(buf.readBigUInt64BE(2));
    offset = 10;
  }
  let maskKey = null;
  if (masked) {
    if (buf.length < offset + 4) return null;
    maskKey = buf.slice(offset, offset + 4);
    offset += 4;
  }
  if (buf.length < offset + payloadLen) return null;
  const payload = Buffer.from(buf.slice(offset, offset + payloadLen));
  if (masked && maskKey) {
    for (let i = 0; i < payload.length; i++) payload[i] ^= maskKey[i % 4];
  }
  return { fin, opcode, payload, consumed: offset + payloadLen };
}

function wsSendFrame(socket, opcode, payload) {
  const buf = Buffer.isBuffer(payload) ? payload : Buffer.from(payload, "utf8");
  let header;
  if (buf.length < 126) {
    header = Buffer.alloc(2);
    header[0] = 0x80 | opcode;
    header[1] = buf.length;
  } else if (buf.length < 65536) {
    header = Buffer.alloc(4);
    header[0] = 0x80 | opcode;
    header[1] = 126;
    header.writeUInt16BE(buf.length, 2);
  } else {
    header = Buffer.alloc(10);
    header[0] = 0x80 | opcode;
    header[1] = 127;
    header.writeBigUInt64BE(BigInt(buf.length), 2);
  }
  socket.write(Buffer.concat([header, buf]));
}

function wsSendText(socket, text) { wsSendFrame(socket, 0x01, text); }
function wsSendBinary(socket, buf) { wsSendFrame(socket, 0x02, buf); }
function wsClose(socket, code) {
  const b = Buffer.alloc(2);
  b.writeUInt16BE(code || 1000, 0);
  try { wsSendFrame(socket, 0x08, b); } catch {}
  try { socket.end(); } catch {}
}

function handleWebSocket(req, socket) {
  // The terminal upgrade runs outside handle(), so it has to authorise itself:
  // without this check anyone who learns a terminal id gets an interactive shell.
  if (!authorised(req)) {
    socket.write("HTTP/1.1 401 Unauthorized\r\nConnection: close\r\n\r\n");
    socket.destroy();
    return;
  }
  const url = new URL(req.url, "http://localhost");
  if (url.pathname !== "/ws/terminal") {
    socket.write("HTTP/1.1 404 Not Found\r\n\r\n");
    socket.destroy();
    return;
  }
  const id = url.searchParams.get("id") || "";
  const session = terminalSessions.get(id);
  if (!session) {
    socket.write("HTTP/1.1 404 Not Found\r\n\r\n");
    socket.destroy();
    return;
  }
  const key = req.headers["sec-websocket-key"];
  if (!key) {
    socket.write("HTTP/1.1 400 Bad Request\r\n\r\n");
    socket.destroy();
    return;
  }
  const accept = wsAcceptKey(key);
  socket.write(
    "HTTP/1.1 101 Switching Protocols\r\n" +
    "Upgrade: websocket\r\n" +
    "Connection: Upgrade\r\n" +
    "Sec-WebSocket-Accept: " + accept + "\r\n\r\n"
  );
  socket.setNoDelay(true);

  // Send buffered output first
  if (session.buffer) {
    try { wsSendText(socket, session.buffer); } catch {}
  }

  session.sockets.add(socket);

  let inputBuffer = Buffer.alloc(0);
  socket.on("data", (chunk) => {
    inputBuffer = Buffer.concat([inputBuffer, chunk]);
    // A declared frame length can never be satisfied; cap the buffer so an
    // authenticated-but-hostile client cannot exhaust the bridge.
    if (inputBuffer.length > 2 * 1024 * 1024) {
      try { wsClose(socket, 1009); } catch {}
      session.sockets.delete(socket);
      return;
    }
    while (true) {
      const frame = wsParseFrame(inputBuffer);
      if (!frame) break;
      inputBuffer = inputBuffer.slice(frame.consumed);
      if (frame.opcode === 0x08) { // close
        try { wsClose(socket, 1000); } catch {}
        session.sockets.delete(socket);
        return;
      }
      if (frame.opcode === 0x09) { // ping
        try { wsSendFrame(socket, 0x0a, frame.payload); } catch {}
        continue;
      }
      if (frame.opcode === 0x0a) continue; // pong
      if (frame.opcode === 0x01 || frame.opcode === 0x02) {
        const text = frame.payload.toString("utf8");
        // Control messages: JSON with {type:"resize",cols,rows} or {type:"input",data}
        if (text.startsWith("{")) {
          try {
            const msg = JSON.parse(text);
            if (msg.type === "resize") {
              const cols = Number(msg.cols) || session.cols;
              const rows = Number(msg.rows) || session.rows;
              session.cols = cols;
              session.rows = rows;
              try { if (session.pty) session.pty.resize(cols, rows); } catch {}
              return;
            }
            if (msg.type === "input" && typeof msg.data === "string") {
              try { if (session.pty) session.pty.write(msg.data); else if (session.child && session.child.stdin.writable) session.child.stdin.write(msg.data); } catch {}
              return;
            }
          } catch {}
        }
        // raw input
        try {
          if (session.pty) session.pty.write(text);
          else if (session.child && session.child.stdin.writable) session.child.stdin.write(text);
        } catch {}
      }
    }
  });
  socket.on("close", () => { session.sockets.delete(socket); });
  socket.on("error", () => { session.sockets.delete(socket); });
}

// ---- HTTP routes for terminal (added into the main switch via marker) ----
// These are handled by checking pathname in the GET/POST switch below.

// ===========================================================================
// Git + file read/write (Etappe 6)
// ===========================================================================

function runGit(cwd, args, timeoutMs) {
  return new Promise((resolve) => {
    const child = spawn("git", args, { cwd, env: { ...process.env }, windowsHide: true });
    let stdout = "", stderr = "";
    let overflow = false;
    const cap = 8 * 1024 * 1024;
    const timer = setTimeout(() => { try { child.kill(); } catch {} }, timeoutMs || 60000);
    child.stdout.on("data", (d) => {
      if (stdout.length >= cap) { overflow = true; try { child.kill(); } catch {} return; }
      stdout += d;
    });
    child.stderr.on("data", (d) => { if (stderr.length < cap) stderr += d; });
    child.on("error", (e) => { clearTimeout(timer); resolve({ code: -1, stdout, stderr: e.message }); });
    child.on("close", (code) => {
      clearTimeout(timer);
      resolve({ code: code == null ? -1 : code, stdout, stderr: overflow ? stderr + "\n(utdata for stort)" : stderr });
    });
  });
}

// Helper: parse `git status --porcelain=v2 -b` output
function parseGitStatus(stdout) {
  const lines = stdout.split(/\r?\n/).filter(Boolean);
  const result = { branch: "", upstream: "", ahead: 0, behind: 0, files: [] };
  for (const line of lines) {
    if (line.startsWith("# branch.head ")) {
      result.branch = line.slice("# branch.head ".length).trim();
    } else if (line.startsWith("# branch.upstream ")) {
      result.upstream = line.slice("# branch.upstream ".length).trim();
    } else if (line.startsWith("# branch.ab ")) {
      const m = line.match(/# branch\.ab \+(\d+) -(\d+)/);
      if (m) { result.ahead = Number(m[1]); result.behind = Number(m[2]); }
    } else if (line.startsWith("1 ") || line.startsWith("2 ")) {
      // porcelain v2: "1 <XY> <sub> <mH> <mI> <mW> <hH> <hI> <path>"
      //               "2 <XY> <sub> <mH> <mI> <mW> <hH> <hI> <X><score> <path>\t<origPath>"
      // A rename has one more field, so its path starts at index 9.
      const parts = line.split(" ");
      const xy = parts[1] || "";
      const path = (line.startsWith("2 ") ? parts.slice(9).join(" ") : parts.slice(8).join(" ")).split("\t")[0].trim();
      const status = xy.trim();
      result.files.push({ path, status, staged: status[0] !== "." && status[0] !== " ", unstaged: status[1] !== "." && status[1] !== " " });
    } else if (line.startsWith("? ")) {
      result.files.push({ path: line.slice(2).trim(), status: "??", staged: false, unstaged: true });
    } else if (line.startsWith("! ")) {
      result.files.push({ path: line.slice(2).trim(), status: "!!", staged: false, unstaged: false });
    } else if (line.startsWith("u ")) {
      const parts = line.split(" ");
      const path = parts.slice(10).join(" ").trim();
      result.files.push({ path, status: "UU", staged: true, unstaged: true });
    }
  }
  return result;
}

const server = http.createServer((req, res) => {
  handle(req, res).catch((error) => {
    log("error", `unhandled: ${error.stack || error.message}`);
    try {
      json(res, 500, { error: error.message });
    } catch {}
  });
});

// ---------------------------------------------------------------------------
// TLS
//
// A self-signed certificate is created on first start so a LAN connection never
// has to be plain text. Clients pin its SHA-256 fingerprint, which travels in
// the QR pairing payload; plain HTTP stays available on the normal port for the
// local machine and for already-paired clients.
// ---------------------------------------------------------------------------

const TLS_DIR = path.join(HERE, "tls");
let tlsMaterial = null;
let httpsServer = null;
try {
  if (CONFIG.tls !== false) {
    tlsMaterial = tlsModule.ensureCertificate(TLS_DIR, { log: (level, message) => log(level, message) });
  }
} catch (error) {
  log("warn", `TLS er ikke tilgjengelig: ${error.message}. Bridgen fortsetter med HTTP.`);
}

function secureOriginFor(host) {
  if (!tlsMaterial || !CONFIG.httpsPort) return "";
  const address = String(host || "127.0.0.1");
  return `https://${address.includes(":") ? `[${address}]` : address}:${CONFIG.httpsPort}`;
}

/** Pairing payload that pins the certificate; empty when TLS is unavailable. */
function securePairingPayload(host) {
  const origin = secureOriginFor(host);
  if (!origin) return "";
  const fingerprint = tlsModule.compactFingerprint(tlsMaterial.fingerprint);
  return `omp2://${String(host || "127.0.0.1")}:${CONFIG.httpsPort}?token=${CONFIG.token}&fp=${fingerprint}`;
}

if (tlsMaterial && CONFIG.httpsPort) {
  httpsServer = https.createServer({ key: tlsMaterial.key, cert: tlsMaterial.cert, minVersion: "TLSv1.2" },
    (req, res) => {
      handle(req, res).catch((error) => {
        log("error", `unhandled (https): ${error.stack || error.message}`);
        try { json(res, 500, { error: error.message }); } catch {}
      });
    });
  httpsServer.requestTimeout = 0;
  httpsServer.on("upgrade", (req, socket, head) => handleWebSocket(req, socket));
}

/**
 * `omp-bridge.mjs --install-omp` runs the guided installation without starting
 * the server, so the Windows installer can offer "install OMP" as a task and
 * print real progress in its own progress page.
 */
async function runOmpInstallCli() {
  const force = process.argv.includes("--force");
  const versionArg = process.argv.find((arg) => arg.startsWith("--version="));
  const version = versionArg ? versionArg.split("=")[1] : "";
  const job = startOmpInstall({ version, force });
  let lastStage = "";
  let lastPercent = -1;
  const deadline = Date.now() + 3600000;
  while (Date.now() < deadline) {
    if (job.stage !== lastStage) {
      lastStage = job.stage;
      console.log(`OMP: ${job.stage}${job.version ? ` ${job.version}` : ""}`);
    }
    if (job.state === "running" && job.percent >= 0 && job.percent !== lastPercent) {
      lastPercent = job.percent;
      const mb = (n) => Math.round(n / (1024 * 1024));
      console.log(`OMP: ${job.percent} % (${mb(job.bytes)} av ${mb(job.total)} MB)`);
    }
    if (job.state !== "running") break;
    await new Promise((resolve) => setTimeout(resolve, 1000));
  }
  if (job.state === "done") {
    if (job.alreadyInstalled) {
      const status = ompStatus();
      console.log(`OMP er allerede installert: ${status.exec}`);
    } else {
      console.log(`OMP ${job.version || ""} er installert i ${job.installDir}.`);
    }
    return 0;
  }
  console.error(`OMP-installasjonen feilet: ${job.error || "ukjent feil"}`);
  return 1;
}

server.requestTimeout = 0;
server.headersTimeout = 30000;

server.on("upgrade", (req, socket, head) => {
  handleWebSocket(req, socket);
});

// `--install-omp` is the installer's task mode: install OMP and exit without
// ever listening on a port.
if (process.argv.includes("--install-omp")) {
  runOmpInstallCli().then((code) => process.exit(code)).catch((error) => {
    console.error(`OMP-installasjonen feilet: ${error?.message || error}`);
    process.exit(1);
  });
} else
server.listen(CONFIG.port, CONFIG.host, () => {
  {
    const omp = ompStatus();
    if (!omp.available) {
      log("warn", `OMP mangler (${OMP_BIN_EXEC}). ${OMP_INSTALL_HINT.text}`);
    } else {
      log("info", `OMP: ${omp.exec}${omp.entry ? " (entry " + omp.entry + ")" : ""} [${omp.source}]`);
    }
    if (CONFIG.allowPublic) log("warn", "allowPublic=true: bridgen svarer offentlige adresser.");
  }
  const hosts = lanAddresses();
  // Seed the model-server registry once, so local models can be started and
  // switched without the user hand-writing managed-servers.json.
  try { localModels.ensureDefaultServers()
  localModels.startGpuWatchdog?.((level, message) => log(level, message))
  startTurnWatchdog(); startOrphanGuard(); } catch (error) { log("warn", "server registry: " + error.message); }
  // PID file so the installer can stop exactly this bridge on upgrade/uninstall
  // (paths may be short 8.3 forms, which makes command-line matching unreliable).
  try {
    fs.writeFileSync(path.join(HERE, "bridge.pid"), String(process.pid));
  } catch {}
  // Discovery file for the optional OMP extension that reports the active TUI
  // session. Contains no secrets beyond the local pairing token.
  try {
    const dir = path.join(os.homedir(), ".ompchat");
    fs.mkdirSync(dir, { recursive: true });
    fs.writeFileSync(path.join(dir, "bridge.json"), JSON.stringify({
      url: `http://127.0.0.1:${CONFIG.port}`,
      token: CONFIG.token,
      port: CONFIG.port,
      updatedAt: Date.now(),
    }));
  } catch {}
  for (const signal of ["SIGINT", "SIGTERM", "exit"]) {
    process.on(signal, () => {
    });
  }
  log("info", `Nimay OMP Chat Bridge ${VERSION} listening on ${CONFIG.host}:${CONFIG.port}`);
  log("info", `session storage: ${SESSIONS_ROOT}`);
  log("info", `approval mode: ${CONFIG.approvalMode} · terminal: ${CONFIG.allowBash ? "enabled" : "disabled"}`);
  for (const host of hosts) log("info", `pairing: omp2://${host}:${CONFIG.port} (token: bridge/config.json)`);
  if (tlsMaterial && CONFIG.httpsPort) {
    httpsServer.listen(CONFIG.httpsPort, CONFIG.host, () => {
      log("info", `TLS: https://${CONFIG.host}:${CONFIG.httpsPort} (SHA-256 ${tlsMaterial.fingerprint})`);
      for (const host of hosts) log("info", `pairing (TLS): ${securePairingPayload(host)}`);
    });
    httpsServer.on("error", (error) => {
      log("warn", `HTTPS-port ${CONFIG.httpsPort} er ikke tilgjengelig (${error.message}). HTTP fortsetter.`);
    });
  } else {
    log("warn", "TLS er av: paringer skjer over HTTP på dette nettverket.");
  }
  log("info", `QR: /ompqr i OMP, eller python tools/omp_qr.py --bridge ${hosts[0] || "127.0.0.1"}:${CONFIG.port}`);
});

async function shutdown(signal) {
  log("info", `${signal}: shutting down`);
  try {
    fs.rmSync(path.join(HERE, "bridge.pid"), { force: true });
  } catch {}
  server.close();
  try { httpsServer?.close(); } catch {}
  for (const session of terminalSessions.values()) {
    try { if (session.pty) session.pty.kill(); else if (session.child) session.child.kill(); } catch {}
  }
  terminalSessions.clear();
  await Promise.all([...runtimes.values()].map((runtime) => runtime.stop()));
  process.exit(0);
}
process.on("SIGTERM", () => shutdown("SIGTERM"));
