// db.config.json: appens databas och samlingslista kontrolleras innan något läses. Ingen emulator.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { loadConfig, parseConfig, versionOf } from '../lib/config.mjs';
import { collectionOf } from '../lib/walk.mjs';
import { config } from './helpers/emulator.mjs';

const base = { projectId: 'p', databaseId: 'fonder', schema: { currentVersion: 1 }, collections: [{ name: 'funds', path: 'users/{uid}/funds' }] };

test('standardvärden: roten users först, första versionen 1, nyckeln i FIREBASE_SERVICE_ACCOUNT', () => {
  assert.deepEqual(parseConfig(base), {
    projectId: 'p',
    databaseId: 'fonder',
    root: 'users',
    schema: { currentVersion: 1, firstVersion: 1 },
    collections: [{ name: 'users', path: 'users' }, { name: 'funds', path: 'users/{uid}/funds' }],
    credentialsEnv: 'FIREBASE_SERVICE_ACCOUNT',
  });
});

test('en egen rot och en undersamling under sin förälder', () => {
  const households = parseConfig({
    ...base,
    root: 'households',
    collections: [{ name: 'trips', path: 'households/{uid}/trips' }, { name: 'items', path: 'households/{uid}/trips/{tid}/items' }],
  });
  assert.equal(collectionOf(households, 'households/h1/trips/t1/items/i1'), 'items');
  assert.equal(collectionOf(households, 'households/h1'), 'households');
  assert.equal(collectionOf(households, 'users/u1'), null);
});

test('trasiga konfigurationer stoppar med ett fel som säger vad', () => {
  const bad = [
    [{ ...base, projectId: '' }, /projectId saknas/],
    [{ ...base, databaseId: undefined }, /databaseId saknas/],
    [{ ...base, root: 'a/b' }, /root/],
    [{ ...base, schema: {} }, /currentVersion/],
    [{ ...base, schema: { currentVersion: 1, firstVersion: 2 } }, /firstVersion/],
    [{ ...base, collections: [] }, /collections saknas/],
    [{ ...base, collections: [{ name: 'funds', path: 'users/{uid}/fonder' }] }, /path ska vara users\/\{uid\}\/…\/funds/],
    [{ ...base, collections: [{ name: 'funds', path: 'users/{uid}/funds' }, { name: 'funds', path: 'users/{uid}/funds' }] }, /två gånger/],
    [{ ...base, collections: [{ name: 'items', path: 'users/{uid}/trips/{tid}/items' }] }, /föräldern users\/\{uid\}\/trips saknas/],
    [{ ...base, collections: [{ name: 'users', path: 'users/{uid}/users' }] }, /två gånger/],
    [[], /ska vara ett objekt/],
  ];
  for (const [raw, message] of bad) assert.throws(() => parseConfig(raw), message);
});

test('versionOf: saknad eller trasig version är den första', () => {
  const c = parseConfig({ ...base, schema: { currentVersion: 3, firstVersion: 2 } });
  assert.equal(versionOf(c, { schemaVersion: 3 }), 3);
  assert.equal(versionOf(c, {}), 2);
  assert.equal(versionOf(c, { schemaVersion: 0 }), 2);
  assert.equal(versionOf(c, { schemaVersion: '3' }), 2);
  assert.equal(versionOf(c, null), 2);
});

test('loadConfig läser filen och säger tydligt när den saknas eller är trasig', (t) => {
  const dir = mkdtempSync(path.join(tmpdir(), 'kodhast-db-config-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  assert.throws(() => loadConfig(path.join(dir, 'db.config.json')), /Hittar inte .*db.config.json/);
  writeFileSync(path.join(dir, 'trasig.json'), '{');
  assert.throws(() => loadConfig(path.join(dir, 'trasig.json')), /inte giltig JSON/);
  assert.equal(config.databaseId, 'testdb');
});
