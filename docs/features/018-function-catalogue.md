# 018: Function catalogue

**Status:** done

## Purpose

The teams who run the databases Superset queries write their own SQL
functions (UDFs). Analysts only find out about them by coming across an
example that happens to call one (013). This gives code-source a
canonical, flat list of those functions: their names, what they do, and
how to call them. It's built by reading the repositories the functions
are defined in, with no connection to a database, so any client can
offer it: the panel (019), and later notebooks and agents.

The first source is a repository of Trino plugin functions written in
Java and described with Trino's annotations. Nothing about Java, Trino's
SPI or the source repositories reaches the API. It describes SQL
functions, and links back to where each is defined so a client can offer
"view source".

## Behaviour

### Function sources

- An operator lists the repositories to read functions from in a JSON
  file named by `FUNCTION_SOURCES_FILE`. Without it, there are no
  function sources and the catalogue is empty. `REPO_URL` (the served
  tree) is still required.
- Each source has:
  - `url` (required): the git remote, as `REPO_URL` takes it.
  - `ref` (optional): as `REPO_REF`.
  - `credentials` (optional): overrides the file's default (below).
    `null` means the source needs none, even when there's a default.
  - `link` (optional): a template for a link to a line of a file in the
    source. `{commit}` is replaced by the full id of the commit that was
    read, `{path}` by the file's path and `{line}` by the line, e.g.
    `https://git.example.com/data/trino-udfs/blob/{commit}/{path}#L{line}`.
- `credentials` at the top of the file is the default for every source
  that doesn't give its own. A set of credentials has 005's fields,
  `sshKeyFile`, `sshKnownHostsFile`, `username` and `passwordFile`, with
  005's rules. A source's own `credentials` replaces the default whole:
  fields aren't merged, so an SSH default can't leave a key behind on an
  HTTPS source's override.

  ```json
  {
    "credentials": {
      "sshKeyFile": "/secrets/git/ssh-privatekey",
      "sshKnownHostsFile": "/secrets/git/known_hosts"
    },
    "sources": [
      {
        "url": "git@git.example.com:data/trino-udfs.git",
        "link": "https://git.example.com/data/trino-udfs/blob/{commit}/{path}#L{line}"
      },
      {
        "url": "https://git.other.example.com/geo/geo-udfs.git",
        "credentials": {
          "username": "udf-reader",
          "passwordFile": "/secrets/geo/token"
        }
      },
      { "url": "https://git.example.com/public/string-udfs.git", "credentials": null }
    ]
  }
  ```

- Configuration mistakes that can be seen at start-up stop the service
  with a message naming the file, the source (by position and `url`) and
  the field, as 005's do: malformed JSON, an unknown field, a missing
  `url`, any of 005's credential mistakes, and a `link` without
  `{path}`. 005's rules apply to the credentials each source ends up
  with, so an SSH default used by an HTTPS source is a mistake, named
  against that source. The file's contents are never echoed into a
  message, as it may sit beside secrets.
- Sources are fetched with the served tree: at start-up, on the refresh
  interval, and on `POST /refresh`.
- A source that fails to load keeps contributing what it last loaded,
  or nothing if it never has. The failure is logged and `POST /refresh`
  answers `refresh_failed` naming the source by position and `url`,
  though the tree and the other sources are still refreshed and served.

### Which functions are found

Functions are read from `.java` files by their Trino annotations, as
Trino itself reads them. Code is parsed, not compiled or run.

- **Scalar:** a method annotated `@ScalarFunction`, or each method
  annotated `@SqlType` in a class annotated `@ScalarFunction`.
- **Aggregate:** a class annotated `@AggregationFunction`. Its arguments
  come from each `@InputFunction` method, its result from the
  `@OutputFunction`.
- **Window:** a class annotated `@WindowFunctionSignature` (or several,
  in `@WindowFunctionSignatures`).

For each:

- **Name:** the annotation's name. Without one, as Trino derives it: the
  method's (or class's) name in snake_case. Lower case. Each `alias` is
  also listed.
- **Description:** from `@Description` on the method, or else on its
  class.
- **Arguments:** in order, each with its name as written in the source
  and its SQL type from `@SqlType`, and whether it may be null
  (`@SqlNullable`). Parameters without `@SqlType` (a session, an
  aggregation's state, injected dependencies) aren't arguments.
- **Result:** its SQL type and whether it may be null.
- **Types** are as written in the annotations (`varchar(x)`, `T`,
  `array(bigint)`). Type parameters aren't resolved.
- **Deterministic:** from `@ScalarFunction`'s `deterministic`; true for
  other kinds unless they say otherwise.
- Functions marked `hidden` aren't listed.
- An annotation value written as a constant is resolved when the
  constant is a string defined in the same file, or one of Trino's
  `StandardTypes` (`StandardTypes.VARCHAR`, or `VARCHAR` imported
  statically), whose values are fixed by the SPI. Strings joined with
  `+` are resolved when each piece is. Anything else that
  can't be worked out leaves that function or signature out. A log line
  names the file and line. Nothing found in a file never stops the rest
  of a source, the refresh or a request.

Functions with the same name and kind are one function with several
signatures (overloads), even across files or sources. A name with
functions of more than one kind is listed once for each kind.

### Using the catalogue

`GET /api/v1/functions` returns every function. See API below.

## Acceptance criteria

- [x] With no `FUNCTION_SOURCES_FILE`, the catalogue is empty and
      everything else works as before
- [x] Scalar functions annotated on methods and on classes are listed
      with their names, aliases, descriptions, arguments, results,
      nullability and determinism
- [x] Aggregate and window functions are listed likewise
- [x] Overloads, in one file or several, are one function with several
      signatures
- [x] Functions from several sources are listed together
- [x] Hidden functions aren't listed
- [x] Each signature links to its definition's line, at the commit that
      was read, when its source has a `link` template, and has no link
      otherwise
- [x] Sources without credentials of their own use the default; a
      source's own credentials, or `null`, replace it
- [x] A function whose name or types can't be worked out is left out
      and logged; the rest of the file and source are still listed
- [x] Sources refresh with the tree; a change to a source's functions
      shows after `POST /refresh`
- [x] A source that fails to load keeps serving what it last loaded,
      and `POST /refresh` names it in `refresh_failed`
- [x] Each start-up configuration mistake listed stops the service with
      a message naming the source and field, without echoing secrets
- [x] Nothing in the response mentions Java, Trino's annotations or the
      source's paths, except inside `link`

## Out of scope

- Functions defined any other way: programmatically (`SqlScalarFunction`
  subclasses, functions assembled in code), table functions, SQL
  routines (`CREATE FUNCTION`), Python UDFs. The catalogue's shape
  doesn't depend on Java, so these can be added later as further readers.
- Checking that an annotated class is actually registered by a plugin
  (`Plugin.getFunctions()`). Annotated is taken to mean deployed.
- Catalog- or schema-qualified (connector-provided) functions. All
  functions are taken to be global, called unqualified. A qualifier can
  be added later as an optional field.
- Resolving type parameters or `@LiteralParameters` into readable
  constraints.
- Search over functions, filtering, or paging. The list is expected to
  be hundreds of entries at most. Clients filter it themselves.
- Usage examples taken from the sources' tests (`assertFunction(...)`).
  A promising follow-up.
- Built-in Trino functions. Pointing a source at Trino's own repository
  would find many of them, but that's untested and not a goal here.
- Browsing or reading the sources' files through the API. They aren't
  part of the served tree.
- Anything in the panel (019).

## Components and API changes

### API (add to `docs/api.md`)

**New: `GET /api/v1/functions`**

Purpose: the SQL functions defined in the configured function sources:
what each does and how to call it.

Query params: none.

Response 200:
```json
{
  "functions": [
    {
      "name": "levenshtein_ratio",
      "kind": "scalar",
      "aliases": ["lev_ratio"],
      "description": "Similarity of two strings, from 0 (nothing alike) to 1 (equal).",
      "signatures": [
        {
          "arguments": [
            { "name": "left", "type": "varchar(x)", "nullable": false },
            { "name": "right", "type": "varchar(y)", "nullable": false }
          ],
          "returns": { "type": "double", "nullable": true },
          "deterministic": true,
          "description": "Similarity of two strings, from 0 (nothing alike) to 1 (equal).",
          "link": "https://git.example.com/data/trino-udfs/blob/main/src/main/java/com/example/udf/StringFunctions.java#L42"
        }
      ]
    }
  ]
}
```

- `name` is lower case. `kind` is `scalar`, `aggregate` or `window`.
  Ordered by `name` in code-point order, then by `kind` in that order.
- `aliases` are other names the function can be called by, lower case,
  sorted. Empty when there are none.
- `description` on a function is its first signature's description that
  isn't null, or null when none has one. Each signature also has its
  own, which may differ.
- `signatures` are ordered by the source's position in the
  configuration, then by the file's path, then by line.
- `arguments[].name` is a name to show a user, not one the caller uses;
  null when the definition gives none (a window function's). `type` is the SQL type as declared, and may name type parameters
  (`T`, `varchar(x)`).
- `link` is the source's `link` template filled with the commit read,
  and the definition's path and line. Null when the source has no
  template.
- Clients can match a function to an outline's `functions` (upper case)
  by name or alias, ignoring case.

Errors: 503 `not_ready` until the served tree has loaded and every
function source has been tried once. So a readiness probe on this
endpoint holds traffic until the catalogue is complete, while a source
that can't be loaded doesn't keep the service unready forever.

### code-source

- `Config` gains the function sources, read from
  `FUNCTION_SOURCES_FILE`. Credential checks are shared with 005's.
- Each source is cloned and fetched like the served tree, behind the
  repository-access interface, into its own directory under `DATA_DIR`.
- A function reader for Trino-annotated Java, in-process, using
  JavaParser (`com.github.javaparser:javaparser-core`, no symbol
  solver). It's behind an interface that takes a source's files and
  gives functions, so other readers can be added.
- The catalogue is rebuilt for each source on refresh and swapped in
  whole, as the tree's snapshot is.
- `CodeSource` gains `functions()`. New route for the endpoint.
- `code-source/AGENTS.md`: the new variable, the reader, its test.

## Testing

As the rest of code-source: no fakes for git.

- **Through the API:** fixture repositories of Java sources (written,
  not compiled) built on disk and configured as function sources by
  `file://` URL. Tests call `GET /api/v1/functions` and `POST /refresh`.
  They cover the acceptance criteria about sources, refresh, failure,
  links and merging across files and sources.
- **The reader:** how annotations become functions is isolated logic
  with many cases. A `FunctionReaderTest` calls the reader directly on
  source text and checks the functions it gives, one case per rule under
  "Which functions are found". As `SqlExamplesTest` does for SQL, whole
  realistic files live in `src/test/resources/function-sources/`, with
  examples of each kind modelled on Trino's own functions.
- **Configuration:** narrow tests on parsing, as 005's: file contents in,
  sources or an error naming the source and field out.

## Open questions

None.

## Decisions

- **Links name the commit that was read.** A link to a branch drifts
  as the branch moves on, and may point at the wrong line, or at
  nothing. `{commit}` brings a version-control concept into
  configuration, but the API only ever sees the finished link.
  Alternative: a branch in the template, which the operator can still
  write.
- **`not_ready` waits for every function source to be tried.** A client
  never mistakes "not loaded yet" for "there are none", and in k8s a
  readiness probe on `/api/v1/functions` holds traffic until then.
  Alternative: answering as soon as the tree has loaded.
- **Default credentials, replaced whole per source.** Most sources share
  one credential. A field-by-field merge was rejected because it could
  mix an SSH default into an HTTPS source. Falling back to the served
  tree's `REPO_*` credentials was rejected too: they'd often be the same
  in practice, but tying them together implicitly would surprise when
  they differ.

- **Function sources sit beside the served tree, not in it.** Clients
  never see their files, so several repositories need no change to the
  one-tree decision. Mounting them as top-level folders of the tree was
  rejected because it would put Java source in the examples browser and
  in search.
- **Configured by a JSON file, not environment variables.** A list of
  sources, each with its own credentials and link, doesn't fit flat
  variables. Numbered variables (`FUNCTION_SOURCE_1_URL`, ...) were
  rejected as awkward to write and to validate. JSON over YAML because
  kotlinx-serialization is already a dependency. Secrets are still
  files, named in it (2026-10-11 decision), so the file itself can be a
  ConfigMap.
- **Read Java in-process with JavaParser.** Annotations need only a
  syntax tree, which JavaParser gives on the JVM. The Python subprocess
  (2026-10-13) was the price of one library, sqlglot, not a pattern for
  analyzers. Alternatives:
  - Python (javalang or tree-sitter) as a subprocess. No library here
    needs it.
  - Compiling the sources and reflecting on them. Needs their build and
    dependencies, and runs their code.
  - Querying Trino (`SHOW FUNCTIONS`). Needs a database connection,
    which code-source's clients may not have; the code is the source of
    truth (agreed with the maintainer).
- **A catalogue endpoint, not a new outline field.** The panel and
  agents want a flat list of functions, not per-file outlines of Java.
  Definitions in outlines (e.g. SQL's `CREATE FUNCTION`) may still be
  worth adding later, alongside this.
- **Trino's `StandardTypes` constants are resolved; types aren't
  lower-cased.** Found when starting the reader, after the spec was
  agreed: UDFs usually write `@SqlType(StandardTypes.VARCHAR)`, so with
  same-file constants alone most functions would be left out. Those
  constants are part of the same SPI as the annotations, so their values
  are known. Lower-casing types would turn type variables (`T`, `E`)
  into `t` and `e`, where Trino's own documentation writes `array(E)`.
- **Overloads merge by name and kind.** That's how analysts think of a
  function ("`levenshtein_ratio`"), and how Trino lists them. Where an
  overload is defined is kept per signature, in `link`.

## Implementation notes

- **Commits:** `GitMirror` (clone, fetch and credentials, moved out of
  `GitCodeSource` so sources share them); configuration in `Config.kt`;
  `TrinoFunctionReader` in `FunctionReader.kt`; `FunctionCatalogue` and
  the route in `Application.kt`; `Refreshable` and `RefreshAll` in
  `CodeSource.kt`, used by `/refresh` and `RefreshScheduler` for the
  tree and the catalogue together.
- **Credential messages** now name settings through `CredentialNames`:
  `REPO_*` for the tree, as before, and fields such as
  `sources[1].credentials.sshKeyFile` or `credentials.sshKeyFile (the
  default)` for a source. 005's rules are one function, shared.
- **Reader rules not written above:**
  - An aggregate's result, and a window function's arguments and
    result, are always nullable: an aggregate gives null when it has
    nothing to aggregate, and Trino passes nulls to window functions
    and lets them return null. Neither has an annotation saying
    otherwise.
  - A window function's arguments have no names (`name` is null): its
    annotation gives only their types.
  - Signatures link to the line their declaration starts on, its
    annotations included, so the description shows at the link.
  - A whole file that can't be parsed (Java 21 syntax) is left out and
    logged. Files over 1 MiB or not UTF-8 are too.
  - Annotations are matched by simple name, so the older
    `com.facebook.presto` and `io.prestosql` packages are read too.
  - The `StandardTypes` values are copied into the reader. A constant
    added to Trino later is unresolved until it's added there.
- **Links** percent-encode each segment of the path (`my udfs` →
  `my%20udfs`).
- **Clones** live under `DATA_DIR/functions/<position>.git`, and are
  made afresh at start-up, as the tree's are.
- **Checked:** `./gradlew test` (218 tests); and by hand, `./gradlew
  run` with a local examples repository and a function source holding
  the three example files, giving all six functions with commit links.
- **Follow-ups:**
  - Done: the dev stack serves `dev/sample-functions/` as a function
    source (service `sample-functions`), and `dev/smoke-test.sh` checks
    the catalogue. Its links point at a placeholder host.
  - Argument names are the Java parameters' names, so they're only as
    readable as UDF authors make them.
  - `deploy/kubernetes.yaml` could use `/api/v1/functions` as its
    readiness probe.
  - Functions' usage taken from the sources' tests, as Out of scope
    says.
