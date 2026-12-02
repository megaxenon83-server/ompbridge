const { execFile, spawn } = require('node:child_process');
const { promisify } = require('node:util');
const { setTimeout: delay } = require('node:timers/promises');
const fs = require('node:fs');
const path = require('node:path');
const http = require('node:http');
const net = require('node:net');
const { createHash, randomUUID } = require('node:crypto');
const os = require('node:os');

const exec = promisify(execFile);
const engines = { ollama: 'Ollama', llama: 'llama.cpp', strata: 'Strata' };
// Where the list of managed model servers lives. The portable location under
// ~/.omp/agent is the supported one; the legacy absolute path only remains as a
// read-only fallback for machines that predate it, so nothing here depends on
// one developer's folder layout.
const LEGACY_MANAGED_CONFIG = 'C:\\Opencode\\Nimay AI control center\\ornith-1.5-9b-sycl\\managed-servers.json';
function managedConfigPath() {
  if (process.env.OMP_DESKTOP_MANAGED_SERVERS) return process.env.OMP_DESKTOP_MANAGED_SERVERS;
  const portable = path.join(os.homedir(), '.omp', 'agent', 'managed-servers.json');
  if (fs.existsSync(portable)) return portable;
  const local = path.join(__dirname, 'managed-servers.json');
  if (fs.existsSync(local)) return local;
  if (fs.existsSync(LEGACY_MANAGED_CONFIG)) return LEGACY_MANAGED_CONFIG;
  return portable;
}
const residenceFile = process.env.OMP_GPU_STATE_FILE || path.join(os.homedir(), '.omp', 'agent', 'desktop-gpu.json');
const pipeKey = createHash('sha256').update(residenceFile.toLowerCase()).digest('hex').slice(0, 16);

const leaseFile = path.join(path.dirname(residenceFile), 'gpu-lease.json');

function writeLease(info) {
  try {
    fs.mkdirSync(path.dirname(leaseFile), { recursive: true });
    fs.writeFileSync(leaseFile, JSON.stringify(info), { mode: 0o600 });
  } catch {}
}

function clearLease() {
  try { fs.rmSync(leaseFile, { force: true }); } catch {}
}

function gpuLeaseInfo() {
  try { return JSON.parse(fs.readFileSync(leaseFile, 'utf8')); } catch { return null; }
}

function leaseIsStale(info) {
  if (!info) return true;
  const age = Date.now() - Number(info.heartbeatAt || 0);
  if (age > 30000) return true;
  try { process.kill(Number(info.pid), 0); return false; } catch { return true; }
}

function acquireGpu(meta = {}) {
  return new Promise((resolve, reject) => {
    const server = net.createServer(socket => socket.destroy());
    server.once('error', error => reject(error.code === 'EADDRINUSE'
      ? Object.assign(new Error('Vent til den andre lokale modellkjøringen er ferdig.'), { code: 'GPU_BUSY', lease: gpuLeaseInfo() })
      : error));
    const name = process.platform === 'win32' ? '\\\\.\\pipe\\omp-gpu-' + pipeKey : { host: '127.0.0.1', port: 27780 };
    server.listen(name, () => {
      server.unref();
      const lease = { pid: process.pid, startedAt: Date.now(), heartbeatAt: Date.now(), ...meta };
      writeLease(lease);
      const heartbeat = setInterval(() => {
        lease.heartbeatAt = Date.now();
        writeLease(lease);
      }, 5000);
      if (heartbeat.unref) heartbeat.unref();
      resolve(() => { clearInterval(heartbeat); clearLease(); server.close(); });
    });
  });
}

/** Cancel a hung in-flight request on a managed server (llama.cpp / strata expose /v1/cancel). */
async function cancelManaged(server) {
  const base = String(server?.baseUrl || server?.healthUrl || '').replace(/\/v1\/?$/, '');
  if (!base) return false;
  try {
    const resp = await fetch(base + '/v1/cancel', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: '{}',
      signal: AbortSignal.timeout(5000),
    });
    return resp.ok;
  } catch { return false; }
}

/** Force-free the GPU: cancel any hung request, unload the model, drop the lease. */
async function forceReleaseGpu() {
  const lease = gpuLeaseInfo();
  let cancelled = false;
  for (const server of loadManagedServers()) {
    if (await cancelManaged(server)) cancelled = true;
    try { await unloadManagedModel(server); } catch {}
  }
  clearLease();
  return { cancelled, lease };
}

/** Watchdog: a request that has been "in flight" with no progress for over a minute is hung. */
function startGpuWatchdog(log = () => {}) {
  const timer = setInterval(async () => {
    for (const server of loadManagedServers()) {
      const base = String(server?.baseUrl || server?.healthUrl || '').replace(/\/v1\/?$/, '');
      if (!base) continue;
      try {
        const status = await (await fetch(base + '/v1/status', { signal: AbortSignal.timeout(3000) })).json();
        const inFlight = Number(status?.activity?.in_flight || 0);
        const last = Number(status?.activity?.last_request_at || 0);
        const idleFor = last ? Date.now() / 1000 - last : 0;
        if (inFlight > 0 && idleFor > 60) {
          log('warn', `Hengende forespørsel på ${server.id || server.provider}: ${Math.round(idleFor)} s uten fremdrift — avbryter.`);
          await cancelManaged(server);
        }
      } catch {}
    }
  }, 30000);
  if (timer.unref) timer.unref();
  return timer;
}

function readResident() {
  try {
    const model = JSON.parse(fs.readFileSync(residenceFile, 'utf8')).model || null;
    // Records saved from the model registry carry baseUrl only; the metrics poller and the
    // cancel/status helpers need the server origin. Derive it instead of staying silent.
    if (model && !model.origin && model.baseUrl) {
      try { model.origin = new URL(model.baseUrl).origin; } catch {}
    }
    return model;
  } catch { return undefined; }
}

function saveResident(model) {
  fs.mkdirSync(path.dirname(residenceFile), { recursive: true });
  const temp = residenceFile + '.' + randomUUID() + '.tmp';
  fs.writeFileSync(temp, JSON.stringify({ model: model || null }), { mode: 0o600 });
  try { fs.renameSync(temp, residenceFile); }
  finally { fs.rmSync(temp, { force: true }); }
}

let serversCache;
let serversStamp = "";
function loadManagedServers() {
  try {
    const file = managedConfigPath();
    // This file is parsed once per model in the model list and on every state
    // broadcast; cache it and only re-read when it actually changed.
    const stat = fs.statSync(file, { throwIfNoEntry: false });
    const stamp = stat ? `${stat.mtimeMs}:${stat.size}` : "";
    if (serversCache && stamp && stamp === serversStamp) return serversCache;
    const raw = JSON.parse(fs.readFileSync(file, 'utf8').replace(/^\uFEFF/, ''));
    serversCache = Array.isArray(raw.servers) ? raw.servers : [];
    serversStamp = stamp;
    return serversCache;
  } catch { return []; }
}

function managedForModel(model) {
  if (!model) return null;
  const servers = loadManagedServers();
  const provider = model.provider || '';
  const id = model.id || model.modelId || '';
  let origin;
  try { origin = new URL(model.baseUrl || model.origin).origin; } catch {}
  return servers.find(s => (s.provider === provider || s.providerAliases?.includes(provider)) && s.modelId === id)
    || servers.find(s => origin && s.healthUrl && origin === new URL(s.healthUrl).origin)
    || null;
}

function isManagedModel(model) {
  return !!managedForModel(model);
}

async function portPids(port, executable, required = []) {
  const portQuery = `Get-NetTCPConnection -State Listen -ErrorAction Stop | Where-Object LocalPort -eq ${Number(port)} | Select-Object -ExpandProperty OwningProcess -Unique`;
  const script = executable
    ? `$owned = '${executable.replaceAll("'", "''")}'; ${portQuery} | ForEach-Object {
        $process = Get-CimInstance Win32_Process -Filter ('ProcessId=' + $_)
        if ($process.ExecutablePath -eq $owned ${required.map(value =>
          `-and ($process.CommandLine -and $process.CommandLine.IndexOf('${value.replaceAll("'", "''")}', [StringComparison]::OrdinalIgnoreCase) -ge 0)`).join(' ')}) { $_ }
      }`
    : portQuery;
  const encoded = Buffer.from("$ProgressPreference = 'SilentlyContinue'; " + script, 'utf16le').toString('base64');
  try {
    const { stdout } = await exec('powershell.exe', ['-NoProfile', '-NonInteractive', '-EncodedCommand', encoded], { windowsHide: true, timeout: 6000 });
    return [...new Set((stdout.match(/\d+/g) || []).map(Number).filter(n => n > 0))];
  } catch (error) { throw new Error('Kunne ikke bekrefte hvilken prosess som eier port ' + port + '.', { cause: error }); }
}

/** Where the Inkling launcher lives (configurable, never hardcoded to one checkout). */
function findInklingScript() {
  const candidates = [
    process.env.OMP_INKLING_SCRIPT,
    'C:\\Prosjekter\\aimodeller\\launcher\\inkling.ps1',
    path.join(os.homedir(), 'aimodeller', 'launcher', 'inkling.ps1')
  ].filter(Boolean);
  return candidates.find(candidate => { try { return fs.existsSync(candidate); } catch { return false; } }) || null;
}

/** Creates a starter managed-servers.json the first time; never overwrites the user's file. */
function ensureDefaultServers() {
  const file = managedConfigPath();
  try {
    if (fs.existsSync(file)) {
      const raw = JSON.parse(fs.readFileSync(file, 'utf8').replace(/^\uFEFF/, ''));
      if (Array.isArray(raw.servers) && raw.servers.length) return file;
    }
    const script = findInklingScript();
    const servers = [];
    if (script) {
      servers.push({
        id: 'inkling', label: 'Inkling 2 Mini', engine: 'strata',
        provider: 'llama.cpp', providerAliases: ['llama.cpp', 'strata'],
        modelId: 'inkling-2-mini-polystrata',
        port: 8080, healthUrl: 'http://127.0.0.1:8080/v1/models', modelMode: 'strata',
        control: {
          start: 'powershell -NoProfile -ExecutionPolicy Bypass -File "' + script + '" start',
          stop: 'powershell -NoProfile -ExecutionPolicy Bypass -File "' + script + '" stop',
          status: 'powershell -NoProfile -ExecutionPolicy Bypass -File "' + script + '" status'
        }
      });
    }
    servers.push({
      id: 'ollama', label: 'Ollama', engine: 'ollama', service: true,
      provider: 'ollama', modelId: 'gpt-oss:20b',
      port: 11434, healthUrl: 'http://127.0.0.1:11434/api/tags', modelMode: 'ollama'
    });
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, JSON.stringify({ servers }, null, 2));
    serversCache = undefined;
    serversStamp = '';
    return file;
  } catch { return null; }
}

/** Runs a server's start/stop/status command (PowerShell) and returns its output. */
async function runControl(server, action, timeoutMs = 300000) {
  const command = server.control && server.control[action];
  if (!command) throw new Error('Serveren har ingen «' + action + '»-kommando.');
  const child = spawn('powershell.exe', ['-NoProfile', '-NonInteractive', '-ExecutionPolicy', 'Bypass', '-Command', command], {
    windowsHide: true, stdio: ['ignore', 'pipe', 'pipe']
  });
  let out = '';
  let err = '';
  child.stdout.on('data', chunk => { out += chunk; });
  child.stderr.on('data', chunk => { err += chunk; });
  const timer = setTimeout(() => { try { child.kill(); } catch {} }, timeoutMs);
  const code = await new Promise((resolve, reject) => {
    child.once('error', reject);
    child.once('close', resolve);
  }).catch(() => -1);
  clearTimeout(timer);
  return { code, out, err };
}

/** Live state for one registered server: running process, loaded model, port. */
async function serverStatus(server) {
  const id = server.id || (server.provider ? server.provider + '/' + server.modelId : String(server.port));
  const pids = await portPids(server.port).catch(() => []);
  const running = pids.length > 0;
  let loaded = false;
  let model = server.modelId || '';
  try {
    const origin = new URL(server.healthUrl).origin;
    if (server.modelMode === 'strata') {
      const status = await json(origin, '/v1/status', undefined, 3000);
      loaded = !!status?.loaded;
      model = status?.model || model;
    } else if (server.modelMode === 'ollama') {
      const list = await json(origin, '/api/ps', undefined, 3000);
      const items = list?.models || [];
      loaded = items.some(item => item.name === server.modelId || item.model === server.modelId);
      model = items[0]?.name || model;
    } else {
      loaded = running;
    }
  } catch {}
  return {
    id, label: server.label || server.name || model || String(server.port), engine: server.engine || server.modelMode || '',
    provider: server.provider || '', modelId: server.modelId || '', port: server.port || null,
    running, loaded, model,
    service: !!server.service,
    controllable: !server.service && !!(server.control?.start || server.command)
  };
}

/** Every registered server with its live state. */
async function listServers() {
  ensureDefaultServers();
  const servers = loadManagedServers();
  const out = [];
  for (const server of servers) out.push(await serverStatus(server));
  return out;
}

/** Frees the model's VRAM/RAM but leaves the server process running. */
async function unloadManagedModel(server) {
  const origin = new URL(server.healthUrl).origin;
  if (server.modelMode === 'strata') {
    await cancelActive({ origin, id: server.modelId, mode: 'strata' }).catch(() => false);
    // wait=1 lets PolyStrata finish the running turn instead of answering 409.
    const result = await json(origin, '/v1/unload?wait=1', {}, 180000);
    if (['unloaded', 'not loaded', 'unsupported'].includes(result?.status)) return true;
    const status = await json(origin, '/v1/status', undefined, 5000).catch(() => ({}));
    return !status?.loaded;
  }
  if (server.modelMode === 'ollama') {
    await json(origin, '/api/generate', { model: server.modelId, stream: false, keep_alive: 0 }, 120000);
    const list = await json(origin, '/api/ps', undefined, 5000).catch(() => ({ models: [] }));
    return !(list?.models || []).some(item => item.name === server.modelId || item.model === server.modelId);
  }
  return false;
}
async function stopManagedServer(server) {
  if (server.service) {
    throw new Error((server.label || server.provider) + ' er en tjeneste. Bruk «Last ut» for å frigjøre VRAM i stedet for å stoppe den.');
  }
  if (server.control && server.control.stop) {
    const result = await runControl(server, 'stop');
    if (result.code !== 0) {
      throw new Error('Kunne ikke stoppe ' + (server.label || server.provider) + ': ' + (result.err || result.out || 'ukjent feil').trim().slice(0, 300));
    }
    return;
  }
  const listeners = await portPids(server.port);
  if (!listeners.length) return;
  const pids = await portPids(server.port, server.listenerCommand || server.command, server.listenerArgs);
  if (!pids.length || listeners.some(pid => !pids.includes(pid))) {
    throw new Error('Port ' + server.port + ' brukes av en annen prosess enn den registrerte llama.cpp-serveren.');
  }
  if (server.modelMode) {
    const origin = new URL(server.healthUrl).origin;
    const model = { origin, id: server.modelId, mode: server.modelMode, label: server.label || server.provider };
    if (server.modelMode === 'strata') {
      // A stopped client can leave its turn running behind the model lock; stop it before the server is ended.
      for (let attempt = 0; attempt < 20; attempt++) {
        await cancelActive(model).catch(() => false);
        const status = await json(origin, '/v1/status', undefined, 5000).catch(() => null);
        if (!status || !(status.activity?.in_flight > 0)) break;
        await delay(250);
      }
    }
    await lifecycle(model, false, undefined, false, server.modelMode === 'strata' ? 8 : 30);
  }
  for (const pid of pids) {
    try { process.kill(pid, 'SIGTERM'); } catch {}
  }
  await delay(500);
  const still = await portPids(server.port, server.listenerCommand || server.command, server.listenerArgs);
  for (const pid of still) {
    try { await exec('taskkill.exe', ['/PID', String(pid), '/T', '/F'], { windowsHide: true, timeout: 8000 }); } catch {}
  }
  for (let i = 0; i < 20; i++) {
    const left = await portPids(server.port);
    if (!left.length) return;
    await delay(500);
  }
  throw new Error(`llama.cpp svarte fortsatt på port ${server.port} etter avlasting.`);
}

async function healthOk(url, timeout = 2000) {
  try {
    const res = await fetch(url, { redirect: 'error', signal: AbortSignal.timeout(timeout) });
    return res.ok;
  } catch { return false; }
}

async function startManagedServer(server, onProgress = () => {}) {
  if (server.control && server.control.start) {
    if (await healthOk(server.healthUrl, 1500)) return;
    onProgress('starting', server);
    const result = await runControl(server, 'start');
    if (result.code !== 0) {
      throw new Error('Kunne ikke starte ' + (server.label || server.provider) + ': ' + (result.err || result.out || 'ukjent feil').trim().slice(0, 300));
    }
    for (let attempt = 0; attempt < 120; attempt++) {
      if (await healthOk(server.healthUrl, 2000)) return;
      await delay(1000);
    }
    throw new Error((server.label || server.provider) + ' svarte ikke etter start.');
  }
  const listeners = await portPids(server.port);
  if (listeners.length) {
    const owned = await portPids(server.port, server.listenerCommand || server.command, server.listenerArgs);
    if (listeners.some(pid => !owned.includes(pid))) {
      throw new Error('Port ' + server.port + ' brukes av en annen prosess enn den registrerte llama.cpp-serveren.');
    }
    if (await healthOk(server.healthUrl, 1500)) return;
    for (let attempt = 0; attempt < 90; attempt++) {
      if (await healthOk(server.healthUrl, 1500)) return;
      if (!(await portPids(server.port, server.listenerCommand || server.command, server.listenerArgs)).length) break;
      await delay(1000);
    }
    if ((await portPids(server.port, server.listenerCommand || server.command, server.listenerArgs)).length) {
      throw new Error('Den registrerte llama.cpp-serveren svarer ikke på port ' + server.port + '.');
    }
  }
  onProgress('starting', server);
  const outLog = path.join(path.dirname(server.cwd), 'server', `managed-${server.port}.out.log`);
  const errLog = path.join(path.dirname(server.cwd), 'server', `managed-${server.port}.err.log`);
  fs.mkdirSync(path.dirname(outLog), { recursive: true });
  const out = fs.openSync(outLog, 'a');
  const err = fs.openSync(errLog, 'a');
  const child = spawn(server.command, server.args, {
    cwd: server.cwd,
    detached: true,
    stdio: ['ignore', out, err],
    windowsHide: true
  });
  let failure;
  child.once('error', error => { failure = error; });
  child.unref();
  onProgress('loading', server);
  try { fs.closeSync(out); } catch {}
  try { fs.closeSync(err); } catch {}
  for (let i = 0; i < 240; i++) { // up to ~8 min
    if (failure) throw new Error('Kunne ikke starte ' + server.provider + ': ' + failure.message);
    if (await healthOk(server.healthUrl, 2000)) return;
    const pids = await portPids(server.port);
    if (!pids.length && i > 6) {
      // process may have exited early; give it a moment then fail
      await delay(1000);
      const pids2 = await portPids(server.port);
      if (!pids2.length) break;
    }
    await delay(2000);
  }
  if (!(await healthOk(server.healthUrl, 2000))) {
    if (child.exitCode === null && child.pid) child.kill();
    throw new Error(`Kunne ikke starte ${server.provider} på port ${server.port}. Sjekk logg: ${errLog}`);
  }
}

async function switchManaged(targetModel, onProgress = () => {}) {
  const target = managedForModel(targetModel);
  if (target) {
    await startManagedServer(target, onProgress);
    if (target.modelMode) {
      // Last modellen som faktisk ble bedt om, ikke serverens pinnede modelId.
      // Uten dette lastet et bytte til en annen Ollama-modell serverens
      // standardmodell - paa alle maskiner, uansett hva brukeren valgte.
      const requested = targetModel?.id || targetModel?.modelId || target.modelId;
      await lifecycle({ origin: new URL(target.healthUrl).origin, id: requested,
        mode: target.modelMode, label: target.label || target.provider }, true, onProgress, false);
    }
  }
}

async function ensureManaged(model, onProgress) {
  const server = managedForModel(model);
  if (server) await switchManaged(model, onProgress);
}

async function json(origin, route, payload, timeout = 2000) {
  const response = await fetch(origin + route, {
    method: payload === undefined ? 'GET' : 'POST',
    headers: payload === undefined ? {} : { 'Content-Type': 'application/json' },
    body: payload === undefined ? undefined : JSON.stringify(payload),
    redirect: 'error', signal: AbortSignal.timeout(timeout)
  });
  const text = await response.text();
  let data = null;
  try { data = text ? JSON.parse(text) : {}; } catch {}
  if (!response.ok) {
    // A bare "HTTP 409" hides the server's reason ("a request is running or queued"); the apps show it to the user.
    const detail = data?.error?.message || data?.error || data?.message || text.trim().slice(0, 200);
    const error = new Error('HTTP ' + response.status + ' fra ' + origin + route + (detail ? ': ' + detail : ''));
    error.status = response.status;
    error.body = data ?? text;
    throw error;
  }
  return data ?? {};
}

/** The origin of a PolyStrata server for this model, when the model runs on one. */
function strataOrigin(model) {
  const managed = managedForModel(model);
  if (managed) {
    try { return managed.modelMode === 'strata' && managed.healthUrl ? new URL(managed.healthUrl).origin : null; }
    catch { return null; }
  }
  if (model?.mode === 'strata' && model.origin) {
    try { return new URL(model.origin).origin; } catch {}
  }
  const resident = readResident();
  if (resident?.mode === 'strata' && resident.origin && (!model?.id || resident.id === model.id)) {
    try { return new URL(resident.origin).origin; } catch {}
  }
  return null;
}

/** Stop the turn PolyStrata runs now, and those queued behind it.  False when the server has no such alias. */
async function cancelActive(model) {
  let origin = strataOrigin(model);
  if (!origin && model?.provider === 'llama.cpp') {
    // The resident file was lost or overwritten (an older bridge cleared it while the model still ran): find the
    // server that lists this model instead of guessing a port.
    const found = (await discoverLocal().catch(() => []))
      .find(item => item.id === model.id && item.mode === 'strata');
    origin = found?.origin || null;
  }
  if (!origin) return false;
  try {
    const result = await json(origin, '/v1/cancel', {}, 5000);
    return typeof result?.cancelled === 'number';
  } catch (error) {
    if (error.status === 404) return false;
    throw error;
  }
}

async function windowsListeners() {
  const script = [
    '$engines = @{}',
    'Get-CimInstance Win32_Process | ForEach-Object {',
    '  if ($_.Name -match "^ollama\\.exe$") { $engines[[int]$_.ProcessId] = "ollama" }',
    '  elseif ($_.Name -match "^llama-server.*\\.exe$") { $engines[[int]$_.ProcessId] = "llama" }',
    '  elseif ($_.Name -match "^strata.*\\.exe$" -or ($_.Name -match "^python.*\\.exe$" -and $_.CommandLine -match "strata")) { $engines[[int]$_.ProcessId] = "strata" }',
    '}',
    'Get-NetTCPConnection -State Listen | ForEach-Object { if ($engines.ContainsKey([int]$_.OwningProcess)) { "$($engines[[int]$_.OwningProcess]):$($_.LocalPort)" } }'
  ].join('\n');
  const encoded = Buffer.from(script, 'utf16le').toString('base64');
  const { stdout } = await exec('powershell.exe', ['-NoProfile', '-NonInteractive', '-EncodedCommand', encoded], {
    windowsHide: true, timeout: 6000
  });
  return [...new Set(stdout.match(/^(?:ollama|llama|strata):\d+/gm) || [])];
}

async function inspect(origin, hint) {
  const [tags, status, props, catalog] = await Promise.all([
    json(origin, '/api/tags').catch(() => null),
    json(origin, '/v1/status').catch(() => null),
    json(origin, '/props').catch(() => null),
    json(origin, '/v1/models').catch(() => null)
  ]);
  const engine = Array.isArray(tags?.models) ? 'ollama'
    : hint === 'strata' || typeof status?.auto_load === 'boolean' ? 'strata'
      : hint === 'llama' || props?.default_generation_settings || props?.role === 'router' ? 'llama' : null;
  if (!engine) return [];
  const entries = engine === 'ollama' ? tags.models : catalog?.data;
  if (!Array.isArray(entries)) return [];
  return entries.filter(item => typeof (item.id || item.name || item.model) === 'string')
    .map(item => {
      const id = item.id || item.name || item.model;
      const router = typeof item.status === 'string' || typeof item.status?.value === 'string';
      return {
        id, name: id, engine, label: engines[engine], origin,
        baseUrl: origin + '/v1', provider: 'omp-desktop-' + engine + '-' + new URL(origin).port,
        mode: engine === 'ollama' ? 'ollama' : engine === 'strata' && typeof status?.loaded === 'boolean' ? 'strata'
          : router ? 'router' : 'fixed'
      };
    });
}

async function discoverLocal() {
  const ports = new Map([[11434, 'ollama'], [8080, null], [8081, null], [8000, null], [8089, null], [8091, null]]);
  for (const item of await windowsListeners().catch(() => [])) {
    const [engine, port] = item.split(':');
    ports.set(Number(port), engine);
  }
  const results = await Promise.all([...ports].map(([port, engine]) => inspect('http://127.0.0.1:' + port, engine)));
  return results.flat();
}

function matchLocal(model, catalog) {
  if (!model) return null;
  let port;
  try {
    const url = new URL(model.baseUrl);
    if (!['localhost', '127.0.0.1', '[::1]'].includes(url.hostname)) return null;
    port = url.port || (url.protocol === 'https:' ? '443' : '80');
  } catch {}
  return catalog.find(item => item.id === model.id && (item.provider === model.provider ||
    (port && new URL(item.origin).port === port) ||
    (!port && ({ ollama: 'ollama', strata: 'strata', 'llama.cpp': 'llama' })[model.provider] === item.engine)));
}

/** Model ids differ in a tag suffix or an org prefix; compare the useful part. */
function sameModelId(a, b) {
  const norm = (value) => String(value || "").trim().toLowerCase()
    .replace(/:latest$/, "")
    .replace(/^.*\//, "");
  const left = norm(a);
  const right = norm(b);
  return !!left && left === right;
}

const servedCache = new Map();

/**
 * What a managed server is actually serving right now.
 *
 * A PolyStrata/strata server reports its loaded model on /v1/status. The bridge
 * used to read only the `loaded` flag, so it believed any loaded model was the
 * one the app asked for. Two model ids for one server then produced
 * «model not loaded; currently serving ...» on every first message, and only a
 * restart made the ids agree again.
 */
async function servedInfo(model) {
  const raw = model || {};
  let server = managedForModel(raw);
  if (!server && raw.provider) {
    // The model id may not be the server's pinned one (OMP can list two ids for
    // one server). A provider with exactly one managed server owns them all.
    const sameProvider = loadManagedServers().filter(item => item.provider === raw.provider);
    if (sameProvider.length === 1) server = sameProvider[0];
  }
  if (!server) return { known: false };
  const label = server.label || server.provider || "serveren";
  const wanted = raw.id || raw.modelId || "";
  if (server.modelMode === "strata") {
    let origin = null;
    try { origin = new URL(server.healthUrl).origin; } catch { return { known: false, label }; }
    const cached = servedCache.get(origin);
    let data = cached && Date.now() - cached.at < 5000 ? cached.data : null;
    if (!data) {
      try {
        data = await json(origin, "/v1/status", undefined, 4000);
        servedCache.set(origin, { at: Date.now(), data });
      } catch {
        return { known: false, label };
      }
    }
    const servedId = String(data?.model || "");
    if (!servedId) return { known: false, label };
    return { known: true, served: sameModelId(servedId, wanted), servedId, label };
  }
  // A pinned server serves exactly the model it was started with.
  const servedId = String(server.modelId || "");
  if (!servedId) return { known: false, label };
  return { known: true, served: sameModelId(servedId, wanted), servedId, label };
}
async function lifecycle(model, load, onProgress = () => {}, checkManaged = true, unloadAttempts = 30) {
  if (!model) return;
  const managed = checkManaged && managedForModel(model);
  if (managed) {
    if (load) await switchManaged(model, onProgress);
    else { onProgress('stopping', managed); await stopManagedServer(managed); }
    return;
  }
  const { origin, id, mode, label } = model;
  if (mode === 'fixed') {
    return;
  }
  if (mode === 'ollama') {
    const running = async () => (await json(origin, '/api/ps')).models.some(item => item.name === id || item.model === id);
    if (await running() === load) return;
    onProgress(load ? 'loading' : 'unloading', model);
    await json(origin, '/api/generate', { model: id, stream: false, keep_alive: load ? '5m' : 0 }, 180000);
    for (let attempt = 0; attempt < 12; attempt++) {
      if (await running() === load) return;
      await delay(250);
    }
    throw new Error('Ollama bekreftet ikke at modellen var ' + (load ? 'lastet.' : 'frigjort.'));
  }
  const state = async () => {
    if (mode === 'strata') return (await json(origin, '/v1/status', undefined, 5000)).loaded ? 'loaded' : 'unloaded';
    const item = (await json(origin, '/v1/models')).data.find(entry => entry.id === id);
    return item?.status?.value || item?.status;
  };
  if (mode === 'strata') {
    if (load) {
      // Only skip the load when the *requested* model is the one loaded.
      const current = await state();
      const status = await json(origin, '/v1/status', undefined, 4000).catch(() => null);
      const servedId = String(status?.model || "");
      if (current === 'loaded' && sameModelId(servedId, id)) return;
      onProgress('loading', model);
      // A turn that was just cancelled can hold the model lock for a moment; /v1/load answers 409 until it
      // releases.  Wait for that instead of failing a switch that is about to be possible.
      let lastError;
      for (let attempt = 0; attempt < 30; attempt++) {
        try {
          await json(origin, '/v1/load', {}, 180000);
          lastError = null;
          break;
        } catch (error) {
          lastError = error;
          if (error.status !== 409) throw error;
          await delay(500);
        }
      }
      if (lastError) throw lastError;
      for (let attempt = 0; attempt < 180; attempt++) {
        if (await state() === 'loaded') {
          const status = await json(origin, '/v1/status', undefined, 4000).catch(() => null);
          const servedId = String(status?.model || "");
          if (!servedId || sameModelId(servedId, id)) return;
        }
        await delay(1000);
      }
      const nowServing = await json(origin, '/v1/status', undefined, 4000).catch(() => null);
      throw new Error(label + ' bekreftet ikke at modellen var lastet'
        + (nowServing?.model ? ' (serverer ' + nowServing.model + ')' : '') + '.');
    }
    // Ask for the unload even when /v1/status says "unloaded": an engine that is still starting reports that,
    // and a turn that just began holds the model lock.  Stop that turn and retry while it releases.
    onProgress('unloading', model);
    let lastError;
    for (let attempt = 0; attempt < unloadAttempts; attempt++) {
      await cancelActive(model).catch(() => false);
      try {
        const result = await json(origin, '/v1/unload', {}, 30000);
        if (['unloaded', 'not loaded', 'unsupported'].includes(result?.status) ||
            (result?.status === undefined && await state() === 'unloaded')) return;
      } catch (error) {
        lastError = error;
        if (error.status !== 409) throw error;
      }
      await delay(500);
    }
    throw lastError || new Error(label + ' bekreftet ikke at modellen var frigjort.');
  }
  const desired = load ? 'loaded' : 'unloaded';
  if (await state() === desired) return;
  onProgress(load ? 'loading' : 'unloading', model);
  const action = load ? 'load' : 'unload';
  await json(origin, '/models/' + action, { model: id }, 180000);
  for (let attempt = 0; attempt < 180; attempt++) {
    const status = await state();
    if (status === desired) return;
    if (status === 'failed') break;
    await delay(1000);
  }
  throw new Error(label + ' bekreftet ikke at modellen var ' + (load ? 'lastet.' : 'frigjort.'));
}

async function swapMemory(previous, next, { warmOllama = true, onProgress = () => {} } = {}) {
  const warmNext = next && (warmOllama || next.mode !== 'ollama');
  const nextManaged = managedForModel(next);
  let previousUnloaded = true;
  if (previous) {
    try {
      // A cloud model needs no VRAM, so a local model that will not let go must not fail that switch.  A local
      // one does need it, and then the error is the answer.
      const managedPrevious = managedForModel(previous);
      if (managedPrevious && managedPrevious.modelMode) {
        // Free the model's VRAM/RAM but keep the server process warm: the next switch back is then fast.
        await unloadManagedModel(managedPrevious);
        onProgress('unloaded', previous);
      } else {
        await lifecycle(previous, false, onProgress, true, next ? 30 : 8);
        if (previous.mode !== 'fixed' || managedForModel(previous)) onProgress('unloaded', previous);
      }
    } catch (error) {
      if (next) throw error;
      previousUnloaded = false;
      onProgress('busy', previous);
    }
  }
  try {
    if (nextManaged) await switchManaged(nextManaged ? next : null, onProgress);
    if (warmNext && !nextManaged) await lifecycle(next, true, onProgress);
    if (warmNext && (nextManaged || next.mode !== 'fixed')) onProgress('ready', next);
  } catch (error) {
    if (previous && previousUnloaded) {
      try { await lifecycle(previous, true); }
      catch { throw new Error(error.message + ' Kunne heller ikke laste forrige modell igjen.', { cause: error }); }
    }
    throw error;
  }
  return { previousUnloaded };
}

async function managedStatus() {
  const servers = loadManagedServers();
  const resident = readResident();
  const out = [];
  for (const server of servers) {
    let running = false;
    try { running = (await portPids(server.port)).length > 0; } catch {}
    out.push({
      id: server.id || (server.provider ? server.provider + "/" + server.modelId : String(server.port)),
      name: server.label || server.name || server.modelId || String(server.port),
      provider: server.provider || "",
      modelId: server.modelId || "",
      port: server.port || null,
      running,
      resident: !!(resident && resident.modelId === server.modelId)
    });
  }
  return out;
}
module.exports = { sameModelId, servedInfo, discoverLocal, inspect, matchLocal, swapMemory, managedForModel, isManagedModel, switchManaged, ensureManaged, managedStatus, loadManagedServers, stopManagedServer, listServers, serverStatus, unloadManagedModel, ensureDefaultServers, startManagedServer,
  acquireGpu, readResident, saveResident, cancelActive, strataOrigin, gpuLeaseInfo, forceReleaseGpu, startGpuWatchdog, cancelManaged };
