# Kodhäst db

Den delade databaskoden för Kodhästs appar: en namngiven Firestore-databas per app i det delade projektet
(`dagboken-711d2`, visningsnamn Kodhäst), samma regler i Android, webben och verktygen. Appens repo har bara det som är
appens eget: modeller, codecs, rules och `db.config.json`.

| Del | Var | Vad |
|---|---|---|
| `se.kodhast.db:db-core` | `android/db-core` | Ren Kotlin: `EntityCollection`, `DocCodec` och fälthjälpare, `SchemaPolicy`, `DbPaths`, `DocumentRules`, `SafeIds`, historikläget, `CallBrake` (spärren), `ListLimit` (listgränsen) |
| `se.kodhast.db:db-firestore` | `android/db-firestore` | `FirestoreCollection`, `FirestoreCollections`, `FirestoreInstance.forDatabase`, felmappning, synkläge, råa dokument |
| `se.kodhast.db:db-testing` | `android/db-testing` | `FakeCollections`, `CollectionContract` (samma kontrakt mot fake och emulator), testhjälpare |
| `@kodhast/db/web` | `web/src` | TypeScript: `openDatabase`, `userCollection`, `CallBrake`, `ListLimit`, `SchemaPolicy`, `DbPaths`, toleranta fält |
| `kodhast-db`, `@kodhast/db/tools` | `tools/` | get, query, stats, export, import, compare, write-credentials – styrda av appens `db.config.json` |

Version: **0.2.0** (`android/gradle.properties` och `package.json` hålls lika).

## Spärren mot för många anrop

`CallBrake` (Kotlin och TS) räknar läsningar från servern och skrivningar. Över gränsen – 2 000 per minut eller 50 000 per
dygn som standard – stängs lyssnarna, nya anrop ger `TooManyCalls`/`too-many-calls` och `tripped` blir satt, så att
appen kan visa en banderoll. Den står kvar tills appen startas om eller `reset()` anropas. Import och flytt får en egen
instans med `Limits.BULK`/`BULK_LIMITS` (20 000 / 200 000), så att de aldrig löser ut appens spärr.

## Listgränsen

Varje listfråga (lyssnare, `getAll`/`list`, intervall och historik) har `limit(10 000)`, och apparnas `firestore.rules`
nekar en listfråga utan gräns eller med en högre (`request.query.limit <= 10000`), så att en bugg inte kan läsa
obegränsat. Appen läser hela samlingar, så ett svar som når gränsen kan sakna dokument: `ListLimit` (Kotlin och TS, en
instans per app som spärren) sätter då `reached` med samlingens namn och antalet – aldrig värden – och appen visar en
varning i stället för att tyst visa för lite. Exporten (`FirestoreRawDocuments.collection`) läser i sidor och kapas
aldrig. Verktygen går via `firebase-admin`, som inte omfattas av rules.

## Android

```kotlin
// settings.gradle.kts
maven {
    url = uri("https://maven.pkg.github.com/Kodhast/db")
    credentials { username = "x"; password = providers.environmentVariable("GPR_TOKEN").get() }
}
// app/build.gradle.kts
implementation("se.kodhast.db:db-firestore:0.2.0")
testImplementation("se.kodhast.db:db-testing:0.2.0")
```

```kotlin
val firestore = FirestoreInstance.forDatabase(Dispatchers.IO, databaseId = "fonder")
val brake = CallBrake()
val listLimit = ListLimit() // listLimit.reached → varningen
val collections = FirestoreCollections(firestore, userScope, FirestoreSyncStatus(appScope), Clock.System, schema, brake, coverage, listLimit)
val funds = collections.userCollection(DbPaths(), FundCodec, "funds")
```

## Webben

```json
"dependencies": { "@kodhast/db": "github:Kodhast/db#v0.2.0", "firebase": "^13.4.0" }
```

```ts
import { CallBrake, DbPaths, ListLimit, openDatabase, userCollection } from '@kodhast/db/web';
const db = openDatabase(app, 'tidrapporten');
const listLimit = new ListLimit(); // listLimit.subscribe(visaVarning)
const funds = userCollection(new DbPaths(), 'funds', { db, codec: FundCodec, brake: new CallBrake(), listLimit });
const stop = funds.watch(uid, setFunds, showError);
```

Paketet levereras som TypeScript-källkod (som web-ui) och byggs av appens Vite.

## Verktygen (`kodhast-db`)

Appen har en `db.config.json` – den enda listan som export, import, query och stats går igenom:

```json
{
  "projectId": "dagboken-711d2",
  "databaseId": "fonder",
  "schema": { "currentVersion": 1 },
  "collections": [
    { "name": "funds", "path": "users/{uid}/funds" },
    { "name": "transactions", "path": "users/{uid}/transactions" }
  ]
}
```

```bash
npx kodhast-db stats                       # antal per samling och schemaVersion, inget innehåll
npx kodhast-db query funds --fields name   # relativt användaren; en enda användare väljs automatiskt
npx kodhast-db export --out backup.json    # persondata: git-ignorera och radera efteråt
npx kodhast-db import --in backup.json --dry-run
npx kodhast-db compare --a före.json --b efter.json
```

Nyckeln läses ur miljövariabeln i `credentialsEnv` (standard `FIREBASE_SERVICE_ACCOUNT`, skrivningar tar `<namn>_RW` om
den finns), rå JSON eller base64, och måste höra till `projectId`. Värdet skrivs aldrig ut. En samling i databasen som
inte står i listan stoppar exporten i stället för att tappas. Veckobackupen (export + `gpg --symmetric`, sparad som
artifact) ligger kvar i appens eget arbetsflöde, som i Dagbokens `backup.yml`.

## Tester

```bash
cd android && ./gradlew test cpdCheck              # Kotlin: db-core, db-testing (kontraktet mot fake), db-firestore (Robolectric)
npm ci && npm run check && npm test                # TS-typkontroll, enhetstester för webben och verktygen
npm run test:emulator                              # webben och verktygen mot Firebase-emulatorn (demo-db, databasen testdb)
```

Kontraktstestet för `FirestoreCollection` körs på en Android-emulator mot Firebase-emulatorn (`instrumented.yml`), i
PR:er som rör den koden. Testerna når aldrig en riktig databas: projektet är `demo-db` och verktygens testläge vägrar
allt annat än en lokal emulator.

## Release

Höj versionen i `android/gradle.properties` och `package.json` i samma PR, merga och kör **Actions → Publicera** på
`main` (skapar taggen `v<version>` och publicerar Maven-paketen). Webben och verktygen hämtas från taggen.

## Åtkomst

Repot är privat. För att apparnas byggen ska nå det krävs att paketen ger apparnas repon läsrätt (GitHub Packages →
paketet → Manage Actions access) och en token med `read:packages` (`GPR_TOKEN`) för Maven, samt en token med läsrätt
till repot för git-beroendet i webbapparna.
