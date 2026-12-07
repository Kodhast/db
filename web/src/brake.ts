// Spärren mot en app som buggar ur – samma regler som CallBrake i Kotlin (db-core): räknar läsningar och skrivningar
// mot databasen och löser ut när en gräns per minut eller per dygn passeras. Utlöst stänger den lyssnarna, vägrar nya
// anrop (DbError 'too-many-calls') och syns för appen (banderoll) tills sidan laddas om eller reset() anropas.
// Gränserna ligger långt över normal användning men långt under det som kostar pengar; import och flytt har en egen
// spärr med BULK_LIMITS.
import { DbError } from './errors.ts';

export interface Limits {
	perMinute: number;
	perDay: number;
}

export const DEFAULT_LIMITS: Limits = { perMinute: 2_000, perDay: 50_000 };

/** Import och flytt: en hel databas på en gång, flera gånger om något gick fel. */
export const BULK_LIMITS: Limits = { perMinute: 20_000, perDay: 200_000 };

export interface Trip {
	window: 'minute' | 'day';
	count: number;
	limit: number;
}

const MINUTE_MS = 60_000;
const MINUTES_PER_DAY = 24 * 60;

export class CallBrake {
	readonly limits: Limits;
	private readonly now: () => number;
	/** Anrop per minut [epokminut, antal], de senaste 24 timmarna. */
	private readonly minutes: [number, number][] = [];
	private dayTotal = 0;
	private trip: Trip | null = null;
	private readonly listeners = new Set<(trip: Trip | null) => void>();

	constructor(limits: Limits = DEFAULT_LIMITS, now: () => number = Date.now) {
		if (!Number.isInteger(limits.perMinute) || limits.perMinute < 1 || limits.perMinute > limits.perDay) {
			throw new RangeError('perMinute ska vara 1..perDay');
		}
		this.limits = limits;
		this.now = now;
	}

	/** `null` så länge spärren är öppen. */
	get tripped(): Trip | null {
		return this.trip;
	}

	/** Anropas när spärren löser ut eller öppnas igen; ger en funktion som avslutar prenumerationen. */
	subscribe(listener: (trip: Trip | null) => void): () => void {
		this.listeners.add(listener);
		return () => this.listeners.delete(listener);
	}

	/** Räknar [count] lästa dokument; kastar 'too-many-calls' om spärren redan löst ut eller löser ut nu. */
	countReads(count: number): void {
		this.count(count);
	}

	/** Räknar [count] skrivningar, som [countReads]. */
	countWrites(count: number): void {
		this.count(count);
	}

	/** Kastar 'too-many-calls' om spärren löst ut – före ett anrop som inte ska göras alls. */
	ensureOpen(): void {
		if (this.trip) throw new DbError('too-many-calls');
	}

	/** Öppnar spärren igen och nollställer räkningen. Bara på uttrycklig begäran (t.ex. en knapp i banderollen). */
	reset(): void {
		this.minutes.length = 0;
		this.dayTotal = 0;
		this.set(null);
	}

	private count(count: number): void {
		if (!Number.isInteger(count) || count < 0) throw new RangeError('count ska vara ett heltal >= 0');
		this.ensureOpen();
		const minute = Math.floor(this.now() / MINUTE_MS);
		while (this.minutes.length > 0 && this.minutes[0][0] <= minute - MINUTES_PER_DAY) this.dayTotal -= this.minutes.shift()![1];
		const last = this.minutes.at(-1);
		const current = last?.[0] === minute ? last[1] + count : count;
		if (last?.[0] === minute) last[1] = current;
		else this.minutes.push([minute, current]);
		this.dayTotal += count;
		const trip: Trip | null =
			current > this.limits.perMinute
				? { window: 'minute', count: current, limit: this.limits.perMinute }
				: this.dayTotal > this.limits.perDay
					? { window: 'day', count: this.dayTotal, limit: this.limits.perDay }
					: null;
		if (trip) {
			this.set(trip);
			throw new DbError('too-many-calls');
		}
	}

	private set(trip: Trip | null): void {
		this.trip = trip;
		for (const listener of this.listeners) listener(trip);
	}
}
