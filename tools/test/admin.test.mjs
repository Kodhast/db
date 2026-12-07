// I testläge nås bara emulatorn med ett demo-projekt – aldrig en riktig databas. Ingen emulator behövs.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { openFirestore } from '../lib/admin.mjs';
import { parseConfig } from '../lib/config.mjs';

const real = parseConfig({ projectId: 'dagboken-711d2', databaseId: 'fonder', schema: { currentVersion: 1 }, collections: [{ name: 'funds', path: 'users/{uid}/funds' }] });

test('testläge utan emulator vägras', () => {
  assert.throws(() => openFirestore(real, { test: true, projectId: 'demo-db', env: {} }), /Testläge/);
});

test('testläge mot ett projekt som inte är demo vägras, även med emulator', () => {
  assert.throws(() => openFirestore(real, { test: true, env: { FIRESTORE_EMULATOR_HOST: 'localhost:8080' } }), /Testläge/);
});

test('testläge mot en emulator som inte är lokal vägras', () => {
  assert.throws(() => openFirestore(real, { test: true, projectId: 'demo-db', env: { FIRESTORE_EMULATOR_HOST: 'firestore.example.com:8080' } }), /Testläge/);
});

test('under node --test gäller spärren även om testläge inte begärts', () => {
  assert.ok(process.env.NODE_TEST_CONTEXT);
  assert.throws(() => openFirestore(real, { env: {} }), /Testläge/);
});
