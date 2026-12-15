// Runs the Worker on this computer and plays a browser and two Nooks against it. `npm test`
import { spawn } from "node:child_process";
import { randomBytes } from "node:crypto";
import { after, before, test } from "node:test";
import assert from "node:assert/strict";
import WebSocket from "ws";

const PORT = 8799;
const BASE = `http://127.0.0.1:${PORT}`;
let server;

before(async () => {
  server = spawn("npx", ["wrangler", "dev", "--port", String(PORT), "--ip", "127.0.0.1", "--persist-to", `.wrangler/test-${Date.now()}`], { stdio: "pipe" });
  for (let i = 0; i < 120; i++) {
    try { if ((await fetch(`${BASE}/api/me`)).status === 401) return; } catch {}
    await new Promise((r) => setTimeout(r, 500));
  }
  throw new Error("The Worker didn't start");
});
after(() => server?.kill());

/** A browser on the home network [ip]. */
function browser(ip) {
  let cookie = "";
  return async (method, path, body, headers = {}) => {
    const init = { method, headers: { "CF-Connecting-IP": ip, "X-Nook": "1", Cookie: cookie, ...headers } };
    if (body instanceof Uint8Array) init.body = body;
    else if (body !== undefined) { init.body = JSON.stringify(body); init.headers["Content-Type"] = "application/json"; }
    const res = await fetch(BASE + path, init);
    const set = res.headers.get("set-cookie");
    if (set) cookie = set.split(";")[0];
    const type = res.headers.get("content-type") ?? "";
    return { status: res.status, body: type.includes("json") ? await res.json() : new Uint8Array(await res.arrayBuffer()) };
  };
}

/** A Nook on the home network [ip], collecting what the server sends it. */
async function nook(ip, name) {
  const id = randomBytes(16).toString("hex"), secret = randomBytes(32).toString("hex");
  const headers = { "X-Nook-Device": id, Authorization: `Bearer ${secret}`, "X-Nook-Name": name, "CF-Connecting-IP": ip };
  const ws = new WebSocket(`ws://127.0.0.1:${PORT}/api/device/connect`, { headers });
  const inbox = [];
  const waiters = [];
  ws.on("message", (raw) => {
    const m = JSON.parse(raw.toString());
    inbox.push(m);
    for (const w of [...waiters]) if (w.match(m)) { waiters.splice(waiters.indexOf(w), 1); w.resolve(m); }
  });
  await new Promise((resolve, reject) => { ws.on("open", resolve); ws.on("error", reject); });
  return {
    id, ws, headers,
    send: (m) => ws.send(JSON.stringify(m)),
    /** The next message (already received or still to come) that matches. */
    next(type, test = () => true, ms = 5000) {
      const match = (m) => m.type === type && test(m);
      const i = inbox.findIndex(match);
      if (i >= 0) return Promise.resolve(inbox.splice(i, 1)[0]);
      return new Promise((resolve, reject) => {
        const w = { match: (m) => { if (match(m)) { inbox.splice(inbox.indexOf(m), 1); return true; } return false; }, resolve };
        waiters.push(w);
        setTimeout(() => reject(new Error(`No ${type} message for ${name}`)), ms);
      });
    },
    http: (method, path, body) => fetch(BASE + path, { method, headers: { ...headers, "Content-Type": "application/json" }, body: body && JSON.stringify(body) }),
  };
}

const HOME = "203.0.113.7", ELSEWHERE = "198.51.100.9";
const email = `test-${Date.now()}@example.com`, password = "correct horse battery";

test("the whole journey", async () => {
  const web = browser(HOME);
  assert.equal((await web("POST", "/api/signup", { email, password: "short" })).status, 400);
  assert.equal((await web("POST", "/api/signup", { email, password })).status, 200);
  assert.equal((await web("POST", "/api/signup", { email, password })).status, 409, "same email twice");
  assert.deepEqual((await web("GET", "/api/me")).body.devices, []);

  // A Nook on the same Wi-Fi shows up, and joins only after a tap on its own screen.
  const kitchen = await nook(HOME, "Galaxy S10+");
  assert.equal((await kitchen.next("hello")).email, null);
  const nearby = (await web("GET", "/api/nearby")).body;
  assert.deepEqual(nearby.map((d) => d.id), [kitchen.id]);
  assert.deepEqual((await browser(ELSEWHERE)("GET", "/api/nearby")).status, 401);
  const stranger = browser(ELSEWHERE);
  await stranger("POST", "/api/signup", { email: `other-${email}`, password });
  assert.deepEqual((await stranger("GET", "/api/nearby")).body, [], "other networks can't see it");
  assert.equal((await stranger("POST", `/api/nearby/${kitchen.id}/add`)).status, 404, "or add it");

  assert.equal((await web("POST", `/api/nearby/${kitchen.id}/add`)).status, 200);
  assert.equal((await kitchen.next("claim")).email, email);
  assert.equal((await web("GET", "/api/me")).body.devices.length, 0, "not until it's allowed");
  kitchen.send({ type: "claim-answer", allow: true });
  assert.equal((await kitchen.next("hello", (m) => m.email)).email, email);
  const me = (await web("GET", "/api/me")).body;
  assert.equal(me.devices.length, 1);
  assert.equal(me.devices[0].online, true);

  // Settings go both ways, and secrets are dropped.
  kitchen.send({ type: "settings", values: { room: "Kitchen", theme: "DARK", geminiKey: "secret!", uiScale: 9 } });
  await new Promise((r) => setTimeout(r, 300));
  let settings = (await web("GET", "/api/me")).body.devices[0].settings;
  assert.deepEqual(settings, { room: "Kitchen", theme: "DARK" });
  const put = await web("PUT", `/api/devices/${kitchen.id}/settings`, { values: { theme: "LIGHT", clockPlace: "CENTRE" } });
  assert.equal(put.body.settings.theme, "LIGHT");
  const sent = await kitchen.next("settings");
  assert.deepEqual(sent.values, { theme: "LIGHT", clockPlace: "CENTRE", clockX: null, clockY: null });
  assert.equal((await stranger("PUT", `/api/devices/${kitchen.id}/settings`, { values: { theme: "DARK" } })).status, 404, "nobody else can change it");

  // A second Nook joins by signing in on it, anywhere.
  const bedroom = await nook(ELSEWHERE, "Old tablet");
  await bedroom.next("hello");
  assert.equal((await bedroom.http("POST", "/api/device/signin", { email, password: "wrong one" })).status, 401);
  assert.equal((await bedroom.http("POST", "/api/device/signin", { email, password })).status, 200);
  const joined = await bedroom.next("hello", (m) => m.email);
  assert.deepEqual(joined.rooms, ["Kitchen"]);
  bedroom.send({ type: "settings", values: { room: "Bedroom" } });
  assert.deepEqual((await kitchen.next("rooms", (m) => m.rooms.length === 2)).rooms, ["Bedroom", "Kitchen"]);

  // "Announce dinner's ready in the kitchen", said in the bedroom.
  bedroom.send({ type: "send", to: "room:the kitchen", kind: "announce", text: "Dinner's ready", id: 1 });
  const heard = await kitchen.next("message");
  assert.deepEqual([heard.text, heard.speak, heard.from], ["Dinner's ready", true, "the Bedroom"]);
  assert.equal((await bedroom.next("sent")).count, 1);
  bedroom.send({ type: "send", to: "all", kind: "announce", text: "Bedtime", id: 2 });
  assert.equal((await kitchen.next("message")).text, "Bedtime");
  assert.equal((await bedroom.next("sent", (m) => m.id === 2)).count, 1, "not read out where it was said");
  bedroom.send({ type: "send", to: "room:Kitchen", kind: "command", text: "set a timer for 5 minutes" });
  assert.equal((await kitchen.next("command")).text, "set a timer for 5 minutes");

  // A note from the web app.
  assert.equal((await web("POST", "/api/messages", { text: "Hi", to: "all", speak: false })).body.delivered, 2);
  assert.equal((await bedroom.next("message")).text, "Hi");

  // Photos: for every room, or one room.
  const jpeg = new Uint8Array(2_500_000).map((_, i) => i % 251);
  const up = await web("POST", "/api/photos?room=Kitchen", jpeg, { "Content-Type": "image/jpeg" });
  assert.equal(up.status, 200);
  assert.deepEqual((await kitchen.next("photos", (m) => m.photos.length === 1)).photos, [up.body.id]);
  assert.deepEqual((await bedroom.next("photos")).photos, [], "kitchen photo isn't for the bedroom");
  const got = new Uint8Array(await (await kitchen.http("GET", `/api/device/photos/${up.body.id}`)).arrayBuffer());
  assert.equal(got.length, jpeg.length);
  assert.ok(got.every((b, i) => b === jpeg[i]), "the photo comes back the same");
  assert.equal((await bedroom.http("GET", "/api/device/photos/" + "0".repeat(24))).status, 404);
  await web("PATCH", `/api/photos/${up.body.id}`, { rooms: [] });
  assert.deepEqual((await bedroom.next("photos", (m) => m.photos.length === 1)).photos, [up.body.id]);

  // Guarding against other sites and other accounts.
  const noHeader = await fetch(`${BASE}/api/messages`, { method: "POST", headers: { "CF-Connecting-IP": HOME }, body: "{}" });
  assert.equal(noHeader.status, 403);
  assert.equal((await stranger("GET", `/api/photos/${up.body.id}`)).status, 404);
  const fake = await fetch(`${BASE}/api/device/photos/${up.body.id}`, { headers: { "X-Nook-Device": kitchen.id, Authorization: `Bearer ${"f".repeat(64)}` } });
  assert.equal(fake.status, 401, "a Nook's id isn't enough without its secret");

  // Music: the web app plays, pauses and sets the volume on one Nook, and sees what each is playing.
  const kitchenId = kitchen.id;
  assert.equal((await web("POST", "/api/music", { to: `device:${kitchenId}`, action: "play", title: "Bohemian Rhapsody", artist: "Queen", app: "Spotify" })).status, 200);
  const play = await kitchen.next("music");
  assert.deepEqual([play.action, play.title, play.artist, play.app], ["play", "Bohemian Rhapsody", "Queen", "Spotify"]);
  assert.equal((await web("POST", "/api/music", { to: `device:${kitchenId}`, action: "volume", level: 140 })).status, 200);
  assert.equal((await kitchen.next("music")).level, 100, "volume is kept to 0–100");
  assert.equal((await web("POST", "/api/music", { to: `device:${kitchenId}`, action: "explode" })).status, 400);
  assert.equal((await web("POST", "/api/music", { to: `device:${kitchenId}`, action: "play" })).status, 400, "play needs something to play");
  kitchen.send({ type: "playing", now: { title: "Bohemian Rhapsody", artist: "Queen", source: "Spotify", playing: true, duration: 354000, position: 1000, volume: 60, sneaky: "<b>" } });
  await new Promise((r) => setTimeout(r, 300));
  const shown = (await web("GET", "/api/me")).body.devices.find((d) => d.id === kitchenId).playing;
  assert.equal(shown.title, "Bohemian Rhapsody");
  assert.equal(shown.volume, 60);
  assert.equal(shown.sneaky, undefined, "only known fields are kept");
  kitchen.send({ type: "playing", now: null });
  await new Promise((r) => setTimeout(r, 300));
  assert.equal((await web("GET", "/api/me")).body.devices.find((d) => d.id === kitchenId).playing, null);
  assert.equal((await web("GET", "/api/music/search?q=")).status, 200);
  assert.equal((await browser(HOME)("GET", "/api/music/search?q=queen")).status, 401, "searching needs an account");

  // Turning down a request: that account doesn't ask again straight away, but signing in on the Nook still works.
  const spare = await nook(HOME, "Spare tablet");
  await spare.next("hello");
  assert.ok((await web("GET", "/api/nearby")).body.some((d) => d.id === spare.id));
  await web("POST", `/api/nearby/${spare.id}/add`);
  await spare.next("claim");
  spare.send({ type: "claim-answer", allow: false });
  await new Promise((r) => setTimeout(r, 300));
  assert.ok(!(await web("GET", "/api/nearby")).body.some((d) => d.id === spare.id), "hidden after Not now");
  assert.equal((await web("POST", `/api/nearby/${spare.id}/add`)).body.asked, false);
  assert.equal((await spare.http("POST", "/api/device/signin", { email, password })).status, 200);
  await spare.next("hello", (m) => m.email);
  assert.equal((await spare.http("POST", "/api/device/signout")).status, 200);
  await spare.next("hello", (m) => m.email === null);
  assert.ok(!(await web("GET", "/api/nearby")).body.some((d) => d.id === spare.id), "hidden after signing out");
  spare.ws.close();

  // Taking a Nook out, then deleting the account.
  assert.equal((await web("DELETE", `/api/devices/${bedroom.id}`)).status, 200);
  assert.equal((await bedroom.next("hello", (m) => m.email === null)).email, null);
  const otherPhone = browser(HOME);
  assert.equal((await otherPhone("POST", "/api/signin", { email, password })).status, 200);
  assert.equal((await web("DELETE", "/api/account", { password: "nope" })).status, 401);
  assert.equal((await web("DELETE", "/api/account", { password })).status, 200);
  assert.equal((await kitchen.next("hello", (m) => m.email === null)).email, null);
  assert.equal((await web("GET", "/api/me")).status, 401);
  assert.equal((await otherPhone("GET", "/api/me")).status, 401, "other phones are signed out too");
  assert.equal((await browser(HOME)("POST", "/api/signin", { email, password })).status, 401, "the account is gone");

  kitchen.ws.close(); bedroom.ws.close();
});
