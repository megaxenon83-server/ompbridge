#!/usr/bin/env node
/**
 * Create a GitHub release, upload the built artifacts and verify that every
 * published file can be downloaded again.
 *
 *   node scripts/publish-release.mjs \
 *     --version 2.18.0 --tag omp-bridge-2.18.0 \
 *     --dir "C:\Prosjekter\Inkling\release\2.18.0" \
 *     --title "OMP Suite 2.18.0 – sesjonen låser seg ikke lenger" \
 *     --notes release-notes.md [--dry-run]
 *
 * The token is never written anywhere: it is taken from GH_TOKEN/GITHUB_TOKEN or
 * from the credential helper git already uses for github.com.
 */
import fs from "node:fs";
import path from "node:path";
import https from "node:https";
import { spawnSync } from "node:child_process";

const args = process.argv.slice(2);
function arg(name, fallback = "") {
  const index = args.indexOf("--" + name);
  return index >= 0 && args[index + 1] ? args[index + 1] : fallback;
}
const VERSION = arg("version");
const TAG = arg("tag", `omp-bridge-${VERSION}`);
const DIR = arg("dir");
const TITLE = arg("title", `OMP Suite ${VERSION}`);
const NOTES = arg("notes");
const DRY = args.includes("--dry-run");
if (!VERSION || !DIR || !NOTES) {
  console.error("Bruk: --version <x.y.z> --dir <release-mappe> --notes <fil.md> [--tag] [--title] [--dry-run]");
  process.exit(2);
}

function token() {
  for (const key of ["GH_TOKEN", "GITHUB_TOKEN", "GH_PAT"]) {
    if (process.env[key]) return process.env[key].trim();
  }
  // Fail fast instead of opening a credential prompt: GIT_ASKPASS=echo answers
  // immediately with nothing, and the terminal prompt is disabled.
  const result = spawnSync("git", ["credential", "fill"], {
    input: "protocol=https\nhost=github.com\n\n",
    encoding: "utf8",
    timeout: 20000,
    env: { ...process.env, GIT_TERMINAL_PROMPT: "0", GCM_INTERACTIVE: "never", GIT_ASKPASS: "echo" },
  });
  const line = (result.stdout || "").split(/\r?\n/).find((entry) => entry.startsWith("password="));
  return line ? line.slice("password=".length).trim() : "";
}

function run(command, commandArgs, options = {}) {
  const result = spawnSync(command, commandArgs, { encoding: "utf8", ...options });
  if (result.status !== 0) {
    throw new Error(`${command} ${commandArgs.join(" ")} feilet: ${(result.stderr || result.stdout || "").trim().slice(0, 400)}`);
  }
  return (result.stdout || "").trim();
}

const AUTH = token();
if (!AUTH) {
  console.error("Fant ingen GitHub-token (GH_TOKEN eller git credential).");
  process.exit(2);
}

const remote = run("git", ["remote", "get-url", "origin"]);
const match = remote.match(/github\.com[:/]([^/]+)\/([^/.]+)(?:\.git)?$/);
if (!match) {
  console.error(`Kunne ikke lese eier/repo fra remote: ${remote}`);
  process.exit(2);
}
const [, OWNER, REPO] = match;

function api(method, route, body, { host = "api.github.com", contentType = "application/json" } = {}) {
  return new Promise((resolve, reject) => {
    const payload = body == null ? null : contentType === "application/json" ? Buffer.from(JSON.stringify(body)) : body.stream;
    const request = https.request({
      host, method, path: route,
      headers: {
        "user-agent": "omp-suite-release",
        authorization: `Bearer ${AUTH}`,
        accept: "application/vnd.github+json",
        ...(payload ? { "content-type": contentType, "content-length": payload.length } : {}),
      },
    }, (response) => {
      const chunks = [];
      response.on("data", (chunk) => chunks.push(chunk));
      response.on("end", () => {
        const text = Buffer.concat(chunks).toString("utf8");
        let parsed = null;
        try { parsed = text ? JSON.parse(text) : null; } catch { parsed = { raw: text }; }
        if (response.statusCode >= 200 && response.statusCode < 300) return resolve(parsed);
        reject(Object.assign(new Error(`HTTP ${response.statusCode} på ${method} ${route}: ${text.slice(0, 300)}`), { status: response.statusCode, body: parsed }));
      });
    });
    request.on("error", reject);
    if (payload) {
      if (body.streamPath) fs.createReadStream(body.streamPath).pipe(request);
      else request.end(payload);
    } else request.end();
  });
}

function uploadAsset(releaseId, file) {
  const size = fs.statSync(file).size;
  return new Promise((resolve, reject) => {
    const request = https.request({
      host: "uploads.github.com",
      method: "POST",
      path: `/repos/${OWNER}/${REPO}/releases/${releaseId}/assets?name=${encodeURIComponent(path.basename(file))}`,
      headers: {
        "user-agent": "omp-suite-release",
        authorization: `Bearer ${AUTH}`,
        accept: "application/vnd.github+json",
        "content-type": "application/octet-stream",
        "content-length": size,
      },
    }, (response) => {
      const chunks = [];
      response.on("data", (chunk) => chunks.push(chunk));
      response.on("end", () => {
        const text = Buffer.concat(chunks).toString("utf8");
        if (response.statusCode >= 200 && response.statusCode < 300) return resolve(JSON.parse(text));
        reject(Object.assign(new Error(`Opplasting av ${path.basename(file)} feilet (HTTP ${response.statusCode}): ${text.slice(0, 300)}`),
          { status: response.statusCode }));
      });
    });
    request.on("error", reject);
    fs.createReadStream(file).pipe(request);
  });
}

function head(url) {
  return new Promise((resolve, reject) => {
    https.get(url, { headers: { "user-agent": "omp-suite-release" } }, (response) => {
      if (response.statusCode >= 300 && response.statusCode < 400 && response.headers.location) {
        response.resume();
        head(response.headers.location).then(resolve, reject);
        return;
      }
      const length = Number(response.headers["content-length"] || 0);
      response.resume();
      resolve({ status: response.statusCode, length });
    }).on("error", reject);
  });
}

const notesBody = fs.readFileSync(NOTES, "utf8");
const assets = fs.readdirSync(DIR)
  .filter((name) => !name.toLowerCase().endsWith(".md"))
  .map((name) => path.join(DIR, name))
  .sort();
if (!assets.length) {
  console.error(`Ingen filer å publisere i ${DIR}`);
  process.exit(2);
}
for (const file of assets) {
  const size = fs.statSync(file).size;
  if (size < 1024 && !/^sha256sums/i.test(path.basename(file))) {
    console.warn(`Advarsel: ${path.basename(file)} er bare ${size} byte`);
  }
}

console.log(`Repo: ${OWNER}/${REPO}`);
console.log(`Utgivelse: ${TITLE} (tag ${TAG})`);
console.log(`Filer: ${assets.map((file) => path.basename(file)).join(", ")}`);
if (DRY) {
  console.log("--dry-run: stopper før GitHub-kall.");
  process.exit(0);
}

// 1. Tag the current commit and push it, so the source archive matches the build.
const localTags = run("git", ["tag", "--list", TAG]);
if (!localTags) {
  run("git", ["tag", "-a", TAG, "-m", TITLE]);
  console.log(`Laget tag ${TAG} på ${run("git", ["rev-parse", "--short", "HEAD"])}`);
}
const HEAD_SHA = run("git", ["rev-parse", "HEAD"]);
if (args.includes("--push")) {
  const pushUrl = `https://x-access-token:${AUTH}@github.com/${OWNER}/${REPO}.git`;
  const branch = run("git", ["rev-parse", "--abbrev-ref", "HEAD"]);
  console.log(`Pusher ${branch} → main og tag ${TAG} …`);
  run("git", ["-c", "credential.helper=", "push", pushUrl, `HEAD:refs/heads/main`], { env: { ...process.env, GIT_TERMINAL_PROMPT: "0" } });
  run("git", ["-c", "credential.helper=", "push", pushUrl, `refs/tags/${TAG}`], { env: { ...process.env, GIT_TERMINAL_PROMPT: "0" } });
  console.log("Push fullført.");
}
console.log(`Utgivelsen peker på commit ${HEAD_SHA.slice(0, 7)} (tag ${TAG})`);

// 2. Create the release (or reuse it when it already exists).
let release = null;
try {
  release = await api("GET", `/repos/${OWNER}/${REPO}/releases/tags/${TAG}`);
  console.log(`Fant eksisterende utgivelse ${release.html_url}`);
} catch (error) {
  if (error.status !== 404) throw error;
}
if (!release) {
  release = await api("POST", `/repos/${OWNER}/${REPO}/releases`, {
    tag_name: TAG,
    target_commitish: HEAD_SHA,
    name: TITLE,
    body: notesBody,
    draft: false,
    prerelease: false,
    make_latest: "true",
  });
  console.log(`Opprettet utgivelse: ${release.html_url}`);
} else {
  release = await api("PATCH", `/repos/${OWNER}/${REPO}/releases/${release.id}`, {
    name: TITLE, body: notesBody, draft: false, prerelease: false, make_latest: "true",
  });
  console.log("Oppdaterte utgivelsesteksten.");
}

// 3. Upload every asset that is not there yet, and refresh ones whose size differs.
const existing = new Map((release.assets || []).map((asset) => [asset.name, asset]));
for (const file of assets) {
  const name = path.basename(file);
  const size = fs.statSync(file).size;
  const current = existing.get(name);
  if (current && current.size === size) {
    console.log(`  = ${name} (allerede lastet opp)`);
    continue;
  }
  if (current) {
    await api("DELETE", `/repos/${OWNER}/${REPO}/releases/assets/${current.id}`);
    console.log(`  - ${name} (erstattet)`);
  }
  const uploaded = await uploadAsset(release.id, file);
  console.log(`  + ${name} (${(size / 1024 / 1024).toFixed(1)} MB)`);
  existing.set(name, uploaded);
}

// 4. Verify that every published asset really downloads.
const fresh = await api("GET", `/repos/${OWNER}/${REPO}/releases/${release.id}`);
let failed = 0;
console.log("\nKontrollerer nedlasting:");
for (const asset of fresh.assets) {
  const local = assets.find((file) => path.basename(file) === asset.name);
  const localSize = local ? fs.statSync(local).size : -1;
  const check = await head(asset.browser_download_url);
  const ok = check.status === 200 && (check.length === localSize || check.length === 0);
  if (!ok) failed += 1;
  console.log(`  ${ok ? "ok" : "FEIL"} ${asset.name}: HTTP ${check.status}, ${check.length} byte (lokal ${localSize})`);
}
console.log(`\nUtgivelse: ${release.html_url}`);
console.log(`Tag: ${TAG}`);
console.log(`Nedlastinger: https://github.com/${OWNER}/${REPO}/releases/download/${TAG}/`);
process.exit(failed === 0 ? 0 : 1);
