// Bundled into app/src/main/assets/web/open-bot-avatar.js by tools/build-bot-avatar-bundle.sh.
// Wraps the open-bot-avatar package (MIT, github.com/DominikScholz/open-bot-avatar)
// into a small host API used by the DSH Remote Android client.
import { mountAvatar } from "open-bot-avatar/dom";
import { getExample, examples, validateAvatar, renderAvatarSvg } from "open-bot-avatar";

var current = null;

function report(title) {
  try {
    document.title = title;
  } catch (e) {}
}

function resolveDefinition(opts) {
  if (!opts) return null;
  if (opts.definition && typeof opts.definition === "object") return opts.definition;
  if (typeof opts.definition === "string") {
    try {
      return JSON.parse(opts.definition);
    } catch (e) {
      return null;
    }
  }
  if (opts.exampleId) return getExample(String(opts.exampleId)) || null;
  return null;
}

function mount(opts) {
  opts = opts || {};
  var host = document.getElementById("bot");
  if (!host) {
    report("botavatar:error");
    return false;
  }
  var def = resolveDefinition(opts);
  var check = validateAvatar(def);
  if (!check.ok || !check.value) {
    report("botavatar:error");
    return false;
  }
  if (current) {
    try {
      current.destroy();
    } catch (e) {}
    current = null;
  }
  host.innerHTML = "";
  try {
    current = mountAvatar(host, {
      definition: check.value,
      color: opts.color || "#ff6a1a",
      eyeColor: opts.eyeColor || "#151515",
      material: opts.material === "fluffy" ? "fluffy" : "flat",
      depth: typeof opts.depth === "number" ? opts.depth : 6,
      state: opts.state || "idle",
      mood: opts.mood || "neutral",
      followPointer: opts.followPointer !== false,
      renderer: opts.renderer === "scene" ? "scene" : "canvas",
      reducedMotion: opts.reducedMotion === true ? true : opts.reducedMotion === false ? false : "system",
      label: "",
    });
    report("botavatar:ready");
    return true;
  } catch (e) {
    report("botavatar:error");
    return false;
  }
}

function update(opts) {
  if (!current) return false;
  try {
    var patch = {};
    if (opts.state) patch.state = opts.state;
    if (opts.mood) patch.mood = opts.mood;
    if (typeof opts.color === "string") patch.color = opts.color;
    if (typeof opts.eyeColor === "string") patch.eyeColor = opts.eyeColor;
    if (typeof opts.depth === "number") patch.depth = opts.depth;
    if (opts.material) patch.material = opts.material === "fluffy" ? "fluffy" : "flat";
    if (typeof opts.followPointer === "boolean") patch.followPointer = opts.followPointer;
    current.update(patch);
    return true;
  } catch (e) {
    return false;
  }
}

function destroy() {
  if (current) {
    try {
      current.destroy();
    } catch (e) {}
    current = null;
  }
}

// Grid of static SVG thumbnails; a tap reports "botpick:<id>" through document.title.
function renderGallery(opts) {
  var host = document.getElementById("gallery");
  if (!host) return false;
  var items = (opts && opts.items) || [];
  host.innerHTML = "";
  for (var i = 0; i < items.length; i++) {
    var item = items[i];
    var def = item.definition;
    if (typeof def === "string") {
      try {
        def = JSON.parse(def);
      } catch (e) {
        def = null;
      }
    }
    var check = validateAvatar(def);
    if (!check.ok || !check.value) continue;
    var cell = document.createElement("button");
    cell.className = "cell";
    cell.setAttribute("type", "button");
    cell.setAttribute("data-id", item.id);
    cell.setAttribute("aria-label", item.name || item.id);
    cell.innerHTML =
      renderAvatarSvg(check.value, {
        color: item.color || "#ff6a1a",
        eyeColor: item.eyeColor || "#151515",
        size: 132,
      }) + '<span class="name">' + (item.name || item.id) + "</span>";
    (function (id) {
      cell.addEventListener("click", function () {
        report("botpick:" + id);
      });
    })(item.id);
    host.appendChild(cell);
  }
  report("botgallery:ready");
  return true;
}

window.BotAvatarHost = {
  mount: mount,
  update: update,
  destroy: destroy,
  renderGallery: renderGallery,
  getExample: getExample,
  examples: examples,
  validateAvatar: validateAvatar,
  version: "0.4.0",
};
report("botavatar:booted");
