// @kodhast/db/tools – verktygskärnan för appars egna skript (t.ex. flyttens kontroll). Kommandoraden: bin/kodhast-db.mjs.
export { openFirestore } from './lib/admin.mjs';
export { exportData, importData, MAX_BATCH, parseExport, prepareImport, readUsers, summarize, updateDocuments } from './lib/backup.mjs';
export { byPath, compareDocuments, isIdentical } from './lib/compare.mjs';
export { CONFIG_FILE, loadConfig, parseConfig, versionOf } from './lib/config.mjs';
export { parseServiceAccount, serviceAccountFor } from './lib/credentials.mjs';
export { getDocument, parseWhere, queryCollection, resolveUser, userStats } from './lib/query.mjs';
export { fromJson, toJson } from './lib/serialize.mjs';
export { collectionOf, hasValidIds, isUserDoc, userExists, userIds, userOf, walkUser } from './lib/walk.mjs';
