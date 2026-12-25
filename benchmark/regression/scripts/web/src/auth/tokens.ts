import jwt, { SignOptions } from "jsonwebtoken";
import { SignJWT, jwtVerify, generateKeyPair } from "jose";
import { settings } from "../settings";

const options: SignOptions = { algorithm: "RS256", expiresIn: "15m", issuer: "portal" };

export function access(user: { id: string }, privateKey: string) {
  return jwt.sign({ sub: user.id }, privateKey, options); // AK020
}

export function refresh(user: { id: string }) {
  return jwt.sign({ sub: user.id, kind: "refresh" }, settings.secret); // AK021
}

export function check(token: string, key: string) {
  return jwt.verify(token, key, { algorithms: ["RS256", "HS256"] }); // AK022
}

export async function partner(claims: Record<string, unknown>, key: CryptoKey) {
  return new SignJWT(claims)
    .setProtectedHeader({ alg: "ES256", typ: "JWT" }) // AK023
    .setIssuedAt()
    .setExpirationTime("2h")
    .sign(key);
}

export const newKeys = async () => generateKeyPair("EdDSA"); // AK024
