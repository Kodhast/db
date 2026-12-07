// Tolerant läsning av fält: okända fält ignoreras, saknade eller felaktiga får ett standardvärde, så att ett äldre
// eller nyare dokument aldrig fäller appen. Samma hjälpare i alla webbappar (Fields.kt i Kotlin).

type Raw = Record<string, unknown>;

export const asRecord = (value: unknown): Raw =>
	typeof value === 'object' && value !== null && !Array.isArray(value) ? (value as Raw) : {};

export const str = (value: unknown, fallback = ''): string => (typeof value === 'string' ? value : fallback);

export const strOrNull = (value: unknown): string | null => (typeof value === 'string' ? value : null);

export const int = (value: unknown, fallback = 0): number =>
	typeof value === 'number' && Number.isFinite(value) ? Math.round(value) : fallback;

export const num = (value: unknown, fallback = 0): number =>
	typeof value === 'number' && Number.isFinite(value) ? value : fallback;

export const numOrNull = (value: unknown): number | null =>
	typeof value === 'number' && Number.isFinite(value) ? value : null;

export const bool = (value: unknown, fallback = false): boolean => (typeof value === 'boolean' ? value : fallback);

export const list = (value: unknown): unknown[] => (Array.isArray(value) ? value : []);

export const oneOf = <T extends string>(value: unknown, allowed: readonly T[], fallback: T): T =>
	allowed.includes(value as T) ? (value as T) : fallback;

/** En Firestore-Timestamp (allt med toMillis, också Admin-SDK:ts) eller millisekunder som UTC-millisekunder. */
export const millis = (value: unknown, fallback = 0): number => {
	if (typeof (value as { toMillis?: unknown } | null)?.toMillis === 'function') return (value as { toMillis(): number }).toMillis();
	if (typeof value === 'number' && Number.isFinite(value)) return value;
	return fallback;
};

/** Största heltal som JavaScript bär exakt – numeriska id:n från Kotlin (SafeIds) ligger under det. */
export const MAX_SAFE_ID = Number.MAX_SAFE_INTEGER;
