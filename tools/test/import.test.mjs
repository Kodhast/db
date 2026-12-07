// Kontroller före import och serialisering – ingen emulator behövs.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { GeoPoint, Timestamp } from 'firebase-admin/firestore';
import { prepareImport } from '../lib/backup.mjs';
import { fromJson, toJson } from '../lib/serialize.mjs';
import { hasValidIds } from '../lib/walk.mjs';
import { config } from './helpers/emulator.mjs';

const prepare = (data, options) => prepareImport(config, data, options);
const NEWER = config.schema.currentVersion + 1;
const user = { path: 'users/u', data: { schemaVersion: 1 } };

test('import vägrar användare med nyare schemaVersion än konfigurationen, men bara de användarna', () => {
  const newer = { path: 'users/ny', data: { schemaVersion: NEWER } };
  const data = { schemaVersion: NEWER, documents: [user, newer] };
  assert.throws(() => prepare(data), /users\/ny har schemaVersion 3, db.config.json känner bara 2/);
  assert.deepEqual(prepare(data, { user: 'u' }).map((d) => d.path), ['users/u']);
  assert.equal(prepare({ documents: [{ path: 'users/u', data: { schemaVersion: 2 } }] }).length, 1);
});

test('import vägrar okända sökvägar och filer som inte är exporter', () => {
  assert.throws(() => prepare({ documents: [{ path: 'households/x', data: {} }] }), /Okänd sökväg/);
  assert.throws(() => prepare({ documents: [user, { path: 'users/u/okand/x', data: {} }] }), /Okänd sökväg/);
  assert.throws(() => prepare({ schemaVersion: 1 }), /documents saknas/);
  assert.throws(() => prepare({ documents: [{ path: 'users/u' }] }), /users\/u: data saknas/);
  assert.throws(() => prepare({ documents: [user] }, { user: 'annan' }), /finns inte i filen/);
});

test('en ändringsfil (updates) kräver --update, och --update kräver en ändringsfil utan användardokument', () => {
  const updates = { schemaVersion: 1, updates: [{ path: 'users/u/funds/f1', data: { name: 'Ny' } }] };
  assert.throws(() => prepare(updates), /bara ändrade fält.*--update/);
  assert.throws(() => prepare({ schemaVersion: 1, documents: [user] }, { update: true }), /ingen ändringsfil/);
  assert.throws(() => prepare({ updates: [user] }, { update: true }), /users\/u: en ändringsfil får inte ändra användardokumentet/);
  assert.throws(() => prepare({ updates: [{ path: 'users/u/funds/f1', data: {} }] }, { update: true }), /inga fält att ändra/);
  assert.throws(() => prepare({ updates: [{ path: 'users/u/okand/x', data: { a: 1 } }] }, { update: true }), /Okänd sökväg/);
  assert.deepEqual(prepare(updates, { update: true }), [{ path: 'users/u/funds/f1', data: { name: 'Ny' } }]);
});

test('hasValidIds godtar och vägrar samma id som DocumentRules.isValidId i Kotlin', () => {
  for (const id of ['abc-123', 'Förmiddag_2026-09-21', '4503599627370495', 'x'.repeat(1500)]) assert.ok(hasValidIds(`users/u/funds/${id}`), id);
  for (const id of ['', '.', '..', '__id__', 'x'.repeat(1501), 'å'.repeat(751)]) assert.ok(!hasValidIds(`users/u/funds/${id}`), id);
});

test('import vägrar ogiltiga och dubbla ID:n innan något skrivs', () => {
  const doc = (path) => ({ path, data: {} });
  for (const path of ['users//funds/x', 'users/./funds/x', 'users/u/funds/..', 'users/__x__', `users/${'å'.repeat(751)}`]) {
    assert.throws(() => prepare({ documents: [user, doc(path)] }), /Ogiltigt ID/, path);
  }
  assert.throws(() => prepare({ documents: [user, doc('users/u/funds/a/b')] }), /Okänd sökväg/, 'ett / i id:t byter sökväg');
  assert.throws(() => prepare({ documents: [user, user] }), /users\/u finns två gånger/);
  assert.equal(prepare({ documents: [user, doc('users/u/episodes/e/checkins/c')] }).length, 2);
});

test('tidsstämplar serialiseras med alla nio decimaler och tillbaka', () => {
  const ts = new Timestamp(1_790_000_000, 123_456_789);
  const json = toJson({ at: ts, list: [ts], n: 0.25, empty: null });
  assert.deepEqual(json, { at: { __ts: '2026-09-21T14:13:20.123456789Z' }, list: [{ __ts: '2026-09-21T14:13:20.123456789Z' }], n: 0.25, empty: null });
  const back = fromJson(json);
  assert.ok(back.at.isEqual(ts));
  assert.ok(back.list[0].isEqual(ts));
});

test('okända Firestore-typer stoppar exporten', () => {
  assert.throws(() => toJson({ ref: new Uint8Array([1]) }), /stöds inte/);
  assert.throws(() => toJson({ plats: new GeoPoint(59.3, 18.1) }), /stöds inte/);
});

test('en egen map med nyckeln __ts överlever rundturen som map', () => {
  const data = { fält: { __ts: 'inte en tid' }, annat: { __map: 1 } };
  const json = toJson(data);
  assert.deepEqual(json, { fält: { __map: { __ts: 'inte en tid' } }, annat: { __map: { __map: 1 } } });
  assert.deepEqual(fromJson(json), data);
});

test('felmeddelanden innehåller aldrig värdet', () => {
  assert.throws(() => toJson({ n: 2 ** 60 }), (error) => !error.message.includes(String(2 ** 60)));
  assert.throws(() => fromJson({ t: { __ts: 'hemligt-värde' } }), (error) => !error.message.includes('hemligt'));
});

test('tal som JSON inte kan bära exakt stoppar exporten i stället för att ändras', () => {
  assert.throws(() => toJson({ n: 2 ** 53 + 2 }), /kan inte exporteras exakt/);
  assert.throws(() => toJson({ n: Number.NaN }), /kan inte exporteras exakt/);
  assert.throws(() => toJson({ n: Infinity }), /kan inte exporteras exakt/);
  assert.equal(toJson(Number.MAX_SAFE_INTEGER), Number.MAX_SAFE_INTEGER);
});
