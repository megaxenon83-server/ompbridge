#!/usr/bin/env node
/**
 * Resident model record tests.
 *
 * The metrics poller (tok/s) and the cancel/status helpers need the model
 * server's origin, but the record the model registry leaves behind only
 * carries baseUrl. readResident() derives the origin from it; these tests pin
 * that down and make sure a record that already carries one is left alone.
 *
 *   node test/local-models.test.mjs
 */
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { createRequire } from "node:module";

let failures = 0;
const results = [];
function check(name, condition, detail = "") {
  results.push({ name, ok: !!condition });
  if (!condition) failures += 1;
  console.log(`${condition ? "  ok  " : "  FAIL"} ${name}${condition || !detail ? "" : ` - ${detail}`}`);
}

const dir = fs.mkdtempSync(path.join(os.tmpdir(), "omp-resident-"));
const file = path.join(dir, "desktop-gpu.json");
// The module reads the path once, so it has to be set before the require.
process.env.OMP_GPU_STATE_FILE = file;
const require = createRequire(import.meta.url);
const localModels = require("../local-models.cjs");

console.log("\n1. Origin utledes fra baseUrl");
{
  fs.writeFileSync(file, JSON.stringify({ model: { id: "caveling-2-mini-q4_k_m", baseUrl: "http://127.0.0.1:8080/v1" } }));
  const model = localModels.readResident();
  check("modellen leses", model && model.id === "caveling-2-mini-q4_k_m");
  check("origin utledes fra baseUrl", model && model.origin === "http://127.0.0.1:8080", model && model.origin);
}

console.log("\n2. En oppgitt origin overskrives ikke");
{
  fs.writeFileSync(file, JSON.stringify({
    model: { id: "m", origin: "http://127.0.0.1:9000", baseUrl: "http://127.0.0.1:8080/v1" },
  }));
  const model = localModels.readResident();
  check("origin beholdes", model && model.origin === "http://127.0.0.1:9000", model && model.origin);
}

console.log("\n3. Tomt og manglende felt");
{
  fs.writeFileSync(file, JSON.stringify({ model: { id: "m" } }));
  const model = localModels.readResident();
  check("uten baseUrl blir origin udefinert", model && model.origin === undefined, model && model.origin);
  fs.writeFileSync(file, JSON.stringify({ model: null }));
  check("null-modell gir null", localModels.readResident() === null);
  fs.rmSync(file, { force: true });
  check("manglende fil gir undefined", localModels.readResident() === undefined);
}

fs.rmSync(dir, { recursive: true, force: true });

console.log(`\n${failures === 0 ? "ALLE MODELLTESTER BESTATT" : `${failures} TEST(ER) FEILET`} ` +
  `(${results.filter((r) => r.ok).length}/${results.length})`);
process.exit(failures === 0 ? 0 : 1);
