/** What the web app and Nook agree on. Nook checks everything again on its side. */

/** Settings that are kept in step between a Nook and the web app. Secrets such as the Gemini key never leave the device. */
type Rule =
  | { kind: "text"; max: number }
  | { kind: "choice"; of: readonly string[] }
  | { kind: "flag" }
  | { kind: "number"; min: number; max: number; whole?: boolean }
  | { kind: "time" }
  | { kind: "fraction"; nullable: true };

export const SYNCED: Record<string, Rule> = {
  room: { kind: "text", max: 40 },
  city: { kind: "text", max: 80 },
  theme: { kind: "choice", of: ["AUTO", "LIGHT", "DARK"] },
  face: { kind: "choice", of: ["photo", "standby", "weather", "digits", "bubble"] },
  clockSize: { kind: "choice", of: ["SMALL", "MEDIUM", "LARGE"] },
  clockPlace: { kind: "choice", of: ["BOTTOM_LEFT", "BOTTOM_CENTRE", "CENTRE", "TOP_LEFT"] },
  clockX: { kind: "fraction", nullable: true },
  clockY: { kind: "fraction", nullable: true },
  clock24: { kind: "flag" },
  clockWeather: { kind: "flag" },
  clockDate: { kind: "flag" },
  uiScale: { kind: "number", min: 0.7, max: 1.4 },
  night: { kind: "choice", of: ["OFF", "TIMES", "SUNSET", "DARK"] },
  nightFrom: { kind: "time" },
  nightTo: { kind: "time" },
  nightBrightness: { kind: "number", min: 0, max: 1 },
  doorbell: { kind: "choice", of: ["SHOW", "SAY", "OFF"] },
  snoozeMinutes: { kind: "number", min: 1, max: 30, whole: true },
  sunriseMinutes: { kind: "number", min: 0, max: 60, whole: true },
  followUpSeconds: { kind: "number", min: 0, max: 15, whole: true },
  autoUpdate: { kind: "flag" },
};

export type Settings = Record<string, string | number | boolean | null>;

/** Keeps only known settings with sensible values. */
export function cleanSettings(input: unknown): Settings {
  const out: Settings = {};
  if (!input || typeof input !== "object") return out;
  for (const [key, value] of Object.entries(input as Record<string, unknown>)) {
    const rule = SYNCED[key];
    if (!rule) continue;
    switch (rule.kind) {
      case "text":
        if (typeof value === "string") out[key] = value.trim().slice(0, rule.max);
        break;
      case "choice":
        if (typeof value === "string" && rule.of.includes(value)) out[key] = value;
        break;
      case "flag":
        if (typeof value === "boolean") out[key] = value;
        break;
      case "number":
        if (typeof value === "number" && Number.isFinite(value) && value >= rule.min && value <= rule.max && (!rule.whole || Number.isInteger(value))) out[key] = value;
        break;
      case "time":
        if (typeof value === "string" && /^([01]\d|2[0-3]):[0-5]\d$/.test(value)) out[key] = value;
        break;
      case "fraction":
        if (value === null || (typeof value === "number" && value >= 0 && value <= 1)) out[key] = value as number | null;
        break;
    }
  }
  return out;
}

/** A room name as people say it, for matching "in the kitchen". */
export const roomKey = (room: string) => room.trim().toLowerCase().replace(/^the /, "").replace(/\s+/g, " ");

export type Target = { all: true } | { room: string } | { device: string };

export function cleanTarget(input: unknown): Target | null {
  if (input === "all") return { all: true };
  if (typeof input !== "string") return null;
  if (input.startsWith("room:") && input.length > 5) return { room: input.slice(5, 45) };
  if (input.startsWith("device:") && /^[0-9a-f]{32}$/.test(input.slice(7))) return { device: input.slice(7) };
  return null;
}

const text = (v: unknown, max: number) => (typeof v === "string" ? v.trim().slice(0, max) : "");
const whole = (v: unknown, min: number, max: number) =>
  typeof v === "number" && Number.isFinite(v) ? Math.min(max, Math.max(min, Math.round(v))) : null;

/** What a Nook says it's playing. Null when nothing is. */
export type Playing = {
  title: string; artist: string; album: string; source: string;
  playing: boolean; radio: boolean; live: boolean; canSkip: boolean;
  duration: number; position: number; volume: number | null; note: string; at: number;
};

export function cleanPlaying(input: unknown): Playing | null {
  if (!input || typeof input !== "object") return null;
  const p = input as Record<string, unknown>;
  const title = text(p.title, 200);
  const note = text(p.note, 200);
  if (!title && !note) return null;
  return {
    title, note,
    artist: text(p.artist, 200), album: text(p.album, 200), source: text(p.source, 60),
    playing: p.playing === true, radio: p.radio === true, live: p.live === true, canSkip: p.canSkip !== false,
    duration: whole(p.duration, 0, 24 * 3600_000) ?? 0, position: whole(p.position, 0, 24 * 3600_000) ?? 0,
    volume: whole(p.volume, 0, 100), at: Date.now(),
  };
}

export const MUSIC_ACTIONS = ["play", "search", "pause", "resume", "next", "previous", "volume"] as const;
export type MusicAction = (typeof MUSIC_ACTIONS)[number];
export type MusicCommand = { action: MusicAction; title?: string; artist?: string; album?: string; text?: string; app?: string; level?: number };

/** A music command from the web app, or null if it doesn't make sense. */
export function cleanMusic(input: unknown): MusicCommand | null {
  if (!input || typeof input !== "object") return null;
  const m = input as Record<string, unknown>;
  const action = MUSIC_ACTIONS.find((a) => a === m.action);
  if (!action) return null;
  const app = text(m.app, 40) || undefined;
  switch (action) {
    case "play": {
      const title = text(m.title, 200), artist = text(m.artist, 200), album = text(m.album, 200);
      if (!title && !artist && !album) return null;
      return { action, ...(title && { title }), ...(artist && { artist }), ...(album && { album }), ...(app && { app }) };
    }
    case "search": {
      const t = text(m.text, 200);
      return t ? { action, text: t, ...(app && { app }) } : null;
    }
    case "volume": {
      const level = whole(m.level, 0, 100);
      return level === null ? null : { action, level };
    }
    default:
      return { action };
  }
}
