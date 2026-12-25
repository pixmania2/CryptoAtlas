export const settings = {
  secret: process.env.SESSION_SECRET ?? "",
  passwordHash: process.env.PASSWORD_HASH || "sha512",
  tls: { minVersion: "TLSv1.2" as const, ciphers: ["ECDHE-ECDSA-AES256-GCM-SHA384", "AES128-SHA"].join(":") },
};
