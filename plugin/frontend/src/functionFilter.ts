// The Functions tab's filter (019) and tree (022): which functions match
// what's typed, in what order, where they matched, and the groups they're
// shown in.
import type { Match, SqlFunction } from './api';
import { Word, words } from './words';

/** A function the filter kept, with where it matched, in code points:
 * in its name, each of its aliases, its description, its schema and its
 * package. */
export type FunctionMatch = {
  fn: SqlFunction;
  name: Match[];
  aliases: Match[][];
  description: Match[];
  schema: Match[];
  package: Match[];
};

/** `matches` in order, with overlapping ones joined, as highlighting
 * takes them. */
function joined(matches: Match[]): Match[] {
  const sorted = [...matches].sort((a, b) => a.start - b.start);
  const result: Match[] = [];
  sorted.forEach(m => {
    const last = result[result.length - 1];
    if (last && m.start <= last.end) last.end = Math.max(last.end, m.end);
    else result.push({ ...m });
  });
  return result;
}

/** Where `typed` matches among `fieldWords`: whole words, or as a prefix
 * when it's the last word typed. */
const matchesIn = (fieldWords: Word[], typed: Word, last: boolean): Match[] =>
  fieldWords
    .filter(w => (last ? w.text.startsWith(typed.text) : w.text === typed.text))
    .map(w => ({ start: w.start, end: w.start + Array.from(typed.text).length }));

/**
 * The functions matching `text`, in order. Each word typed must match a
 * word of a function's name, aliases, description, schema or package,
 * ignoring case; the last as a prefix. Functions that matched anywhere
 * but their description (in the name they're called by) come first, then
 * those that matched only in their description, each in `functions`'
 * order. With no words typed, every function, unmarked.
 */
export function filterFunctions(
  functions: SqlFunction[],
  text: string,
): FunctionMatch[] {
  const typed = words(text);
  if (typed.length === 0) {
    return functions.map(fn => ({
      fn,
      name: [],
      aliases: fn.aliases.map(() => []),
      description: [],
      schema: [],
      package: [],
    }));
  }
  const byName: FunctionMatch[] = [];
  const byDescription: FunctionMatch[] = [];
  functions.forEach(fn => {
    const fields = [
      fn.name,
      ...fn.aliases,
      fn.description ?? '',
      fn.schema ?? '',
      fn.package ?? '',
    ].map(words);
    const found: Match[][] = fields.map(() => []);
    const everyWord = typed.every((word, i) => {
      const last = i === typed.length - 1;
      let matched = false;
      fields.forEach((fieldWords, f) => {
        const matches = matchesIn(fieldWords, word, last);
        if (matches.length > 0) matched = true;
        found[f].push(...matches);
      });
      return matched;
    });
    if (!everyWord) return;
    const after = fn.aliases.length;
    const match: FunctionMatch = {
      fn,
      name: joined(found[0]),
      aliases: fn.aliases.map((_, a) => joined(found[1 + a])),
      description: joined(found[after + 1]),
      schema: joined(found[after + 2]),
      package: joined(found[after + 3]),
    };
    const inName =
      match.name.length > 0 ||
      match.aliases.some(m => m.length > 0) ||
      match.schema.length > 0 ||
      match.package.length > 0;
    (inName ? byName : byDescription).push(match);
  });
  return [...byName, ...byDescription];
}

/** A package's functions, as the tree groups them (022). */
export type PackageGroup = {
  key: string;
  schema: string | null;
  name: string;
  functions: FunctionMatch[];
};

/** An engine's functions: its packages, then its functions in none. */
export type EngineGroup = {
  key: string;
  engine: string;
  packages: PackageGroup[];
  functions: FunctionMatch[];
};

const engineKey = (fn: SqlFunction) => `engine\u0000${fn.engine}`;
const packageKey = (fn: SqlFunction) =>
  `package\u0000${fn.engine}\u0000${fn.schema ?? ''}\u0000${fn.package}`;

/**
 * `matches` (from `filterFunctions` over `functions`) grouped as the tree
 * shows them (022): by engine, then package, each in `functions`' order
 * (the catalogue's), with packages before an engine's functions in none.
 * Within a group, functions keep `matches`' order. Groups with nothing in
 * them are left out.
 */
export function groupFunctions(
  functions: SqlFunction[],
  matches: FunctionMatch[],
): EngineGroup[] {
  const engines = new Map<string, EngineGroup>();
  const packages = new Map<string, PackageGroup>();
  // Every group, in the catalogue's order, whether or not anything
  // matched in it.
  functions.forEach(fn => {
    let engine = engines.get(engineKey(fn));
    if (!engine) {
      engine = { key: engineKey(fn), engine: fn.engine, packages: [], functions: [] };
      engines.set(engine.key, engine);
    }
    if (fn.package !== null && !packages.has(packageKey(fn))) {
      const group = {
        key: packageKey(fn),
        schema: fn.schema,
        name: fn.package,
        functions: [],
      };
      packages.set(group.key, group);
      engine.packages.push(group);
    }
  });
  matches.forEach(match => {
    const { fn } = match;
    const group =
      fn.package !== null ? packages.get(packageKey(fn)) : engines.get(engineKey(fn));
    group?.functions.push(match);
  });
  return Array.from(engines.values())
    .map(engine => ({
      ...engine,
      packages: engine.packages.filter(p => p.functions.length > 0),
    }))
    .filter(engine => engine.packages.length > 0 || engine.functions.length > 0);
}
