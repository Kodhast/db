// Kör kommandoraden som barnprocess – som backup-flödet och sessionen gör. Barnet ärver NODE_TEST_CONTEXT och är därmed
// i testläge (bara emulatorn).
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { CONFIG_PATH } from './emulator.mjs';

const BIN = fileURLToPath(new URL('../../bin/kodhast-db.mjs', import.meta.url));

/** Timeout, så att ett barn som inte når emulatorn fäller testet i stället för att hänga CI. */
const TIMEOUT_MS = 30_000;

/** `kodhast-db <args> --config <testkonfigurationen>`; [env] ersätter hela miljön. */
export function runCli(args = [], { env, config = true } = {}) {
  const all = config ? [...args, '--config', CONFIG_PATH] : args;
  const result = spawnSync(process.execPath, [BIN, ...all], { encoding: 'utf8', timeout: TIMEOUT_MS, env });
  if (result.error) throw result.error;
  return result;
}
