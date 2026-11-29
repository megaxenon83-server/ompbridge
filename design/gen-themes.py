# -*- coding: utf-8 -*-
"""Generate one canonical theme table for Desktop and Android."""
import json, io, os, re

ROOT = r"C:\Prosjekter\ompbridge-git"
DESKTOP = os.path.join(ROOT, "desktop-native", "app", "src", "main", "kotlin", "net", "nimay", "chatompomp", "desktop", "Theme.kt")
ANDROID = os.path.join(ROOT, "android-native", "app", "src", "main", "java", "net", "nimay", "chatompomp", "Theme.kt")

DARK = {"danger": "#FF6B6B", "warn": "#F2B22D", "add": "#3FB68B", "del": "#E5484D"}
LIGHT = {"danger": "#B3261E", "warn": "#8A5A00", "add": "#1B7F4B", "del": "#B3261E"}

themes = [
    # --- Nimay house palette (blue + dark grey, eye friendly) -----------------
    dict(id="nimay", name="Nimay OMP", dark=True,
         background="#0B0F14", sidebar="#0E131A", surface="#11161D", raised="#171E27",
         border="#222B36", ink="#E7EDF5", muted="#8FA0B4", brand="#4D8DFF",
         onBrand="#FFFFFF", wash="#14233A", **DARK),
    dict(id="nimay-light", name="Nimay lys", dark=False,
         background="#F4F7FB", sidebar="#FFFFFF", surface="#FFFFFF", raised="#EAEFF6",
         border="#D9E2EC", ink="#131A22", muted="#5B6B7D", brand="#2F6BF0",
         onBrand="#FFFFFF", wash="#E8F0FF", **LIGHT),
    # --- ChatGPT (sampled from chatgpt.com, 2026-11-29) -----------------------
    dict(id="chatgpt", name="ChatGPT", dark=True,
         background="#000000", sidebar="#000000", surface="#0A0A0A", raised="#303030",
         border="#262626", ink="#FFFFFF", muted="#9B9B9B", brand="#3566F0",
         onBrand="#FFFFFF", wash="#1A1A1A", **DARK),
    dict(id="chatgpt-light", name="ChatGPT lys", dark=False,
         background="#FCFCFC", sidebar="#FCFCFC", surface="#FFFFFF", raised="#FFFFFF",
         border="#E5E5E5", ink="#0D0D0D", muted="#666666", brand="#3566F0",
         onBrand="#FFFFFF", wash="#F0F0F0", **LIGHT),
    # --- Claude app (sampled from Claude Desktop) ----------------------------
    dict(id="claude", name="Claude", dark=True,
         background="#191919", sidebar="#1F1F1F", surface="#1F1F1F", raised="#303030",
         border="#2E2E2E", ink="#EDEDED", muted="#919191", brand="#D97757",
         onBrand="#FFFFFF", wash="#242424", **DARK),
    dict(id="claude-light", name="Claude lys", dark=False,
         background="#F9F9F9", sidebar="#FFFFFF", surface="#FFFFFF", raised="#F2F2F2",
         border="#E8E8E8", ink="#141413", muted="#666666", brand="#D97757",
         onBrand="#FFFFFF", wash="#F3EFEA", **LIGHT),
    # --- Claude Code (docs CSS variables: accent hsl(15 55.6% 52.4%)) --------
    dict(id="claude-code", name="Claude Code", dark=True,
         background="#0E0E0E", sidebar="#0B0C0E", surface="#191919", raised="#30302E",
         border="#252525", ink="#FAF9F5", muted="#9C9A92", brand="#C96442",
         onBrand="#FFFFFF", wash="#1E1E1E", **DARK),
    dict(id="claude-code-light", name="Claude Code lys", dark=False,
         background="#FFFFFF", sidebar="#FAF9F5", surface="#FAF9F5", raised="#F0EEE8",
         border="#ECEAE4", ink="#141413", muted="#6E6C66", brand="#C96442",
         onBrand="#FFFFFF", wash="#F5F3EE", **LIGHT),
    # --- DeepSeek (login surfaces + brand) ----------------------------------
    dict(id="deepseek", name="DeepSeek", dark=True,
         background="#151517", sidebar="#17171A", surface="#1B1B1C", raised="#232326",
         border="#2E2E33", ink="#F9FAFB", muted="#A0A3AC", brand="#5686FE",
         onBrand="#FFFFFF", wash="#1E2130", **DARK),
    dict(id="deepseek-light", name="DeepSeek lys", dark=False,
         background="#FFFFFF", sidebar="#F9FAFB", surface="#F9FAFB", raised="#F2F4F7",
         border="#E5E7EB", ink="#0F1115", muted="#6B7280", brand="#3964FE",
         onBrand="#FFFFFF", wash="#EEF2FF", **LIGHT),
    # --- Qwen (design tokens from qwen.ai) ----------------------------------
    dict(id="qwen", name="Qwen", dark=True,
         background="#000000", sidebar="#111112", surface="#1D1D1F", raised="#2E2E33",
         border="#37373D", ink="#F7F8FC", muted="#A9AAB4", brand="#0A28F0",
         onBrand="#F7F8FC", wash="#1A1B22", **DARK),
    dict(id="qwen-light", name="Qwen lys", dark=False,
         background="#F7F8FC", sidebar="#FFFFFF", surface="#FFFFFF", raised="#EEF0F7",
         border="#E3E5EE", ink="#1D1D1F", muted="#5E5E66", brand="#082DFF",
         onBrand="#F7F8FC", wash="#EDF0FB", **LIGHT),
    # --- Extra palettes -----------------------------------------------------
    dict(id="graphite", name="Grafitt", dark=True,
         background="#17181C", sidebar="#121316", surface="#202227", raised="#2A2D33",
         border="#383C45", ink="#F1F2F5", muted="#B3B8C3", brand="#C8CDE0",
         onBrand="#17181C", wash="#343947", **DARK),
    dict(id="forest", name="Dyp skog", dark=True,
         background="#101B17", sidebar="#0C1512", surface="#17251F", raised="#20362B",
         border="#2E4A3D", ink="#EAF5EE", muted="#A9C0B2", brand="#6FD3A0",
         onBrand="#0B1410", wash="#1C3329", **DARK),
    dict(id="amethyst", name="Ametyst", dark=True,
         background="#1D1726", sidebar="#171220", surface="#292035", raised="#392C48",
         border="#4B395C", ink="#F5EEFB", muted="#CAB7D8", brand="#E1B9FA",
         onBrand="#1D1726", wash="#49345E", **DARK),
    dict(id="bluehour", name="Blåtime", dark=True,
         background="#151922", sidebar="#10131A", surface="#202633", raised="#292F3D",
         border="#384253", ink="#E9EDF4", muted="#AAB4C5", brand="#8FA9E6",
         onBrand="#151922", wash="#303E58", **DARK),
    dict(id="paper", name="Papir", dark=False,
         background="#FAF9F5", sidebar="#FFFFFF", surface="#FFFFFF", raised="#F0EDE6",
         border="#DED9D0", ink="#282622", muted="#615B54", brand="#8A5A44",
         onBrand="#FFFFFF", wash="#F2E1D6", **LIGHT),
    dict(id="frost", name="Frost", dark=False,
         background="#F0F4FA", sidebar="#FFFFFF", surface="#FFFFFF", raised="#E3EBF7",
         border="#CFDBEA", ink="#202C40", muted="#4F5F75", brand="#345383",
         onBrand="#FFFFFF", wash="#DAE7FA", **LIGHT),
]

with io.open(os.path.join(ROOT, "design", "themes.json"), "w", encoding="utf-8") as fh:
    json.dump(themes, fh, indent=2, ensure_ascii=False)

def hexarg(value):
    return "c(0x%s)" % value.lstrip("#").upper()

def entry(t):
    return (
        "    ThemeSpec(\n"
        '        id = "%(id)s", name = "%(name)s", dark = %(dark)s,\n'
        "        background = %(background)s, sidebar = %(sidebar)s, surface = %(surface)s, raised = %(raised)s,\n"
        "        ink = %(ink)s, muted = %(muted)s, border = %(border)s, brand = %(brand)s, onBrand = %(onBrand)s,\n"
        "        wash = %(wash)s, danger = %(danger)s, warn = %(warn)s, add = %(add)s, del = %(del)s,\n"
        "    ),\n"
    ) % {k: (hexarg(v) if isinstance(v, str) and v.startswith("#") else ("true" if v is True else ("false" if v is False else v))) for k, v in t.items()}

body = "".join(entry(t) for t in themes)

HEAD = '''package {pkg}

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * One canonical palette table shared by the Desktop and Android clients.
 * Generated from design/themes.json - do not edit by hand.
 *
 * Product palettes are sampled from the real products (CSS variables where the
 * product exposes them, otherwise computed styles and pixels):
 *   ChatGPT    chatgpt.com          body #000000 / #FCFCFC, composer #303030, accent #3566F0
 *   Claude     Claude Desktop app   page #191919, sidebar #1F1F1F, composer #303030, coral #D97757
 *   Claude Code code.claude.com     accent hsl(15 55.6% 52.4%) = #C96442, text #FAF9F5 / #141413
 *   DeepSeek   chat.deepseek.com    page #151517 / #FFFFFF, brand #5686FE / #3964FE
 *   Qwen       qwen.ai              tokens: container-secondary #1D1D1F, brand #0A28F0 / #082DFF
 *   Nimay OMP                       house palette: blue #4D8DFF on near-black blue-grey
 */
data class ThemeSpec(
    val id: String,
    val name: String,
    val dark: Boolean,
    val background: Color,
    val sidebar: Color,
    val surface: Color,
    val raised: Color,
    val ink: Color,
    val muted: Color,
    val border: Color,
    val brand: Color,
    val onBrand: Color,
    val wash: Color,
    val danger: Color,
    val warn: Color,
    val add: Color,
    val del: Color,
)

private fun c(value: Long) = Color(0xFF000000L or value)

val themes: List<ThemeSpec> = listOf(
{body})

'''

# Desktop: keep everything from "fun themeById" onwards, but rebuild the scheme mapping
with io.open(DESKTOP, "r", encoding="utf-8") as fh:
    desktop_old = fh.read()
tail_start = desktop_old.index("fun themeById(")
desktop_tail = desktop_old[tail_start:]
desktop_tail = desktop_tail.replace("onPrimary = spec.background,", "onPrimary = spec.onBrand,")
desktop_tail = desktop_tail.replace("onPrimary = Color.White,", "onPrimary = spec.onBrand,")
desktop_tail = desktop_tail.replace("error = Color(0xFFFF7B72),", "error = spec.danger,")
desktop_tail = desktop_tail.replace("error = Color(0xFFB3261E),", "error = spec.danger,")
desktop_head = HEAD.format(pkg="net.nimay.chatompomp.desktop", body=body)
desktop_head = desktop_head.replace(
    "import androidx.compose.ui.graphics.Color\n",
    "import androidx.compose.material3.LocalContentColor\n"
    "import androidx.compose.runtime.CompositionLocalProvider\n"
    "import androidx.compose.ui.graphics.Color\n"
)
with io.open(DESKTOP, "w", encoding="utf-8", newline="\n") as fh:
    fh.write(desktop_head + desktop_tail)

# Android: keep everything from "fun themeById" onwards
with io.open(ANDROID, "r", encoding="utf-8") as fh:
    android_old = fh.read()
atail_start = android_old.index("fun themeById(")
android_tail = android_old[atail_start:]
android_tail = android_tail.replace("onPrimary = spec.background,", "onPrimary = spec.onBrand,")
android_tail = android_tail.replace("onPrimary = Color.White,", "onPrimary = spec.onBrand,")
android_tail = android_tail.replace("error = Color(0xFFFF7B72),", "error = spec.danger,")
android_tail = android_tail.replace("error = Color(0xFFB3261E),", "error = spec.danger,")
with io.open(ANDROID, "w", encoding="utf-8", newline="\n") as fh:
    fh.write(HEAD.format(pkg="net.nimay.chatompomp", body=body) + android_tail)

# Desktop shell needs dp for the radius scale.
with io.open(DESKTOP, "r", encoding="utf-8") as fh:
    t = fh.read()
if "import androidx.compose.ui.unit.dp" not in t:
    t = t.replace("import androidx.compose.ui.graphics.Color\n", "import androidx.compose.ui.graphics.Color\nimport androidx.compose.ui.unit.dp\n")
    with io.open(DESKTOP, "w", encoding="utf-8", newline="\n") as fh:
        fh.write(t)

print("generated", len(themes), "themes")
