import { createHash } from "crypto";
import { digest } from "../src/lib/digest";

describe("digest", () => {
  it("matches node", () => {
    expect(digest("a", { algorithm: "sha224" })).toBe(createHash("ripemd160").update("a").digest("hex")); // AK080
  });
});
