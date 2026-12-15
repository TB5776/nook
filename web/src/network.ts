import { DurableObject } from "cloudflare:workers";
import type { Env } from "./index";

/**
 * One per home connection to the internet (its public address). Lists the Nooks connected through it right now,
 * so a phone on the same Wi-Fi can find them, and counts sign-ups so one place can't make thousands of accounts.
 */
export class Network extends DurableObject<Env> {
  async add(device: string) {
    await this.ctx.storage.put(`d:${device}`, Date.now());
  }

  async remove(device: string) {
    await this.ctx.storage.delete(`d:${device}`);
  }

  async devices(): Promise<string[]> {
    const all = await this.ctx.storage.list<number>({ prefix: "d:" });
    return [...all.keys()].map((k) => k.slice(2));
  }

  async has(device: string): Promise<boolean> {
    return (await this.ctx.storage.get(`d:${device}`)) !== undefined;
  }

  /** True while under [limit] uses of [what] in the last [windowMs]. Counts this use. */
  async allow(what: string, limit: number, windowMs: number): Promise<boolean> {
    const now = Date.now();
    const recent = ((await this.ctx.storage.get<number[]>(`r:${what}`)) ?? []).filter((t) => now - t < windowMs);
    if (recent.length >= limit) return false;
    recent.push(now);
    await this.ctx.storage.put(`r:${what}`, recent);
    return true;
  }
}

/** Groups IPv6 addresses by their /64, which is one home network. */
export function networkKey(ip: string): string {
  if (!ip.includes(":")) return ip;
  return ip.split(":").slice(0, 4).join(":");
}
