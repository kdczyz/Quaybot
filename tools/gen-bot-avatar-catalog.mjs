#!/usr/bin/env node
/**
 * Regenerate app/src/main/java/com/dsh/remote/ui/screens/chat/BotAvatarCatalog.kt
 * from the upstream open-bot-avatar gallery + examples.
 *
 * Usage:
 *   OPEN_BOT_AVATAR_DIR=/path/to/open-bot-avatar node tools/gen-bot-avatar-catalog.mjs
 *
 * The upstream checkout must be built first (`pnpm --filter open-bot-avatar build`)
 * so that packages/core/dist/index.js exists.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const here = path.dirname(fileURLToPath(import.meta.url));
const repoRoot = path.resolve(here, "..");
const upstream = process.env.OPEN_BOT_AVATAR_DIR || "/tmp/open-bot-avatar";
const distIndex = path.join(upstream, "packages/core/dist/index.js");
const galleryDir = path.join(upstream, "gallery");
const outFile = path.join(
  repoRoot,
  "app/src/main/java/com/dsh/remote/ui/screens/chat/BotAvatarCatalog.kt",
);

if (!fs.existsSync(distIndex)) {
  console.error(`Missing ${distIndex}. Build the upstream package first.`);
  process.exit(1);
}

const core = await import(distIndex);
const items = [];
for (const d of core.examples) items.push(d);
if (fs.existsSync(galleryDir)) {
  for (const f of fs.readdirSync(galleryDir).filter((x) => x.endsWith(".json"))) {
    const d = JSON.parse(fs.readFileSync(path.join(galleryDir, f), "utf8"));
    if (d && d.version === 1 && d.body && d.eyes && d.id) items.push(d);
  }
}
const seen = new Set();
const unique = items.filter((d) => {
  if (seen.has(d.id)) return false;
  seen.add(d.id);
  return true;
});

const kotlinStr = (json) =>
  '"""' + JSON.stringify(json, null, 2).replace(/\$/g, "${'$'}") + '"""';

let out = "";
out += "package com.dsh.remote.ui.screens.chat\n\n";
out += "// AUTO-GENERATED from github.com/DominikScholz/open-bot-avatar (MIT).\n";
out += "// gallery/*.json + packages/core/src/examples.ts, bundled as {@code version:1} definitions.\n";
out += "// Regenerate with tools/gen-bot-avatar-catalog.mjs when the upstream gallery changes.\n";
out += "internal object BotAvatarCatalog {\n\n";
out += "    data class Item(val id: String, val name: String, val json: String)\n\n";
out += "    /** Default persona shown on first launch. */\n";
out += '    const val DEFAULT_ID: String = "sprout"\n';
out += '    const val DEFAULT_COLOR: String = "#ff6a1a"\n';
out += '    const val DEFAULT_EYE_COLOR: String = "#151515"\n\n';
out += "    val items: List<Item> = listOf(\n";
for (const d of unique) {
  out += "        Item(\n";
  out += "            id = " + JSON.stringify(d.id) + ",\n";
  out += "            name = " + JSON.stringify(d.name) + ",\n";
  out += "            json = " + kotlinStr(d) + ",\n";
  out += "        ),\n";
}
out += "    )\n\n";
out += "    val byId: Map<String, Item> = items.associateBy { it.id }\n\n";
out += "    fun default(): Item = byId[DEFAULT_ID] ?: items.first()\n\n";
out += '    fun nameOf(id: String): String = byId[id]?.name ?: "自定义形象"\n';
out += "}\n";

fs.writeFileSync(outFile, out);
console.log(`Wrote ${unique.length} avatars -> ${outFile}`);
