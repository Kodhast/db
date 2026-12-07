// En apps databas för verktygen: projekt, namngiven databas, rotsamling, dataformat och samlingslistan – ur appens
// db.config.json (enda listan som export, import, query och stats går igenom; skill data-safety-backup i appen).
// Speglar appens tabell över samlingar i Kotlin/TS; appens eget test håller dem lika.
import { readFileSync } from 'node:fs';
import path from 'node:path';

/** Filnamnet som söks i arbetskatalogen när --config inte anges. */
export const CONFIG_FILE = 'db.config.json';

const segments = (p) => p.split('/');
const NAME = /^[A-Za-z][A-Za-z0-9_-]*$/;

/**
 * Kontrollerar och kompletterar en konfiguration:
 * `{ projectId, databaseId, root = 'users', schema: { currentVersion, firstVersion = 1 }, collections: [{ name, path }],
 * credentialsEnv = 'FIREBASE_SERVICE_ACCOUNT' }`. Varje sökväg är en mall under användaren
 * (`users/{uid}/funds`, `users/{uid}/episodes/{eid}/checkins`) vars förälder finns i listan; rotsamlingen läggs till först.
 */
export function parseConfig(raw) {
  if (raw === null || typeof raw !== 'object' || Array.isArray(raw)) throw new Error(`${CONFIG_FILE} ska vara ett objekt`);
  const { projectId, databaseId, root = 'users', schema = {}, collections, credentialsEnv = 'FIREBASE_SERVICE_ACCOUNT' } = raw;
  if (typeof projectId !== 'string' || !projectId) throw new Error(`${CONFIG_FILE}: projectId saknas`);
  if (typeof databaseId !== 'string' || !databaseId) throw new Error(`${CONFIG_FILE}: databaseId saknas`);
  if (typeof root !== 'string' || !NAME.test(root)) throw new Error(`${CONFIG_FILE}: root ska vara ett samlingsnamn`);
  const currentVersion = schema.currentVersion;
  const firstVersion = schema.firstVersion ?? 1;
  if (!Number.isInteger(currentVersion) || !Number.isInteger(firstVersion) || firstVersion < 1 || firstVersion > currentVersion) {
    throw new Error(`${CONFIG_FILE}: schema.currentVersion ska vara ett heltal och firstVersion ligga i 1..currentVersion`);
  }
  if (!Array.isArray(collections) || collections.length === 0) throw new Error(`${CONFIG_FILE}: collections saknas`);
  const all = [{ name: root, path: root }];
  for (const c of collections) {
    const where = `${CONFIG_FILE}: samlingen ${JSON.stringify(c?.name)}`;
    if (typeof c?.name !== 'string' || !NAME.test(c.name)) throw new Error(`${where} har inget giltigt namn`);
    if (all.some((known) => known.name === c.name)) throw new Error(`${where} finns två gånger`);
    if (typeof c.path !== 'string') throw new Error(`${where} saknar path`);
    const parts = segments(c.path);
    if (parts.length < 3 || parts.length % 2 === 0 || parts[0] !== root || parts[1] !== '{uid}' || parts.at(-1) !== c.name) {
      throw new Error(`${where}: path ska vara ${root}/{uid}/…/${c.name}`);
    }
    const parent = parts.slice(0, -2).join('/');
    if (parent !== root && !all.some((known) => known.path === parent)) throw new Error(`${where}: föräldern ${parent} saknas i listan`);
    all.push({ name: c.name, path: c.path });
  }
  if (typeof credentialsEnv !== 'string' || !credentialsEnv) throw new Error(`${CONFIG_FILE}: credentialsEnv ska vara ett variabelnamn`);
  return { projectId, databaseId, root, schema: { currentVersion, firstVersion }, collections: all, credentialsEnv };
}

/** Läser och kontrollerar [file] (standard: db.config.json i arbetskatalogen). */
export function loadConfig(file = path.resolve(CONFIG_FILE)) {
  let text;
  try {
    text = readFileSync(file, 'utf8');
  } catch {
    throw new Error(`Hittar inte ${file} – kör i appens katalog med ${CONFIG_FILE} eller ange --config`);
  }
  let raw;
  try {
    raw = JSON.parse(text);
  } catch {
    throw new Error(`${file} är inte giltig JSON`);
  }
  return parseConfig(raw);
}

/** Användarens version ur användardokumentet; saknas den eller är den under den första gäller den första. */
export const versionOf = (config, user) => {
  const version = user?.schemaVersion;
  return Number.isInteger(version) && version >= config.schema.firstVersion ? version : config.schema.firstVersion;
};
