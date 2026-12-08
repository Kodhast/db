// Listgränsen – samma fall som ListLimitTest i Kotlin. Ingen emulator.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { LIST_LIMIT, ListLimit, type LimitReached } from '../src/limit.ts';

test('standardgränsen är den rules godtar', () => {
	assert.equal(new ListLimit().max, 10_000);
	assert.equal(new ListLimit().max, LIST_LIMIT);
});

test('under gränsen ingen varning', () => {
	const limit = new ListLimit(3);
	limit.record('funds', 0);
	limit.record('funds', 2);
	assert.equal(limit.reached, null);
});

test('ett svar som når gränsen varnar med samling och antal', () => {
	const limit = new ListLimit(3);
	const seen: LimitReached[] = [];
	limit.subscribe((r) => seen.push(r));
	limit.record('funds', 3);
	assert.deepEqual(limit.reached, { collection: 'funds', count: 3, limit: 3 });
	assert.deepEqual(seen, [{ collection: 'funds', count: 3, limit: 3 }]);
});

test('varningen står kvar när ett senare svar är mindre', () => {
	const limit = new ListLimit(3);
	limit.record('funds', 3);
	limit.record('funds', 1);
	assert.deepEqual(limit.reached, { collection: 'funds', count: 3, limit: 3 });
});

test('gränsen måste ligga inom det rules godtar', () => {
	assert.throws(() => new ListLimit(0), RangeError);
	assert.throws(() => new ListLimit(LIST_LIMIT + 1), RangeError);
	assert.throws(() => new ListLimit().record('funds', -1), RangeError);
});
