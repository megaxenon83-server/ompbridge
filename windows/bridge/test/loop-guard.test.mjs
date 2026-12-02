#!/usr/bin/env node
/**
 * Loop-guard unit tests.
 *
 * The guard has to catch a model that repeats itself without ever stopping a
 * model that is writing legitimate code, and it runs on every streamed token —
 * so speed matters too. These tests pin all three properties down.
 *
 *   node test/loop-guard.test.mjs
 */
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
const guard = require("../loop-guard.cjs");

let failures = 0;
const results = [];
function check(name, condition, detail = "") {
  results.push({ name, ok: !!condition });
  if (!condition) failures += 1;
  console.log(`${condition ? "  ok  " : "  FAIL"} ${name}${condition || !detail ? "" : ` — ${detail}`}`);
}
const section = (title) => console.log(`\n${title}`);

// ---------------------------------------------------------------------------
// Exact repetition
// ---------------------------------------------------------------------------

section("1. Eksakt gjentakelse");
{
  // The detector looks for identical runs of 600+ characters, so the repeating
  // unit itself has to be at least that long.
  const block = "Modellen skriver den samme lange setningen om og om igjen uten å komme videre i oppgaven, og den fortsetter å skrive den samme setningen i det uendelige. ".repeat(6);
  const looping = block.repeat(3);
  const hit = guard.findRepetition(looping);
  check("3× samme blokk (periode ≥120) oppdages", hit?.kind === "blokk", JSON.stringify(hit));
  check("blokken rapporterer periode-sample", typeof hit?.sample === "string" && hit.sample.length > 20);
}
{
  const block = "Modellen skriver den samme lange setningen om og om igjen uten å komme videre i oppgaven, og den fortsetter å skrive den samme setningen i det uendelige. ".repeat(6);
  // Two identical blocks with different content between them are not a loop.
  const twice = "Innledning. " + block + "Mellomstykke med andre ord som beskriver noe helt annet, og som er langt nok til å bryte mønsteret mellom de to blokkene. " + block;
  check("to like blokker med ulikt innhold mellom gir ikke treff", guard.findRepetition(twice) === null);
}
{
  // A single short unit repeated forever is still a loop: the identical run is
  // far longer than 120 characters, just built from a short period.
  const short = ("  return await this.run(); ").repeat(80);
  check("kort enhet gjentatt uten variasjon oppdages", guard.findRepetition(short)?.kind === "blokk", JSON.stringify(guard.findRepetition(short)));
}
{
  // The same short expression in varied surroundings is normal code.
  const varied = Array.from({ length: 60 }, (_, i) =>
    `  if (verdi === ${i}) { return await this.run(${i}, "${"x".repeat(i % 7)}"); }`).join("\n");
  check("kort uttrykk i variert kontekst gir ikke treff", guard.findRepetition(varied) === null);
}
{
  const line = "Dette er en linje som gjentas mange ganger i svaret og den er lang nok til å telles.";
  const lines = Array.from({ length: 12 }, () => line).join("\n") + "\n";
  const hit = guard.findRepetition(lines);
  check("6+ like linjer oppdages", hit?.kind === "linje", JSON.stringify(hit));
  check("linjetelleren rapporterer antall", hit?.count >= 6, String(hit?.count));
}
{
  const line = "Dette er en linje som gjentas mange ganger i svaret og den er lang nok til å telles.";
  const lines = Array.from({ length: 5 }, () => line).join("\n") + "\n";
  check("5 like linjer gir ikke treff", guard.findRepetition(lines) === null);
}
{
  check("kort tekst (<900 tegn) sjekkes ikke", guard.findRepetition("a".repeat(800)) === null);
}

// ---------------------------------------------------------------------------
// Near-duplicate blocks
// ---------------------------------------------------------------------------

section("2. Nesten-identiske blokker");
{
  const words = [];
  for (let i = 0; i < 200; i += 1) words.push("ord" + i);
  const previous = words.slice();
  const same = words.slice();
  const result = guard.findNearDuplicate(previous, same);
  check("identiske blokker gir treff", result.hit?.kind === "nesten-lik", JSON.stringify(result));
  check("likheten er 1.0 for identiske blokker", result.score === 1, String(result.score));
}
{
  const words = [];
  for (let i = 0; i < 200; i += 1) words.push("ord" + i);
  const previous = words.slice();
  const different = words.map((_, i) => "annet" + i);
  const result = guard.findNearDuplicate(previous, different);
  check("ulike blokker gir ikke treff", result.hit === null, JSON.stringify(result));
}
{
  const words = [];
  for (let i = 0; i < 200; i += 1) words.push("ord" + i);
  const slightlyChanged = words.slice();
  for (let i = 0; i < 20; i += 1) slightlyChanged[i] = "endret" + i; // 90 % lik
  const result = guard.findNearDuplicate(words.slice(), slightlyChanged);
  check("blokk som er 90 % lik gir treff (terskel 0,80)", !!result.hit, String(result.score));
  const moreChanged = words.slice();
  for (let i = 0; i < 60; i += 1) moreChanged[i] = "endret" + i; // 70 % lik
  const below = guard.findNearDuplicate(words.slice(), moreChanged);
  check("blokk som er 70 % lik gir ikke treff", below.hit === null, String(below.score));
}
{
  check("for korte blokker sammenlignes ikke (<120 ord)", guard.compareBlocks(["a"], ["a"]) === 0);
}

// ---------------------------------------------------------------------------
// Tool loops
// ---------------------------------------------------------------------------

section("3. Verktøyløkker");
{
  const call = 'read:{"path":"src/app.kt"}';
  check("samme verktøykall 4× på rad oppdages", guard.toolLoopHit([call, call, call, call])?.kind === "verktøy");
  check("3× samme verktøykall gir ikke treff", guard.toolLoopHit([call, call, call]) === null);
  const other = 'read:{"path":"src/other.kt"}';
  check("tre like + ett annet gir ikke treff", guard.toolLoopHit([call, call, call, other]) === null);
  check("tom liste gir ikke treff", guard.toolLoopHit([]) === null);
}

// ---------------------------------------------------------------------------
// Legitimate work must never be stopped
// ---------------------------------------------------------------------------

section("4. Legitim kode og prosa skal ikke stoppes");
{
  // A realistic source file: repeated braces, indentation and imports, but no
  // repeated 120+ character block.
  const code = Array.from({ length: 120 }, (_, i) =>
    `import { modul${i} } from "./modul${i}";\n` +
    `export function funksjon${i}(verdi: number): number {\n` +
    `  if (verdi > ${i}) { return verdi * ${i + 1}; }\n` +
    `  return ${i};\n` +
    `}\n`).join("\n");
  check("stor import-/funksjonsfil gir ikke treff", guard.findRepetition(code) === null);
}
{
  // Norwegian prose with normal punctuation and formatting.
  const prose = Array.from({ length: 40 }, (_, i) =>
    `Avsnitt ${i}: Dette avsnittet handler om noe annet enn det forrige, og det er poenget. ` +
    `Vi forklarer hvorfor løsningen ble valgt, hva den koster, og hva som gjenstår.`).join("\n\n");
  check("vanlig prosa gir ikke treff", guard.findRepetition(prose) === null);
}
{
  // A long JSON/tool result: very repetitive structurally, but not identical
  // 120-character blocks.
  const json = JSON.stringify(Array.from({ length: 300 }, (_, i) => ({ id: i, navn: "element" + i, ok: true })));
  check("stort JSON-svar gir ikke treff", guard.findRepetition(json) === null);
}
{
  check("normalisering beholder æøå og fjerner tegn",
    guard.normalizeWords("Hæ? Øl og Ål!").join(" ") === "hæ øl og ål");
}

section("6. Tekstgjentakelse: bare ekte løkker");
{
  // A long answer that quotes code or a file listing repeats lines; that is not a loop.
  const longLine = '- "res://assets/audio/explosion_impact_heavy_01.ogg" er lastet i AudioManager.gd';
  const paragraphs = [];
  for (let i = 0; i < 12; i += 1) {
    paragraphs.push(`Avsnitt ${i}: dette er en helt vanlig forklaring på hvordan koden henger sammen, med nok tekst til å være realistisk.`);
    if (i % 2 === 0) paragraphs.push(longLine);
  }
  const busy = paragraphs.join("\n");
  check("gjentatte linjer i en lang forklaring er ikke en løkke", guard.findRepetition(busy) === null);
}
{
  // The same long line eight times in a row *is* a loop.
  const line = "Dette er nøyaktig den samme lange linjen som modellen skriver om og om igjen i stedet for å fullføre oppgaven sin.";
  const looping = Array.from({ length: 10 }, () => line).join("\n");
  const hit = guard.findRepetition(looping);
  check("samme lange linje mange ganger oppdages", hit?.kind === "linje", JSON.stringify(hit));
}
{
  // A short line repeated a lot carries no signal (tables, fences, bullets).
  const short = Array.from({ length: 30 }, () => "| --- | --- |").join("\n");
  check("korte linjer alene utløser ikke vakten", guard.findRepetition(short) === null);
}
{
  // 600+ characters repeated three times in a row is a hard loop.
  const big = "Modellen gjentar en hel seksjon med tekst, og denne seksjonen er lang nok til at tre like på rad ikke kan være tilfeldig. ".repeat(6);
  const looping = (big + "\n").repeat(3);
  const hit = guard.findRepetition(looping);
  check("stor blokk tre ganger oppdages", hit?.kind === "blokk", JSON.stringify(hit));
}

// ---------------------------------------------------------------------------
// Performance: this runs per streamed token
// ---------------------------------------------------------------------------

section("5. Ytelse");
{
  const block = "Dette er en gjentatt blokk som skal oppdages av løkkevakten i bridgen. ";
  const looping = block.repeat(40);
  const started = process.hrtime.bigint();
  for (let i = 0; i < 50; i += 1) guard.findRepetition(looping);
  const exactMs = Number(process.hrtime.bigint() - started) / 1e6 / 50;
  check(`eksakt sjekk under 1 ms per kall (${exactMs.toFixed(3)} ms)`, exactMs < 1, `${exactMs.toFixed(3)} ms`);

  const words = [];
  for (let i = 0; i < 200; i += 1) words.push("ord" + i);
  const startedNear = process.hrtime.bigint();
  for (let i = 0; i < 200; i += 1) guard.findNearDuplicate(words, words.map((w) => w));
  const nearMs = Number(process.hrtime.bigint() - startedNear) / 1e6 / 200;
  check(`nesten-lik-sjekk under 1 ms per kall (${nearMs.toFixed(3)} ms)`, nearMs < 1, `${nearMs.toFixed(3)} ms`);
}

console.log(`\n${failures === 0 ? "ALLE LØKKEVAKT-TESTER BESTÅTT" : `${failures} TEST(ER) FEILET`} ` +
  `(${results.filter((r) => r.ok).length}/${results.length})`);
process.exit(failures === 0 ? 0 : 1);
