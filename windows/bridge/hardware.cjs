"use strict";

/**
 * Hardware classification for the bridge's "what should this machine run?"
 * answer. Kept in its own module so it can be tested without starting the
 * bridge or owning any particular graphics card: the whole point is that the
 * product must behave sensibly on NVIDIA, AMD, Intel and CPU-only machines.
 */

/** Vendor from a Windows video-controller name. Returns nvidia|amd|intel|unknown. */
function classifyGpu(name) {
  const value = String(name || "").toLowerCase();
  if (!value) return "unknown";
  // Virtual and remote adapters are not usable for local inference.
  if (/microsoft basic|remote display|virtual box|vmware|hyper-v|parsec|citrix|mirage/i.test(value)) return "virtual";
  if (/nvidia|geforce|quadro|tesla|rtx|gtx|titan/.test(value)) return "nvidia";
  if (/amd|radeon|instinct|ati |firepro|vega graphics/.test(value)) return "amd";
  if (/intel|iris|arc graphics|arc a|uhd graphics|hd graphics/.test(value)) return "intel";
  return "unknown";
}

/**
 * Which local engine suits this machine best. `vendors` is the set of
 * classifications actually found (virtual adapters already filtered out).
 */
function recommendEngine(vendors = []) {
  const has = (vendor) => vendors.includes(vendor);
  if (has("nvidia")) {
    return {
      engine: "ollama",
      alternatives: ["strata", "llama.cpp"],
      reason: "NVIDIA-GPU funnet: Ollama gir CUDA-akselerasjon; PolyStrata kan brukes for Inkling.",
    };
  }
  if (has("amd")) {
    return {
      engine: "ollama",
      alternatives: ["llama.cpp"],
      reason: "AMD-GPU funnet: Ollama bruker ROCm der det er støttet; llama.cpp med Vulkan er reserve.",
    };
  }
  if (has("intel")) {
    return {
      engine: "llama.cpp",
      alternatives: ["ollama"],
      reason: "Intel-GPU funnet: llama.cpp med Vulkan er tryggest; Ollama kan brukes hvis den finner GPU-en.",
    };
  }
  return {
    engine: "llama.cpp",
    alternatives: ["ollama"],
    reason: "Ingen dedikert GPU funnet: llama.cpp på CPU (Vulkan hvis tilgjengelig) anbefales.",
  };
}

/** Hide adapters that cannot run inference from the hardware answer. */
function usableGpus(gpus = []) {
  return (gpus || []).filter((gpu) => gpu && gpu.vendor !== "virtual");
}

module.exports = { classifyGpu, recommendEngine, usableGpus };
