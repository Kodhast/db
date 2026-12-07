// Gemensam testhjälpare: testerna i tools/test körs BARA mot Firebase-emulatorn med demo-projektet och den namngivna
// testdatabasen – aldrig mot en riktig databas.
import { after, before, beforeEach } from 'node:test';
import { readFileSync } from 'node:fs';
import { openFirestore } from '../../lib/admin.mjs';
import { loadConfig } from '../../lib/config.mjs';
import { fromJson } from '../../lib/serialize.mjs';

export const CONFIG_PATH = new URL('../fixtures/db.config.json', import.meta.url).pathname;

/** Testernas konfiguration: projektet demo-db, databasen testdb. */
export const config = loadConfig(CONFIG_PATH);

/** Den syntetiska fixturen (test/fixtures/user.json). */
export const fixture = JSON.parse(readFileSync(new URL('../fixtures/user.json', import.meta.url), 'utf8'));

/** Fixturens användare. */
export const UID = 'uid-test';

/** En andra användare, för tester av att bara den valda användaren rörs. */
export const otherUser = { path: 'users/annan', data: { schemaVersion: 1 } };

/** Admin-Firestore mot emulatorn – alltid i testläge; avbryter med en instruktion om emulatorn saknas. */
export function adminFirestore() {
  if (!process.env.FIRESTORE_EMULATOR_HOST) {
    throw new Error('FIRESTORE_EMULATOR_HOST saknas – kör `npm run test:emulator` (startar Firebase-emulatorn i emulator/).');
  }
  return openFirestore(config, { test: true });
}

/** Lägger dokumenten direkt i databasen – utan import, så att exporten testas fristående. */
export async function seed(db, documents = fixture.documents) {
  for (const { path, data } of documents) await db.doc(path).set(fromJson(data));
}

/** Raderar alla användare och allt under dem. */
export const clearUsers = (db) => db.recursiveDelete(db.collection('users'));

/** Admin-Firestore med tomma användare före och efter varje test i filen; ger en funktion som returnerar databasen. */
export function useCleanEmulator() {
  let db;
  before(() => {
    db = adminFirestore();
  });
  beforeEach(() => clearUsers(db));
  after(() => clearUsers(db));
  return () => db;
}
