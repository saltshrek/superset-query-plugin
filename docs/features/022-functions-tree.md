# 022: Functions as a tree

**Status:** done

## Purpose

019's Functions tab is one flat list. With Oracle's functions beside
Trino's (020), the list mixes functions that run on different engines,
and Oracle's packages put many related functions under one name. This
groups the tab by engine, then by package, so an analyst sees which
functions they can run where they're working, and can browse a package
as a whole. The rows themselves are 019's.

Amends 019. Builds on 020.

## Behaviour

### The tree

- Below the filter box, a tree. Its top level is the engines, in the
  catalogue's order, labelled by name ("Trino", "Oracle"; an engine the
  panel doesn't know by its own name). The engine level shows even when
  there's only one: it says where the functions can be run.
- Under an engine, its packages, then its functions that aren't in a
  package. Packages come first, as folders come before files in the
  Examples tree (003). Each in the catalogue's order.
- A package is labelled as it's called, with its schema when it has one
  (`analytics.str_utils`), and holds a row per signature of each of its
  functions.
- Rows are 019's: a row per signature, with its tooltip and buttons.
  A row's title is the function's name as it's called from its parent:
  within a package, its name alone (`reverse_str(s VARCHAR2) →
  VARCHAR2`); outside one, with its schema when it has one
  (`analytics.legacy_fn(...)`).
- Engines start expanded and packages collapsed. Expanded groups aren't
  remembered across page loads. Reload goes back to that start.

### What rows show (amends 019)

- The tooltip's signature is the full name as it's called
  (`analytics.str_utils.reverse_str(s VARCHAR2) → VARCHAR2`), and
  arguments that may be left out say "optional", as those that may be
  null say "may be null".
- **Copy call** copies the full name as it's called, with placeholders
  for the arguments that can't be left out:
  `analytics.str_utils.reverse_str(s)`.
- **Find examples** is unchanged: it searches by the function's name
  alone, which an example's outline records without its package (020).

### Filtering (amends 019)

- The filter matches as 019's, and also against the words of a
  function's package and schema: typing `str_utils` finds every
  function in it.
- While filtering, groups with no matching rows are hidden, and groups
  with matching rows are expanded. Within a group, 019's order: name
  matches first.
- Clearing the filter puts back the groups that were expanded before.
- "No functions match" as 019's.

### Keyboard (amends 019)

- The tree works from the keyboard as the Examples tree does (003, 008):
  Up and Down move through the rows shown; Right expands a group, or
  moves into it if it's expanded; Left collapses a group, or moves to a
  row's group. Enter on a group expands or collapses it; on a function's
  row, it copies the call, as in 019.
- Down from the filter box moves into the tree, and Up past its top
  goes back, as in 019.

### Functions explained where they're named (amends 019)

- A suggestion's or chip's tooltip shows every function in the
  catalogue by that name or alias, now across engines and packages,
  each as its full name with its engine ("Oracle"). Outlines don't
  record a call's package, so one name may match several functions.

## Acceptance criteria

- [x] The tab shows engines, then packages, then signature rows; the
      engine level shows with one engine
- [x] Packages come before standalone functions, labelled with their
      schema when they have one
- [x] Engines start expanded and packages collapsed; Reload goes back to
      that
- [x] Rows' titles, tooltips and Copy call use names as they're called,
      and show which arguments are optional
- [x] Copy call leaves out arguments that can be left out
- [x] The filter also matches packages and schemas, shows only groups
      with matches, expanded, and clearing it restores what was expanded
- [x] The tree works from the keyboard as the Examples tree does
- [x] Suggestion and chip tooltips list every matching function, with
      its full name and engine

## Out of scope

- Grouping by anything else (kind, source, topic), or by schema as a
  level of its own.
- Actions on engines or packages (copy a package's name, view its
  source).
- Counts of functions on groups.
- Remembering expanded groups across page loads.
- Find examples by a function's package or schema.

## Components and API changes

### API

None: 020's `engine`, `schema`, `package` and `optional`.

### plugin frontend

- `api.ts`: the catalogue's types gain 020's fields.
- `Functions.tsx`: the list becomes a tree, built from the catalogue in
  the panel. It keeps 019's rows, buttons and tooltips.
- `functionFilter.ts`: matches packages and schemas, and filters the
  tree.
- `functionTip.tsx`: full names and engines, and optional arguments.

### dev

- None beyond 020's sample Oracle source, which gives the dev stack two
  engines and a package.

## Testing

As 019's: the panel rendered in Jest against a real code-source, now
given a Trino and an Oracle function source.

019's tests that assume a flat list (its order, Up and Down through it,
the filter's results) change, because this spec changes that
behaviour: each such change traces to a rule above. Tests of 019's
behaviour that's unchanged (a row's buttons, Copy call's confirmation,
Find examples, counts) should pass untouched, apart from expanding a
package to reach a row.

## Open questions

None.

## Decisions

- **Engine, then package.** What analysts need first is where a
  function runs, then what it belongs with. (Agreed with the
  maintainer.)
- **The engine level shows with one engine.** It still says where the
  functions can be run. (Agreed with the maintainer.)
- **Engines expanded, packages collapsed.** A package can hold dozens
  of functions; engines are few. (Agreed with the maintainer.)
- **Schemas are part of a package's label, not a level.** It keeps the
  tree two levels deep, and the label reads as the SQL does.
  Alternative: a schema level, which Trino has nothing to put in.
- **Copy call leaves out optional arguments.** The copied call is the
  shortest that works; the tooltip shows what else can be passed.
  Alternative: placeholders for every argument, which would have to be
  deleted when they aren't wanted.
- **Packages before standalone functions,** as folders come before files
  in the Examples tree.

Made while building it:

- **The tree is the Functions tab's own, not antd's `Tree`.** 019's
  list (a focused container with `aria-activedescendant`) became an
  ARIA tree of flat `treeitem`s with `aria-level` and `aria-expanded`.
  Alternative: antd's `Tree.DirectoryTree`, as the Examples tree uses.
  It would give Left and Right, but reads keys from its own hidden
  input, needing the capture-phase handling, click focusing and scroll
  fix the Examples tree has (008, 015, bug 002); it does nothing on
  Enter for a group; and 019's rows, buttons and keyboard tooltips
  would have had to be refitted into its titles. Up and Down past the
  ends, Enter and the tooltips work as they did in 019.
- **Engines have a database icon, packages a folder icon,** open or
  closed as the Examples tree's folders are. Engines start expanded and
  are few, so their icon doesn't show open or closed. Package labels are
  in code font, as they read as SQL; engine labels aren't.
- **A click on an engine or package expands or collapses it,** as a
  click on a folder does in the Examples tree.
- **A function counts as matched by name when its package or schema
  matched,** for 019's order: they're part of the name it's called by.
  The matched parts are highlighted in package labels and in a
  standalone row's schema, as in names.
- **Expanded groups while filtering are kept apart from the others,**
  and start over whenever the filter changes. Groups opened or closed
  while filtering don't change what clearing the filter puts back.
- **Toggling is recorded against how groups start** (engines expanded,
  packages collapsed), so groups that appear after Reload start right
  without the panel listing them first.
- **"optional" comes before "may be null"** on an argument in tooltips:
  `fill VARCHAR2 optional may be null`. Every Oracle argument and
  result may be null (020), so Oracle signatures say "may be null"
  throughout.
- **Suggestion and chip tooltips put each function's engine above its
  signatures,** with Trino named too when it's the only engine, as the
  tree's engine level is.

## Implementation notes

- **Frontend:** `functionFilter.ts` matches schemas and packages, and
  `groupFunctions` groups the filter's matches by engine and package in
  the catalogue's order. `Functions.tsx` lays the groups out as the
  tree's items, holds what's been expanded or collapsed (separately
  while filtering), and has the tree's keys; it also has `fullName`
  and `engineName`, used by `functionTip.tsx`. `findFunction` became
  `findFunctions`, and `FunctionTip` takes every function it finds.
  Functions' keys (example counts, rows) now include engine, schema and
  package, since a name and kind no longer identify one.
- **Tests:** `test/Functions.test.tsx`, with an Oracle function source
  beside 019's Trino one (`CodeSource.start` takes `engine` and `path`).
  019's helpers find rows as `treeitem`s that can't be expanded rather
  than `option`s. Three of 019's keyboard tests change, as the engine is
  now the first item Up and Down reach: the keyboard test, Down past
  the last function, and the keyboard's tooltip. Each is marked
  "Amended by 022". The rest of 019's tests pass unchanged.
- **Checked:** frontend `npm test`, and by the maintainer in the dev
  stack.
