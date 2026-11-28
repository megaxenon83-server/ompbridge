/**
 * Built-in cloud/model provider catalog.
 *
 * Each entry is everything the apps need to show a row in Settings: the display
 * name, the OpenAI-compatible base URL, how the key is sent, and a couple of
 * example models. Keys themselves never live here — they are stored in the
 * bridge config (ACL-restricted) per provider id.
 */
module.exports = [
  {
    id: "openai", name: "OpenAI", baseUrl: "https://api.openai.com/v1",
    auth: "bearer", keyless: false, docs: "https://platform.openai.com/api-keys",
    models: ["gpt-4.1", "gpt-4.1-mini", "gpt-4o", "o3"],
  },
  {
    id: "anthropic", name: "Anthropic", baseUrl: "https://api.anthropic.com/v1",
    auth: "x-api-key", keyless: false, docs: "https://console.anthropic.com/settings/keys",
    models: ["claude-sonnet-4-20250514", "claude-opus-4-20250514", "claude-haiku-4-20250514"],
  },
  {
    id: "deepseek", name: "DeepSeek", baseUrl: "https://api.deepseek.com/v1",
    auth: "bearer", keyless: false, docs: "https://platform.deepseek.com/api_keys",
    models: ["deepseek-chat", "deepseek-reasoner"],
  },
  {
    id: "google", name: "Google Gemini", baseUrl: "https://generativelanguage.googleapis.com/v1beta/openai",
    auth: "bearer", keyless: false, docs: "https://aistudio.google.com/app/apikey",
    models: ["gemini-2.5-pro", "gemini-2.5-flash"],
  },
  {
    id: "qwen", name: "Qwen (DashScope)", baseUrl: "https://dashscope.aliyuncs.com/compatible-mode/v1",
    auth: "bearer", keyless: false, docs: "https://bailian.console.aliyun.com/",
    models: ["qwen3-max", "qwen3-coder-plus", "qwen-plus"],
  },
  {
    id: "openrouter", name: "OpenRouter", baseUrl: "https://openrouter.ai/api/v1",
    auth: "bearer", keyless: false, docs: "https://openrouter.ai/keys",
    models: ["openai/gpt-4.1", "anthropic/claude-sonnet-4", "deepseek/deepseek-chat"],
  },
  {
    id: "groq", name: "Groq", baseUrl: "https://api.groq.com/openai/v1",
    auth: "bearer", keyless: false, docs: "https://console.groq.com/keys",
    models: ["llama-3.3-70b-versatile", "qwen-2.5-coder-32b"],
  },
  {
    id: "mistral", name: "Mistral", baseUrl: "https://api.mistral.ai/v1",
    auth: "bearer", keyless: false, docs: "https://console.mistral.ai/api-keys/",
    models: ["mistral-large-latest", "codestral-latest"],
  },
  {
    id: "xai", name: "xAI Grok", baseUrl: "https://api.x.ai/v1",
    auth: "bearer", keyless: false, docs: "https://console.x.ai/",
    models: ["grok-4", "grok-3-mini"],
  },
  {
    id: "together", name: "Together AI", baseUrl: "https://api.together.xyz/v1",
    auth: "bearer", keyless: false, docs: "https://api.together.ai/settings/api-keys",
    models: ["meta-llama/Llama-3.3-70B-Instruct-Turbo", "Qwen/Qwen2.5-Coder-32B-Instruct"],
  },
  {
    id: "fireworks", name: "Fireworks AI", baseUrl: "https://api.fireworks.ai/inference/v1",
    auth: "bearer", keyless: false, docs: "https://fireworks.ai/account/api-keys",
    models: ["accounts/fireworks/models/llama-v3p3-70b-instruct"],
  },
  {
    id: "cohere", name: "Cohere", baseUrl: "https://api.cohere.ai/compatibility/v1",
    auth: "bearer", keyless: false, docs: "https://dashboard.cohere.com/api-keys",
    models: ["command-r-plus", "command-r"],
  },
  {
    id: "perplexity", name: "Perplexity", baseUrl: "https://api.perplexity.ai",
    auth: "bearer", keyless: false, docs: "https://www.perplexity.ai/settings/api",
    models: ["sonar-pro", "sonar"],
  },
  {
    id: "ollama", name: "Ollama (lokal)", baseUrl: "http://127.0.0.1:11434/v1",
    auth: "bearer", keyless: true, docs: "https://ollama.com/library",
    models: ["gpt-oss:20b", "llama3.2", "qwen2.5-coder"],
  },
  {
    id: "lmstudio", name: "LM Studio (lokal)", baseUrl: "http://127.0.0.1:1234/v1",
    auth: "bearer", keyless: true, docs: "https://lmstudio.ai/",
    models: [],
  },
  {
    id: "llamacpp", name: "llama.cpp-server (lokal)", baseUrl: "http://127.0.0.1:8080/v1",
    auth: "bearer", keyless: true, docs: "https://github.com/ggml-org/llama.cpp",
    models: [],
  },
  {
    id: "custom", name: "OpenAI-kompatibel", baseUrl: "",
    auth: "bearer", keyless: false, docs: "",
    models: [],
  },
];
