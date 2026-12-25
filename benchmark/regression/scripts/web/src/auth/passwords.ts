import bcrypt from "bcryptjs";
import { pbkdf2, pbkdf2Sync } from "node:crypto";
import { promisify } from "node:util";
import { settings } from "../settings";

const derive = promisify(pbkdf2);

export class PasswordStore {
  static readonly ROUNDS = 210_000;
  #digest = settings.passwordHash;

  async hash(password: string, salt: Buffer) {
    return derive(password, salt, PasswordStore.ROUNDS, 64, this.#digest); // AK030
  }

  legacy(password: string, salt: Buffer) {
    return pbkdf2Sync(password, salt, 1000, 20, "sha1"); // AK031
  }

  modern(password: string) {
    return bcrypt.hash(password, 12); // AK032
  }
}
