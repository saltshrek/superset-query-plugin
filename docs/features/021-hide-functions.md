# 021: Hiding functions

**Status:** done

## Purpose

Some functions in the catalogue's sources are out of date and shouldn't
be offered to analysts, but nobody owns the question of which, and the
sources can't be changed to say so. This lets whoever runs code-source
hide functions, whole packages or a whole engine's functions from the
catalogue in its configuration, quickly and without touching the
sources. Every client then sees the same, curated list.

Builds on 020 (engines, schemas and packages).

## Behaviour

### Where a function is

Each function in the catalogue has a path, as the panel's tree shows it
(022): its engine, then its package if it has one, then its name. A
package or a name is written as it's called, with its schema in front
when it has one:

| Function | Path |
| --- | --- |
| Trino's `levenshtein_ratio` | `trino/levenshtein_ratio` |
| `reverse_str` in package `analytics.str_utils` | `oracle/analytics.str_utils/reverse_str` |
| standalone `legacy_fn` in schema `analytics` | `oracle/analytics.legacy_fn` |
| standalone `old_fn`, no schema | `oracle/old_fn` |

### The hide list

- `FUNCTION_SOURCES_FILE` gains `hide` at its top level: a list of
  paths. A path hides everything at it or under it:
  - `oracle/analytics.str_utils` hides every function in that package.
  - `oracle/analytics.str_utils/reverse_str` hides that function, all
    its overloads.
  - `oracle` hides every Oracle function.

  ```json
  {
    "sources": [ ... ],
    "hide": [
      "oracle/analytics.legacy_utils",
      "oracle/analytics.str_utils/reverse_str_v1",
      "trino/old_haversine"
    ]
  }
  ```

- Paths match ignoring case, whole segments only: `oracle/analytics.str`
  doesn't hide `analytics.str_utils`.
- A hidden function isn't in `GET /api/v1/functions` at all. Aliases
  aren't paths: hiding a Trino function by its name hides it, and its
  aliases with it; an alias alone hides nothing.
- Hiding applies across sources: a package defined in two sources is
  hidden in both.
- After each refresh, a path that hid nothing is logged, so a typo, or a
  function that's since gone from its source, shows in the logs. It
  isn't an error.
- Start-up mistakes, as 018's, naming the entry by position: a `hide`
  that isn't a list of strings; an empty path or segment; more than
  three segments; an engine that isn't one code-source knows.
- The list is read at start-up. Changing it means restarting
  code-source, as any configuration change does.

## Acceptance criteria

- [x] With no `hide`, the catalogue is as before
- [x] A function's path hides it, with all its overloads and aliases
- [x] A package's path hides every function in it
- [x] An engine's path hides every function on that engine
- [x] Paths match ignoring case, and by whole segments
- [x] Hidden functions are hidden whichever source defines them
- [x] A path that hides nothing is logged after a refresh, and nothing
      else changes
- [x] Each start-up mistake listed stops the service, naming the entry

## Out of scope

- Wildcards or patterns in paths.
- Hiding one overload of a function, or one source's definition of it.
- Hiding by alias.
- Telling clients what's hidden, or letting them show it anyway.
- Re-reading the list without a restart, or changing it through the
  API.
- Hiding anything in the served tree (examples).

## Components and API changes

### API

None. `GET /api/v1/functions` lists fewer functions. `docs/api.md`
says that functions can be hidden by configuration.

### code-source

- `Config`: `hide`, parsed into paths and checked at start-up.
- The catalogue leaves hidden functions out when it's built, after the
  sources are merged, and logs paths that matched nothing.
- `code-source/AGENTS.md`: the new field.

### dev

- The dev stack's function sources file hides one sample function, so
  its absence can be seen.

## Testing

- **Through the API**, as 018's: fixture sources with functions in and
  out of packages, on both engines, and a `hide` list. Tests check what
  `GET /api/v1/functions` lists, and the log for paths that hid
  nothing.
- **Configuration:** narrow tests, as 018's, for the start-up mistakes.

## Open questions

None.

## Decisions

- **Paths through the catalogue, not through the sources' files.**
  They're what an analyst sees in the panel and what someone deciding
  what to hide talks about, and they survive files being moved or
  renamed. Alternative: file paths or globs per source, which would be
  coupled to the sources' layout. (Agreed with the maintainer.)
- **Hidden in code-source, not in the panel.** Every client gets the
  same list, and a function that's hidden doesn't show up in the panel's
  tooltips either. Alternative: a list in the panel's configuration,
  which other clients wouldn't see. (Agreed with the maintainer.)
- **In the function sources file.** It's the catalogue's configuration
  already, and an operator changes it the same way.
- **A path that hides nothing is logged, not an error.** A function
  that's gone from its source shouldn't stop code-source starting or
  refreshing. Logging still catches typos.
- **Read at start-up only.** That's how every other setting is read; a
  restart is quick, and the file is a ConfigMap. Alternative: re-reading
  it on each refresh, which would make the configuration change at
  runtime, unlike the rest.
- **Packages and names written with their schema, as they're called.**
  Paths say the same as the SQL an analyst writes, and as the panel
  shows. Alternative: a segment for the schema, which would add a level
  that Trino doesn't have.

## Implementation notes

- **Commits:** `hide` in `Config.kt`, its paths in `HiddenPath.kt`,
  applied in `FunctionCatalogue.kt`, with `docs/api.md` and
  `code-source/AGENTS.md`; then the dev stack.
- **Matching:** a function's path is its segments as in "Where a
  function is", and a hide path hides it when its segments are the
  first of those, compared ignoring case. So a two-segment path such as
  `oracle/analytics.x` hides a package `analytics.x` and a standalone
  function `analytics.x` alike; the spec's paths can't tell them apart,
  and either is what the path names.
- **When:** hiding is applied each time the sources are merged, after
  every refresh, so a function that later appears at a hidden path is
  hidden too. Paths that hid nothing are logged at `WARN`, naming the
  entry by position and quoting it: `Function sources' hide[0]
  ('oracle/analytics.nothing_here') hides no function in the
  catalogue`. That's once per refresh, as the spec says, so a stale
  path repeats every refresh interval until it's removed.
- **Start-up checks** quote the entry, unlike the rest of the file's
  messages, which never quote it in case it sits beside secrets: a hide
  path is only a catalogue path. A `hide` of `null` is refused as not a
  list; segments aren't trimmed, so `oracle/ old_fn` is a path that
  hides nothing, and is logged.
- **Tests:** `HiddenFunctionsTest` configures the catalogue from a real
  function sources file, through `Config.fromEnv`, so the paths an
  operator writes are what's tested. Start-up mistakes are in
  `FunctionSourcesConfigTest`. No existing test changed.
- **Dev stack:** hides `trino/order_margin`, which nothing else uses;
  the smoke test checks it's absent.
