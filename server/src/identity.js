// Proving who you are without giving anything away. Mojang gives every player a key for signed chat and signs its
// public half together with the player's id. The mod sends that signed public key and signs our one-time challenge with
// the private half, which never leaves the player's computer. Nothing here can be used to log in as anyone.

const enc = new TextEncoder();
const b64 = (s) => Uint8Array.from(atob(s), (c) => c.charCodeAt(0));
const toB64Url = (bytes) => btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const fromB64Url = (s) => b64(s.replace(/-/g, '+').replace(/_/g, '/'));

const rsa = (spki, hash) => crypto.subtle.importKey('spki', spki, { name: 'RSASSA-PKCS1-v1_5', hash }, false, ['verify']);
const verify = (key, sig, data) => crypto.subtle.verify('RSASSA-PKCS1-v1_5', key, sig, data);

export const CHALLENGE_PREFIX = 'bazaar-edge login ';

/** True when Mojang vouches that `key` belongs to `uuid` until `expires`, and the holder signed `nonce`. */
export async function provenPlayer({ uuid, expires, key, keySignature, signature }, nonce, mojangKeys, now) {
  try {
    if (!/^[0-9a-f]{32}$/.test(uuid) || !Number.isSafeInteger(expires) || expires < now) return false;
    const spki = b64(key), sig = b64(keySignature);
    const payload = new Uint8Array(24 + spki.length);
    for (let i = 0; i < 16; i++) payload[i] = parseInt(uuid.slice(i * 2, i * 2 + 2), 16);
    new DataView(payload.buffer).setBigInt64(16, BigInt(expires));
    payload.set(spki, 24);
    let vouched = false;
    for (const k of mojangKeys) if (await verify(await rsa(b64(k), 'SHA-1'), sig, payload)) { vouched = true; break; }
    if (!vouched) return false;
    return await verify(await rsa(spki, 'SHA-256'), b64(signature), enc.encode(CHALLENGE_PREFIX + nonce));
  } catch {
    return false;
  }
}

/** Sign-in passes: who you are and until when, signed with a key only this server has. */
export class Passes {
  constructor(secret) { this.secret = secret; }

  async key() {
    this.imported ??= await crypto.subtle.importKey('raw', this.secret, { name: 'HMAC', hash: 'SHA-256' }, false, ['sign', 'verify']);
    return this.imported;
  }

  async issue(player) {
    const body = toB64Url(enc.encode(JSON.stringify(player)));
    return body + '.' + toB64Url(await crypto.subtle.sign('HMAC', await this.key(), enc.encode(body)));
  }

  /** { uuid, name } or null. */
  async read(pass, now) {
    try {
      const [body, sig] = pass.split('.');
      if (!(await crypto.subtle.verify('HMAC', await this.key(), fromB64Url(sig), enc.encode(body)))) return null;
      const p = JSON.parse(new TextDecoder().decode(fromB64Url(body)));
      return p.until > now ? p : null;
    } catch {
      return null;
    }
  }
}
