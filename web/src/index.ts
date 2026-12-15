import { Account, MAX_PHOTO } from "./account";
import { Device } from "./device";
import { Network, networkKey } from "./network";
import { search, type Kind } from "./music";
import { cleanMusic, cleanTarget } from "./protocol";
import { User } from "./user";

export { Account, Device, Network, User };

export interface Env {
  ASSETS: Fetcher;
  USERS: DurableObjectNamespace<User>;
  ACCOUNTS: DurableObjectNamespace<Account>;
  DEVICES: DurableObjectNamespace<Device>;
  NETWORKS: DurableObjectNamespace<Network>;
}

const COOKIE = "nook_session";
const YEAR = 365 * 24 * 3600;

const json = (body: unknown, status = 200, headers: HeadersInit = {}) =>
  new Response(JSON.stringify(body), { status, headers: { "Content-Type": "application/json", "Cache-Control": "no-store", ...headers } });
const fail = (status: number, error: string) => json({ error }, status);

const validEmail = (e: unknown): e is string => typeof e === "string" && e.length <= 200 && /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(e);
const validPassword = (p: unknown): p is string => typeof p === "string" && p.length >= 8 && p.length <= 200;
const deviceId = (s: string | null | undefined) => (s && /^[0-9a-f]{32}$/.test(s) ? s : null);

async function body(request: Request): Promise<any> {
  try { return await request.json(); } catch { return {}; }
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    if (!url.pathname.startsWith("/api/")) return env.ASSETS.fetch(request);
    try {
      return await route(request, env, url);
    } catch (e) {
      console.error(e);
      return fail(500, "Something went wrong. Try again.");
    }
  },
} satisfies ExportedHandler<Env>;

async function route(request: Request, env: Env, url: URL): Promise<Response> {
  const path = url.pathname;
  const method = request.method;
  const ip = request.headers.get("CF-Connecting-IP") ?? "";
  const network = env.NETWORKS.get(env.NETWORKS.idFromName(networkKey(ip)));
  const user = (email: string) => env.USERS.get(env.USERS.idFromName(email.trim().toLowerCase()));
  const account = (id: string) => env.ACCOUNTS.get(env.ACCOUNTS.idFromName(id));
  const device = (id: string) => env.DEVICES.get(env.DEVICES.idFromName(id));

  // --- From Nooks, which prove who they are with their own secret ---
  if (path.startsWith("/api/device/")) {
    const id = deviceId(request.headers.get("X-Nook-Device"));
    const secret = (request.headers.get("Authorization") ?? "").replace(/^Bearer /, "");
    if (!id || secret.length < 32) return fail(401, "Unknown device");
    const register = path === "/api/device/connect";
    if (!(await device(id).authenticate(id, secret, register))) return fail(401, "Unknown device");

    if (path === "/api/device/connect") {
      if (request.headers.get("Upgrade") !== "websocket") return fail(426, "Expected a WebSocket");
      return device(id).fetch(request);
    }
    if (path === "/api/device/signin" && method === "POST") {
      const { email, password } = await body(request);
      if (!validEmail(email) || typeof password !== "string") return fail(400, "Enter your email and password.");
      const found = await user(email).check(password);
      if (found === "locked") return fail(429, "Too many wrong passwords. Try again in 15 minutes.");
      if (!found) return fail(401, "That email and password don't match.");
      await device(id).setAccount(found);
      return json({ ok: true });
    }
    if (path === "/api/device/signout" && method === "POST") {
      const info = await device(id).info();
      if (info?.account) await account(info.account).removeDevice(id);
      return json({ ok: true });
    }
    const photo = path.match(/^\/api\/device\/photos\/([0-9a-f]{24})$/);
    if (photo && method === "GET") {
      const info = await device(id).info();
      const found = info?.account ? await account(info.account).photo(photo[1]) : null;
      return found ? new Response(found.data, { headers: { "Content-Type": found.type, "Cache-Control": "private, max-age=31536000, immutable" } }) : fail(404, "No such photo");
    }
    return fail(404, "Not found");
  }

  // Changes must come from Nook's own page: other sites can't add this header without the browser asking first.
  if (method !== "GET" && request.headers.get("X-Nook") !== "1") return fail(403, "Use the Nook web app.");

  // --- Signing in ---
  if (path === "/api/signup" && method === "POST") {
    const { email, password } = await body(request);
    if (!validEmail(email)) return fail(400, "Enter a real email address.");
    if (!validPassword(password)) return fail(400, "Use a password of at least 8 characters.");
    if (!(await network.allow("signup", 5, 3600_000))) return fail(429, "Too many new accounts from here. Try again later.");
    const id = await user(email).create(email.trim().toLowerCase(), password);
    if (!id) return fail(409, "There's already an account with that email. Sign in instead.");
    await account(id).open(email.trim().toLowerCase());
    return signedIn(id, await account(id).newSession(request.headers.get("User-Agent") ?? ""));
  }
  if (path === "/api/signin" && method === "POST") {
    const { email, password } = await body(request);
    if (!validEmail(email) || typeof password !== "string") return fail(400, "Enter your email and password.");
    if (!(await network.allow("signin", 30, 600_000))) return fail(429, "Too many tries. Wait a few minutes.");
    const id = await user(email).check(password);
    if (id === "locked") return fail(429, "Too many wrong passwords. Try again in 15 minutes.");
    if (!id) return fail(401, "That email and password don't match.");
    return signedIn(id, await account(id).newSession(request.headers.get("User-Agent") ?? ""));
  }

  // --- Everything else needs a session ---
  const session = readSession(request);
  if (!session || !(await account(session.account).checkSession(session.secret))) return fail(401, "Sign in first.");
  const me = account(session.account);

  if (path === "/api/signout" && method === "POST") {
    await me.endSession(session.secret);
    return json({ ok: true }, 200, { "Set-Cookie": `${COOKIE}=; Path=/; Max-Age=0; HttpOnly; Secure; SameSite=Strict` });
  }
  if (path === "/api/me" && method === "GET") return json(await me.summary());
  if (path === "/api/password" && method === "POST") {
    const { old, password } = await body(request);
    if (!validPassword(password)) return fail(400, "Use a password of at least 8 characters.");
    const email = await me.email();
    if (!email || typeof old !== "string" || !(await user(email).changePassword(old, password))) return fail(401, "Your current password isn't right.");
    await me.endOtherSessions(session.secret);
    return json({ ok: true });
  }
  if (path === "/api/account" && method === "DELETE") {
    const { password } = await body(request);
    const email = await me.email();
    if (!email || typeof password !== "string" || (await user(email).check(password)) !== session.account) return fail(401, "Your password isn't right.");
    await me.erase();
    await user(email).remove();
    return json({ ok: true }, 200, { "Set-Cookie": `${COOKIE}=; Path=/; Max-Age=0; HttpOnly; Secure; SameSite=Strict` });
  }

  // Nooks connected through the same internet connection as this browser, that aren't in an account yet.
  if (path === "/api/nearby" && method === "GET") {
    const ids = await network.devices();
    const infos = (await Promise.all(ids.map((id) => device(id).info())))
      .filter((d) => d && d.online && (!d.account || d.account === session.account) && d.quiet !== session.account);
    return json(infos.map((d) => ({ id: d!.id, name: d!.name, model: d!.model, yours: d!.account === session.account, waiting: d!.claim?.account === session.account })));
  }
  const add = path.match(/^\/api\/nearby\/([0-9a-f]{32})\/add$/);
  if (add && method === "POST") {
    // Only a Nook on the same Wi-Fi, and only once someone taps Add on its screen.
    if (!(await network.has(add[1]))) return fail(404, "That Nook isn't on this Wi-Fi.");
    const result = await device(add[1]).requestClaim(session.account, (await me.email()) ?? "");
    if (result === "taken") return fail(409, "That Nook is already in another account.");
    return json({ ok: true, asked: result === "asked" });
  }

  const one = path.match(/^\/api\/devices\/([0-9a-f]{32})(\/settings)?$/);
  if (one) {
    if (!(await me.ownsDevice(one[1]))) return fail(404, "No such Nook");
    if (one[2] && method === "PUT") {
      const settings = await me.settingsFromWeb(one[1], (await body(request)).values);
      return json({ settings });
    }
    if (!one[2] && method === "PATCH") {
      const { name } = await body(request);
      if (typeof name === "string") await me.rename(one[1], name);
      return json({ ok: true });
    }
    if (!one[2] && method === "DELETE") {
      await me.removeDevice(one[1]);
      return json({ ok: true });
    }
  }

  if (path === "/api/photos" && method === "POST") {
    const type = request.headers.get("Content-Type") ?? "";
    if (!/^image\/(jpeg|png|webp)$/.test(type)) return fail(415, "Photos have to be JPEG, PNG or WebP.");
    const data = await request.arrayBuffer();
    if (data.byteLength === 0 || data.byteLength > MAX_PHOTO) return fail(413, "That photo is too big.");
    const rooms = cleanRooms(url.searchParams.getAll("room"));
    const id = await me.addPhoto(data, type, rooms);
    return id === "full" ? fail(507, "That's the most photos an account can have. Delete some first.") : json({ id });
  }
  const photo = path.match(/^\/api\/photos\/([0-9a-f]{24})$/);
  if (photo) {
    if (method === "GET") {
      const found = await me.photo(photo[1]);
      return found ? new Response(found.data, { headers: { "Content-Type": found.type, "Cache-Control": "private, max-age=31536000, immutable" } }) : fail(404, "No such photo");
    }
    if (method === "PATCH") return (await me.setPhotoRooms(photo[1], cleanRooms((await body(request)).rooms))) ? json({ ok: true }) : fail(404, "No such photo");
    if (method === "DELETE") { await me.deletePhoto(photo[1]); return json({ ok: true }); }
  }

  // --- Music ---
  if (path === "/api/music/search" && method === "GET") {
    const q = (url.searchParams.get("q") ?? "").trim().slice(0, 100);
    const kind = (["songs", "albums", "artists"] as const).find((k) => k === url.searchParams.get("kind")) ?? "songs";
    if (!q) return json([]);
    if (!(await network.allow("search", 60, 60_000))) return fail(429, "Slow down a moment, then search again.");
    const country = /^[A-Z]{2}$/.test(String(request.cf?.country ?? "")) ? String(request.cf?.country) : "GB";
    try {
      return json(await search(q, kind as Kind, country));
    } catch (e) {
      console.error(e);
      return fail(502, "Couldn't search for music just now. Try again in a minute.");
    }
  }
  if (path === "/api/music" && method === "POST") {
    const input = await body(request);
    const target = cleanTarget(input?.to);
    const command = cleanMusic(input);
    if (!target || !command) return fail(400, "Choose something to play and where.");
    const delivered = await me.music(target, command);
    if (!delivered) return fail(409, "That Nook isn't online right now.");
    return json({ delivered });
  }

  if (path === "/api/messages" && method === "POST") {
    const { text, to, speak } = await body(request);
    const target = cleanTarget(to);
    if (typeof text !== "string" || !text.trim() || !target) return fail(400, "Write a message and choose where it goes.");
    const delivered = await me.message(text.trim().slice(0, 500), target, speak === true, "the web app");
    return json({ delivered });
  }

  return fail(404, "Not found");
}

function cleanRooms(input: unknown): string[] {
  if (!Array.isArray(input)) return [];
  return [...new Set(input.filter((r): r is string => typeof r === "string" && r.trim().length > 0).map((r) => r.trim().slice(0, 40)))].slice(0, 20);
}

function signedIn(account: string, secret: string): Response {
  return json({ ok: true }, 200, { "Set-Cookie": `${COOKIE}=${account}.${secret}; Path=/; Max-Age=${YEAR}; HttpOnly; Secure; SameSite=Strict` });
}

function readSession(request: Request): { account: string; secret: string } | null {
  const cookie = request.headers.get("Cookie") ?? "";
  const value = cookie.split(/;\s*/).find((c) => c.startsWith(`${COOKIE}=`))?.slice(COOKIE.length + 1);
  const m = value?.match(/^([0-9a-f-]{36})\.([0-9a-f]{64})$/);
  return m ? { account: m[1], secret: m[2] } : null;
}
