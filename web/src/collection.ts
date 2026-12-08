// En samling under användaren – webbens motsvarighet till FirestoreCollection i Kotlin: codec, databas-id via
// Firestore-instansen, spärren mot för många anrop, listgränsen och dataformatets skrivspärr. Fel mappas en gång till
// DbError.
import {
	collection,
	deleteDoc,
	doc,
	getDoc,
	getDocs,
	limit,
	onSnapshot,
	query,
	setDoc,
	writeBatch,
	type DocumentData,
	type Firestore,
	type Query,
	type QuerySnapshot,
	type Unsubscribe
} from 'firebase/firestore';
import type { CallBrake } from './brake.ts';
import { DbError, dbError } from './errors.ts';
import { ListLimit } from './limit.ts';
import type { DbPaths } from './paths.ts';

/** Ett värde med id – id:t står i sökvägen, inte i dokumentet. */
export interface Identified {
	id: string;
}

/** Den enda platsen där en typ blir ett dokument och tillbaka; `fromData` är tolerant (fields.ts). */
export interface Codec<T> {
	toData(value: T): DocumentData;
	fromData(id: string, data: DocumentData): T;
}

/** Firestores gräns för antal skrivningar i en batch. */
export const MAX_BATCH = 500;

export interface CollectionOptions<T> {
	db: Firestore;
	/** Samlingens sökväg för ett uid, t.ex. `users/{uid}/funds`. */
	path: (uid: string) => string;
	codec: Codec<T>;
	/** Appens spärr, delad av alla samlingar; utelämnad = ingen spärr. */
	brake?: CallBrake;
	/** Appens listgräns, delad av alla samlingar; utelämnad = standardgränsen utan någon som ser varningen. */
	listLimit?: ListLimit;
	/** Körs före varje skrivning; kastar t.ex. 'update-required' (SchemaPolicy.ensureWritable). */
	beforeWrite?: () => void;
}

export class UserCollection<T extends Identified> {
	private readonly options: CollectionOptions<T>;
	private readonly listLimit: ListLimit;

	constructor(options: CollectionOptions<T>) {
		this.options = options;
		this.listLimit = options.listLimit ?? new ListLimit();
	}

	/** Samlingens sökväg för [uid]; 'not-signed-in' utan uid. */
	path(uid: string | null | undefined): string {
		if (!uid) throw new DbError('not-signed-in');
		return this.options.path(uid);
	}

	/**
	 * Lyssnar på hela samlingen. Första svaret från servern debiteras per dokument (minst ett), därefter per ändring;
	 * svar ur cachen kostar inget. När spärren löser ut stängs lyssnaren och [onError] får 'too-many-calls'. Som varje
	 * listfråga har den listgränsen; ett svar som når den noteras i `listLimit`.
	 */
	watch(uid: string, onNext: (values: T[]) => void, onError: (error: DbError) => void): Unsubscribe {
		const { brake } = this.options;
		let billed = false;
		return this.guarded(onError, (fail) =>
			onSnapshot(
				this.listQuery(uid),
				{ includeMetadataChanges: false },
				(snapshot) => {
					try {
						if (brake && !snapshot.metadata.fromCache) {
							brake.countReads(billed ? snapshot.docChanges().length : Math.max(1, snapshot.size));
							billed = true;
						}
					} catch (error) {
						fail(error);
						return;
					}
					onNext(this.decodeAll(uid, snapshot));
				},
				fail
			)
		);
	}

	/** Lyssnar på ett dokument; `null` när det inte finns. */
	watchOne(uid: string, id: string, onNext: (value: T | null) => void, onError: (error: DbError) => void): Unsubscribe {
		const { brake } = this.options;
		return this.guarded(onError, (fail) =>
			onSnapshot(
				doc(this.options.db, this.path(uid), id),
				(snapshot) => {
					try {
						if (!snapshot.metadata.fromCache) brake?.countReads(1);
					} catch (error) {
						fail(error);
						return;
					}
					const data = snapshot.data();
					onNext(data ? this.options.codec.fromData(snapshot.id, data) : null);
				},
				fail
			)
		);
	}

	/** Ett dokument, eller `null`. */
	async get(uid: string, id: string): Promise<T | null> {
		return this.call(async () => {
			const snapshot = await getDoc(doc(this.options.db, this.path(uid), id));
			if (!snapshot.metadata.fromCache) this.options.brake?.countReads(1);
			const data = snapshot.data();
			return data ? this.options.codec.fromData(snapshot.id, data) : null;
		});
	}

	/** Hela samlingen en gång. */
	async list(uid: string): Promise<T[]> {
		return this.call(async () => {
			const snapshot = await getDocs(this.listQuery(uid));
			if (!snapshot.metadata.fromCache) this.options.brake?.countReads(Math.max(1, snapshot.size));
			return this.decodeAll(uid, snapshot);
		});
	}

	/**
	 * Skriver [value] (`set` med merge: fält som codecen inte känner står kvar). Löftet uppfylls när servern tagit emot
	 * skrivningen; offline ligger den i kön och syns direkt i lyssnarna – vänta bara där appen behöver kvittot.
	 */
	async upsert(uid: string, value: T): Promise<void> {
		return this.write(1, () => setDoc(doc(this.options.db, this.path(uid), value.id), this.options.codec.toData(value), { merge: true }));
	}

	/** Skriver bara [fields] (på djupet, `set` med merge) i dokumentet [id]; skapar det om det saknas. */
	async merge(uid: string, id: string, fields: DocumentData): Promise<void> {
		return this.write(1, () => setDoc(doc(this.options.db, this.path(uid), id), fields, { merge: true }));
	}

	async remove(uid: string, id: string): Promise<void> {
		return this.write(1, () => deleteDoc(doc(this.options.db, this.path(uid), id)));
	}

	/** Skriver [upserts] och tar bort [deletes] i batchar om högst [MAX_BATCH]. */
	async batch(uid: string, upserts: readonly T[], deletes: readonly string[] = []): Promise<void> {
		const path = this.path(uid);
		const ops = [
			...upserts.map((value) => (b: ReturnType<typeof writeBatch>) => b.set(doc(this.options.db, path, value.id), this.options.codec.toData(value), { merge: true })),
			...deletes.map((id) => (b: ReturnType<typeof writeBatch>) => b.delete(doc(this.options.db, path, id)))
		];
		for (let i = 0; i < ops.length; i += MAX_BATCH) {
			const chunk = ops.slice(i, i + MAX_BATCH);
			await this.write(chunk.length, () => {
				const b = writeBatch(this.options.db);
				for (const op of chunk) op(b);
				return b.commit();
			});
		}
	}

	/** Hela samlingen med gränsen som rules kräver på varje listfråga. */
	private listQuery(uid: string): Query {
		return query(collection(this.options.db, this.path(uid)), limit(this.listLimit.max));
	}

	/** Varje listsvar går hit: ett svar vid gränsen noteras med samlingens namn (sökvägens sista del). */
	private decodeAll(uid: string, snapshot: QuerySnapshot): T[] {
		this.listLimit.record(this.path(uid).split('/').at(-1) ?? '', snapshot.size);
		return snapshot.docs.map((d) => this.options.codec.fromData(d.id, d.data()));
	}

	private async write(count: number, run: () => Promise<void>): Promise<void> {
		return this.call(() => {
			this.options.brake?.ensureOpen();
			this.options.beforeWrite?.();
			this.options.brake?.countWrites(count);
			return run();
		});
	}

	private async call<R>(run: () => Promise<R>): Promise<R> {
		try {
			this.options.brake?.ensureOpen();
			return await run();
		} catch (error) {
			throw dbError(error);
		}
	}

	/** En lyssnare som stängs när spärren löser ut; varje fel når [onError] en gång, som DbError. */
	private guarded(onError: (error: DbError) => void, listen: (fail: (error: unknown) => void) => Unsubscribe): Unsubscribe {
		let stopped = false;
		let stopListener: Unsubscribe = () => {};
		let stopBrake: () => void = () => {};
		const stop = () => {
			stopped = true;
			stopListener();
			stopBrake();
		};
		const fail = (error: unknown) => {
			if (stopped) return;
			stop();
			onError(dbError(error));
		};
		try {
			this.options.brake?.ensureOpen();
			stopListener = listen(fail);
		} catch (error) {
			fail(error);
			return stop;
		}
		if (this.options.brake) stopBrake = this.options.brake.subscribe((trip) => trip && fail(new DbError('too-many-calls')));
		return stop;
	}
}

/** Samlingen [name] direkt under användaren (`users/{uid}/<name>`). */
export const userCollection = <T extends Identified>(
	paths: DbPaths,
	name: string,
	options: Omit<CollectionOptions<T>, 'path'>
): UserCollection<T> => new UserCollection({ ...options, path: (uid) => paths.collection(uid, name) });
