// Kommandoradens utskrift och felhantering – ingen emulator behövs.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { printTable } from '../lib/cli.mjs';
import { runCli } from './helpers/run.mjs';

test('printTable: kolumner från alla rader, avkortade celler markeras och radbrytningar syns', () => {
  const lines = [];
  const log = console.log;
  console.log = (line) => lines.push(line);
  try {
    printTable([{ id: 'a', name: 'x'.repeat(60) }, { id: 'b', notes: 'rad ett\nrad två' }]);
    printTable([]);
  } finally {
    console.log = log;
  }
  assert.match(lines[0], /^id\s+name\s+notes$/);
  assert.ok(lines[2].includes(`${'x'.repeat(39)}…`));
  assert.ok(lines[3].includes('rad ett ⏎ rad två'));
  assert.equal(lines[4], '(2 dokument)');
  assert.equal(lines[5], '(inga dokument)');
});

test('en trasig fil ger ett fast felmeddelande utan utdrag ur innehållet', (t) => {
  const dir = mkdtempSync(path.join(tmpdir(), 'kodhast-db-cli-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const broken = path.join(dir, 'trasig.json');
  writeFileSync(broken, '{"documents": [{"path": "users/u1/funds/f1", "data": {"name": "Hemlig fond" ');
  const result = runCli(['import', '--in', broken, '--dry-run']);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /inte giltig JSON/);
  assert.doesNotMatch(result.stderr, /Hemlig/);
});

test('en ändringsfil utan --update vägras redan i torrkörningen', (t) => {
  const dir = mkdtempSync(path.join(tmpdir(), 'kodhast-db-cli-'));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const file = path.join(dir, 'updates.json');
  writeFileSync(file, JSON.stringify({ updates: [{ path: 'users/u/funds/f1', data: { name: 'X' } }] }));
  const result = runCli(['import', '--in', file, '--dry-run']);
  assert.equal(result.status, 1);
  assert.match(result.stderr, /--update/);
});

test('utan db.config.json säger kommandot var den söks', () => {
  const result = runCli(['stats'], { config: false });
  assert.equal(result.status, 1);
  assert.match(result.stderr, /Hittar inte .*db\.config\.json/);
});
