// Sökvägarna i en apps databas – samma regel som DbPaths i Kotlin och root i db.config.json: allt ligger under ett
// dokument per användare, `<root>/{uid}`.

export class DbPaths {
	readonly root: string;

	constructor(root = 'users') {
		if (!root || root.includes('/')) throw new RangeError('roten ska vara ett samlingsnamn utan /');
		this.root = root;
	}

	/** Användardokumentet, `users/{uid}`. */
	user(uid: string): string {
		return `${this.root}/${uid}`;
	}

	/** En samling direkt under användaren, t.ex. `users/{uid}/funds`. */
	collection(uid: string, name: string): string {
		return `${this.user(uid)}/${name}`;
	}

	/** Ett dokument i en samling direkt under användaren. */
	document(uid: string, collection: string, id: string): string {
		return `${this.collection(uid, collection)}/${id}`;
	}

	/** En undersamling under ett dokument, t.ex. `users/{uid}/assignments/{aid}/codes`. */
	subcollection(uid: string, parent: string, parentId: string, name: string): string {
		return `${this.document(uid, parent, parentId)}/${name}`;
	}
}
