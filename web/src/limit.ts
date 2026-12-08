// Gränsen för listfrågor – samma regler som ListLimit i Kotlin (db-core). Varje fråga på en samling får limit(max), så
// att en bugg inte kan läsa obegränsat: apparnas firestore.rules nekar en listfråga utan gräns eller med en gräns över
// LIST_LIMIT. Appen läser hela samlingar, så ett svar som når gränsen kan sakna dokument; det syns då i `reached` (appen
// visar en varning) i stället för att appen tyst visar för lite. En instans per app, delad av alla samlingar som
// spärren; varningen står kvar tills sidan laddas om.

/** Den högsta gräns apparnas rules godtar (`request.query.limit <= 10000`). */
export const LIST_LIMIT = 10_000;

/** Ett svar från samlingen [collection] nådde gränsen: [count] dokument, gränsen [limit]. Aldrig något värde. */
export interface LimitReached {
	collection: string;
	count: number;
	limit: number;
}

export class ListLimit {
	readonly max: number;
	private state: LimitReached | null = null;
	private readonly listeners = new Set<(reached: LimitReached) => void>();

	constructor(max: number = LIST_LIMIT) {
		if (!Number.isInteger(max) || max < 1 || max > LIST_LIMIT) throw new RangeError(`max ska vara 1..${LIST_LIMIT}`);
		this.max = max;
	}

	/** `null` så länge inget svar nått gränsen; annars det senaste som gjorde det. */
	get reached(): LimitReached | null {
		return this.state;
	}

	/** Anropas när ett svar når gränsen; ger en funktion som avslutar prenumerationen. */
	subscribe(listener: (reached: LimitReached) => void): () => void {
		this.listeners.add(listener);
		return () => this.listeners.delete(listener);
	}

	/** Noterar ett svar med [count] dokument ur [collection]; når det gränsen sätts `reached`. */
	record(collection: string, count: number): void {
		if (!Number.isInteger(count) || count < 0) throw new RangeError('count ska vara >= 0');
		if (count < this.max) return;
		const reached = { collection, count, limit: this.max };
		this.state = reached;
		for (const listener of this.listeners) listener(reached);
	}
}
