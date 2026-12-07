#!/usr/bin/env node
// kodhast-db: apparnas databasverktyg (skill db-access i varje app). Läser appens db.config.json i arbetskatalogen
// (eller --config) – projekt, namngiven databas och samlingar. Bara import skriver, och bara när den uttryckligen körs.
import { readFileSync, writeFileSync } from 'node:fs';
import { openFirestore } from '../lib/admin.mjs';
import { exportData, importData, parseExport, summarize } from '../lib/backup.mjs';
import { printSummary, printTable, runCli } from '../lib/cli.mjs';
import { compareDocuments, isIdentical } from '../lib/compare.mjs';
import { loadConfig } from '../lib/config.mjs';
import { serviceAccountFor } from '../lib/credentials.mjs';
import { getDocument, parseWhere, queryCollection, userStats } from '../lib/query.mjs';

const CONFIG = { config: { type: 'string' } };
const config = (values) => loadConfig(values.config);

const COMMANDS = {
  get: {
    usage: `kodhast-db get <sökväg> [--user <uid>] [--config db.config.json]

Visar ett dokument som JSON. <sökväg> är full (users/<uid>/funds/<id>) eller relativ användaren (funds/<id>). Läser bara.`,
    positionals: true,
    options: { user: { type: 'string' }, ...CONFIG },
    main: async (values, [docPath]) => {
      if (!docPath) throw new Error('<sökväg> saknas');
      const c = config(values);
      console.log(JSON.stringify(await getDocument(openFirestore(c), c, docPath, { user: values.user }), null, 2));
    },
  },
  query: {
    usage: `kodhast-db query <samling> [--user <uid>] [--where fält=värde] [--limit 50] [--fields a,b] [--json]

Listar dokument. <samling> tolkas relativt användaren (funds, episodes/<eid>/checkins); rotsamlingen listar alla
användare nyckeln ser. Finns bara en användare väljs den automatiskt. --where kan anges flera gånger (likhet). Läser bara.`,
    positionals: true,
    options: {
      user: { type: 'string' },
      where: { type: 'string', multiple: true },
      limit: { type: 'string', default: '50' },
      fields: { type: 'string' },
      json: { type: 'boolean' },
      ...CONFIG,
    },
    main: async (values, [collection]) => {
      if (!collection) throw new Error('<samling> saknas');
      const c = config(values);
      const rows = await queryCollection(openFirestore(c), c, collection, {
        user: values.user,
        where: (values.where ?? []).map(parseWhere),
        limit: Number(values.limit),
        fields: values.fields?.split(',').map((f) => f.trim()).filter(Boolean),
      });
      if (values.json) console.log(JSON.stringify(rows, null, 2));
      else printTable(rows);
    },
  },
  stats: {
    usage: `kodhast-db stats [--user <uid>]

Per användare: schemaVersion och antal dokument per samling. Inget innehåll. Läser bara.`,
    options: { user: { type: 'string' }, ...CONFIG },
    main: async (values) => {
      const c = config(values);
      for (const { user, schemaVersion, counts } of await userStats(openFirestore(c), c, { user: values.user })) {
        printSummary(`Användare ${user} (schemaVersion ${schemaVersion ?? 'saknar användardokument'}):`, counts);
      }
    },
  },
  export: {
    usage: `kodhast-db export --out <fil.json> [--user <uid>]

Exporterar en användare (eller alla) till JSON. Filen innehåller persondata: lägg den git-ignorerad och radera den när
den inte behövs. En tom databas ger fel (fel nyckel eller projekt får aldrig bli en grön backup). Läser bara.`,
    options: { out: { type: 'string' }, user: { type: 'string' }, ...CONFIG },
    main: async (values) => {
      if (!values.out) throw new Error('--out saknas');
      const c = config(values);
      const data = await exportData(openFirestore(c), c, { user: values.user });
      if (data.documents.length === 0) throw new Error('Inga dokument hittades – kontrollera nyckeln, projektet och databasen');
      writeFileSync(values.out, JSON.stringify(data, null, 2));
      printSummary(`Exporterade till ${values.out} (schemaVersion ${data.schemaVersion}):`, summarize(c, data.documents));
    },
  },
  import: {
    usage: `kodhast-db import --in <fil.json> [--user <uid>] [--replace | --update] [--dry-run]

Skriver dokumenten i filen exakt som de är (befintliga med samma sökväg ersätts), men först när hela filen
kontrollerats. --replace tar dessutom bort dokument under filens användare som inte finns i filen. --update läser en
ändringsfil (updates) och skriver bara dess fält i dokument som finns. Vägrar användare med nyare schemaVersion än
db.config.json. --dry-run visar bara antal per samling. Kör när appen inte används.`,
    options: {
      in: { type: 'string' },
      user: { type: 'string' },
      replace: { type: 'boolean' },
      update: { type: 'boolean' },
      'dry-run': { type: 'boolean' },
      ...CONFIG,
    },
    main: async (values) => {
      if (!values.in) throw new Error('--in saknas');
      const { user, replace, update, 'dry-run': dryRun } = values;
      const c = config(values);
      const data = parseExport(readFileSync(values.in, 'utf8'));
      // Torrkörning utan --replace/--update behöver ingen databas; med dem läses den bara.
      const db = dryRun && !replace && !update ? null : openFirestore(c, { write: !dryRun });
      const { written, removed, skipped } = await importData(db, c, data, { user, dryRun, replace, update });
      printSummary(dryRun ? 'Torrkörning – skulle skriva:' : 'Skrev:', written);
      if (replace) printSummary(dryRun ? 'Skulle ta bort:' : 'Tog bort:', removed);
      if (update) printSummary(dryRun ? 'Skulle hoppa över (saknas):' : 'Hoppade över (saknas):', skipped);
    },
  },
  compare: {
    usage: `kodhast-db compare --a <export.json> --b <export.json>

Jämför exporternas documents per sökväg och fält; exportedAt och ordningen spelar ingen roll. Visar antal, sökvägar
och namnen på fält som skiljer – aldrig värden. Exitkod 0 = identiska, 1 = skillnader eller fel. Ingen databas.`,
    options: { a: { type: 'string' }, b: { type: 'string' } },
    main: async ({ a, b }) => {
      if (!a) throw new Error('--a saknas');
      if (!b) throw new Error('--b saknas');
      const documentsOf = (file, flag) => {
        const { documents } = parseExport(readFileSync(file, 'utf8'));
        if (!Array.isArray(documents)) throw new Error(`${flag}: filen saknar documents (inte en export från kodhast-db)`);
        return documents;
      };
      const left = documentsOf(a, '--a');
      const right = documentsOf(b, '--b');
      const diff = compareDocuments(left, right);
      console.log(`Dokument: A ${left.length}, B ${right.length}, lika ${diff.same}`);
      if (diff.onlyA.length) console.log(`Bara i A (${diff.onlyA.length}):\n${diff.onlyA.map((p) => `  ${p}`).join('\n')}`);
      if (diff.onlyB.length) console.log(`Bara i B (${diff.onlyB.length}):\n${diff.onlyB.map((p) => `  ${p}`).join('\n')}`);
      if (diff.changed.length) {
        console.log(`Skilda fält (${diff.changed.length} dokument):`);
        for (const { path, fields } of diff.changed) console.log(`  ${path}: ${fields.join(', ')}`);
      }
      if (isIdentical(diff)) console.log('Inga skillnader.');
      else process.exitCode = 1;
    },
  },
  'write-credentials': {
    usage: `kodhast-db write-credentials --env <VARIABEL> --out <fil> [--config db.config.json]

Skriver nyckeln i miljövariabeln --env till --out (läsbar bara för ägaren), så att Firebase-verktyget kan läsa den
(GOOGLE_APPLICATION_CREDENTIALS) vid rules-deployen. Stoppar om nyckeln hör till ett annat projekt än db.config.json:s.
Värdet skrivs aldrig ut.`,
    options: { env: { type: 'string' }, out: { type: 'string' }, ...CONFIG },
    main: async (values) => {
      if (!values.env || !values.out) throw new Error('--env och --out krävs');
      const c = config(values);
      writeFileSync(values.out, JSON.stringify(serviceAccountFor(process.env[values.env], values.env, c.projectId)), { mode: 0o600 });
      console.log(`Nyckeln för ${c.projectId} är skriven.`);
    },
  },
};

const USAGE = `Användning: kodhast-db <kommando> [flaggor]   (kodhast-db <kommando> --help för detaljer)

Kommandon: ${Object.keys(COMMANDS).join(', ')}
Läser db.config.json i arbetskatalogen, eller filen i --config.`;

const [name, ...rest] = process.argv.slice(2);
const command = COMMANDS[name];
if (!command) {
  if (name === '--help' || name === '-h') {
    console.log(USAGE);
  } else {
    console.error(name ? `Fel: okänt kommando ${name}\n\n${USAGE}` : USAGE);
    process.exit(1);
  }
} else {
  await runCli({ ...command, usage: `Användning: ${command.usage}`, args: rest });
}
