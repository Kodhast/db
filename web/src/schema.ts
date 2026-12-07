// Appens dataformat (`users/{uid}.schemaVersion`) – samma regler som SchemaPolicy i Kotlin: äldre data lyfts av appen,
// nyare data läses men appen skriver ingenting, så att en gammal flik aldrig skriver över nyare data.
import { DbError } from './errors.ts';

export const SCHEMA_FIELD = 'schemaVersion';

export class SchemaPolicy {
	readonly currentVersion: number;
	readonly firstVersion: number;

	constructor(currentVersion: number, firstVersion = 1) {
		if (!Number.isInteger(currentVersion) || !Number.isInteger(firstVersion) || firstVersion < 1 || firstVersion > currentVersion) {
			throw new RangeError(`firstVersion ska ligga i 1..${currentVersion}`);
		}
		this.currentVersion = currentVersion;
		this.firstVersion = firstVersion;
	}

	/** Versionen ur användardokumentets råa värde; saknas den eller är den trasig gäller det första formatet. */
	versionOf(raw: unknown): number {
		return typeof raw === 'number' && Number.isInteger(raw) && raw >= this.firstVersion ? raw : this.firstVersion;
	}

	isNewerThanApp(version: number): boolean {
		return version > this.currentVersion;
	}

	/** Kastar 'update-required' när användarens data är nyare än appen – före varje skrivning. */
	ensureWritable(version: number | null): void {
		if (version !== null && this.isNewerThanApp(version)) throw new DbError('update-required');
	}
}
