#!/usr/bin/env node
/**
 * A stand-in for `omp --mode rpc`.
 *
 * The bridge speaks OMP's newline-delimited JSON protocol over stdin/stdout, so
 * the whole turn lifecycle can be tested deterministically without a model, a
 * GPU or the real agent: this process answers just enough RPCs and replays the
 * frame sequences (including the ugly ones: hangs, duplicate terminal frames,
 * terminal frames that arrive before the prompt was acknowledged).
 *
 * The scenario is chosen by a tag in the prompt text: [fast], [slow], [hang],
 * [late-ack], [straggler], [tool], [error], [abort-ignore].
 *
 * Run directly for a smoke test:  node fake-omp.mjs --cwd . --session-dir .
 */
import fs from "node:fs";
import os from "node:os";
import path from "node:path";

const argv = process.argv.slice(2);
const argValue = (name, fallback = "") => {
  const index = argv.indexOf(name);
  return index >= 0 && argv[index + 1] ? argv[index + 1] : fallback;
};

const cwd = argValue("--cwd", process.cwd());
// The bridge passes its own --session-dir; writing the transcript there is what
// makes the fake appear in GET /api/sessions like the real agent.
const sessionRoot = argValue("--session-dir", path.join(os.tmpdir(), `fake-omp-${process.pid}`));
const sessionDir = path.join(sessionRoot, `fake-${process.pid}`);
const sessionFile = path.join(sessionDir, "session.jsonl");
fs.mkdirSync(sessionDir, { recursive: true });
// Same shape as a real OMP transcript: the bridge derives cwd and title from it,
// and the clients list it like any other conversation.
fs.writeFileSync(sessionFile,
  JSON.stringify({ type: "session", cwd, id: `fake-${process.pid}` }) + "\n" +
  JSON.stringify({ type: "title", title: "Fake samtale" }) + "\n");

const logFile = process.env.FAKE_OMP_LOG || "";
function trace(message) {
  if (!logFile) return;
  try { fs.appendFileSync(logFile, `${Date.now()} ${message}\n`); } catch { /* ignore */ }
}

let busy = false;
let aborted = false;
let messageCount = 0;
// Each prompt/abort starts a new generation. Timers scheduled by an older
// generation are dropped instead of leaking their frames into the next turn —
// the same straggler problem the bridge has to survive.
let generation = 0;
const timers = new Set();

const out = (frame) => process.stdout.write(JSON.stringify(frame) + "\n");
const respond = (id, data = {}) => out({ type: "response", id, success: true, data });
const emit = (frame) => out(frame);

function later(ms, fn) {
  const owner = generation;
  const timer = setTimeout(() => {
    timers.delete(timer);
    if (owner !== generation) return;
    if (!aborted || fn.force) fn();
  }, ms);
  timers.add(timer);
  return timer;
}

function resetAborted(ms) {
  const timer = setTimeout(() => { timers.delete(timer); aborted = false; }, ms);
  timers.add(timer);
}

/** Stop generating for the current turn, keeping only the terminal stragglers. */
function stopGeneration() {
  generation += 1;
  for (const timer of timers) clearTimeout(timer);
  timers.clear();
}

function appendSession(role, text) {
  try {
    const content = role === "assistant" ? [{ type: "text", text }] : text;
    fs.appendFileSync(sessionFile, JSON.stringify({ type: "message", timestamp: Date.now(),
      message: { role, content, timestamp: Date.now() } }) + "\n");
    messageCount += 1;
  } catch { /* best effort */ }
}

/** A normal answer: start, stream, finish, settle. */
function runTurn(tag, options = {}) {
  const count = options.count ?? 4;
  const gap = options.gap ?? 25;
  busy = true;
  emit({ type: "agent_start" });
  later(5, () => emit({ type: "message_start", messageId: "a1", message: { role: "assistant", content: [] } }));
  const pieces = [];
  for (let i = 0; i < count; i += 1) {
    const piece = `ord${i} `;
    pieces.push(piece);
    later(20 + i * gap, () => emit({
      type: "message_update", messageId: "a1",
      assistantMessageEvent: { type: "text_delta", delta: piece, contentIndex: 0 },
    }));
  }
  later(20 + count * gap + 20, () => {
    emit({ type: "message_end", messageId: "a1",
      message: { role: "assistant", content: [{ type: "text", text: pieces.join("") }], stopReason: "end" } });
    appendSession("assistant", pieces.join(""));
  });
  if (options.hang) return;
  later(20 + count * gap + 40, () => {
    busy = false;
    emit({ type: "prompt_result", status: "ok", sessionSettled: true });
    emit({ type: "session_settled" });
    if (tag) trace(`settled ${tag}`);
  });
}

function tokenTurn() {
  busy = true;
  emit({ type: "agent_start" });
  emit({ type: "tool_execution_start", toolCallId: "t1", toolName: "read", args: { path: "README.md" } });
  emit({ type: "tool_execution_end", toolCallId: "t1", toolName: "read", isError: false, result: { content: "ok" } });
  emit({ type: "message_start", messageId: "a2", message: { role: "assistant", content: [] } });
  emit({ type: "message_update", messageId: "a2",
    assistantMessageEvent: { type: "text_delta", delta: "Ferdig", contentIndex: 0 } });
  emit({ type: "message_end", messageId: "a2",
    message: { role: "assistant", content: [{ type: "text", text: "Ferdig" }], stopReason: "end" } });
  busy = false;
  emit({ type: "prompt_result", status: "ok", sessionSettled: true });
  emit({ type: "session_settled" });
}

function handlePrompt(frame) {
  const message = String(frame.message || "");
        const tag = (message.match(/\[(text-long|think-repeat|text-loop|tool-loop|tool-many|fast|slow|hang|late-ack|straggler|tool|error|quiet|loop|abort-echo|prefill)\]/) || [])[1] || "fast";
  trace(`prompt ${tag}`);
  stopGeneration();
  aborted = false;
  appendSession("user", message);
  switch (tag) {
    case "hang":
      // Accept the prompt and then produce nothing at all. The bridge must
      // notice the silence without a hard wall-clock limit.
      respond(frame.id, { agentInvoked: true });
      runTurn(tag, { hang: true });
      break;
    case "late-ack":
      // A terminal frame from the previous turn arrives *before* OMP
      // acknowledges this one. It must be ignored, not settle the new turn.
      emit({ type: "agent_end", isTerminal: true });
      emit({ type: "session_settled" });
      later(600, () => {
        respond(frame.id, { agentInvoked: true });
        runTurn(tag);
      });
      break;
    case "straggler":
      respond(frame.id, { agentInvoked: true });
      runTurn(tag);
      // A second, late batch of frames after the turn is settled: an old
      // agent_start/agent_end pair that must not resurrect or re-end anything.
      later(500, () => emit({ type: "agent_start" }));
      later(560, () => emit({ type: "message_update", messageId: "old",
        assistantMessageEvent: { type: "text_delta", delta: "GAMMEL", contentIndex: 0 } }));
      later(640, () => emit({ type: "agent_end", isTerminal: true }));
      later(700, () => emit({ type: "session_settled" }));
      break;
    case "abort-echo":
      // The window between abort and the next prompt: OMP acknowledges the new
      // prompt and then sends the *previous* turn's terminal frames a few
      // milliseconds later. Those must not end the new turn.
      respond(frame.id, { agentInvoked: true });
      later(80, () => { emit({ type: "agent_end", isTerminal: true }); emit({ type: "session_settled" }); });
      later(160, () => runTurn(tag));
      break;
    case "tool":
      respond(frame.id, { agentInvoked: true });
      later(20, tokenTurn);
      break;
    case "loop": {
      // Repeats a 130-character block forever and never ends the turn: only the
      // loop guard can settle this one.
      respond(frame.id, { agentInvoked: true });
      busy = true;
      emit({ type: "agent_start" });
      emit({ type: "message_start", messageId: "loop", message: { role: "assistant", content: [] } });
      const line = "Dette er en gjentatt blokk som skal stoppes av løkkevakten i bridgen, og den er lang nok til å telle. ";
      for (let i = 0; i < 20; i += 1) {
        later(300 * i + 50, () => emit({
          type: "message_update", messageId: "loop",
          assistantMessageEvent: { type: "text_delta", delta: line, contentIndex: 0 },
        }));
      }
      break;
    }
    case "tool-loop": {
      // Same tool AND same arguments four times: this is a real loop.
      respond(frame.id, { agentInvoked: true });
      busy = true;
      emit({ type: "agent_start" });
      emit({ type: "message_start", messageId: "tl", message: { role: "assistant", content: [] } });
      for (let i = 0; i < 5; i += 1) {
        later(120 * i + 60, () => {
          const id = "tl-" + i;
          emit({ type: "tool_execution_start", toolCallId: id, toolName: "glob", args: { path: ".", pattern: "**/*.gd" } });
          emit({ type: "tool_execution_end", toolCallId: id, toolName: "glob", isError: false, result: { content: "x" } });
        });
      }
      break;
    }
    case "tool-many": {
      // Same tool, different arguments: normal project reading, never a loop.
      respond(frame.id, { agentInvoked: true });
      busy = true;
      emit({ type: "agent_start" });
      emit({ type: "message_start", messageId: "tm", message: { role: "assistant", content: [] } });
      const paths = ["scripts", "assets", "scenes", "project.godot", "README.md", "main.gd"];
      paths.forEach((path, i) => {
        later(120 * i + 60, () => {
          const id = "tm-" + i;
          emit({ type: "tool_execution_start", toolCallId: id, toolName: "glob", args: { path } });
          emit({ type: "tool_execution_end", toolCallId: id, toolName: "glob", isError: false, result: { content: path } });
        });
      });
      later(120 * paths.length + 200, () => {
        emit({ type: "message_update", messageId: "tm",
          assistantMessageEvent: { type: "text_delta", delta: "Ferdig lest.", contentIndex: 0 } });
        emit({ type: "message_end", messageId: "tm",
          message: { role: "assistant", content: [{ type: "text", text: "Ferdig lest." }], stopReason: "end" } });
        emit({ type: "agent_end", isTerminal: true });
        emit({ type: "session_settled" });
      });
      break;
    }
    case "text-long": {
      // A long, busy answer that quotes a file listing: one line repeats six
      // times. That used to kill the turn; it must not.
      respond(frame.id, { agentInvoked: true });
      busy = true;
      emit({ type: "agent_start" });
      emit({ type: "message_start", messageId: "tl2", message: { role: "assistant", content: [] } });
      const quoted = '- "res://assets/audio/explosion_impact_heavy_01.ogg" lastet i AudioManager.gd';
      const parts = [];
      for (let i = 0; i < 10; i += 1) {
        parts.push(`Avsnitt ${i}: dette er en helt vanlig forklaring med nok tekst til å være realistisk for en lang oppgave.`);
        if (i % 2 === 0) parts.push(quoted);
      }
      const body = parts.join("\n");
      later(120, () => emit({
        type: "message_update", messageId: "tl2",
        assistantMessageEvent: { type: "text_delta", delta: body, contentIndex: 0 },
      }));
      later(400, () => {
        emit({ type: "message_end", messageId: "tl2",
          message: { role: "assistant", content: [{ type: "text", text: body }], stopReason: "end" } });
        emit({ type: "agent_end", isTerminal: true });
        emit({ type: "session_settled" });
      });
      break;
    }
    case "think-repeat": {
      // Reasoning is allowed to repeat itself; only the answer is checked.
      respond(frame.id, { agentInvoked: true });
      busy = true;
      emit({ type: "agent_start" });
      emit({ type: "message_start", messageId: "tr2", message: { role: "assistant", content: [] } });
      const thought = "Jeg må sjekke hvilke filer som finnes i prosjektet før jeg leser dem, og deretter lese dem i riktig rekkefølge. ";
      for (let i = 0; i < 14; i += 1) {
        later(60 * i + 40, () => emit({
          type: "message_update", messageId: "tr2",
          assistantMessageEvent: { type: "thinking_delta", delta: thought, contentIndex: 0 },
        }));
      }
      later(1200, () => {
        emit({ type: "message_update", messageId: "tr2",
          assistantMessageEvent: { type: "text_delta", delta: "Ferdig tenkt.", contentIndex: 1 } });
        emit({ type: "message_end", messageId: "tr2",
          message: { role: "assistant", content: [{ type: "text", text: "Ferdig tenkt." }], stopReason: "end" } });
        emit({ type: "agent_end", isTerminal: true });
        emit({ type: "session_settled" });
      });
      break;
    }
    case "text-loop": {
      // The answer itself repeats one big block until it is stopped.
      respond(frame.id, { agentInvoked: true });
      busy = true;
      emit({ type: "agent_start" });
      emit({ type: "message_start", messageId: "tl3", message: { role: "assistant", content: [] } });
      const chunk = "Modellen skriver den samme seksjonen med tekst om og om igjen, og denne seksjonen er lang nok til at tre like på rad ikke kan være tilfeldig. ".repeat(7);
      for (let i = 0; i < 4; i += 1) {
        later(300 * i + 100, () => emit({
          type: "message_update", messageId: "tl3",
          assistantMessageEvent: { type: "text_delta", delta: chunk + "\n", contentIndex: 0 },
        }));
      }
      // The loop still ends with a message; the guard must catch it either while
      // streaming or when the message completes.
      later(1500, () => emit({
        type: "message_end", messageId: "tl3",
        message: { role: "assistant", content: [{ type: "text", text: chunk }], stopReason: "end" },
      }));
      // Leave the fake ready for the next prompt: the bridge has already settled
      // this turn, so these frames are stragglers there.
      later(1700, () => {
        busy = false;
        emit({ type: "agent_end", isTerminal: true });
        emit({ type: "session_settled" });
      });
      break;
    }
    case "error":
      respond(frame.id, { agentInvoked: true });
      emit({ type: "agent_start" });
      later(20, () => {
        busy = false;
        emit({ type: "prompt_error", error: "Modellen feilet (test)" });
      });
      break;
    case "quiet":
      // Accepted, no frames at all, and no terminal frame: models a provider
      // that never answers. Used for the "hang" path with a short budget.
      respond(frame.id, { agentInvoked: true });
      busy = true;
      emit({ type: "agent_start" });
      break;
    case "prefill":
      // Long prefill: the assistant message has started but no token has been
      // produced yet. This is silent by design for as long as the model needs,
      // so a second prompt must not clear it as stale before the hang budget.
      respond(frame.id, { agentInvoked: true });
      busy = true;
      emit({ type: "agent_start" });
      later(10, () => emit({ type: "message_start", messageId: "pf", message: { role: "assistant", content: [] } }));
      break;
    case "slow":
      respond(frame.id, { agentInvoked: true });
      runTurn(tag, { count: 30, gap: 60 });
      break;
    default:
      respond(frame.id, { agentInvoked: true });
      runTurn(tag);
      break;
  }
}

function state() {
  return {
    sessionFile,
    sessionId: "fake-session",
    sessionName: "Fake samtale",
    model: { provider: "test", id: "fake-1", name: "Fake 1", contextWindow: 128000 },
    thinkingLevel: "medium",
    isStreaming: busy,
    isCompacting: false,
    messageCount,
    isSettled: !busy,
    todoPhases: [],
    contextUsage: { tokens: 100, contextWindow: 128000 },
  };
}

let buffer = "";
function onLine(line) {
  const trimmed = line.trim();
  if (!trimmed) return;
  let frame;
  try { frame = JSON.parse(trimmed); } catch { return; }
  switch (frame.type) {
    case "prompt":
      handlePrompt(frame);
      return;
    case "abort":
      aborted = true;
      busy = false;
      trace("abort");
      stopGeneration();
      respond(frame.id, {});
      // Real OMP emits its terminal frames after the abort response; the bridge
      // has already settled the turn, so these are stragglers. Plain timers so
      // stopGeneration() cannot cancel them.
      setTimeout(() => { emit({ type: "agent_end", isTerminal: true }); emit({ type: "session_settled" }); }, 60);
      resetAborted(200);
      return;
    case "get_state":
      respond(frame.id, state());
      return;
    case "get_available_models":
      respond(frame.id, { models: [{ provider: "test", id: "fake-1", name: "Fake 1", contextWindow: 128000 }] });
      return;
    case "new_session":
      busy = false;
      respond(frame.id, {});
      return;
    case "switch_session":
      respond(frame.id, {});
      return;
    case "branch":
      respond(frame.id, { text: "forrige melding" });
      return;
    case "set_model":
      respond(frame.id, { provider: "test", id: "fake-1", name: "Fake 1" });
      return;
    case "stop":
      process.exit(0);
      return;
    default:
      if (frame.id) respond(frame.id, {});
      return;
  }
}

process.stdin.setEncoding("utf8");
process.stdin.on("data", (chunk) => {
  buffer += chunk;
  let index;
  while ((index = buffer.indexOf("\n")) >= 0) {
    const line = buffer.slice(0, index);
    buffer = buffer.slice(index + 1);
    onLine(line);
  }
});
process.stdin.on("end", () => process.exit(0));
process.on("SIGTERM", () => process.exit(0));

trace(`started cwd=${cwd}`);
out({ type: "ready", protocolVersion: 2 });
