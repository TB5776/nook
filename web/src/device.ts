import { DurableObject } from "cloudflare:workers";
import { same, sha256 } from "./crypto";
import { networkKey } from "./network";
import { cleanPlaying, cleanSettings, cleanTarget } from "./protocol";
import type { Env } from "./index";

interface Stored {
  id: string;
  secret: string; // SHA-256 of the device's secret
  account: string | null;
  name: string;
  model: string;
  network: string | null;
  /** Someone on the same Wi-Fi asked to add this Nook to their account; it's waiting for a tap on the Nook. */
  claim: { account: string; email: string; until: number } | null;
  /** An account this Nook just left or turned down, which mustn't keep asking to add it. */
  quiet?: { account: string; until: number } | null;
}

const QUIET_MS = 24 * 3600_000;

const CLAIM_MS = 5 * 60_000;

/** One per Nook: its secret, which account it's in, and its live connection. */
export class Device extends DurableObject<Env> {
  constructor(ctx: DurableObjectState, env: Env) {
    super(ctx, env);
    // Answered without waking this object, so a quiet Nook costs nothing.
    ctx.setWebSocketAutoResponse(new WebSocketRequestResponsePair("ping", "pong"));
  }

  private async stored() {
    return (await this.ctx.storage.get<Stored>("device")) ?? null;
  }

  private async save(d: Stored) {
    await this.ctx.storage.put("device", d);
  }

  private account(id: string) {
    return this.env.ACCOUNTS.get(this.env.ACCOUNTS.idFromName(id));
  }

  private networkOf(key: string) {
    return this.env.NETWORKS.get(this.env.NETWORKS.idFromName(key));
  }

  /** The first secret a new Nook presents becomes its own. Returns false for a wrong one. */
  async authenticate(id: string, secret: string, register = false): Promise<boolean> {
    const d = await this.stored();
    const hash = await sha256(secret);
    if (d) return same(d.secret, hash);
    if (!register) return false;
    await this.save({ id, secret: hash, account: null, name: "Nook", model: "", network: null, claim: null });
    return true;
  }

  async info() {
    const d = await this.stored();
    if (!d) return null;
    const quiet = d.quiet && d.quiet.until > Date.now() ? d.quiet.account : null;
    return { id: d.id, account: d.account, name: d.name, model: d.model, online: this.ctx.getWebSockets().length > 0, claim: d.claim && d.claim.until > Date.now() ? d.claim : null, quiet };
  }

  /** The connection from the Nook. The Worker has already checked its secret. */
  async fetch(request: Request): Promise<Response> {
    const d = await this.stored();
    if (!d) return new Response("Unknown device", { status: 403 });
    const pair = new WebSocketPair();
    // One connection per Nook: a new one replaces any left over.
    for (const old of this.ctx.getWebSockets()) old.close(4000, "Replaced");
    this.ctx.acceptWebSocket(pair[1]);
    d.name = (request.headers.get("X-Nook-Name") ?? d.name).slice(0, 60) || "Nook";
    d.model = (request.headers.get("X-Nook-Model") ?? "").slice(0, 60);
    const net = networkKey(request.headers.get("CF-Connecting-IP") ?? "");
    if (d.network && d.network !== net) await this.networkOf(d.network).remove(d.id);
    d.network = net || null;
    await this.save(d);
    if (d.network) await this.networkOf(d.network).add(d.id);
    if (d.account) await this.account(d.account).deviceOnline(d.id, true);
    await this.sendHello(pair[1], d);
    return new Response(null, { status: 101, webSocket: pair[0] });
  }

  private async sendHello(ws: WebSocket, d: Stored) {
    const hello = d.account ? await this.account(d.account).helloFor(d.id) : { type: "hello", email: null };
    ws.send(JSON.stringify(hello));
    if (d.claim && d.claim.until > Date.now()) ws.send(JSON.stringify({ type: "claim", email: d.claim.email }));
  }

  /** Sends to the Nook if it's connected. */
  async deliver(message: object): Promise<boolean> {
    const sockets = this.ctx.getWebSockets();
    for (const ws of sockets) ws.send(JSON.stringify(message));
    return sockets.length > 0;
  }

  /** Asks the Nook's owner, on its screen, to let it join [account]. */
  async requestClaim(account: string, email: string): Promise<"asked" | "taken" | "quiet"> {
    const d = await this.stored();
    if (!d) return "taken";
    if (d.account === account) return "asked";
    if (d.account) return "taken";
    if (d.quiet && d.quiet.account === account && d.quiet.until > Date.now()) return "quiet";
    d.claim = { account, email, until: Date.now() + CLAIM_MS };
    await this.save(d);
    await this.deliver({ type: "claim", email });
    return "asked";
  }

  /** Joins [account] (or leaves, with null) and tells the Nook. */
  async setAccount(account: string | null): Promise<void> {
    const d = await this.stored();
    if (!d) return;
    const old = d.account;
    d.account = account;
    d.claim = null;
    // Signed out or taken out: don't ask to join that account again straight away. Signing in on the Nook still works.
    d.quiet = old && !account ? { account: old, until: Date.now() + QUIET_MS } : null;
    await this.save(d);
    if (old && old !== account) await this.account(old).removeDevice(d.id, false);
    if (account) {
      await this.account(account).addDevice(d.id, d.name, d.model, this.ctx.getWebSockets().length > 0);
    }
    for (const ws of this.ctx.getWebSockets()) await this.sendHello(ws, d);
  }

  async webSocketMessage(ws: WebSocket, data: string | ArrayBuffer) {
    if (typeof data !== "string" || data.length > 64_000) return;
    let message: any;
    try { message = JSON.parse(data); } catch { return; }
    const d = await this.stored();
    if (!d) return ws.close(4003, "Unknown device");
    switch (message?.type) {
      case "settings":
        if (d.account) {
          const applied = Array.isArray(message.applied) ? message.applied.filter((k: unknown): k is string => typeof k === "string").slice(0, 50) : [];
          await this.account(d.account).settingsFromDevice(d.id, cleanSettings(message.values), applied);
        }
        break;
      case "playing":
        if (d.account) await this.account(d.account).playingFromDevice(d.id, cleanPlaying(message.now));
        break;
      case "claim-answer": {
        const claim = d.claim;
        if (!claim || claim.until < Date.now()) break;
        if (message.allow === true) await this.setAccount(claim.account);
        else { d.quiet = { account: claim.account, until: Date.now() + QUIET_MS }; d.claim = null; await this.save(d); }
        break;
      }
      case "send": {
        // "announce dinner's ready in the kitchen", or a command for the Nook in another room.
        const to = cleanTarget(message.to);
        const text = typeof message.text === "string" ? message.text.trim().slice(0, 500) : "";
        const kind = message.kind === "command" ? "command" : "announce";
        if (d.account && to && text) {
          const sent = await this.account(d.account).relay(d.id, to, kind, text);
          ws.send(JSON.stringify({ type: "sent", id: message.id ?? null, count: sent }));
        }
        break;
      }
    }
  }

  async webSocketClose(ws: WebSocket) {
    await this.gone(ws);
  }

  async webSocketError(ws: WebSocket) {
    await this.gone(ws);
  }

  private async gone(closed: WebSocket) {
    if (this.ctx.getWebSockets().some((ws) => ws !== closed && ws.readyState === WebSocket.OPEN)) return;
    const d = await this.stored();
    if (!d) return;
    if (d.network) await this.networkOf(d.network).remove(d.id);
    if (d.account) await this.account(d.account).deviceOnline(d.id, false);
  }

  /** Leaves its account, when the account is deleted. */
  async forget(): Promise<void> {
    const d = await this.stored();
    if (d) await this.deliver({ type: "hello", email: null });
    if (d?.network) await this.networkOf(d.network).remove(d.id);
    if (d) { d.account = null; d.claim = null; await this.save(d); }
  }
}
