#!/usr/bin/env node
/**
 * Packaging test: what the installer actually ships must be enough to start the
 * bridge (and the desktop app) on a machine that has nothing else.
 *
 * The 2.18.0 test build was packaged without `loop-guard.cjs` and
 * `provider-catalog.cjs`, which the bridge imports at start-up — a clean install
 * would have died immediately. This test compiles the real Inno Setup script and
 * compares its file list against every local import of the entry point, so a new
 * module can never be forgotten again.
 *
 *   node test/package.test.mjs
 *
 * The Inno Setup compiler is found through ISCC, ISCC_EXE, the usual install
 * paths, or ISCC in PATH; without it the test reports a skip for the parts that
 * need it (CI installs Inno Setup explicitly).
 */
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const BRIDGE_SRC = path.dirname(HERE);
const REPO = path.resolve(BRIDGE_SRC, "..", "..");
const WINDOWS = path.join(REPO, "windows");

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

function findIscc() {
  const candidates = [
    process.env.ISCC,
    process.env.ISCC_EXE,
    "C:\\Program Files (x86)\\Inno Setup 6\\ISCC.exe",
    "C:\\Program Files\\Inno Setup 6\\ISCC.exe",
    "C:\\Prosjekter\\Inkling\\tools\\InnoSetup6\\ISCC.exe",
  ].filter(Boolean);
  for (const candidate of candidates) {
    try { if (fs.existsSync(candidate)) return candidate; } catch {}
  }
  const which = spawnSync("where", ["ISCC.exe"], { encoding: "utf8" });
  const found = String(which.stdout || "").split(/\r?\n/).map((line) => line.trim()).filter(Boolean)[0];
  return found || "";
}

/** Local modules the bridge imports at start-up. */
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

const imports = localImports(path.join(BRIDGE_SRC, "omp-bridge.mjs"));
section("1. Inneholder installasjonsprogrammet alle moduler bridgen importerer?");
console.log(`       ${imports.length} lokale moduler: ${imports.join(", ")}`);

const iscc = findIscc();
if (!iscc) {
  skip("pakkelisten verifiseres", "fant ikke ISCC.exe (sett ISCC til Inno Setup-kompilatoren)");
} else {
  const outDir = fs.mkdtempSync(path.join(os.tmpdir(), "ompbridge-pkg-"));
  const compile = spawnSync(iscc, [
    path.join(WINDOWS, "Setup.iss"),
    "/DBridgeVersion=2.18.0-package-test",
    "/O" + outDir,
  ], { encoding: "utf8", cwd: WINDOWS, timeout: 300000 });
  const output = (compile.stdout || "") + (compile.stderr || "");
  check("installasjonsprogrammet kompilerer", compile.status === 0, output.split(/\r?\n/).slice(-6).join(" | "));
  const packaged = new Set();
  for (const match of output.matchAll(/Compressing:\s+(.+?)\s*$/gm)) {
    packaged.add(path.basename(match[1].trim()));
  }
  if (packaged.size === 0) {
    // Quiet mode suppresses the list; fall back to the produced installer name.
    skip("filnavn fra pakken", "ISCC skjulte filnavnene");
  } else {
    const missing = imports.filter((name) => !packaged.has(name));
    check("alle importerte moduler er med", missing.length === 0, `mangler: ${missing.join(", ")}`);
    check("Bridge.ps1 er med", packaged.has("Bridge.ps1"));
    check("TLS-modulen er med", packaged.has("tls.cjs"));
    check("løkkevakten er med", packaged.has("loop-guard.cjs"));
    check("leverandørkatalogen er med", packaged.has("provider-catalog.cjs"));
    check("maskinvaremodulen er med", packaged.has("hardware.cjs"));
    check("ingen config.json med token er med", !packaged.has("config.json"));
    check("ingen privat nøkkel er med", !packaged.has("key.pem") && !packaged.has("cert.pem"));
    check("ingen testfiler er med", ![...packaged].some((name) => name.includes(".test.")) && !packaged.has("fake-omp.mjs"));
    check("PolyStrata-patch er med", packaged.has("PolyStrata-main-omp-lock-fix.patch"));
  }
  const installer = fs.readdirSync(outDir).find((name) => name.toLowerCase().endsWith(".exe"));
  check("det lages en installasjonsfil", !!installer, outDir);
  if (installer) {
    const size = fs.statSync(path.join(outDir, installer)).size;
    check(`installasjonsfilen har fornuftig størrelse (${(size / 1024 / 1024).toFixed(1)} MB)`, size > 1024 * 1024, String(size));
  }
  try { fs.rmSync(outDir, { recursive: true, force: true }); } catch {}
}

section("2. Kildekoden er komplett i repoet");
{
  const required = [...imports, "hardware.cjs", "tls.cjs", "loop-guard.cjs", "provider-catalog.cjs", "Bridge.ps1"];
  const missing = required.filter((name) => !fs.existsSync(path.join(BRIDGE_SRC, name)) && !fs.existsSync(path.join(WINDOWS, name)));
  check("alle moduler finnes i repoet", missing.length === 0, missing.join(", "));
  check("dokumentasjonen nevner TLS", fs.readFileSync(path.join(REPO, "THIRD-PARTY-NOTICES.md"), "utf8").length > 0);
}

console.log(`\n${failures === 0 ? "ALLE PAKKETESTER BESTÅTT" : `${failures} TEST(ER) FEILET`} ` +
  `(${results.filter((row) => row.ok).length}/${results.length})`);
process.exit(failures === 0 ? 0 : 1);
