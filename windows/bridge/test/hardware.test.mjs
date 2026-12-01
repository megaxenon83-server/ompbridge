#!/usr/bin/env node
/**
 * Hardware classification tests.
 *
 * The products must behave sensibly on whatever graphics card a stranger's PC
 * has, so the vendor detection and the "recommended engine" answer are pinned
 * down here with real-world adapter names from NVIDIA, AMD, Intel, laptops with
 * switchable graphics, ARM machines and VMs.
 *
 *   node test/hardware.test.mjs
 */
import { createRequire } from "node:module";
import path from "node:path";
import { fileURLToPath } from "node:url";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const require = createRequire(import.meta.url);
const hardware = require(path.join(HERE, "..", "hardware.cjs"));

let failures = 0;
const results = [];
function check(name, condition, detail = "") {
  results.push({ name, ok: !!condition });
  if (!condition) failures += 1;
  console.log(`${condition ? "  ok  " : "  FAIL"} ${name}${condition || !detail ? "" : ` — ${detail}`}`);
}
const section = (title) => console.log(`\n${title}`);

section("1. Leverandørgjenkjenning (ekte kortnavn)");
const cases = [
  ["NVIDIA GeForce RTX 4080", "nvidia"],
  ["NVIDIA GeForce RTX 3060 Laptop GPU", "nvidia"],
  ["NVIDIA Quadro RTX 4000", "nvidia"],
  ["NVIDIA Tesla T4", "nvidia"],
  ["NVIDIA GeForce GTX 1660 SUPER", "nvidia"],
  ["AMD Radeon RX 7900 XTX", "amd"],
  ["AMD Radeon(TM) Graphics", "amd"],
  ["AMD Radeon Pro W6800", "amd"],
  ["AMD Instinct MI210", "amd"],
  ["ATI FirePro V3900 (FireGL)", "amd"],
  ["Intel(R) Arc(TM) A770 Graphics", "intel"],
  ["Intel(R) Iris(R) Xe Graphics", "intel"],
  ["Intel(R) UHD Graphics 630", "intel"],
  ["Intel(R) HD Graphics 4600", "intel"],
  ["Microsoft Basic Display Adapter", "virtual"],
  ["Microsoft Remote Display Adapter", "virtual"],
  ["VMware SVGA II", "virtual"],
  ["Parsec Virtual Display Adapter", "virtual"],
  ["Some Unknown Accelerator", "unknown"],
  ["", "unknown"],
];
for (const [name, expected] of cases) {
  check(`${name || "(tomt navn)"} → ${expected}`, hardware.classifyGpu(name) === expected, hardware.classifyGpu(name));
}

section("2. Anbefalt motor");
{
  const nvidia = hardware.recommendEngine(["nvidia"]);
  check("NVIDIA anbefaler Ollama (CUDA)", nvidia.engine === "ollama", nvidia.engine);
  check("NVIDIA nevner PolyStrata som alternativ", nvidia.alternatives.includes("strata"));
  check("NVIDIA-begrunnelsen nevner CUDA", /cuda/i.test(nvidia.reason), nvidia.reason);
}
{
  const amd = hardware.recommendEngine(["amd"]);
  check("AMD anbefaler Ollama (ROCm)", amd.engine === "ollama", amd.engine);
  check("AMD nevner ROCm", /rocm/i.test(amd.reason), amd.reason);
  check("AMD har llama.cpp som reserve", amd.alternatives.includes("llama.cpp"));
}
{
  const intel = hardware.recommendEngine(["intel"]);
  check("Intel anbefaler llama.cpp", intel.engine === "llama.cpp", intel.engine);
  check("Intel-begrunnelsen nevner Vulkan", /vulkan/i.test(intel.reason), intel.reason);
}
{
  const cpu = hardware.recommendEngine([]);
  check("uten GPU anbefales llama.cpp på CPU", cpu.engine === "llama.cpp", cpu.engine);
  check("CPU-begrunnelsen sier det tydelig", /cpu/i.test(cpu.reason), cpu.reason);
}
{
  const both = hardware.recommendEngine(["intel", "nvidia"]);
  check("NVIDIA vinner over Intel i hybridmaskiner", both.engine === "ollama" && /nvidia/i.test(both.reason), both.engine);
  const igpuAndDgpu = hardware.recommendEngine(["amd", "intel"]);
  check("AMD vinner over Intel", igpuAndDgpu.engine === "ollama" && /amd/i.test(igpuAndDgpu.reason), igpuAndDgpu.engine);
}

section("3. Virtuelle skjermkort holdes utenfor");
{
  const gpus = [
    { vendor: "nvidia", name: "NVIDIA GeForce RTX 4080" },
    { vendor: "virtual", name: "Microsoft Basic Display Adapter" },
    { vendor: "unknown", name: "Some Unknown Accelerator" },
  ];
  const usable = hardware.usableGpus(gpus);
  check("virtuelle adaptere filtreres bort", !usable.some((gpu) => gpu.vendor === "virtual"), JSON.stringify(usable.map((gpu) => gpu.vendor)));
  check("ukjente adaptere beholdes som informasjon", usable.some((gpu) => gpu.vendor === "unknown"));
  check("ekte GPU beholdes", usable.some((gpu) => gpu.vendor === "nvidia"));
}

console.log(`\n${failures === 0 ? "ALLE MASKINVARE-TESTER BESTÅTT" : `${failures} TEST(ER) FEILET`} ` +
  `(${results.filter((row) => row.ok).length}/${results.length})`);
process.exit(failures === 0 ? 0 : 1);
