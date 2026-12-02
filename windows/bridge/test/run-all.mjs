#!/usr/bin/env node
/**
 * Runs every bridge test suite in order and exits non-zero if any of them fails.
 *
 *   node test/run-all.mjs            # unit + protocol + install (no model needed)
 *   node test/run-all.mjs --e2e      # also the end-to-end run against real OMP
 *
 * `npm test` in this folder does the same thing wherever npm exists; this file
 * exists because the product ships Node without npm.
 */
import { spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const withE2e = process.argv.includes("--e2e");

const suites = [
  ["hardware.test.mjs", "Maskinvareklassifisering (NVIDIA/AMD/Intel/CPU)"],
  ["loop-guard.test.mjs", "Løkkevakt (enhet)"],
  ["local-models.test.mjs", "Resident modell (origin for telemetri)"],
  ["api.test.mjs", "HTTP-flate (auth, health, pairing)"],
  ["tls.test.mjs", "TLS og sertifikat-pinning"],
  ["omp-install.test.mjs", "Guidet OMP-installasjon"],
  ["package.test.mjs", "Installasjonsprogrammet (pakkeliste)"],
  ["first-run.test.mjs", "Førstegangsoppsett på ren maskin"],
  ["turn.test.mjs", "Tur-livssyklus (protokoll)"],
];
if (withE2e) suites.push(["e2e-turn.mjs", "Ende-til-ende med ekte OMP", ["--messages", "20"]]);

const summary = [];
for (const [file, title, extra = []] of suites) {
  const full = path.join(HERE, file);
  if (!fs.existsSync(full)) {
    summary.push({ title, ok: false, detail: "mangler" });
    continue;
  }
  console.log(`\n${"=".repeat(72)}\n${title} — ${file}\n${"=".repeat(72)}`);
  const started = Date.now();
  const result = spawnSync(process.execPath, [full, ...extra], { stdio: "inherit", cwd: path.dirname(HERE) });
  const seconds = Math.round((Date.now() - started) / 1000);
  summary.push({ title, ok: result.status === 0, detail: `${seconds} s`, code: result.status });
}

console.log(`\n${"=".repeat(72)}\nOPPSUMMERING\n${"=".repeat(72)}`);
let failed = 0;
for (const entry of summary) {
  if (!entry.ok) failed += 1;
  console.log(`${entry.ok ? "  ok  " : "  FAIL"} ${entry.title} (${entry.detail}${entry.code != null && !entry.ok ? `, kode ${entry.code}` : ""})`);
}
console.log(`\n${failed === 0 ? "ALLE TESTSUITER BESTÅTT" : `${failed} TESTSUITE(R) FEILET`}`);
process.exit(failed === 0 ? 0 : 1);
