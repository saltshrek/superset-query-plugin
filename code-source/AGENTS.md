# code-source/

Standalone, read-only HTTP service for finding and reading code in a
repository (browse, fetch, later search). Git is the first backend. It will be
extracted into its own repository and used by clients other than Superset,
mainly agents doing semantic search.

## Rules

- No Superset-specific code, names or dependencies.
- Language-specific code (SQL first) lives only in analyzers behind the
  analyzer interface. The API's generic fields are language-neutral;
  language-specific detail sits in an object keyed by the language (see
  `../docs/features/007-file-outlines.md`).
- The API is about code, not version control: no commits, branches, history
  or diffs. Git details stay behind the repository-access interface.
- Implement exactly the endpoints in `../docs/api.md`; update that file in the
  same commit as any API change.
- Treat repository paths from requests as untrusted: accept only canonical
  paths and reject anything else, never normalise (see Paths in
  `../docs/features/003-browse-tree.md`).
- Keep the repository-access code behind one module/interface, so search
  (and later semantic search) can be added without touching the HTTP layer.

## Commands

Kotlin/JVM, Ktor, Gradle (Kotlin DSL), JGit for git access. Function
sources' Java is read in-process with JavaParser (018); Oracle sources'
SQL and PL/SQL by a hand-written scanner of headers,
`OracleFunctionReader` (020). SQL is
analysed by a Python script using sqlglot (`analyzers/sql/`), run as a
subprocess once per refresh; see `../docs/features/007-file-outlines.md`.
Building needs a `python3` (3.9 or later, for sqlglot) with `venv` on the PATH: Gradle
creates the analyzers' venv from `analyzers/requirements.txt`.

- Run: `REPO_URL=<git url> ./gradlew run`. Configuration is from
  environment variables: `REPO_URL` (required), `REPO_REF`,
  `REFRESH_INTERVAL_SECONDS` (default 300), `DATA_DIR`, `PORT` (default
  8080); see `../docs/features/003-browse-tree.md`. `SQL_DIALECT` is the
  sqlglot dialect SQL is parsed in (e.g. `trino`, `oracle`; default
  sqlglot's generic one). Credentials for the
  remote are files named by `REPO_SSH_KEY_FILE` and
  `REPO_SSH_KNOWN_HOSTS_FILE` (SSH), or `REPO_USERNAME` and
  `REPO_PASSWORD_FILE` (HTTP(S)); see
  `../docs/features/005-authenticated-remotes.md`.
  `FUNCTION_SOURCES_FILE` names a JSON file listing the repositories to
  read SQL functions from, for `GET /api/v1/functions`; see
  `../docs/features/018-function-catalogue.md`. Each source has an
  `engine` (`trino`, the default, or `oracle`) and may have a `path` to
  read only under; see `../docs/features/020-oracle-functions.md`. Its
top-level `hide` lists catalogue paths (`engine/package/name`) to leave
out of the catalogue; see `../docs/features/021-hide-functions.md`. In the dev environment
  it runs as the `code-source` service with auto-reload, serving the
  sample repository.
- Tests: `./gradlew test`. Cases about SQL dialects or the analyzer's
  heuristics go in `SqlAnalyzerTest`, which calls the real analyzer
  directly through `SqlAnalyzer.installed(dialect)`. Whole example files
  per dialect go in `src/test/resources/sql-examples/<dialect>/`, with
  a test in `SqlExamplesTest`. Changes to search's matching or ranking
  are checked against `RelevanceTest`, searches over a copy of the dev
  sample repository (`src/test/resources/relevance/`); see
  `../docs/features/014-search-descriptions-and-ctes.md`. How Trino's
  annotations become functions is tested in `FunctionReaderTest`, which
  calls `TrinoFunctionReader` directly, with whole example files in
  `src/test/resources/function-sources/`. Oracle's, likewise, in
  `OracleFunctionReaderTest`, calling `OracleFunctionReader`, with
  whole files in `src/test/resources/function-sources/oracle/`
  (written from Oracle's documented syntax: the real repository's files
  can't be copied). Oracle sources through the API, including which of
  a replaced definition is listed, are in `OracleFunctionsTest`. Hiding, configured from a real function
sources file, is in `HiddenFunctionsTest`. The catalogue, its sources and
  refresh are tested through the API in `FunctionsTest`.
- Production image: `docker build code-source` (`Dockerfile`, base
  images are build arguments). `./image-test.sh` builds it and checks
  it; `deploy/kubernetes.yaml` is an example deployment. See
  `../docs/features/011-production-image.md`.
