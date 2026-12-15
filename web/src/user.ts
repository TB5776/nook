import { DurableObject } from "cloudflare:workers";
import { hashPassword, randomHex, ROUNDS, same } from "./crypto";
import type { Env } from "./index";

interface Stored {
  email: string;
  salt: string;
  hash: string;
  rounds: number;
  account: string;
  failures: number;
  lockedUntil: number;
}

/** Wrong passwords in a row before sign-in pauses, and for how long. */
const TRIES = 8;
const LOCK_MS = 15 * 60_000;

/** One per email address: the password check and which account it opens. */
export class User extends DurableObject<Env> {
  private async stored() {
    return (await this.ctx.storage.get<Stored>("user")) ?? null;
  }

  /** Returns the new account's id, or null if the address is taken. */
  async create(email: string, password: string): Promise<string | null> {
    if (await this.stored()) return null;
    const salt = randomHex(16);
    const user: Stored = { email, salt, hash: await hashPassword(password, salt), rounds: ROUNDS, account: crypto.randomUUID(), failures: 0, lockedUntil: 0 };
    await this.ctx.storage.put("user", user);
    return user.account;
  }

  /** The account id if the password is right. "locked" after too many wrong ones. */
  async check(password: string): Promise<string | null | "locked"> {
    const user = await this.stored();
    if (!user) {
      // Take as long as a real check, so timing doesn't reveal which addresses have accounts.
      await hashPassword(password, "nobody");
      return null;
    }
    if (Date.now() < user.lockedUntil) return "locked";
    const right = same(await hashPassword(password, user.salt, user.rounds), user.hash);
    user.failures = right ? 0 : user.failures + 1;
    if (user.failures >= TRIES) { user.lockedUntil = Date.now() + LOCK_MS; user.failures = 0; }
    await this.ctx.storage.put("user", user);
    return right ? user.account : null;
  }

  async changePassword(old: string, password: string): Promise<boolean> {
    const account = await this.check(old);
    if (!account || account === "locked") return false;
    const user = (await this.stored())!;
    user.salt = randomHex(16);
    user.hash = await hashPassword(password, user.salt);
    user.rounds = ROUNDS;
    await this.ctx.storage.put("user", user);
    return true;
  }

  async remove(): Promise<void> {
    await this.ctx.storage.deleteAll();
  }
}
