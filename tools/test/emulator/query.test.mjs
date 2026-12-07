// query, get och stats – bara läsning – och kommandoraden. Endast emulatorn.
import { beforeEach, test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { getDocument, parseWhere, queryCollection, resolveUser, userStats } from '../../lib/query.mjs';
import { UID, config, fixture, otherUser, seed, useCleanEmulator } from '../helpers/emulator.mjs';
import { runCli } from '../helpers/run.mjs';

const database = useCleanEmulator();

beforeEach(() => seed(database()));

test('en enda användare väljs automatiskt; relativa samlingar tolkas i den', async () => {
  assert.deepEqual(await queryCollection(database(), config, 'funds', { fields: ['name'] }), [
    { id: 'f1', name: 'Globalfond A' },
    { id: 'f2', name: 'Räntefond B' },
  ]);
  assert.deepEqual((await queryCollection(database(), config, 'episodes/e1/checkins')).map((r) => r.id), ['c1', 'c2']);
});

test('--where filtrerar på likhet med tolkade värden, --limit begränsar', async () => {
  const db = database();
  assert.deepEqual((await queryCollection(db, config, 'transactions', { where: [parseWhere('kind=sell')] })).map((r) => r.id), ['t2']);
  assert.deepEqual((await queryCollection(db, config, 'transactions', { where: [parseWhere('amount=-250.75')] })).map((r) => r.id), ['t2']);
  assert.deepEqual((await queryCollection(db, config, 'funds', { where: [parseWhere('watched=true')] })).map((r) => r.id), ['f1']);
  assert.deepEqual((await queryCollection(db, config, 'funds', { where: [parseWhere('isin=null')] })).map((r) => r.id), ['f2']);
  assert.equal((await queryCollection(db, config, 'funds', { limit: 1 })).length, 1);
  assert.throws(() => parseWhere('utanlikhetstecken'), /fält=värde/);
});

test('--where tolkar bara strikta decimaltal som tal; citattecken tvingar text', () => {
  assert.equal(parseWhere('n=-12').value, -12);
  assert.equal(parseWhere('n=0.5').value, 0.5);
  assert.equal(parseWhere('n="007"').value, '007');
  assert.equal(parseWhere('n=1e3').value, '1e3');
  assert.equal(parseWhere('n="true"').value, 'true');
});

test('ett datafält som heter id skriver inte över dokument-ID:t', async () => {
  const db = database();
  await seed(db, [{ path: `users/${UID}/funds/riktigt-id`, data: { id: 'falskt', name: 'X' } }]);
  const row = (await queryCollection(db, config, 'funds', { where: [parseWhere('name=X')] }))[0];
  assert.equal(row.id, 'riktigt-id');
  assert.equal(Object.keys(row)[0], 'id');
});

test('flera användare kräver --user; rotsamlingen listar alla', async () => {
  const db = database();
  await seed(db, [otherUser]);
  await assert.rejects(queryCollection(db, config, 'funds'), /Flera användare \(2\) – ange --user/);
  assert.equal((await queryCollection(db, config, 'funds', { user: UID })).length, 2);
  assert.deepEqual((await queryCollection(db, config, 'users', { fields: ['schemaVersion'] })).map((r) => r.id).sort(), ['annan', UID]);
  await assert.rejects(getDocument(db, config, `users/${UID}/funds/f1`, { user: 'annan' }), /annan användare/);
});

test('okända samlingar, saknade dokument och saknade användare ger tydliga fel', async () => {
  const db = database();
  await assert.rejects(queryCollection(db, config, 'hemligt'), /Okänd samling/);
  await assert.rejects(getDocument(db, config, 'funds/finns-inte'), new RegExp(`Dokumentet finns inte: users/${UID}/funds/finns-inte`));
  await assert.rejects(userStats(db, config, { user: 'finns-inte' }), /Användaren finns-inte finns inte/);
  await db.recursiveDelete(db.collection('users'));
  await assert.rejects(resolveUser(db, config), /Inga användare/);
});

test('get visar tidsstämplar som ISO; relativ och full sökväg ger samma', async () => {
  const db = database();
  const relative = await getDocument(db, config, 'transactions/4503599627370495');
  assert.deepEqual(relative, await getDocument(db, config, `users/${UID}/transactions/4503599627370495`));
  assert.deepEqual(relative.at, { __ts: '2026-11-28T09:00:00.000000000Z' });
});

test('stats visar schemaVersion och antal per samling, inget innehåll', async () => {
  assert.deepEqual(await userStats(database(), config), [
    { user: UID, schemaVersion: 1, counts: { users: 1, funds: 2, transactions: 2, episodes: 1, checkins: 3 } },
  ]);
});

test('kommandoraden: tabell, --json, stats, get, export och import, --help och fel', (t) => {
  const table = runCli(['query', 'funds', '--fields', 'name']);
  assert.equal(table.status, 0, table.stderr);
  assert.match(table.stdout, /^id\s+name\n/);
  assert.match(table.stdout, /\(2 dokument\)/);
  assert.deepEqual(JSON.parse(runCli(['query', 'funds', '--json', '--fields', 'name']).stdout).map((r) => r.id), ['f1', 'f2']);
  assert.match(runCli(['stats']).stdout, /funds: 2/);
  assert.match(runCli(['get', 'funds/f1']).stdout, /"Globalfond A"/);

  const dir = mkdtempSync(path.join(tmpdir(), 'kodhast-db-cli-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const out = path.join(dir, 'backup.json');
  const exported = runCli(['export', '--out', out]);
  assert.equal(exported.status, 0, exported.stderr);
  assert.equal(JSON.parse(readFileSync(out, 'utf8')).documents.length, fixture.documents.length);
  assert.match(exported.stdout, /transactions: 2/);
  assert.doesNotMatch(exported.stdout, /Globalfond/, 'utskriften får inte innehålla dokumentinnehåll');
  const dry = runCli(['import', '--in', out, '--dry-run']);
  assert.equal(dry.status, 0, dry.stderr);
  assert.match(dry.stdout, /Torrkörning – skulle skriva:\n {2}users: 1/);

  assert.match(runCli(['get', '--help']).stdout, /^Användning: kodhast-db get/);
  assert.match(runCli(['--help'], { config: false }).stdout, /Kommandon: get, query, stats, export, import, compare, write-credentials/);
  const unknown = runCli(['okänt'], { config: false });
  assert.equal(unknown.status, 1);
  assert.match(unknown.stderr, /^Fel: okänt kommando okänt/);
  assert.match(runCli(['export']).stderr, /^Fel: --out saknas/);
  assert.equal(runCli(['query', '--okänd']).status, 1);
});

test('export fäller när databasen är tom – en tom backup ska aldrig bli grön', async (t) => {
  await database().recursiveDelete(database().collection('users'));
  const dir = mkdtempSync(path.join(tmpdir(), 'kodhast-db-cli-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const result = runCli(['export', '--out', path.join(dir, 'tom.json')]);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /Inga dokument/);
});

test('import --replace från kommandoraden återställer användaren exakt', async (t) => {
  const dir = mkdtempSync(path.join(tmpdir(), 'kodhast-db-cli-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const out = path.join(dir, 'backup.json');
  assert.equal(runCli(['export', '--out', out]).status, 0);
  await database().doc(`users/${UID}/funds/extra`).set({ name: 'Tillagd efter backupen' });
  const result = runCli(['import', '--in', out, '--replace']);
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /Tog bort:\n {2}funds: 1/);
  assert.equal((await database().doc(`users/${UID}/funds/extra`).get()).exists, false);
});
