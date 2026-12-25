import bcrypt from 'bcryptjs';
import jwt from 'jsonwebtoken';
import { settings } from './settings.js';

export function openSession(customer: string, secret: string): string {
  const options = { algorithm: settings.session.algorithm, expiresIn: `${settings.session.minutes}m` } as jwt.SignOptions;
  return jwt.sign({ sub: customer }, secret, options); // AK205
}

/** Sessions from the partner portal are signed there, with its RSA key. */
export function partnerSession(token: string, partnerKey: string) {
  return jwt.verify(token, partnerKey, { algorithms: ['RS256'] }); // AK206
}

export async function passwordMatches(password: string, stored: string): Promise<boolean> {
  return bcrypt.compare(password, stored); // AK207
}
