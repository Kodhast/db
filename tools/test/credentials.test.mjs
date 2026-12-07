// Nycklar från miljön: rå JSON eller base64, rätt projekt, och värdet syns aldrig i ett fel. Ingen emulator.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, statSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { parseServiceAccount, serviceAccountFor } from '../lib/credentials.mjs';
import { config } from './helpers/emulator.mjs';
import { runCli } from './helpers/run.mjs';

const PROJECT = config.projectId;

// Syntetisk nyckel – inget riktigt konto.
const key = { type: 'service_account', project_id: PROJECT, private_key: 'HEMLIG-TESTNYCKEL', client_email: `x@${PROJECT}.iam.gserviceaccount.com` };
const raw = JSON.stringify(key, null, 2);

test('rå JSON och base64 ger samma nyckel', () => {
  assert.deepEqual(parseServiceAccount(raw, 'NYCKEL'), key);
  assert.deepEqual(parseServiceAccount(Buffer.from(raw).toString('base64'), 'NYCKEL'), key);
  assert.deepEqual(parseServiceAccount(`\n  ${raw}\n`, 'NYCKEL'), key, 'blanksteg runt det inklistrade');
});

test('tom, trasig eller fel sorts nyckel stoppar utan att visa värdet', () => {
  assert.throws(() => parseServiceAccount('', 'NYCKEL'), /NYCKEL saknas/);
  for (const bad of ['{"private_key":"HEMLIG-TESTNYCKEL"', JSON.stringify({ ...key, type: 'authorized_user' })]) {
    assert.throws(() => parseServiceAccount(bad, 'NYCKEL'), (error) => {
      assert.match(error.message, /^NYCKEL /);
      assert.doesNotMatch(error.message, /HEMLIG/);
      return true;
    });
  }
});

test('en nyckel för ett annat projekt stoppas', () => {
  assert.equal(serviceAccountFor(raw, 'NYCKEL', PROJECT).project_id, PROJECT);
  assert.throws(() => serviceAccountFor(JSON.stringify({ ...key, project_id: 'annat' }), 'NYCKEL', PROJECT), new RegExp(`annat, inte ${PROJECT}`));
});

test('kommandoraden öppnar inte databasen med en nyckel för ett annat projekt, och säger vilken variabel som saknas', () => {
  // Utan NODE_TEST_CONTEXT och emulator: kontrollen sker innan något anslutningsförsök.
  const wrong = runCli(['stats'], { env: { PATH: process.env.PATH, FIREBASE_SERVICE_ACCOUNT: JSON.stringify({ ...key, project_id: 'annat' }) } });
  assert.equal(wrong.status, 1);
  assert.match(wrong.stderr, new RegExp(`annat, inte ${PROJECT}`));
  assert.doesNotMatch(wrong.stdout + wrong.stderr, /HEMLIG-TESTNYCKEL/);
  const missing = runCli(['stats'], { env: { PATH: process.env.PATH } });
  assert.equal(missing.status, 1);
  assert.match(missing.stderr, /^Fel: FIREBASE_SERVICE_ACCOUNT saknas/);
});

test('write-credentials skriver nyckeln bara för konfigurationens projekt, läsbar bara för ägaren', (t) => {
  const dir = mkdtempSync(path.join(tmpdir(), 'kodhast-db-key-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const out = path.join(dir, 'key.json');
  const ok = runCli(['write-credentials', '--env', 'NYCKEL', '--out', out], { env: { PATH: process.env.PATH, NYCKEL: Buffer.from(raw).toString('base64') } });
  assert.equal(ok.status, 0, ok.stderr);
  assert.deepEqual(JSON.parse(readFileSync(out, 'utf8')), key);
  assert.equal(statSync(out).mode & 0o777, 0o600);
  assert.doesNotMatch(ok.stdout + ok.stderr, /HEMLIG-TESTNYCKEL/);

  const other = path.join(dir, 'other.json');
  const wrong = runCli(['write-credentials', '--env', 'NYCKEL', '--out', other], { env: { PATH: process.env.PATH, NYCKEL: JSON.stringify({ ...key, project_id: 'annat' }) } });
  assert.equal(wrong.status, 1);
  assert.match(wrong.stderr, /fel nyckel/);
  assert.throws(() => statSync(other), 'ingen fil för fel projekt');
});
