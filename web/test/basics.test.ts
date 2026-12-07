// Sökvägar, dataformat, felmappning och toleranta fält. Ingen emulator.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { DbError, dbError } from '../src/errors.ts';
import { bool, int, list, millis, num, numOrNull, oneOf, str, strOrNull } from '../src/fields.ts';
import { DbPaths } from '../src/paths.ts';
import { SchemaPolicy } from '../src/schema.ts';

test('sökvägarna byggs under roten, som DbPaths i Kotlin', () => {
	const paths = new DbPaths();
	assert.equal(paths.user('u1'), 'users/u1');
	assert.equal(paths.collection('u1', 'funds'), 'users/u1/funds');
	assert.equal(paths.document('u1', 'funds', 'f1'), 'users/u1/funds/f1');
	assert.equal(paths.subcollection('u1', 'assignments', 'a1', 'codes'), 'users/u1/assignments/a1/codes');
	assert.equal(new DbPaths('households').collection('h1', 'trips'), 'households/h1/trips');
	assert.throws(() => new DbPaths('a/b'), RangeError);
	assert.throws(() => new DbPaths(''), RangeError);
});

test('dataformatet: saknad version är den första, nyare data gör appen skrivskyddad', () => {
	const policy = new SchemaPolicy(3, 2);
	assert.equal(policy.versionOf(3), 3);
	assert.equal(policy.versionOf(undefined), 2);
	assert.equal(policy.versionOf(0), 2);
	assert.equal(policy.versionOf('3'), 2);
	policy.ensureWritable(3);
	policy.ensureWritable(null);
	assert.throws(() => policy.ensureWritable(4), (e) => e instanceof DbError && e.code === 'update-required');
	assert.throws(() => new SchemaPolicy(1, 2), RangeError);
});

test('Firestores felkoder mappas en gång', () => {
	const code = (c: string) => dbError({ code: c }).code;
	assert.equal(code('unavailable'), 'offline');
	assert.equal(code('deadline-exceeded'), 'offline');
	assert.equal(code('permission-denied'), 'permission-denied');
	assert.equal(code('unauthenticated'), 'permission-denied');
	assert.equal(code('resource-exhausted'), 'quota-exceeded');
	assert.equal(code('internal'), 'unknown');
	assert.equal(dbError(new Error('x')).code, 'unknown');
	const own = new DbError('too-many-calls');
	assert.equal(dbError(own), own);
});

test('fälten läses tolerant', () => {
	assert.equal(str(1), '');
	assert.equal(str('a'), 'a');
	assert.equal(strOrNull(undefined), null);
	assert.equal(int(2.6), 3);
	assert.equal(int(Number.NaN, 7), 7);
	assert.equal(num(-250.75), -250.75);
	assert.equal(numOrNull('1'), null);
	assert.equal(bool('true'), false);
	assert.deepEqual(list({}), []);
	assert.equal(oneOf('sell', ['buy', 'sell'] as const, 'buy'), 'sell');
	assert.equal(oneOf('okänd', ['buy', 'sell'] as const, 'buy'), 'buy');
	assert.equal(millis({ toMillis: () => 42 }), 42);
	assert.equal(millis('x', 5), 5);
});
