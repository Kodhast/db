// @kodhast/db/web – Firestore från TypeScript med samma regler som db-firestore i Kotlin.
export { BULK_LIMITS, CallBrake, DEFAULT_LIMITS, type Limits, type Trip } from './brake.ts';
export { MAX_BATCH, UserCollection, userCollection, type Codec, type CollectionOptions, type Identified } from './collection.ts';
export { DEFAULT_DATABASE, openDatabase, type DatabaseOptions } from './database.ts';
export { DbError, dbError, type DbErrorCode } from './errors.ts';
export * from './fields.ts';
export { LIST_LIMIT, ListLimit, type LimitReached } from './limit.ts';
export { DbPaths } from './paths.ts';
export { SCHEMA_FIELD, SchemaPolicy } from './schema.ts';
