# 004: Frontend tests time out starting code-source when run in parallel

**Status:** worked around (`npm test` runs `jest --runInBand`)
**Found:** 2026-11-28, while building 019
**Area:** plugin frontend tests (`plugin/frontend/test/codeSource.ts`)

## Symptom

A full frontend run fails, now and then, in whichever test happens to be
starting code-source:

```
● Reload shows refreshed contents and collapses to the top level

  Timed out waiting for code-source to serve the tree and functions
```

The test that fails changes from run to run (seen in two Panel tests:
"Reload shows refreshed contents…" and "a file's query rows stay shown…").
It's never an assertion that fails.

## Reproduce

In `plugin/frontend/` (`nvm use` first), run the suite in parallel, as
Jest does by default:

```
npx jest
```

## What we know

- **It's the harness, not the panel.** `CodeSource.start` waits up to 20
  seconds for a fresh code-source process (a JVM) to answer, inside a
  test that has 30 seconds in all (`testTimeout` in `jest.config.js`).
- **It got more frequent with 019.** Before 019, one test file started
  code-source processes; `Functions.test.tsx` is a second, so Jest's
  workers now start JVMs at the same time. Seen in 1 of 5 full runs on
  2026-11-26 (then unidentified), and in 2 of 2 on 2026-11-28.
- **019 also made start-up wait for more:** `CodeSource.start` now waits
  for `/api/v1/functions` (ready after the tree and every function
  source) rather than `/api/v1/tree`. With no function sources that
  should cost little, but it hasn't been measured.
- **Running the files one at a time avoids it** (`--runInBand`), at the
  cost of a slower run.

## Possible directions

- **Measure start-up** under parallel load and alone, to know how much
  headroom 20 seconds gives.
- **Start code-source once per file** (`beforeAll`) where tests can share
  one, refreshing between tests, so far fewer JVMs start.
- **Raise the start-up wait and the test timeout together,** if start-up
  is just slow under load.
- **Cap Jest's workers** (`maxWorkers: 2`) as a middle ground between
  parallel and in band.
