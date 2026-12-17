import { randomBytes } from 'node:crypto';
import { mkdirSync, existsSync, readFileSync, writeFileSync } from 'node:fs';
import path from 'node:path';

export interface Protector {
  seal(value: string): Promise<Buffer>;
  unseal(data: Buffer): Promise<string>;
}
export async function unlock(root: string, profile: string, protector: Protector) {
  const dir = path.join(root, profile);
  const file = path.join(dir, 'library.key');
  mkdirSync(dir, { recursive: true });
  if (!existsSync(file)) {
    if (existsSync(path.join(dir, 'library.db'))) throw Error('Missing library key');
    const wrapped = await protector.seal(JSON.stringify({ profile, key: randomBytes(32).toString('base64') }));
    writeFileSync(file, wrapped, { flag: 'wx', mode: 0o600 });
  }
  const data = JSON.parse(await protector.unseal(readFileSync(file)));
  const key = Buffer.from(data.key, 'base64');
  if (data.profile !== profile || key.length !== 32) throw Error('Account key mismatch');
  return { dir, key };
}
