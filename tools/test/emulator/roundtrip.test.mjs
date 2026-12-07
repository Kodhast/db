// Regel 1: all data överlever export → radera → import → export, i appens namngivna databas. Endast emulatorn.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { exportData, importData, MAX_BATCH, updateDocuments } from '../../lib/backup.mjs';
import { byPath } from '../../lib/compare.mjs';
import { collectionOf } from '../../lib/walk.mjs';
import { UID, clearUsers, config, fixture, otherUser, seed, useCleanEmulator } from '../helpers/emulator.mjs';

const database = useCleanEmulator();

test('fixturen täcker alla samlingar', () => {
  const covered = new Set(fixture.documents.map((d) => collectionOf(config, d.path)));
  assert.deepEqual([...covered].sort(), config.collections.map((c) => c.name).sort());
});

test('exporten innehåller exakt fixturens dokument, med tidsstämplar på mikrosekunden och föräldralösa undersamlingar', async () => {
  const db = database();
  await seed(db);
  const exported = await exportData(db, config, { now: new Date('2026-12-01T00:00:00Z') });
  assert.equal(exported.exportedAt, '2026-12-01T00:00:00.000Z');
  assert.equal(exported.schemaVersion, 1);
  assert.deepEqual(byPath(exported.documents), byPath(fixture.documents));
});

test('rundtur: export → radera → import → export ger identiskt innehåll', async () => {
  const db = database();
  await seed(db);
  const first = await exportData(db, config);
  await clearUsers(db);
  assert.equal((await exportData(db, config)).documents.length, 0);

  const { written } = await importData(db, config, first);
  assert.deepEqual(written, { users: 1, funds: 2, transactions: 2, episodes: 1, checkins: 3 });
  assert.deepEqual(byPath((await exportData(db, config)).documents), byPath(first.documents));
});

test('fler än MAX_BATCH dokument skrivs i flera batchar', async () => {
  const db = database();
  const many = [
    { path: `users/${UID}`, data: { schemaVersion: 1 } },
    ...Array.from({ length: MAX_BATCH + 1 }, (_, i) => ({ path: `users/${UID}/funds/f${String(i).padStart(4, '0')}`, data: { name: `Fond ${i}` } })),
  ];
  const { written } = await importData(db, config, { documents: many });
  assert.equal(written.funds, MAX_BATCH + 1);
  assert.equal((await exportData(db, config)).documents.length, MAX_BATCH + 2);
});

test('--replace tar bort det som inte finns i filen, men bara under filens användare', async () => {
  const db = database();
  await seed(db, [...fixture.documents, otherUser, { path: 'users/annan/funds/x', data: { name: 'Annans' } }]);
  const backup = { documents: fixture.documents.filter((d) => !d.path.endsWith('/funds/f2')) };
  const dry = await importData(db, config, backup, { replace: true, dryRun: true });
  assert.deepEqual(dry.removed, { funds: 1 });
  assert.equal((await exportData(db, config, { user: UID })).documents.length, fixture.documents.length, 'torrkörningen skriver inget');

  await importData(db, config, backup, { replace: true });
  const after = await exportData(db, config);
  assert.ok(!after.documents.some((d) => d.path.endsWith('/funds/f2')));
  assert.ok(after.documents.some((d) => d.path === 'users/annan/funds/x'), 'den andra användaren rörs inte');
});

test('--update skriver bara fälten, skapar inget och hoppar över raderade dokument', async () => {
  const db = database();
  await seed(db);
  const { written, skipped } = await importData(db, config, {
    updates: [
      { path: `users/${UID}/funds/f1`, data: { name: 'Nytt namn', 'a.b': 1 } },
      { path: `users/${UID}/funds/saknas`, data: { name: 'X' } },
    ],
  }, { update: true });
  assert.deepEqual(written, { funds: 1 });
  assert.deepEqual(skipped, { funds: 1 });
  const f1 = (await db.doc(`users/${UID}/funds/f1`).get()).data();
  assert.equal(f1.name, 'Nytt namn');
  assert.equal(f1['a.b'], 1, 'en punkt i ett fältnamn är ingen väg');
  assert.equal(f1.isin, 'SE0000000001', 'andra fält står kvar');
  assert.equal((await db.doc(`users/${UID}/funds/saknas`).get()).exists, false);

  const result = await updateDocuments(db, [{ path: `users/${UID}/funds/borta`, data: { name: 'Y' } }]);
  assert.deepEqual(result, { written: [], skipped: [{ path: `users/${UID}/funds/borta`, data: { name: 'Y' } }] });
});

test('en okänd samling i databasen stoppar exporten i stället för att tappas', async () => {
  const db = database();
  await seed(db);
  await db.doc(`users/${UID}/okand/x`).set({ a: 1 });
  await assert.rejects(exportData(db, config), /Okänd samling users\/uid-test\/okand – lägg till den i db.config.json/);
  await db.doc(`users/${UID}/okand/x`).delete();
  await db.doc('hemligt/x').set({ a: 1 });
  await assert.rejects(exportData(db, config), /Okänd samling hemligt/);
  await db.doc('hemligt/x').delete();
});

test('appens databas är den namngivna, inte standarddatabasen', async () => {
  const db = database();
  assert.equal(db.databaseId, config.databaseId);
});
