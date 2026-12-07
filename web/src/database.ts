// Appens Firestore-instans för sin namngivna databas (t.ex. `fonder`) i det delade projektet – en databas per app, så att
// appens rules och data aldrig rör någon annan apps.
import type { FirebaseApp } from 'firebase/app';
import {
	connectFirestoreEmulator,
	initializeFirestore,
	memoryLocalCache,
	persistentLocalCache,
	persistentMultipleTabManager,
	type Firestore
} from 'firebase/firestore';

export interface DatabaseOptions {
	/** `persistent` (standard, offline först, flera flikar) eller `memory` (tester och Node). */
	cache?: 'persistent' | 'memory';
	/** Firestore-emulatorn – bara i tester och emulatorbyggen. */
	emulator?: { host: string; port: number };
}

/** Standarddatabasen i ett Firebase-projekt. Varje app har i stället en egen namngiven databas. */
export const DEFAULT_DATABASE = '(default)';

/** Instansen för [databaseId] i projektet som [app] pekar på. */
export function openDatabase(app: FirebaseApp, databaseId: string, options: DatabaseOptions = {}): Firestore {
	if (!databaseId) throw new RangeError('databaseId saknas');
	const localCache = options.cache === 'memory' ? memoryLocalCache() : persistentLocalCache({ tabManager: persistentMultipleTabManager() });
	const db = initializeFirestore(app, { localCache }, databaseId);
	if (options.emulator) connectFirestoreEmulator(db, options.emulator.host, options.emulator.port);
	return db;
}
