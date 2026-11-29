# Themes — sampled product palettes

Every palette in `design/themes.json` is used by both clients:

- Desktop: `desktop-native/.../Theme.kt`
- Android: `android-native/.../Theme.kt`

Both files are generated with `python design/gen-themes.py`. Do not edit them by hand.

## Method (no guessing)

1. The real product was opened in Edge with the DevTools protocol
   (`--remote-debugging-port`, `Emulation.setEmulatedMedia prefers-color-scheme`).
2. For each product and colour scheme we read **computed styles** and, where the
   product exposes them, its **CSS custom properties** (`getComputedStyle`).
3. Where a surface was only reachable as rendered pixels (for example the Claude
   desktop app), screenshots were captured and sampled with PIL (median of a flat
   region, not a single antialiased pixel).
4. The Claude desktop app was sampled from the running Windows app window
   (`PrintWindow`).
5. Raw captures and the JSON dumps live in `tools/_shots/_survey/` (local only).

## Sources per product

| Theme | Source | Sampled values |
| --- | --- | --- |
| ChatGPT | `chatgpt.com` (app shell, light + dark) | body `#000000` / `#FCFCFC`, text `#FFFFFF` / `#0D0D0D`, composer `#303030`, button border `rgba(255,255,255,.15)`, voice accent `#3566F0` |
| Claude | Claude Desktop 6.28899.6 (Windows app, dark) | page `#191919`, sidebar `#1F1F1F`, composer `#303030`, ink `#EDEDED` (93 % white), muted `rgba(255,255,255,.57)`, coral logo `#D97757` |
| Claude light | `claude.ai` (light) CSS variables | page `#F9F9F9`, surface `#FFFFFF`, text `#141413`, secondary `rgba(0,0,0,.6)`, border `rgba(0,0,0,.08)`, accent `#1757AC` |
| Claude Code | `code.claude.com` CSS variables | accent `hsl(15 55.6% 52.4%)` = `#C96442`, text `#FAF9F5` / `#141413`, primary-dark `#0E0E0E`, bg `#30302E` |
| DeepSeek | `chat.deepseek.com` (auth screens, light + dark) | page `#151517` / `#FFFFFF`, input `#1B1B1C` / `#F9FAFB`, brand `#5686FE` / `#3964FE`, input text `#F9FAFB` / `#0F1115` |
| Qwen | `qwen.ai` design tokens | dark: container `#1D1D1F`, composer `#2E2E33`, text `#F7F8FC`, secondary `#DCDDE5`, brand `#0A28F0`; light: bg `#F7F8FC`, text `#1D1D1F`, brand `#082DFF` |
| Nimay OMP | house palette | blue `#4D8DFF` on near-black blue-grey (`#0B0F14` … `#222B36`) |

## Derived tokens (documented, not sampled)

The products do not expose every role we need. These are **derived from the sampled
base colours** with a fixed rule, and are listed here so nobody mistakes them for
sampled values:

- `danger` / `warn` / `add` / `del`: chosen per light/dark scheme to keep ≥ 4.5:1
  contrast on the sampled background.
- `muted` where the product only ships an alpha colour: composited over the sampled
  surface (`rgba(255,255,255,.57)` over `#191919` → `#919191`).
- `wash`: the product's accent at low opacity over the sampled surface.

## Contrast

Body text (`ink` on `background`, `ink` on `surface`) is checked to be at least
4.5:1; secondary text (`muted`) at least 3:1. The check is part of the theme
generator's review step (`design/themes.json` → manual audit in `design/contrast.md`).
