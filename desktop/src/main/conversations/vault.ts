import { createCipheriv, createDecipheriv, createHmac, randomBytes } from 'node:crypto';
import { DatabaseSync } from 'node:sqlite';
import { existsSync } from 'node:fs';
import path from 'node:path';
// SQLite journals contain opaque HMAC identifiers and authenticated ciphertext only.
export class Vault {
  private db: DatabaseSync;
  constructor(
    dir: string,
    private key: Buffer
  ) {
    const file = path.join(dir, 'library.db');
    const fresh = !existsSync(file);
    this.db = new DatabaseSync(file);
    try {
      this.db.exec(
        'PRAGMA temp_store=MEMORY; PRAGMA synchronous=FULL; PRAGMA trusted_schema=OFF; CREATE TABLE IF NOT EXISTS records (id TEXT PRIMARY KEY, domain TEXT NOT NULL, data BLOB NOT NULL)'
      );
      if (fresh) this.put('meta', 'version', 1);
      if (this.get('meta', 'version') !== 1) throw Error('Library version');
    } catch (error) {
      this.db.close();
      throw error;
    }
  }
  id(domain: string, id: string) {
    return createHmac('sha256', this.key)
      .update(JSON.stringify([domain, id]))
      .digest('hex');
  }
  private decrypt(domain: string, id: string, data: Uint8Array) {
    const decipher = createDecipheriv('aes-256-gcm', this.key, data.subarray(0, 12));
    decipher.setAAD(Buffer.from(domain + ':' + id));
    decipher.setAuthTag(data.subarray(12, 28));
    return Buffer.concat([decipher.update(data.subarray(28)), decipher.final()]);
  }
  write(domain: string, name: string, data: Buffer) {
    const id = this.id(domain, name),
      iv = randomBytes(12);
    const cipher = createCipheriv('aes-256-gcm', this.key, iv);
    cipher.setAAD(Buffer.from(domain + ':' + id));
    const bytes = Buffer.concat([cipher.update(data), cipher.final()]);
    this.db
      .prepare('INSERT OR REPLACE INTO records VALUES (?,?,?)')
      .run(id, domain, Buffer.concat([iv, cipher.getAuthTag(), bytes]));
  }
  read(domain: string, name: string) {
    const id = this.id(domain, name);
    const row = this.db.prepare('SELECT data FROM records WHERE id=? AND domain=?').get(id, domain);
    if (row) return this.decrypt(domain, id, row.data as Uint8Array);
  }
  put(domain: string, id: string, value: unknown) {
    this.write(domain, id, Buffer.from(JSON.stringify(value)));
  }
  get<T>(domain: string, id: string): T | undefined {
    const bytes = this.read(domain, id);
    if (bytes) return JSON.parse(bytes.toString());
  }
  *all<T>(domain: string): Generator<T> {
    for (const row of this.db.prepare('SELECT id,data FROM records WHERE domain=?').iterate(domain)) {
      yield JSON.parse(this.decrypt(domain, String(row.id), row.data as Uint8Array).toString());
    }
  }
  atomic(fn: () => void) {
    this.db.exec('BEGIN IMMEDIATE');
    try {
      fn();
      this.db.exec('COMMIT');
    } catch (error) {
      this.db.exec('ROLLBACK');
      throw error;
    }
  }
  close() {
    this.db.close();
    this.key.fill(0);
  }
}
