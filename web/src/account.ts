import { DurableObject } from "cloudflare:workers";
import { randomHex, same, sha256 } from "./crypto";
import { cleanSettings, roomKey, type MusicCommand, type Playing, type Settings, type Target } from "./protocol";
import type { Env } from "./index";

/** Photos are stored in pieces this size, under the database's limit for one value. */
const CHUNK = 1_000_000;
export const MAX_PHOTO = 8_000_000;
const MAX_PHOTOS = 300;
const KEEP_MESSAGES = 100;

export interface DeviceView {
  id: string; name: string; model: string; online: boolean; seen: number; added: number; settings: Settings; room: string;
  /** What it's playing, while it's online. */
  playing: Playing | null;
}

/** One per account: its sessions, Nooks, their settings, photos and messages. */
export class Account extends DurableObject<Env> {
  private sql = this.ctx.storage.sql;

  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    this.setUp();
  }

  private meta(k: string): string | null {
    return (this.sql.exec("SELECT v FROM meta WHERE k = ?", k).toArray()[0]?.v as string) ?? null;
  }

  private setMeta(k: string, v: string) {
    this.sql.exec("INSERT OR REPLACE INTO meta (k, v) VALUES (?, ?)", k, v);
  }

  private device(id: string) {
    return this.env.DEVICES.get(this.env.DEVICES.idFromName(id));
  }

  // --- Sessions ---

  /** Starts the account if it's new. */
  async open(email: string): Promise<void> {
    if (!this.meta("email")) this.setMeta("email", email);
  }

  async email(): Promise<string | null> {
    return this.meta("email");
  }

  /** Returns the secret half of a new session token. */
  async newSession(label: string): Promise<string> {
    const secret = randomHex(32);
    this.sql.exec("INSERT INTO sessions VALUES (?, ?, ?, ?)", await sha256(secret), Date.now(), Date.now(), label.slice(0, 120));
    return secret;
  }

  /** The tables. Run again after erase(), since the object lives on and later calls must find an empty account. */
  private setUp(): void {
    this.sql.exec(`
      CREATE TABLE IF NOT EXISTS meta (k TEXT PRIMARY KEY, v TEXT);
      CREATE TABLE IF NOT EXISTS sessions (hash TEXT PRIMARY KEY, created INTEGER, used INTEGER, label TEXT);
      CREATE TABLE IF NOT EXISTS devices (id TEXT PRIMARY KEY, name TEXT, model TEXT, added INTEGER, seen INTEGER, online INTEGER,
        settings TEXT DEFAULT '{}', pending TEXT DEFAULT '{}');
      CREATE TABLE IF NOT EXISTS photos (id TEXT PRIMARY KEY, created INTEGER, bytes INTEGER, type TEXT, rooms TEXT DEFAULT '[]');
      CREATE TABLE IF NOT EXISTS photo_chunks (id TEXT, n INTEGER, data BLOB, PRIMARY KEY (id, n));
      CREATE TABLE IF NOT EXISTS playing (id TEXT PRIMARY KEY, data TEXT);
      CREATE TABLE IF NOT EXISTS messages (id INTEGER PRIMARY KEY AUTOINCREMENT, at INTEGER, text TEXT, target TEXT, speak INTEGER, sender TEXT, delivered INTEGER);
    `);
  }

  async checkSession(secret: string): Promise<boolean> {
    const hash = await sha256(secret);
    const row = this.sql.exec("SELECT hash FROM sessions WHERE hash = ?", hash).toArray()[0];
    if (!row || !same(row.hash as string, hash)) return false;
    this.sql.exec("UPDATE sessions SET used = ? WHERE hash = ?", Date.now(), hash);
    return true;
  }

  async endSession(secret: string): Promise<void> {
    this.sql.exec("DELETE FROM sessions WHERE hash = ?", await sha256(secret));
  }

  /** Signs out everywhere but [keep]. */
  async endOtherSessions(keep: string): Promise<void> {
    this.sql.exec("DELETE FROM sessions WHERE hash != ?", await sha256(keep));
  }

  // --- Devices and rooms ---

  private devices(): DeviceView[] {
    const playing = new Map(this.sql.exec("SELECT id, data FROM playing").toArray().map((r) => [r.id as string, JSON.parse(r.data as string) as Playing]));
    return this.sql.exec("SELECT * FROM devices ORDER BY added").toArray().map((r) => {
      const settings = JSON.parse(r.settings as string) as Settings;
      const id = r.id as string;
      return {
        id, name: r.name as string, model: r.model as string, online: !!r.online, seen: r.seen as number, added: r.added as number, settings,
        room: (settings.room as string) ?? "", playing: r.online ? playing.get(id) ?? null : null,
      };
    });
  }

  private hasDevice(id: string) {
    return this.sql.exec("SELECT 1 FROM devices WHERE id = ?", id).toArray().length > 0;
  }

  async summary() {
    const devices = this.devices();
    return { email: this.meta("email"), devices, rooms: rooms(devices), photos: this.photoList(), messages: this.messageList() };
  }

  async ownsDevice(id: string): Promise<boolean> {
    return this.hasDevice(id);
  }

  async addDevice(id: string, name: string, model: string, online: boolean): Promise<void> {
    if (!this.hasDevice(id)) this.sql.exec("INSERT INTO devices (id, name, model, added, seen, online) VALUES (?, ?, ?, ?, ?, ?)", id, name, model, Date.now(), Date.now(), online ? 1 : 0);
    await this.everyone({ type: "rooms", ...this.roomsMessage() });
  }

  /** With [tell], also takes the Nook out on its side. */
  async removeDevice(id: string, tell = true): Promise<void> {
    if (!this.hasDevice(id)) return;
    this.sql.exec("DELETE FROM devices WHERE id = ?", id);
    this.sql.exec("DELETE FROM playing WHERE id = ?", id);
    if (tell) await this.device(id).setAccount(null);
    await this.everyone({ type: "rooms", ...this.roomsMessage() });
  }

  async rename(id: string, name: string): Promise<void> {
    this.sql.exec("UPDATE devices SET name = ? WHERE id = ?", name.trim().slice(0, 60) || "Nook", id);
  }

  async deviceOnline(id: string, online: boolean): Promise<void> {
    this.sql.exec("UPDATE devices SET online = ?, seen = ? WHERE id = ?", online ? 1 : 0, Date.now(), id);
  }

  private roomsMessage() {
    const devices = this.devices();
    return { rooms: rooms(devices), devices: devices.map((d) => ({ id: d.id, name: d.name, room: d.room })) };
  }

  /** What a Nook is told when it connects: its account, the other Nooks, its photos, and changes made while it was away. */
  async helloFor(id: string) {
    const row = this.sql.exec("SELECT pending FROM devices WHERE id = ?", id).toArray()[0];
    const pending = row ? (JSON.parse(row.pending as string) as Settings) : {};
    return { type: "hello", email: this.meta("email"), you: id, ...this.roomsMessage(), photos: this.photosFor(id), settings: pending };
  }

  // --- Settings, kept in step. The most recent change wins. ---

  /** A Nook reporting its settings, and which changes from the web it has [applied] (it may have adjusted them, e.g. a town's spelling). */
  async settingsFromDevice(id: string, values: Settings, applied: string[] = []): Promise<void> {
    const row = this.sql.exec("SELECT settings, pending FROM devices WHERE id = ?", id).toArray()[0];
    if (!row) return;
    const before = JSON.parse(row.settings as string) as Settings;
    const pending = JSON.parse(row.pending as string) as Settings;
    for (const [k, v] of Object.entries(values)) if (pending[k] === v) delete pending[k];
    for (const k of applied) delete pending[k];
    this.sql.exec("UPDATE devices SET settings = ?, pending = ?, seen = ? WHERE id = ?", JSON.stringify({ ...before, ...values }), JSON.stringify(pending), Date.now(), id);
    if (values.room !== undefined && values.room !== before.room) await this.everyone({ type: "rooms", ...this.roomsMessage() });
  }

  /** A change from the web app. Shown at once, and sent to the Nook now or when it's next online. */
  async settingsFromWeb(id: string, values: Settings): Promise<Settings | null> {
    const row = this.sql.exec("SELECT settings, pending FROM devices WHERE id = ?", id).toArray()[0];
    if (!row) return null;
    const clean = cleanSettings(values);
    // Choosing a set place puts the clock back there, rather than where it was dragged.
    if (clean.clockPlace !== undefined) { clean.clockX = null; clean.clockY = null; }
    const settings = { ...(JSON.parse(row.settings as string) as Settings), ...clean };
    const pending = { ...(JSON.parse(row.pending as string) as Settings), ...clean };
    this.sql.exec("UPDATE devices SET settings = ?, pending = ? WHERE id = ?", JSON.stringify(settings), JSON.stringify(pending), id);
    await this.device(id).deliver({ type: "settings", values: clean });
    if (clean.room !== undefined) await this.everyone({ type: "rooms", ...this.roomsMessage() });
    return settings;
  }

  // --- Photos ---

  private photoList() {
    return this.sql.exec("SELECT id, created, bytes, rooms FROM photos ORDER BY created DESC").toArray()
      .map((r) => ({ id: r.id as string, created: r.created as number, bytes: r.bytes as number, rooms: JSON.parse(r.rooms as string) as string[] }));
  }

  /** Photos for a Nook: those for every room, and those for its own. */
  private photosFor(id: string): string[] {
    const room = roomKey(this.devices().find((d) => d.id === id)?.room ?? "");
    return this.photoList().filter((p) => p.rooms.length === 0 || p.rooms.some((r) => roomKey(r) === room)).map((p) => p.id);
  }

  async addPhoto(data: ArrayBuffer, type: string, photoRooms: string[]): Promise<string | "full"> {
    if (this.photoList().length >= MAX_PHOTOS) return "full";
    const id = randomHex(12);
    this.sql.exec("INSERT INTO photos (id, created, bytes, type, rooms) VALUES (?, ?, ?, ?, ?)", id, Date.now(), data.byteLength, type, JSON.stringify(photoRooms));
    for (let n = 0; n * CHUNK < data.byteLength; n++) {
      this.sql.exec("INSERT INTO photo_chunks VALUES (?, ?, ?)", id, n, data.slice(n * CHUNK, (n + 1) * CHUNK));
    }
    await this.photosChanged();
    return id;
  }

  async photo(id: string): Promise<{ data: Uint8Array; type: string } | null> {
    const row = this.sql.exec("SELECT type, bytes FROM photos WHERE id = ?", id).toArray()[0];
    if (!row) return null;
    const out = new Uint8Array(row.bytes as number);
    let at = 0;
    for (const c of this.sql.exec("SELECT data FROM photo_chunks WHERE id = ? ORDER BY n", id)) {
      const part = new Uint8Array(c.data as ArrayBuffer);
      out.set(part, at);
      at += part.byteLength;
    }
    return { data: out, type: row.type as string };
  }

  async setPhotoRooms(id: string, photoRooms: string[]): Promise<boolean> {
    const changed = this.sql.exec("UPDATE photos SET rooms = ? WHERE id = ?", JSON.stringify(photoRooms), id).rowsWritten > 0;
    if (changed) await this.photosChanged();
    return changed;
  }

  async deletePhoto(id: string): Promise<void> {
    this.sql.exec("DELETE FROM photo_chunks WHERE id = ?", id);
    this.sql.exec("DELETE FROM photos WHERE id = ?", id);
    await this.photosChanged();
  }

  /** Each Nook gets its own list, as photos can be for one room. */
  private async photosChanged() {
    await Promise.all(this.devices().map((d) => this.device(d.id).deliver({ type: "photos", photos: this.photosFor(d.id) })));
  }

  // --- Messages and commands for other rooms ---

  private messageList() {
    return this.sql.exec("SELECT * FROM messages ORDER BY id DESC LIMIT 30").toArray()
      .map((r) => ({ id: r.id as number, at: r.at as number, text: r.text as string, target: r.target as string, speak: !!r.speak, sender: r.sender as string, delivered: r.delivered as number }));
  }

  private targets(to: Target, except?: string): DeviceView[] {
    const all = this.devices().filter((d) => d.id !== except);
    if ("all" in to) return all;
    if ("device" in to) return all.filter((d) => d.id === to.device);
    return all.filter((d) => roomKey(d.room) === roomKey(to.room));
  }

  /** A note from the web app. Returns how many Nooks got it. */
  async message(text: string, to: Target, speak: boolean, sender: string, except?: string): Promise<number> {
    const devices = this.targets(to, except);
    const results = await Promise.all(devices.map((d) => this.device(d.id).deliver({ type: "message", text, speak, from: sender })));
    const delivered = results.filter(Boolean).length;
    this.sql.exec("INSERT INTO messages (at, text, target, speak, sender, delivered) VALUES (?, ?, ?, ?, ?, ?)", Date.now(), text, describe(to, this.devices()), speak ? 1 : 0, sender, delivered);
    this.sql.exec("DELETE FROM messages WHERE id NOT IN (SELECT id FROM messages ORDER BY id DESC LIMIT ?)", KEEP_MESSAGES);
    return delivered;
  }

  /** A Nook saying what it's playing now. */
  async playingFromDevice(id: string, now: Playing | null): Promise<void> {
    if (!this.hasDevice(id)) return;
    if (now) this.sql.exec("INSERT OR REPLACE INTO playing (id, data) VALUES (?, ?)", id, JSON.stringify(now));
    else this.sql.exec("DELETE FROM playing WHERE id = ?", id);
  }

  /** Plays, pauses, skips or sets the volume on the chosen Nooks. Returns how many were online to hear it. */
  async music(to: Target, command: MusicCommand): Promise<number> {
    const results = await Promise.all(this.targets(to).map((d) => this.device(d.id).deliver({ type: "music", ...command })));
    return results.filter(Boolean).length;
  }

  /** From one Nook to others: an announcement to read out, or a command to carry out. */
  async relay(from: string, to: Target, kind: "announce" | "command", text: string): Promise<number> {
    const sender = this.devices().find((d) => d.id === from);
    if (!sender) return 0;
    const fromName = sender.room ? `the ${sender.room.replace(/^the /i, "")}` : sender.name;
    if (kind === "announce") return this.message(text, to, true, fromName, from);
    const results = await Promise.all(this.targets(to, from).map((d) => this.device(d.id).deliver({ type: "command", text, from: fromName })));
    return results.filter(Boolean).length;
  }

  private async everyone(message: object) {
    await Promise.all(this.devices().map((d) => this.device(d.id).deliver(message)));
  }

  /** Deletes the account: every Nook leaves it, then everything is erased. */
  async erase(): Promise<void> {
    await Promise.all(this.devices().map((d) => this.device(d.id).forget()));
    await this.ctx.storage.deleteAll();
    this.setUp();
  }
}

/** Each room once, as first written. */
function rooms(devices: DeviceView[]): string[] {
  const seen = new Map<string, string>();
  for (const d of devices) if (d.room.trim() && !seen.has(roomKey(d.room))) seen.set(roomKey(d.room), d.room.trim());
  return [...seen.values()].sort();
}

function describe(to: Target, devices: DeviceView[]): string {
  if ("all" in to) return "Every Nook";
  if ("room" in to) return `The ${to.room.replace(/^the /i, "")}`;
  return devices.find((d) => d.id === to.device)?.name ?? "A Nook";
}
