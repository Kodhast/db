// Admin SDK mot appens namngivna Firestore-databas – enda stället som initierar (skill db-access i appen).
// Riktig databas: nyckeln i miljövariabeln config.credentialsEnv (service-account-JSON, rå eller base64; skrivningar
// tar <namn>_RW om den finns), som måste höra till config.projectId. Emulator: FIRESTORE_EMULATOR_HOST.
// Testläge: bara emulatorn och ett demo-projekt – aldrig en riktig databas.
import { cert, initializeApp } from 'firebase-admin/app';
import { getFirestore } from 'firebase-admin/firestore';
import { serviceAccountFor } from './credentials.mjs';

let appCount = 0;
const newApp = (options) => initializeApp(options, `kodhast-db-${++appCount}`);

/** Under `node --test` sätts NODE_TEST_CONTEXT; testhjälparen begär dessutom alltid testläge. */
const inTestMode = (requested) => requested || Boolean(process.env.NODE_TEST_CONTEXT);

const LOCAL = /^(localhost|127\.0\.0\.1|\[::1\]):\d+$/;

/**
 * Firestore-instansen för [config]s databas. `test: true` (eller körning under node --test) godkänner bara en lokal
 * emulator (FIRESTORE_EMULATOR_HOST) och ett projekt som börjar med `demo-`; mot emulatorn används [projectId] om det
 * anges (testerna), annars konfigurationens.
 */
export function openFirestore(config, { test = false, write = false, projectId, env = process.env } = {}) {
  const emulator = env.FIRESTORE_EMULATOR_HOST;
  const emulatorProject = projectId ?? env.GCLOUD_PROJECT ?? config.projectId;
  if (inTestMode(test)) {
    if (!LOCAL.test(emulator ?? '') || !emulatorProject.startsWith('demo-')) {
      throw new Error('Testläge: bara en lokal Firebase-emulator (FIRESTORE_EMULATOR_HOST) och ett demo-projekt tillåts.');
    }
    return getFirestore(newApp({ projectId: emulatorProject }), config.databaseId);
  }
  if (emulator) return getFirestore(newApp({ projectId: emulatorProject }), config.databaseId);

  const rw = `${config.credentialsEnv}_RW`;
  const name = write && env[rw] ? rw : config.credentialsEnv;
  if (!env[name]) {
    throw new Error(`${name} saknas – lägg in den som miljövariabel i Claude-miljöns inställningar och starta en ny session. Klistra aldrig in nyckeln i chatten.`);
  }
  const account = serviceAccountFor(env[name], name, config.projectId);
  return getFirestore(newApp({ credential: cert(account), projectId: account.project_id }), config.databaseId);
}
