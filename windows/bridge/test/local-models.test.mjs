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

async function servedTests() {
  console.log("\n4. Modellen serveren faktisk kjører");
  {
    const http = await import("node:http");
    const server = http.createServer((req, res) => {
      if (req.url === '/v1/status') {
        res.writeHead(200, { 'Content-Type': 'application/json' });
        res.end(JSON.stringify({ service: 'strata', model: 'inkling-2-mini-polystrata', loaded: true }));
        return;
      }
      res.writeHead(404); res.end('{}');
    });
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const port = server.address().port;
    const file = path.join(os.tmpdir(), "managed-" + process.pid + ".json");
    fs.writeFileSync(file, JSON.stringify({ servers: [{
      provider: 'llama.cpp', label: 'Testserver', modelId: 'inkling-2-mini-polystrata',
      port, healthUrl: 'http://127.0.0.1:' + port + '/v1/models', modelMode: 'strata',
    }] }));
    process.env.OMP_DESKTOP_MANAGED_SERVERS = file;
    const models = require('../local-models.cjs');
    const baseUrl = 'http://127.0.0.1:' + port + '/v1';
    const served = await models.servedInfo({ provider: 'llama.cpp', id: 'inkling-2-mini-polystrata', baseUrl });
    check("riktig modell regnes som servert", served.known === true && served.served === true, JSON.stringify(served));
    const other = await models.servedInfo({ provider: 'llama.cpp', id: 'inkling-2-mini-antiloop', baseUrl });
    check("annen modell på samme server er ikke servert", other.known === true && other.served === false, JSON.stringify(other));
    check("serveren sier hvilken modell den kjører", other.servedId === "inkling-2-mini-polystrata", other.servedId);
    check("model-id-er sammenlignes uten org-prefiks", models.sameModelId("org/x", "x") === true && models.sameModelId("a", "b") === false, "");
    server.close();
    delete process.env.OMP_DESKTOP_MANAGED_SERVERS;
    fs.rmSync(file, { force: true });
  }
}

await servedTests();
console.log(`\n${failures === 0 ? "ALLE MODELLTESTER BESTATT" : `${failures} TEST(ER) FEILET`} ` +
  `(${results.filter((r) => r.ok).length}/${results.length})`);
process.exit(failures === 0 ? 0 : 1);

