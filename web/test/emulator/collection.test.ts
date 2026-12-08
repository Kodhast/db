// UserCollection mot Firebase-emulatorn: namngiven databas, rules och anonym inloggning. Körs med `npm run test:emulator`.
import { after, before, test } from 'node:test';
import assert from 'node:assert/strict';
import { deleteApp, initializeApp, type FirebaseApp } from 'firebase/app';
import { connectAuthEmulator, getAuth, signInAnonymously } from 'firebase/auth';
import { collection, doc, getDoc, getDocs, setDoc, terminate, type DocumentData, type Firestore } from 'firebase/firestore';
import { CallBrake } from '../../src/brake.ts';
import { userCollection, type Codec } from '../../src/collection.ts';
import { openDatabase } from '../../src/database.ts';
import { DbError } from '../../src/errors.ts';
import { num, str } from '../../src/fields.ts';
import { ListLimit } from '../../src/limit.ts';
import { DbPaths } from '../../src/paths.ts';
import { SchemaPolicy } from '../../src/schema.ts';

const DATABASE = 'testdb';
const HOST = '127.0.0.1';

interface Fund {
	id: string;
	name: string;
	units: number;
}

const FundCodec: Codec<Fund> = {
	toData: ({ name, units }) => ({ name, units }),
	fromData: (id, d: DocumentData) => ({ id, name: str(d.name), units: num(d.units) })
};

const paths = new DbPaths();
let app: FirebaseApp;
let db: Firestore;
let uid: string;

before(async () => {
	const [host, port] = (process.env.FIRESTORE_EMULATOR_HOST ?? '').split(':');
	if (!port) throw new Error('FIRESTORE_EMULATOR_HOST saknas – kör `npm run test:emulator`');
	app = initializeApp({ projectId: 'demo-db', apiKey: 'demo-nyckel', appId: '1:1:web:1' }, `web-${Date.now()}`);
	const auth = getAuth(app);
	connectAuthEmulator(auth, `http://${HOST}:${process.env.FIREBASE_AUTH_EMULATOR_HOST?.split(':')[1] ?? 9099}`, { disableWarnings: true });
	uid = (await signInAnonymously(auth)).user.uid;
	db = openDatabase(app, DATABASE, { cache: 'memory', emulator: { host: host === 'localhost' ? HOST : host, port: Number(port) } });
	await setDoc(doc(db, paths.user(uid)), { schemaVersion: 1 });
});

after(async () => {
	await terminate(db);
	await deleteApp(app);
});

const nextValue = <T>(subscribe: (onNext: (v: T) => void, onError: (e: DbError) => void) => () => void, until: (v: T) => boolean) =>
	new Promise<T>((resolve, reject) => {
		const stop = subscribe(
			(v) => {
				if (until(v)) {
					stop();
					resolve(v);
				}
			},
			(e) => reject(e)
		);
	});

test('skriver, läser, lyssnar och tar bort i den namngivna databasen', async () => {
	const funds = userCollection(paths, 'funds', { db, codec: FundCodec });
	await funds.upsert(uid, { id: 'f1', name: 'Globalfond A', units: 12.5 });
	await funds.batch(uid, [{ id: 'f2', name: 'Räntefond B', units: 3 }]);
	assert.deepEqual(await funds.get(uid, 'f1'), { id: 'f1', name: 'Globalfond A', units: 12.5 });
	assert.deepEqual((await funds.list(uid)).map((f) => f.id), ['f1', 'f2']);

	const seen = await nextValue<Fund[]>((n, e) => funds.watch(uid, n, e), (list) => list.length === 2);
	assert.deepEqual(seen.map((f) => f.name), ['Globalfond A', 'Räntefond B']);

	await funds.merge(uid, 'f1', { okäntFält: 'kvar' });
	await funds.upsert(uid, { id: 'f1', name: 'Nytt namn', units: 1 });
	assert.equal((await getDoc(doc(db, paths.document(uid, 'funds', 'f1')))).data()?.okäntFält, 'kvar', 'ett fält som codecen inte känner står kvar');

	await funds.remove(uid, 'f2');
	assert.equal(await funds.get(uid, 'f2'), null);
});

test('en annan användares data nekas av rules', async () => {
	const funds = userCollection(paths, 'funds', { db, codec: FundCodec });
	await assert.rejects(funds.get('annan', 'x'), (e) => e instanceof DbError && e.code === 'permission-denied');
});

test('fler än MAX_BATCH skrivningar delas i flera batchar', async () => {
	const many = userCollection(paths, 'many', { db, codec: FundCodec });
	const values = Array.from({ length: 501 }, (_, i) => ({ id: `m${String(i).padStart(3, '0')}`, name: `Fond ${i}`, units: i }));
	await many.batch(uid, values);
	assert.equal((await many.list(uid)).length, 501);
	await many.batch(uid, [], values.map((v) => v.id));
	assert.equal((await many.list(uid)).length, 0);
});

test('spärren stänger lyssnaren och vägrar skrivningar när den löst ut', async () => {
	const brake = new CallBrake({ perMinute: 6, perDay: 6 });
	const braked = userCollection(paths, 'braked', { db, codec: FundCodec, brake });
	await braked.upsert(uid, { id: 'a', name: 'A', units: 1 });
	const closed = new Promise<DbError>((resolve) => braked.watch(uid, () => {}, resolve));
	await assert.rejects(
		(async () => {
			for (let i = 0; i < 10; i++) await braked.upsert(uid, { id: `b${i}`, name: 'B', units: i });
		})(),
		(e) => e instanceof DbError && e.code === 'too-many-calls'
	);
	assert.equal((await closed).code, 'too-many-calls');
	assert.equal(brake.tripped?.limit, 6);
	await assert.rejects(braked.get(uid, 'a'), (e) => e instanceof DbError && e.code === 'too-many-calls');
});

test('listsvar kapas vid gränsen och varnar med samlingen; rules nekar en lista utan gräns', async () => {
	const listLimit = new ListLimit(3);
	const limited = userCollection(paths, 'limited', { db, codec: FundCodec, listLimit });
	await limited.batch(uid, ['a', 'b'].map((id) => ({ id, name: id, units: 1 })));
	assert.equal((await limited.list(uid)).length, 2);
	assert.equal(listLimit.reached, null, 'under gränsen ingen varning');

	await limited.batch(uid, ['c', 'd'].map((id) => ({ id, name: id, units: 1 })));
	assert.deepEqual((await limited.list(uid)).map((f) => f.id), ['a', 'b', 'c'], 'de första i id-ordning');
	assert.deepEqual(listLimit.reached, { collection: 'limited', count: 3, limit: 3 });
	const seen = await nextValue<Fund[]>((n, e) => limited.watch(uid, n, e), (list) => list.length === 3);
	assert.equal(seen.length, 3);

	await assert.rejects(getDocs(collection(db, paths.collection(uid, 'limited'))), (e: { code?: string }) => e.code === 'permission-denied');
});

test('nyare data än appen: inget skrivs', async () => {
	const policy = new SchemaPolicy(1);
	const funds = userCollection(paths, 'funds', { db, codec: FundCodec, beforeWrite: () => policy.ensureWritable(2) });
	await assert.rejects(funds.upsert(uid, { id: 'x', name: 'X', units: 0 }), (e) => e instanceof DbError && e.code === 'update-required');
	assert.equal(await userCollection(paths, 'funds', { db, codec: FundCodec }).get(uid, 'x'), null);
});

test('utan uid: not-signed-in', async () => {
	const funds = userCollection(paths, 'funds', { db, codec: FundCodec });
	assert.throws(() => funds.path(null), (e) => e instanceof DbError && e.code === 'not-signed-in');
});
