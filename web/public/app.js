"use strict";
// Nook's web app. Plain JavaScript, no build step. Everything shown comes from the account's own Nooks.

const app = document.getElementById("app");
const state = { me: null, nearby: [], tab: "nooks", open: null, asked: new Set(), error: "" };

// --- Small helpers ---

/** Makes an element. Text is always added as text, never as HTML. */
function h(tag, props, ...children) {
  const el = document.createElement(tag);
  for (const [k, v] of Object.entries(props || {})) {
    if (v === undefined || v === null || v === false) continue;
    if (k.startsWith("on")) el.addEventListener(k.slice(2), v);
    else if (k === "class") el.className = v;
    else el.setAttribute(k, v === true ? "" : v);
  }
  for (const c of children.flat()) if (c !== null && c !== undefined && c !== false) el.append(c instanceof Node ? c : String(c));
  return el;
}

async function api(method, path, body, type) {
  const init = { method, headers: { "X-Nook": "1" }, credentials: "same-origin" };
  if (body instanceof Blob) { init.body = body; init.headers["Content-Type"] = type || body.type; }
  else if (body !== undefined) { init.body = JSON.stringify(body); init.headers["Content-Type"] = "application/json"; }
  const res = await fetch(path, init);
  const data = (res.headers.get("content-type") || "").includes("json") ? await res.json() : null;
  if (res.status === 401 && path !== "/api/signin" && path !== "/api/password" && path !== "/api/account") { state.me = null; render(); }
  if (!res.ok) throw new Error((data && data.error) || "Something went wrong. Try again.");
  return data;
}

let toastTimer;
function toast(text) {
  document.querySelector(".toast")?.remove();
  const t = h("div", { class: "toast", role: "status" }, text);
  document.body.append(t);
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.remove(), 3500);
}

function ago(ms) {
  const m = Math.round((Date.now() - ms) / 60000);
  if (m < 1) return "just now";
  if (m < 60) return `${m} min ago`;
  const hrs = Math.round(m / 60);
  if (hrs < 24) return `${hrs} hour${hrs === 1 ? "" : "s"} ago`;
  const days = Math.round(hrs / 24);
  return `${days} day${days === 1 ? "" : "s"} ago`;
}

const ICONS = {
  nooks: "M4 6.5A2.5 2.5 0 0 1 6.5 4h11A2.5 2.5 0 0 1 20 6.5v8a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 14.5zM9 20h6",
  photos: "M4 7a3 3 0 0 1 3-3h10a3 3 0 0 1 3 3v10a3 3 0 0 1-3 3H7a3 3 0 0 1-3-3zm0 9 4.5-4.5 4 4 2.5-2.5L20 17M15.5 9.5h.01",
  messages: "M5 5h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H10l-5 4v-4a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z",
  account: "M12 12a4 4 0 1 0 0-8 4 4 0 0 0 0 8zm-7 8a7 7 0 0 1 14 0",
};
const icon = (name) => {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  svg.setAttribute("viewBox", "0 0 24 24"); svg.setAttribute("aria-hidden", "true");
  const p = document.createElementNS("http://www.w3.org/2000/svg", "path");
  p.setAttribute("d", ICONS[name]); p.setAttribute("fill", "none"); p.setAttribute("stroke", "currentColor");
  p.setAttribute("stroke-width", "1.8"); p.setAttribute("stroke-linecap", "round"); p.setAttribute("stroke-linejoin", "round");
  svg.append(p);
  return svg;
};

// --- Loading and keeping up to date ---

async function load() {
  try { state.me = await api("GET", "/api/me"); } catch { state.me = null; }
  if (state.me) await findNearby();
  render();
}

/** Nooks on this Wi-Fi that aren't in an account yet get asked to join, once each. */
async function findNearby() {
  try { state.nearby = await api("GET", "/api/nearby"); } catch { state.nearby = []; return; }
  for (const d of state.nearby) {
    if (d.yours || d.waiting || state.asked.has(d.id)) continue;
    state.asked.add(d.id);
    try { const r = await api("POST", `/api/nearby/${d.id}/add`); d.waiting = r.asked; } catch (e) { toast(e.message); }
  }
}

async function refresh() {
  if (!state.me || document.hidden) return;
  // Don't redraw under someone's fingers while they type.
  if (document.activeElement && ["INPUT", "TEXTAREA", "SELECT"].includes(document.activeElement.tagName)) return;
  try {
    const before = JSON.stringify([state.me, state.nearby]);
    state.me = await api("GET", "/api/me");
    await findNearby();
    if (JSON.stringify([state.me, state.nearby]) !== before) render();
  } catch {}
}
setInterval(refresh, 6000);
document.addEventListener("visibilitychange", refresh);

// --- Drawing ---

function render() {
  const keep = window.scrollY;
  app.replaceChildren();
  if (!state.me) { app.append(welcome()); return; }
  const pages = { nooks: state.open ? nookPage : nooksPage, photos: photosPage, messages: messagesPage, account: accountPage };
  app.append(pages[state.tab]());
  app.append(tabs());
  window.scrollTo(0, keep);
}

function go(tab, open = null) {
  state.tab = tab; state.open = open;
  render();
  window.scrollTo(0, 0);
}

function tabs() {
  const names = { nooks: "Nooks", photos: "Photos", messages: "Messages", account: "Account" };
  return h("nav", { class: "tabs", "aria-label": "Sections" },
    Object.entries(names).map(([key, label]) =>
      h("button", { "aria-current": state.tab === key ? "page" : null, onclick: () => go(key) }, icon(key), label)));
}

function welcome() {
  let creating = false;
  const box = h("div", { class: "welcome" });
  const draw = () => {
    const error = h("p", { class: "error", role: "alert" });
    const email = h("input", { type: "email", autocomplete: "email", required: true, id: "email" });
    const password = h("input", { type: "password", autocomplete: creating ? "new-password" : "current-password", required: true, minlength: creating ? 8 : null, id: "password" });
    const submit = h("button", { type: "submit" }, creating ? "Create account" : "Sign in");
    const form = h("form", {
      onsubmit: async (e) => {
        e.preventDefault();
        submit.disabled = true; error.textContent = "";
        try { await api("POST", creating ? "/api/signup" : "/api/signin", { email: email.value, password: password.value }); await load(); }
        catch (err) { error.textContent = err.message; submit.disabled = false; }
      },
    },
      h("label", { class: "field", for: "email" }, h("span", {}, "Email"), email),
      h("label", { class: "field", for: "password" }, h("span", {}, "Password"), password),
      creating && h("p", { class: "quiet small" }, "At least 8 characters. There's no way to reset it by email yet, so keep it somewhere safe."),
      error, submit);
    box.replaceChildren(
      h("div", { class: "brand" }, h("img", { src: "icon.svg", alt: "" }), "Nook"),
      h("h1", {}, creating ? "Make a Nook account" : "Your Nooks, from anywhere"),
      h("p", { class: "quiet" }, "Change settings, send photos and leave messages on your Nook. Sign in here on the same Wi-Fi as a Nook and it'll ask to join."),
      form,
      h("p", {}, h("button", { class: "text", onclick: () => { creating = !creating; draw(); } }, creating ? "I already have an account" : "Make an account")));
  };
  draw();
  return box;
}

function nooksPage() {
  const page = h("section", {}, h("h1", {}, "Your Nooks"));
  for (const d of state.nearby.filter((d) => !d.yours)) {
    page.append(h("div", { class: "notice" },
      h("h3", {}, `Found ${d.name} on this Wi-Fi`),
      h("p", { class: "quiet small", style: "margin:4px 0 0" }, "Tap Add on the Nook's screen to put it in your account.")));
  }
  const devices = state.me.devices;
  if (!devices.length) {
    page.append(h("div", { class: "card stack" },
      h("h3", {}, "No Nooks yet"),
      h("p", { class: "quiet" }, "Open this page on a phone that's on the same Wi-Fi as your Nook, and it'll show up here. Or on the Nook, swipe down, tap Open settings, then Account, and sign in there.")));
  }
  for (const d of devices) {
    page.append(h("button", { class: "nook", onclick: () => go("nooks", d.id) },
      h("span", { class: "screen" }),
      h("span", { class: "grow" },
        h("h3", {}, d.name),
        h("span", { class: "quiet small" }, h("span", { class: `dot${d.online ? " on" : ""}` }), d.online ? "Online" : `Offline, seen ${ago(d.seen)}`, d.room ? ` · ${d.room}` : "")),
      h("span", { class: "chev", "aria-hidden": "true" }, "›")));
  }
  return page;
}

/** One Nook's settings. Each change is saved straight away. */
function nookPage() {
  const d = state.me.devices.find((x) => x.id === state.open);
  if (!d) { state.open = null; return nooksPage(); }
  const s = d.settings;
  const save = debounce(async (values) => {
    try {
      const r = await api("PUT", `/api/devices/${d.id}/settings`, { values });
      d.settings = r.settings;
      toast(d.online ? "Saved" : "Saved. The Nook will change when it's back online.");
    } catch (e) { toast(e.message); }
  }, 600);
  const set = (key, value, redraw = false) => { s[key] = value; save({ [key]: value }); if (redraw) render(); };

  const segments = (key, options, fallback) => h("div", { class: "segments", role: "group" },
    options.map(([value, label]) => h("button", { "aria-pressed": String((s[key] ?? fallback) === value), onclick: () => set(key, value, true) }, label)));
  const toggle = (key, label, fallback) => {
    const input = h("input", { type: "checkbox", role: "switch", onchange: (e) => set(key, e.target.checked) });
    input.checked = s[key] ?? fallback;
    return h("label", { class: "switch" }, h("span", {}, label), input);
  };
  const text = (key, label, hint, list) => {
    const id = `f-${key}`;
    const input = h("input", { type: "text", id, value: s[key] ?? "", list, autocomplete: "off", onchange: (e) => set(key, e.target.value.trim(), true) });
    return h("label", { class: "field", for: id }, h("span", {}, label), input, hint && h("p", { class: "quiet small", style: "margin:6px 0 0" }, hint));
  };
  const time = (key, label, fallback) => {
    const input = h("input", { type: "time", value: s[key] ?? fallback, onchange: (e) => e.target.value && set(key, e.target.value) });
    return h("label", { class: "field grow" }, h("span", {}, label), input);
  };
  const slider = (key, label, min, max, step, fallback, show) => {
    const out = h("span", { class: "quiet" }, show(s[key] ?? fallback));
    const input = h("input", { type: "range", min, max, step, value: s[key] ?? fallback, "aria-label": label,
      oninput: (e) => { out.textContent = show(Number(e.target.value)); }, onchange: (e) => set(key, Number(e.target.value)) });
    return h("div", { class: "field" }, h("div", { class: "row spread" }, h("strong", {}, label), out), input);
  };

  const name = h("input", { type: "text", value: d.name, id: "f-name", onchange: async (e) => {
    try { await api("PATCH", `/api/devices/${d.id}`, { name: e.target.value }); d.name = e.target.value.trim() || "Nook"; toast("Saved"); } catch (err) { toast(err.message); }
  } });
  const roomsList = h("datalist", { id: "rooms" }, ["Kitchen", "Living room", "Bedroom", "Office", "Hall", ...state.me.rooms].filter((r, i, a) => a.indexOf(r) === i).map((r) => h("option", { value: r })));

  return h("section", {},
    h("button", { class: "text back", onclick: () => go("nooks") }, "‹ Your Nooks"),
    h("h1", {}, d.name),
    h("p", { class: "quiet" }, h("span", { class: `dot${d.online ? " on" : ""}` }), d.online ? "Online now" : `Offline, last seen ${ago(d.seen)}`, d.model && !d.model.includes(d.name) ? ` · ${d.model}` : ""),
    !Object.keys(s).length && h("div", { class: "notice" }, "This Nook hasn't sent its settings yet. They'll appear once it's online."),

    h("div", { class: "card" },
      h("label", { class: "field", for: "f-name" }, h("span", {}, "Name"), name),
      text("room", "Room", "Used for \"announce … in the kitchen\", for photos meant for one room, and for \"the lights\" meaning the ones nearby.", "rooms"),
      roomsList),

    h("h2", {}, "Clock"),
    h("div", { class: "card stack" },
      h("strong", {}, "Face"), segments("face", [["photo", "Photo"], ["standby", "Standby"], ["weather", "Weather"], ["digits", "Digits"]], "photo"),
      h("strong", {}, "Size"), segments("clockSize", [["SMALL", "Small"], ["MEDIUM", "Medium"], ["LARGE", "Large"]], "MEDIUM"),
      h("strong", {}, "Where on the photo face"),
      segments("clockPlace", [["BOTTOM_LEFT", "Bottom left"], ["BOTTOM_CENTRE", "Bottom centre"], ["CENTRE", "Centre"], ["TOP_LEFT", "Top left"]], "BOTTOM_LEFT"),
      s.clockX != null && h("p", { class: "quiet small" }, "It's been dragged somewhere of its own. Choosing a place puts it back."),
      toggle("clock24", "24-hour clock", false), toggle("clockWeather", "Weather on the photo face", true), toggle("clockDate", "Date on the photo face", true)),

    h("h2", {}, "Display"),
    h("div", { class: "card stack" },
      h("strong", {}, "Theme"), segments("theme", [["AUTO", "Automatic"], ["LIGHT", "Light"], ["DARK", "Dark"]], "AUTO"),
      slider("uiScale", "Text and button size", 0.7, 1.4, 0.05, 1, (v) => `${Math.round(v * 100)}%`),
      text("city", "Town for the weather", "Nook looks the town up. If it can't find it, the old one stays.")),

    h("h2", {}, "Night"),
    h("div", { class: "card stack" },
      h("strong", {}, "Night clock"), segments("night", [["OFF", "Off"], ["TIMES", "Set times"], ["SUNSET", "Sunset to sunrise"], ["DARK", "When it's dark"]], "TIMES"),
      (s.night ?? "TIMES") === "TIMES" && h("div", { class: "row" }, time("nightFrom", "From", "22:00"), time("nightTo", "To", "07:00")),
      slider("nightBrightness", "Brightness at night", 0, 1, 0.05, 0.15, (v) => `${Math.round(v * 100)}%`)),

    h("h2", {}, "Alarms and assistant"),
    h("div", { class: "card stack" },
      slider("snoozeMinutes", "Snooze", 1, 30, 1, 9, (v) => `${v} min`),
      slider("sunriseMinutes", "Brighten the screen before an alarm", 0, 60, 5, 20, (v) => (v ? `${v} min` : "Off")),
      slider("followUpSeconds", "Keep listening after a reply", 0, 15, 1, 6, (v) => (v ? `${v} s` : "Off")),
      h("strong", {}, "When the doorbell rings"), segments("doorbell", [["SHOW", "Show who's there"], ["SAY", "Just tell me"], ["OFF", "Nothing"]], "SHOW"),
      toggle("autoUpdate", "Update Nook automatically", true)),

    h("p", { style: "margin-top:28px" }, h("button", { class: "danger", onclick: async () => {
      if (!confirm(`Take ${d.name} out of your account? It stays as it is, but you won't see it here.`)) return;
      try { await api("DELETE", `/api/devices/${d.id}`); await load(); go("nooks"); } catch (e) { toast(e.message); }
    } }, "Remove from account")));
}

function debounce(fn, ms) {
  let timer, pending = {};
  return (values) => {
    Object.assign(pending, values);
    clearTimeout(timer);
    timer = setTimeout(() => { const v = pending; pending = {}; fn(v); }, ms);
  };
}

// --- Photos ---

/** Shrinks a photo to screen size before it's sent, so it's quick and fits. */
async function shrink(file) {
  const bitmap = await createImageBitmap(file, { imageOrientation: "from-image" });
  const scale = Math.min(1, 1920 / Math.max(bitmap.width, bitmap.height));
  const canvas = document.createElement("canvas");
  canvas.width = Math.round(bitmap.width * scale); canvas.height = Math.round(bitmap.height * scale);
  canvas.getContext("2d").drawImage(bitmap, 0, 0, canvas.width, canvas.height);
  bitmap.close();
  return new Promise((resolve) => canvas.toBlob(resolve, "image/jpeg", 0.86));
}

function photosPage() {
  const rooms = state.me.rooms;
  const status = h("p", { class: "quiet", role: "status" });
  const picker = h("input", { type: "file", accept: "image/*", multiple: true, hidden: true, onchange: async (e) => {
    const files = [...e.target.files];
    let done = 0;
    for (const file of files) {
      status.textContent = `Sending ${done + 1} of ${files.length}…`;
      try { await api("POST", "/api/photos", await shrink(file), "image/jpeg"); done++; }
      catch (err) { toast(`${file.name}: ${err.message}`); }
    }
    status.textContent = "";
    if (done) toast(`${done} photo${done === 1 ? "" : "s"} added`);
    await load();
  } });
  const grid = h("div", { class: "photos" }, state.me.photos.map((p) => {
    const chosen = new Set(p.rooms);
    const pick = async (room) => {
      const next = room === null ? [] : chosen.has(room) ? [...chosen].filter((r) => r !== room) : [...chosen, room];
      try { await api("PATCH", `/api/photos/${p.id}`, { rooms: next }); p.rooms = next; render(); } catch (e) { toast(e.message); }
    };
    return h("div", { class: "photo" },
      h("img", { src: `/api/photos/${p.id}`, alt: "", loading: "lazy" }),
      h("div", { class: "meta stack" },
        rooms.length > 0 && h("div", { class: "chips", role: "group", "aria-label": "Show in" },
          h("button", { "aria-pressed": String(chosen.size === 0), onclick: () => pick(null) }, "Every room"),
          rooms.map((r) => h("button", { "aria-pressed": String(chosen.has(r)), onclick: () => pick(r) }, r))),
        h("button", { class: "danger small", onclick: async () => {
          if (!confirm("Delete this photo from your Nooks?")) return;
          try { await api("DELETE", `/api/photos/${p.id}`); await load(); } catch (e) { toast(e.message); }
        } }, "Delete")));
  }));
  return h("section", {},
    h("h1", {}, "Photos"),
    h("p", { class: "quiet" }, "These show on the photo clock face, a new one every ten minutes. Choose a room to keep a photo to the Nook there."),
    h("p", {}, h("button", { onclick: () => picker.click() }, "Add photos"), picker),
    status,
    state.me.photos.length ? grid : h("div", { class: "card quiet" }, "No photos yet."));
}

// --- Messages ---

function messagesPage() {
  const { devices, rooms } = state.me;
  const text = h("textarea", { id: "note", maxlength: 500, placeholder: "Dinner's ready!" });
  const to = h("select", { id: "to" },
    h("option", { value: "all" }, "Every Nook"),
    rooms.map((r) => h("option", { value: `room:${r}` }, `The ${r.replace(/^the /i, "")}`)),
    devices.length > 1 && devices.map((d) => h("option", { value: `device:${d.id}` }, d.name)));
  const speak = h("input", { type: "checkbox", role: "switch" });
  speak.checked = true;
  const send = h("button", { type: "submit" }, "Send");
  const form = h("form", { class: "card", onsubmit: async (e) => {
    e.preventDefault();
    if (!text.value.trim()) return text.focus();
    send.disabled = true;
    try {
      const r = await api("POST", "/api/messages", { text: text.value, to: to.value, speak: speak.checked });
      toast(r.delivered ? `Sent to ${r.delivered} Nook${r.delivered === 1 ? "" : "s"}` : "No Nook there is online right now.");
      text.value = "";
      await load();
    } catch (err) { toast(err.message); }
    send.disabled = false;
  } },
    h("label", { class: "field", for: "note" }, h("span", {}, "Message"), text),
    h("label", { class: "field", for: "to" }, h("span", {}, "Send to"), to),
    h("label", { class: "switch" }, h("span", {}, "Read it out loud"), speak),
    h("p", { style: "margin:12px 0 0" }, send));
  return h("section", {},
    h("h1", {}, "Messages"),
    h("p", { class: "quiet" }, "It pops up on the Nook's screen until someone taps it. You can also say \"Hey Nook, announce dinner's ready in the kitchen\"."),
    devices.length ? form : h("div", { class: "card quiet" }, "Add a Nook first."),
    state.me.messages.length > 0 && h("h2", {}, "Recent"),
    state.me.messages.length > 0 && h("div", { class: "card" }, state.me.messages.map((m) => h("div", { class: "message" },
      h("div", {}, m.text),
      h("div", { class: "quiet small" }, `${m.target} · ${ago(m.at)} · from ${m.sender}`, m.speak ? " · read aloud" : "", m.delivered ? "" : " · nobody was online")))));
}

// --- Account ---

function accountPage() {
  const error = h("p", { class: "error", role: "alert" });
  const old = h("input", { type: "password", autocomplete: "current-password", id: "old" });
  const next = h("input", { type: "password", autocomplete: "new-password", minlength: 8, id: "new" });
  return h("section", {},
    h("h1", {}, "Account"),
    h("div", { class: "card" }, h("span", { class: "quiet small" }, "Signed in as"), h("h3", {}, state.me.email)),
    h("p", {}, h("button", { class: "plain", onclick: async () => { await api("POST", "/api/signout").catch(() => {}); state.me = null; render(); } }, "Sign out")),
    h("h2", {}, "Change password"),
    h("form", { class: "card", onsubmit: async (e) => {
      e.preventDefault(); error.textContent = "";
      try { await api("POST", "/api/password", { old: old.value, password: next.value }); old.value = next.value = ""; toast("Password changed. Other browsers are signed out."); }
      catch (err) { error.textContent = err.message; }
    } },
      h("label", { class: "field", for: "old" }, h("span", {}, "Current password"), old),
      h("label", { class: "field", for: "new" }, h("span", {}, "New password"), next),
      error, h("button", { type: "submit" }, "Change password")),
    h("h2", {}, "Delete account"),
    h("div", { class: "card" },
      h("p", { class: "quiet" }, "Takes every Nook out, and deletes your photos and messages from the web app. The Nooks keep working on their own."),
      h("button", { class: "danger", onclick: async () => {
        const password = prompt("To delete your account and everything in it, type your password.");
        if (!password) return;
        try { await api("DELETE", "/api/account", { password }); state.me = null; render(); toast("Your account is deleted."); } catch (e) { toast(e.message); }
      } }, "Delete my account")),
    h("p", { class: "quiet small", style: "margin-top:30px" }, "Nook is free software. ", h("a", { href: "https://github.com/TB5776/nook" }, "Source code"), "."));
}

load();
