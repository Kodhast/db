// Spärren – samma fall som CallBrakeTest i Kotlin. Ingen emulator.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { CallBrake, type Trip } from '../src/brake.ts';
import { DbError } from '../src/errors.ts';

const START = Date.parse('2026-12-07T10:00:00Z');
const MINUTE = 60_000;
const HOUR = 60 * MINUTE;

const setup = () => {
	const clock = { now: START };
	return { clock, brake: new CallBrake({ perMinute: 10, perDay: 25 }, () => clock.now) };
};

const tooMany = (run: () => void) => assert.throws(run, (e) => e instanceof DbError && e.code === 'too-many-calls');

test('under gränsen räknas det utan att något händer', () => {
	const { brake } = setup();
	brake.countReads(6);
	brake.countWrites(4);
	assert.equal(brake.tripped, null);
	brake.ensureOpen();
});

test('fler anrop än minutgränsen löser ut spärren, och den står kvar', () => {
	const { brake, clock } = setup();
	brake.countReads(10);
	tooMany(() => brake.countWrites(1));
	assert.deepEqual(brake.tripped, { window: 'minute', count: 11, limit: 10 });
	clock.now += 2 * HOUR;
	tooMany(() => brake.countReads(0));
	tooMany(() => brake.ensureOpen());
});

test('minuten börjar om, men dygnet summeras', () => {
	const { brake, clock } = setup();
	for (let i = 0; i < 2; i++) {
		brake.countReads(10);
		clock.now += MINUTE;
	}
	brake.countReads(5);
	assert.equal(brake.tripped, null);
	tooMany(() => brake.countReads(1));
	assert.deepEqual(brake.tripped, { window: 'day', count: 26, limit: 25 });
});

test('anrop äldre än ett dygn räknas inte längre', () => {
	const { brake, clock } = setup();
	brake.countReads(10);
	clock.now += MINUTE;
	brake.countReads(10);
	clock.now += 24 * HOUR;
	brake.countReads(10);
	clock.now += MINUTE;
	brake.countReads(10);
	assert.equal(brake.tripped, null);
});

test('reset öppnar spärren, och prenumeranter får båda besluten', () => {
	const { brake } = setup();
	const seen: (Trip | null)[] = [];
	const stop = brake.subscribe((trip) => seen.push(trip));
	tooMany(() => brake.countReads(11));
	brake.reset();
	stop();
	tooMany(() => brake.countReads(11));
	assert.deepEqual(seen, [{ window: 'minute', count: 11, limit: 10 }, null]);
});

test('gränserna kräver perMinute i 1 till perDay, och antalet är ett heltal från 0', () => {
	assert.throws(() => new CallBrake({ perMinute: 0, perDay: 1 }), RangeError);
	assert.throws(() => new CallBrake({ perMinute: 10, perDay: 5 }), RangeError);
	assert.throws(() => setup().brake.countReads(-1), RangeError);
	assert.throws(() => setup().brake.countReads(1.5), RangeError);
});
