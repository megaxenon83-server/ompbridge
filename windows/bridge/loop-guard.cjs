"use strict";

/** Pure loop-detection helpers, shared by the bridge and its tests. */

function normalizeWords(text) {
  return String(text || "")
    .toLowerCase()
    .replace(/[^a-zæøå0-9\s]/gi, " ")
    .split(/\s+/)
    .filter(Boolean);
}

function wordShingles(words, size = 5) {
  const out = new Set();
  for (let i = 0; i + size <= words.length; i += 1) out.add(words.slice(i, i + size).join(" "));
  return out;
}

function jaccard(a, b) {
  if (!a || !b || !a.size || !b.size) return 0;
  let shared = 0;
  for (const item of a) if (b.has(item)) shared += 1;
  return shared / (a.size + b.size - shared);
}

/**
 * A real text loop: the model repeats a long line many times, or the same big
 * block three times in a row.
 *
 * Regression: the old rule fired on a 24-character line repeated six times,
 * which happens in any long answer that quotes code, a file listing or a table —
 * and it killed productive turns after several minutes. A line now has to be
 * long (80+), repeat at least eight times AND dominate the recent output; a block
 * has to be at least 600 characters and identical three times in a row.
 */
function findRepetition(text) {
  if (typeof text !== "string" || text.length < 900) return null;
  const tail = text.slice(-9000);
  const lines = tail.split("\n").map((line) => line.trim()).filter((line) => line.length >= 80);
  if (lines.length >= 8) {
    const counts = new Map();
    for (const line of lines) counts.set(line, (counts.get(line) || 0) + 1);
    const recent = lines.slice(-60);
    for (const [line, count] of counts) {
      if (count < 8) continue;
      const share = recent.filter((entry) => entry === line).length / recent.length;
      if (share >= 0.5) return { kind: "linje", count, sample: line.slice(0, 120) };
    }
  }
  const maxPeriod = Math.min(4000, Math.floor(tail.length / 3));
  for (let period = 600; period <= maxPeriod; period += 1) {
    const a = tail.slice(-period);
    const b = tail.slice(-2 * period, -period);
    const c = tail.slice(-3 * period, -2 * period);
    if (a === b && b === c) return { kind: "blokk", count: 3, sample: a.slice(0, 120) };
  }
  return null;
}

/** Compare two disjoint 200-word blocks; returns 0..1 positional similarity. */
function compareBlocks(previous, current) {
  if (!Array.isArray(previous) || !Array.isArray(current)) return 0;
  const n = Math.min(previous.length, current.length);
  if (n < 120) return 0;
  let same = 0;
  for (let i = 0; i < n; i += 1) if (previous[previous.length - n + i] === current[current.length - n + i]) same += 1;
  return same / n;
}

/**
 * Near-duplicate blocks: the bridge feeds disjoint 200-word blocks, so a model
 * that keeps rewriting the same passage scores high while new work scores low.
 */
function findNearDuplicate(previous, current, threshold = 0.8) {
  const score = compareBlocks(previous, current);
  const hit = score >= threshold
    ? { kind: "nesten-lik", count: 3, score: Math.round(score * 100), sample: (current || []).slice(-24).join(" ").slice(0, 120) }
    : null;
  return { hit, score };
}

/** Deterministic JSON so `{a:1,b:2}` and `{b:2,a:1}` produce the same key. */
function stableStringify(value) {
  if (value === null || value === undefined) return "null";
  if (typeof value === "number" || typeof value === "boolean") return String(value);
  if (typeof value === "string") return JSON.stringify(value);
  if (Array.isArray(value)) return "[" + value.map(stableStringify).join(",") + "]";
  if (typeof value === "object") {
    return "{" + Object.keys(value).sort()
      .map((key) => JSON.stringify(key) + ":" + stableStringify(value[key]))
      .join(",") + "}";
  }
  return JSON.stringify(String(value));
}

/**
 * Identity of one tool call: the tool name plus its *real* arguments.
 *
 * OMP sends the arguments in `args` (inside `tool_execution_start`); reading
 * `input`/`arguments` instead turned every call of the same tool into an
 * identical key, so a normal project read (glob, glob, read, grep) looked like
 * a loop and the guard killed the turn. Everything the guard compares must go
 * through this function.
 */
function toolLoopKey(name, args) {
  let serialized;
  try {
    serialized = stableStringify(args === undefined ? {} : args);
  } catch {
    serialized = "{}";
  }
  if (serialized.length > 400) serialized = serialized.slice(0, 400);
  return String(name || "?") + ":" + serialized;
}

/** Same tool call four times in a row (name + normalized arguments). */
function toolLoopHit(keys, limit = 4) {
  if (!Array.isArray(keys) || keys.length < limit) return null;
  const last = keys.slice(-limit);
  if (!last.every((item) => item === last[0])) return null;
  return { kind: "verktøy", count: limit, sample: String(last[0]).slice(0, 120) };
}

module.exports = {
  normalizeWords,
  wordShingles,
  jaccard,
  compareBlocks,
  findRepetition,
  findNearDuplicate,
  stableStringify,
  toolLoopKey,
  toolLoopHit,
};