# 019: Functions in the panel

**Status:** done

## Purpose

Show analysts the SQL functions their database's teams have written
(018's catalogue): what each does, how to call it, and which examples
use it. Today an analyst only finds a UDF by coming across an example
that calls one. This gives the functions a place of their own in the
panel, and explains them wherever the panel already shows a function's
name.

## Behaviour

### Tabs

- The panel has two tabs at its top: **Examples** (everything
  the panel does today, unchanged) and **Functions**. Examples is shown
  first. The panel remembers neither across page loads.
- The panel has no heading (amends 003 and 015): "SQL Examples" only
  repeated the Examples tab. Reload sits at the right of the tab bar,
  and reloads both: the examples, and the function catalogue. The tab
  bar has the space above it that 015 gave the heading.

### The Functions tab

- A filter box at the top ("Filter functions"). Below it, a row for
  each signature of each function, in the catalogue's order (by name,
  then its signatures' order). An overloaded function has a row per
  overload.
- A row is titled by its signature as a call, in code font:
  `haversine_km(fromLatitude double, ...) → double`, the arguments and
  result in smaller text than the name. Arguments without a name show
  their type alone. A title too long for the row is cut with "…".
- Hovering the row shows a tooltip: the whole signature, with "may be
  null" on arguments and results that may be null; its description
  (the signature's own, or else the function's); its aliases ("Also
  called `wavg`"); and its kind when it isn't scalar ("Aggregate
  function", "Window function").
- A row's buttons float at its right, shown on hover and on the active
  row, as the tree's file and query rows' are (004, 012). The row
  keeps no room for them: while they're shown, the title gives way to
  them, cut shorter.
  - **Copy call**: copies `name(arg1, arg2)` to the clipboard, with the
    argument names as placeholders (types alone when there are no
    names). Confirmed as "Copied", like the file actions (004).
  - **View source**, when the signature has a link: opens it in a new
    browser tab.
  - **Find examples**: below.
- The filter matches each word typed against the words of a function's
  name, aliases and description (words as search splits them, 006),
  ignoring case; the last word as a prefix. Every word must match.
  Functions whose name or an alias matched come before those that
  matched only in their description; otherwise the catalogue's order.
  The matched parts are highlighted, as search results' are: in the
  title, and in the tooltip's description and aliases.
- Escape in the filter box clears it. Down moves into the list; the
  list's keyboard works as the tree's does (008): Up and Down move,
  and Enter (or a double-click) uses the row's first action, Copy call,
  as it opens a file in the tree.

### Examples that use a function

- Find examples's tooltip says how many examples call the function, by
  its name and by each alias, counted when the tooltip first opens:
  "Used in 3 examples" when one name is used, "Used in 3 examples as
  `weighted_avg`, 1 as `wavg`" when more are, and "Not used in any
  example yet" when none are. Counts are a help: when they can't be
  had, the tooltip leaves them out.
- Choosing Find examples switches to the Examples tab and searches with
  the function's name as a function chip ("Function: WEIGHTED_AVG",
  013), replacing the search that was there. If its examples have been
  counted and an alias is used more, it searches by that alias.

### Functions explained where they're named

- Where the Examples tab names a function, in a suggestion ("Function
  `WAVG` · 3") or a chip ("Function: WAVG"), and the catalogue has a
  function by that name or alias (ignoring case), hovering or focusing
  it shows a tooltip: the function's signatures as calls and its
  description. Functions the catalogue doesn't have (built-ins such as
  `ROUND`) show no tooltip, as today.

### Loading and errors

- The catalogue is fetched once when the panel opens, and again on
  Reload, so tooltips work without visiting the tab.
- While it loads, the tab shows "Loading functions…". If it fails, the
  tab shows the error with a Retry button, as the tree does (003), and
  tooltips are left out; the Examples tab is unaffected.
- With no functions: "No functions are set up". With functions but
  none matching the filter: "No functions match".

## Acceptance criteria

- [x] The panel has Examples and Functions tabs; Examples is unchanged
      and shown first
- [x] The Functions tab has a row per signature, titled by the
      signature as a call
- [x] A row's tooltip shows the whole signature with what may be null,
      its description, aliases and kind
- [x] A row has Copy call, View source where it has a link, and Find
      examples, shown on hover and on the active row
- [x] Copy call copies a call with placeholders and confirms it
- [x] The filter matches names, aliases and descriptions, name matches
      first, with matches highlighted
- [x] Find examples says in its tooltip how many examples use the
      function, by name and alias, and searches the Examples tab for it
- [x] Suggestions and chips for a function the catalogue has show its
      signatures and description in a tooltip; others don't
- [x] The list works from the keyboard as the tree does
- [x] Reload refetches the catalogue; a failure shows Retry and leaves
      the Examples tab working
- [x] The backend's functions route forwards to code-source and is
      gated like the others

## Out of scope

- Inserting a call into the editor at the cursor. The panel's actions
  today copy or open a new tab (004); inserting is a feature of its own
  across files, queries and functions.
- Marking which functions are UDFs in suggestions and results, beyond
  the tooltip.
- Built-in Trino functions, and the database's actual functions
  (`SHOW FUNCTIONS`).
- Functions in search results' rows, or in the tree's tooltips.
- Remembering the open tab, the filter or expanded functions across page
  loads.
- Grouping functions (by kind, by source, by topic).
- A function's usage taken from its tests (018 follow-up).

## Components and API changes

### API

None: `GET /api/v1/functions` (018), and `GET /api/v1/search` with
`function` and `limit=1` for the counts (its `total`).

### plugin backend

- New route `GET /extensions/quillfern/sql-examples/code-source/functions`,
  forwarding to `GET /api/v1/functions` with no parameters, gated by
  `requires_sql_lab_read`, and mapping responses as the other routes do
  (503 `not_ready` forwarded; unreachable or unexpected is 502).

### plugin frontend

- `api.ts`: `functions()`, and types for the catalogue.
- The panel holds the catalogue, fetched on open and on Reload, and
  shares it with the Functions tab and the suggestion and chip tooltips.
- A `Functions` component for the tab: filter, list, expanded detail.
- Superset's own `Tabs` (antd's, through `@apache-superset/core`'s
  components if it has them), so the tabs look native.

### dev

- One example in `dev/sample-repo/` calls a sample function
  (`weighted_avg` or its alias), so counts and tooltips show in the dev
  stack. It's for the panel to show, not to run against the dev
  database, which is SQLite.

## Testing

As 013's: the panel rendered in Jest against a real code-source, now
also configured with a function source (a fixture repo of Java files),
and the backend route tested in pytest against `code-source-test`,
given a function source too.

## Open questions

None.

## Decisions

- **A tab in the examples panel, not a view of its own.** The panel is
  where analysts already look for reference material, and functions
  belong beside the examples that use them; it also keeps "Used in N
  examples" a switch of tab. Superset 6.1.0's other places for a view
  were considered: the right sidebar (`sqllab.rightSidebar`), already
  used by something more important in the target deployment; a south
  pane tab (`sqllab.panels`), which competes with Results; and a second
  view in our left slot (`sqllab.leftSidebarBottom`), stacked under the
  panel with no tabs, more cramped than a tab. (Agreed with the
  maintainer.)

- **Counts by name and by alias, separately.** A search per name, when
  a function is expanded, needs no API change. One total across names
  would need search to match any of several functions; not worth it
  until aliases are common. (Agreed with the maintainer.)
- **Copy call copies placeholders, not only the name.** A call with its
  arguments named says how to use the function; the name alone doesn't.
  (Agreed with the maintainer.)

Made while building it:

- **A row per signature, titled by it; nothing to expand.** Tried
  after the first version, which had a row per function with its
  description, expanding to its signatures, aliases, actions and
  counts. The signature says how to call the function at a glance,
  and the actions sit on the row as the tree's do (004), so there was
  nothing left to expand; the description, aliases and kind moved to
  the tooltip. (Asked for by the maintainer.)
- **The list is a listbox, like search results (006),** with
  `aria-activedescendant`: rows are flat, with buttons in them.
- **Counts are fetched when Find examples's tooltip opens.** Every
  row's count up front would be a search per name per function
  (hundreds), and code-source has no request for all functions' counts
  at once (suggestions need a prefix). Alternative: dropping the
  counts, which the maintainer was happy to do if they didn't fit.
- **Find examples searches by the name most examples use, once
  counted.** One button replaces a count per name; searching by the
  function's own name alone would miss examples that only use an
  alias.
- **Enter and double-click copy the call,** the row's first action, as
  they open a file in the tree (004).
- **Nullability is in the tooltip, not the title.** "may be null" made
  titles long, and a terse mark such as `T?` is a programmers'
  convention (TypeScript, Kotlin) that SQL analysts mostly wouldn't
  read; Trino's own documentation doesn't show nullability in
  signatures at all. Alternative: `?` after the type. (Agreed with the
  maintainer.)
- **Rows are a little taller than the tree's 28px,** with the theme's
  spacing unit above and below, and the arguments and types are in the
  theme's small text: a signature is denser to read than a file name.
  Both from theme tokens, not sizes of our own. (Asked for by the
  maintainer.)
- **The title gives way to the buttons rather than keeping room for
  them,** so titles have the row's width until hovered. First tried as
  buttons covering the title's end on a background of their own, which
  had to match the row's and didn't on every theme. The tree's rows
  still keep room, as they have dates to share it with.
- **Filtering is done in the panel, splitting words as code-source
  does.** The catalogue is fetched whole (018 has no search over
  functions, by design), so the panel filters it, with a port of
  code-source's `Words.kt` so a word typed means the same in both
  boxes. See decisions.md, 2026-11-28. Alternative: search over
  functions in code-source, which 018 left out of scope.
- **Counts use `ext=sql`,** like every search the panel makes, so
  "examples" means the same in both tabs.
- **Counts that can't be had show nothing,** as suggestions do (013):
  they're a help, not something to report. Alternative: an error line
  under the function.
- **The search shortcut (006) switches to Examples.** Otherwise
  Ctrl+Shift+S would do nothing while Functions is shown.
- **The tab's panel isn't a Tab-key stop.** antd makes the shown tab's
  panel focusable; both start with a focusable box, so the panel is
  taken out of the order (WAI-ARIA's tabs pattern). The tab itself
  stays a stop, so five keyboard tests step over it (Panel.test.tsx).
- **The panel overrides SQL Lab's styles for its tabs.** See
  decisions.md, 2026-11-28.
- **Up and Down past the list's ends go to the filter box,** as the
  tree's do to the search box (015).
- **Counts are counted again after Reload.**
- **No heading; Reload beside the tabs.** With tabs, "SQL Examples"
  repeated the Examples tab, and the panel has no brand name to show
  instead. Reload goes in antd's place for content beside the tabs
  (`tabBarExtraContent`), so it comes after the tabs for the Tab key.
  (Asked for by the maintainer.)
- **A failed copy shows an alert,** worded as file actions' (004).

## Implementation notes

- **Commits:** the backend route; tabs and the list; a function's
  detail; the filter and keyboard; example counts; tooltips on
  suggestions and chips; the dev sample; then the second presentation
  (a row per signature, nothing to expand), which replaced the detail
  and the counts' place.
- **Frontend:** `Functions.tsx` (the tab), `functionFilter.ts`
  (matching and order), `words.ts` (006's word splitting, ported from
  `Words.kt`), `functionTip.tsx` (the tooltip, and finding a function
  by name or alias), `highlight.tsx` (moved out of `SearchResults.tsx`,
  shared). Rows use the tree's `RowContents` (`rowLabel.tsx`, with a
  `keepRoomForActions` option) and file actions' `ActionButtons` and
  `ActionButton` (`fileActions.tsx`), now exported. `api.ts` gains `fetchFunctions` and `countExamples`. The
  panel holds the catalogue and passes its functions to search results
  and chips; until it loads, or when it fails, they get none.
- **SQL Lab's styles:** SQL Lab gives every antd `Tabs` on the page
  `height: 100%` content and absolutely positioned panes, for its own
  editor tabs. In the panel that left both tabs 0px high, with nothing
  in them. jsdom doesn't load host styles, so the tests couldn't see
  it; it was found in the dev stack. `TabsContainer` in `Panel.tsx`
  overrides the three rules.
- **Tests:** `test/Functions.test.tsx`, against a real code-source
  given a function source of Java fixtures; `CodeSource.start` takes
  function sources, and the backend forwarder has the route. One test
  fakes the functions route's failure, since a real function source
  that fails just contributes nothing. Backend: `test_functions.py`,
  with `plugin/backend/tests/fixture-functions` as the test
  code-source's function source; the tests now wait for
  `/api/v1/functions`, which is ready last.
- **Checked:** frontend `npm test` (174 tests), backend pytest (48
  tests), and by hand in the dev stack with Playwright: both tabs, the
  filter, the rows and their buttons and tooltips, counts, Find
  examples, and the suggestion and chip tooltips.
- **Follow-ups:**
  - In the dev stack the Examples search bar doesn't stick to the top
    as the panel scrolls (013). It's the fork's: the slot's
    `ContentWrapper` is meant to scroll, but its `Splitter.Panel` isn't
    a flex container, so it grows instead and the splitter panel
    scrolls. Not caused by 019; seen before it too.
  - Frontend tests timed out starting code-source when files ran in
    parallel, more often once 019 added a second file that starts it:
    bug 004. `npm test` now runs them in band.
  - The dev sample uses `weighted_avg` only, so "… as `wavg`" shows only
    in tests.
