# 020: Oracle functions in the catalogue

**Status:** done

## Purpose

018's catalogue lists the Trino functions the database teams have
written. Analysts also query Oracle, where teams have written functions
too: Java published through call specifications, PL/SQL, standalone or
in packages. Those are deployed by Liquibase from a git repository. This
reads them from it, into the same catalogue, so the panel (and later
other clients) can offer them beside Trino's. Each function now says
which engine it runs on, and the package it's in, so a client can group
them (022) and call them by their full name.

## Behaviour

### Function sources

Amends 018's source configuration.

- Each source gains:
  - `engine` (optional): `trino` or `oracle`. Says how the source's
    files are read, and which engine its functions run on. Defaults to
    `trino`, so 018's configuration means what it did.
  - `path` (optional): a folder in the source. Only files under it are
    read. Defaults to the whole source.

  ```json
  {
    "sources": [
      { "url": "git@git.example.com:data/trino-udfs.git" },
      {
        "url": "git@git.example.com:dba/oracle-db.git",
        "engine": "oracle",
        "path": "db/changelog",
        "link": "https://git.example.com/dba/oracle-db/blob/{commit}/{path}#L{line}"
      }
    ]
  }
  ```

- Start-up mistakes, as 018's: an unknown `engine`; a `path` that's
  absolute or has a `..` segment.
- A `path` that doesn't exist at the commit read is a failure to load
  the source, as in 018: it's logged, named in `refresh_failed`, and the
  source keeps what it last loaded.
- `path` applies to Trino sources too.

### Which files are read

For an Oracle source, every file under `path`, whatever its name or
extension: definitions are found by their SQL, not their file. Liquibase
changelogs, `.sql` files and PL/SQL files (`.pks`, `.pkb`, `.fnc`, ...)
are all read the same way. Files over 1 MiB, or that aren't UTF-8, are
skipped and logged, as in 018.

Comments (`--`, `/* */`) and strings are skipped when looking for
definitions. Liquibase's directives (`--changeset`, `--rollback ...`)
are comments, so a `DROP FUNCTION` in a rollback is never read.

### Which functions are found

- **Standalone functions:** `CREATE [OR REPLACE] [EDITIONABLE |
  NONEDITIONABLE] FUNCTION [schema.]name [(arguments)] RETURN type`,
  however its body is given: PL/SQL, `LANGUAGE JAVA NAME '...'`, or
  `EXTERNAL`.
- **Functions in packages:** each `FUNCTION` declared in a package
  specification, `CREATE [OR REPLACE] [EDITIONABLE | NONEDITIONABLE]
  PACKAGE [schema.]package {IS | AS} ... END`. Package bodies (`CREATE
  PACKAGE BODY`) aren't read: a function only in a body is private to
  the package and can't be called from SQL.
- Procedures aren't functions, and aren't listed.
- A function with an `OUT` or `IN OUT` argument isn't listed: SQL can't
  call it.

For each:

- **Name:** as written, lower case. Quotes around a name are removed.
- **Schema:** the schema the definition names (`analytics` in `CREATE
  FUNCTION analytics.fn`), lower case; null when it names none. Analysts
  call Oracle functions by their full name, so it's kept. A schema
  written as a Liquibase property (`${schema}.fn`) can't be known, so
  it's null, and logged once per source.
- **Package:** the package's name, lower case, and its schema as above;
  null for a standalone function.
- **Arguments:** in order, each with its name and its type as written
  (`VARCHAR2`, `NUMBER`, `orders.status%TYPE`), without `IN` or
  `NOCOPY`. An argument with a default (`DEFAULT` or `:=`) is optional
  (see API).
- **Result:** the type after `RETURN`, as written. Every argument and
  result may be null: Oracle has no way to declare otherwise.
- **Deterministic:** whether the declaration says `DETERMINISTIC`.
- **Kind:** `aggregate` when it's declared `AGGREGATE USING`; otherwise
  `scalar`.
- **Description:** null. Oracle's functions have no descriptions to
  read; a convention for them can be added later.
- **Link:** to the line `CREATE` (or a package's `FUNCTION`) is on, as
  018's.
- A definition that can't be read (an argument list that doesn't close,
  say) is left out and logged with its file and line, as in 018. The
  rest of the file is still read.

### Definitions that replace each other

Liquibase may deploy the same function or package more than once, each
`CREATE OR REPLACE` replacing the last. Oracle replaces a standalone
function by its schema and name, and a package's specification whole.
The catalogue does the same: of the definitions of one standalone
function (or one package), only the newest is listed. Newer means in a
file last changed by a later commit; within one file, later in it.

### Overloads and merging

Amends 018: functions are one function with several signatures when
their engine, schema, package, name and kind all match. Trino's
functions have no schema or package, so they merge as before.

## Acceptance criteria

- [x] 018's configuration, with no `engine` or `path`, lists the same
      functions as before, each with engine `trino`
- [x] An Oracle source lists standalone functions and functions in
      package specifications, from files of any name under `path`
- [x] Each has its name, schema, package, arguments (with defaults as
      optional), result, determinism and kind, and a null description
- [x] A schema written as a Liquibase property is null, and logged
- [x] Functions in comments, Liquibase rollbacks, package bodies, and
      procedures aren't listed; nor are functions with `OUT` arguments
- [x] Only the newest definition of a replaced function or package is
      listed
- [x] Overloads in a package are one function with several signatures
- [x] Files outside `path` aren't read; a `path` that's missing fails
      the source as 018's failures do
- [x] A definition that can't be read is left out and logged; the rest
      of the file is listed
- [x] An unknown `engine`, or an absolute or `..` `path`, stops the
      service at start-up naming the source and field
- [x] Nothing in the response mentions Liquibase, PL/SQL syntax or the
      source's paths, except inside `link`

## Out of scope

- Reading Liquibase itself: the master changelog, its order, contexts,
  labels or property substitution (`${schema}`). Files are read as SQL.
- `DROP FUNCTION` or `DROP PACKAGE` outside a rollback. Functions that
  are gone, or shouldn't be offered, are hidden by configuration (021).
- Pipelined (table) functions, object types' member functions,
  synonyms, and wrapped (obfuscated) PL/SQL.
- Descriptions for Oracle functions, and a convention for writing them.
- Checking that what's in git was actually deployed.
- Anything in the panel (022).

## Components and API changes

### API (`docs/api.md`)

**Changed: `GET /api/v1/functions`.** Fields added, none changed.

```json
{
  "name": "reverse_str",
  "engine": "oracle",
  "schema": "analytics",
  "package": "str_utils",
  "kind": "scalar",
  "aliases": [],
  "description": null,
  "signatures": [
    {
      "arguments": [
        { "name": "s", "type": "VARCHAR2", "nullable": true, "optional": false }
      ],
      "returns": { "type": "VARCHAR2", "nullable": true },
      "deterministic": true,
      "description": null,
      "link": "https://git.example.com/dba/oracle-db/blob/9f2c.../db/changelog/str_utils.sql#L12"
    }
  ]
}
```

- `engine`: `trino` or `oracle`, the engine the function runs on. More
  may be added; clients should show one they don't know by its name.
- `schema`, `package`: as written in the definition, lower case, or
  null. A function is called as `schema.package.name(...)`, leaving out
  whichever are null.
- `arguments[].optional`: whether a call may leave the argument out.
  Always false for Trino.
- Ordered by `engine`, then `schema`, then `package` (nulls first), then
  as 018: `name`, then `kind`. A catalogue of Trino functions alone is
  in the same order as before.
- Matching to an outline's `functions` is by name alone, ignoring case:
  outlines don't record the package or schema a call names.

### code-source

- `Config`: `engine` and `path` per source.
- An Oracle function reader behind 018's reader interface: a scanner
  that skips comments and strings, and reads `CREATE ... FUNCTION` and
  `CREATE ... PACKAGE` headers and package specifications' `FUNCTION`
  declarations. Bodies are skipped, not parsed.
- The reader is given each file's last commit time, for "Definitions
  that replace each other". `GitMirror` provides it.
- The catalogue's function gains `engine`, `schema` and `package`, and
  merges on them.
- `code-source/AGENTS.md`: the new fields, the reader, its test.

### dev

- `dev/sample-functions/` gains an Oracle source: a few Liquibase
  formatted SQL files, with a standalone Java call spec, a PL/SQL
  function, and a package with an overload. The dev stack's function
  sources file lists it.

## Testing

As 018's.

- **Through the API:** fixture repositories built on disk, configured
  as Oracle sources by `file://` URL. They cover `engine` and `path`,
  replaced definitions across commits, and the new fields and order.
  018's tests are unchanged, and must still pass.
- **The reader:** an `OracleFunctionReaderTest`, one case per rule under
  "Which functions are found", on source text. Whole realistic files
  (Liquibase changelogs with call specs, PL/SQL and packages) in
  `src/test/resources/function-sources/oracle/`. As we can't copy the
  real repository's files, these are written from Oracle's documented
  syntax, and Liquibase's formatted SQL.

## Open questions

None.

## Decisions

- **Pipelined (table) functions are left out for now.** Analysts call
  them as `TABLE(pkg.fn(...))`, and listing them needs a new `kind`
  (`table`), a change to the API's contract. Worth adding if the
  repository turns out to have ones analysts use. (Agreed with the
  maintainer.)
- **A schema written as a Liquibase property is left out and logged.**
  Liquibase's property values aren't in the files read. Alternative: a
  value per source to substitute, not needed until such schemas turn up.
  (Agreed with the maintainer.)
- **Every file under `path`, found by its SQL.** The repository holds
  PL/SQL under several extensions, not all known; reading every text
  file finds them all. The cost is that prose that quotes a `CREATE
  FUNCTION` (a README) would be listed too, and could be hidden (021).
  Alternative: a list of extensions per source. (Agreed with the
  maintainer.)
- **Liquibase is read as SQL, not as Liquibase.** Its directives are
  comments, so nothing Liquibase-specific is needed to find
  definitions. Following the master changelog would give the deployed
  order, but tie the reader to Liquibase's layout.
- **Newest by last commit, not by changelog order.** Duplicates aren't
  expected (agreed with the maintainer), and git can say which file
  changed last without reading Liquibase's include order. It's wrong
  when an older file was touched later (reformatted, say); 021 covers
  that.
- **Schemas kept.** Analysts call these functions by their full name
  (the maintainer).
- **Engine set per source, not detected.** A source is one team's
  repository for one engine; detecting it from the files would guess
  where configuration can say.
- **A scanner for headers, in Kotlin, not a parser.** Only headers and
  package specifications are needed, and a body never holds a `CREATE`
  outside a string. Alternatives: sqlglot, already used for SQL, which
  doesn't parse PL/SQL packages or call specs; ANTLR's PL/SQL grammar,
  robust but a large dependency for reading headers.
- **Find examples matches by name alone.** Outlines record a call's name
  without its package. Matching more than is right is the better start
  (the maintainer); outlines could record qualified names later.

- **Newest is decided by the catalogue, not the reader.** Found when
  building it: the reader marks each definition with what replaces it
  (the function's or package's schema and name, and the line its
  `CREATE` is on), and the catalogue keeps the newest of each. So
  readers still take a file's text and give definitions, and the Trino
  reader and its tests didn't change. Git's history is walked only for
  files holding a definition that's defined more than once, which isn't
  expected to happen, so usually not at all. Alternative, as above: the
  reader given each file's last commit time, which changes the reader
  interface for every engine.
- **Files last changed by the same commit are taken in path order**, the
  later path being newer. The spec didn't say; it needed an answer that
  doesn't change from one refresh to the next.

## Implementation notes

- **Commits:** `engine` and `path` in `Config.kt`; then
  `OracleFunctionReader.kt`, with the catalogue's new fields, merging,
  order, `path` and newest-wins in `FunctionCatalogue.kt`, and the API's
  in `Application.kt` and `docs/api.md`; then the dev stack.
- **The scanner** tokenizes first (words, quoted identifiers, strings
  including `q'[...]'` and `n'...'`, Liquibase `${...}` properties,
  symbols), dropping comments, then looks only for `CREATE`. After a
  standalone function's header it goes on from `IS` or `AS`, so its body
  is passed over a token at a time, looking for the next `CREATE`.
- **Reader rules not written above:**
  - A package specification ends at an `END` outside parentheses that
    doesn't close a `CASE` (a cursor's query, a default). One that never
    ends, or meets another `CREATE` first, is left out whole and logged.
  - A `;` inside an argument list means the list didn't close. Within a
    package, a declaration that can't be read is left out and the rest
    of the package is still read.
  - Pipelined functions and functions with `OUT` arguments are left out
    without a log line: they're read, just not listed.
  - Types are their tokens as written, with whatever separated them
    (space, a line break, a comment) as one space:
    `TIMESTAMP   WITH TIME ZONE` gives `TIMESTAMP WITH TIME ZONE`.
  - A schema quoted around a property (`"${schema}".fn`) is a property
    too.
  - "Logged once per source" is once per read of a source: each read
    has a reader of its own.
- **A missing `path`**, or one naming a file, fails the source with
  `its path '...' isn't a folder in it`, after its label.
- **Test change:** `FunctionsTest`'s "a function is described as the
  API says" asserts the whole response, so it gained `engine`, `schema`,
  `package` and `optional`. That's the API this spec amends; nothing
  else in 018's tests changed.
- **Checked:** `./gradlew test` (256 tests); and by hand, code-source
  built and run against `dev/function-sources.json`, pointed at a git
  repository made from `dev/sample-functions/`: four Oracle functions
  (`customer_segment` with two signatures) and the Trino ones as before.
  `dev/smoke-test.sh` now checks the Oracle ones, but wasn't run here,
  as the dev stack wasn't up.
- **Known gaps and follow-ups:**
  - A newer package specification with no function the catalogue lists
    (all pipelined, say) doesn't hide an older one's functions: what's
    replaced is tracked through the functions listed. 021's hide list
    covers it.
  - Java source inline in SQL (`CREATE AND RESOLVE JAVA SOURCE ...`) is
    scanned as SQL, so an apostrophe in a Java `//` comment opens a
    string that can run on to the end of the file, hiding the functions
    after it. Worth a spec change if the repository has any: skip such
    a statement to its `/` line.
  - Oracle 23ai's `CREATE FUNCTION IF NOT EXISTS` isn't read.
