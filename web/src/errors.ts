// Felen datalagret ger appen – samma som DataError i Kotlin, mappade en gång här.

export type DbErrorCode =
	| 'offline'
	| 'permission-denied'
	| 'not-found'
	| 'not-signed-in'
	| 'quota-exceeded'
	| 'update-required'
	| 'too-many-calls'
	| 'cancelled'
	| 'unknown';

/** Ett fel från datalagret; meddelandet nämner aldrig dokumentens innehåll. */
export class DbError extends Error {
	readonly code: DbErrorCode;

	constructor(code: DbErrorCode, options?: { cause?: unknown }) {
		super(code, options);
		this.name = 'DbError';
		this.code = code;
	}
}

/** Firestores felkoder (`FirestoreError.code`) → [DbErrorCode]. */
const CODES: Record<string, DbErrorCode> = {
	unavailable: 'offline',
	'deadline-exceeded': 'offline',
	'permission-denied': 'permission-denied',
	unauthenticated: 'permission-denied',
	'not-found': 'not-found',
	'resource-exhausted': 'quota-exceeded',
	cancelled: 'cancelled'
};

/** Ett fel från Firestore (eller redan ett [DbError]) som [DbError]. */
export const dbError = (error: unknown): DbError => {
	if (error instanceof DbError) return error;
	const code = (error as { code?: unknown } | null)?.code;
	return new DbError(typeof code === 'string' ? (CODES[code] ?? 'unknown') : 'unknown', { cause: error });
};
