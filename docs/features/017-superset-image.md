# 017: Patched Superset image, built from this repository

**Status:** done

## Purpose

The panel needs a Superset 6.1.0 with the view location
`sqllab.leftSidebarBottom`. Until now that Superset was built by hand from
uncommitted edits in a local clone of apache/superset, and nothing recorded
the change. An acceptance-test suite (waxwing-ui-testing) will now test this
plugin with others in one Compose stack, building everything from a commit
of this repository, with `git archive`. So the change, and the image, must
be buildable from a commit, with nothing local.

The patched image is a platform concern: any Waxwing plugin that needs a
new view location needs it. It's kept self-contained, so it can move to a
repository of its own.

## Behaviour

What a builder (a person, the dev stack, or a test harness) sees:

- `superset/` holds the change as a patch against apache/superset 6.1.0,
  and a Dockerfile that builds the image from it. It is the whole build
  context: one `docker build` of that folder, or of
  `git archive <commit>:superset`, builds the image.
- The image is a drop-in for `apache/superset:6.1.0`. A harness starts it
  with its own command and config, and can rely on `/app/.venv`'s Python,
  the `superset` CLI on `PATH`, `/usr/bin/run-server.sh`, the `superset`
  user (uid 1000), and `SUPERSET_CONFIG_PATH`, `EXTENSIONS_PATH` and
  `ENABLE_EXTENSIONS` behaving as upstream.
- SQL Lab shows extension views registered at `sqllab.leftSidebarBottom`
  below the schema browser.
- A patch that no longer applies fails the build, loudly.
- The dev stack builds and uses this image, so the repository dogfoods it.
  `SUPERSET_IMAGE` still overrides it.
- The plugin's `.supx` and code-source's image also build from a clean
  export of a commit, with no ignored or untracked files and without the
  dev stack.

## Acceptance criteria

- [x] The patch is committed; building the image needs no local clone of
      Superset
- [x] `git archive <commit>:superset | docker build -` builds the image,
      using no files from elsewhere in the repository
- [x] The base image and the Superset source are pinned to 6.1.0
- [x] A patch that doesn't apply fails the build
- [x] The image runs as `superset` (uid 1000), has `/app/.venv`'s
      `superset` CLI on `PATH` and `/usr/bin/run-server.sh`
- [x] Started with its own config file (`SUPERSET_CONFIG_PATH`), extensions
      enabled and an `EXTENSIONS_PATH`, it serves Superset 6.1.0 and the
      extensions API
- [x] It serves the patched frontend, and every asset its manifest names
- [x] `dev/compose.yaml` and the `plugin-backend-test` build use it;
      `dev/smoke-test.sh` passes, and the panel shows below the schema
      browser
- [x] From a clean export: `superset-extensions bundle` in `plugin/`
      (after `npm ci` in `plugin/frontend/`) and
      `git archive <commit>:code-source | docker build -` both succeed

The image criteria are checked by `superset/image-test.sh`.

## Out of scope

- Changing what the patch does, or upgrading past 6.1.0
- Publishing the image: registries, tags, CI
- Anything in waxwing-ui-testing, which consumes the result
- Renaming the repository

## Components and API changes

- **superset/** (new): `Dockerfile`, `patches/`, `README.md`,
  `image-test.sh`.
- **dev/:** `compose.yaml` builds the image for `superset` and
  `plugin-backend-test`; `README.md` says how.
- **plugin:** `DEPLOYMENT.md` points at the patch and the image.
- **API:** none.

## Open questions

None.

## Decisions

- **Assets only, on top of upstream's image.** The Dockerfile builds
  `superset-frontend/` at the pinned commit with the patches applied, in
  a Node stage like upstream's, then replaces
  `/app/superset/static/assets` in `apache/superset:6.1.0` with the
  result. Everything else is upstream's image, byte for byte, which is
  what "drop-in" asks for. Alternative: clone Superset, patch, and build
  its Dockerfile's `lean` target, as the hand-made image was. That builds
  all of Superset (Python dependencies too) and can differ from upstream's
  published image in ways we don't control, e.g. the hand-made image
  picked up a `service-worker.js` from the clone's working tree. A full
  build would only be needed for a patch to Superset's Python.
- **Checked that the assets replace upstream's fully.** The directory is
  removed, then the built one copied in, so no upstream bundle remains
  beside ours. Upstream's image and the hand-made full build have the
  same set of asset files apart from the patched chunk, and the Python
  reads only `manifest.json` and `package.json` (its version) from there.
  Translations live outside the assets, so upstream's stay.
- **Source fetched by commit, not tag.** A sparse, shallow fetch of
  `superset-frontend/` at `c83fb2b…`, the commit in upstream's image's
  `sha` label (tag `6.1.0`), checked after checkout. A tag can move; a
  commit can't. The base image is pinned by digest as well as tag. The
  two are build arguments with these defaults, so a mirror can be
  substituted. Alternative: the GitHub tarball for the tag, or Apache's
  source release; both are whole-repository downloads, and the tarball's
  checksum isn't guaranteed stable.
- **Node 20, as upstream's Dockerfile.** Superset 6.1.0's `package.json`
  asks for Node 22.22 (npm warns), but its Dockerfile, which built the
  published image, uses `node:20-trixie-slim`. We match the build whose
  output we replace.
- **The patch is a plain `git diff`, applied with `git apply`.** It fails
  on any mismatch, so the build fails. It's the hand-made image's change
  exactly, unedited. The clone's other change, the version field in
  `package-lock.json`, is build churn and is left out.
- **A patch, replacing 011's snippet.** 011 put the change in
  `DEPLOYMENT.md` as a snippet, "not a patch to maintain". Building from
  a commit needs the change in machine-applicable form, so the patch is
  now the record, and `DEPLOYMENT.md` points at it.

## Implementation notes

- `superset/`: `Dockerfile`, `patches/0001-sqllab-left-sidebar-bottom.patch`,
  `README.md`, `image-test.sh` (the image criteria; it passes against
  this image and fails against `apache/superset:6.1.0`).
- `dev/compose.yaml` and `plugin-backend-test.Dockerfile` default to
  `waxwing-superset:6.1.0`. Compose doesn't build it: it's built once with
  `docker build -t waxwing-superset:6.1.0 superset`. Building it from
  Compose was tried. With `build:` on the `superset` service, a
  `SUPERSET_IMAGE` override becomes the tag that `compose build` writes
  our image to, e.g. overwriting a local `apache/superset:6.1.0`. A
  separate build-only service, referenced through
  `additional_contexts: service:`, failed to build on Compose 2.34.
- Checked: `dev/smoke-test.sh` and the plugin backend tests (41) pass on
  the image; the panel shows below the schema browser (by eye, in a
  headless Chromium screenshot); a patch edited so it no longer applies
  fails the build at `git apply`; `git archive HEAD:superset | docker
  build -` (with `--no-cache`), `git archive HEAD:code-source | docker
  build -`, and `superset-extensions bundle` in an export of `plugin/`
  all succeed.
- **Build time** (Apple Silicon laptop, 8 GB for Docker, base images
  already pulled): about 6 minutes cold (`npm ci` 36 s, webpack about
  2.5 minutes, the rest fetching and exporting); under a second with
  nothing changed; about 3 minutes after changing a patch, since
  `npm ci` stays cached.
- **Size:** 978 MB, against upstream's 877 MB. The old assets (99 MB)
  stay in a lower layer under the `rm`.
- Upstream's manifest names `../service-worker.js`, outside the assets,
  and upstream's image doesn't have it; neither does ours. The hand-made
  image had one from the clone's working tree.
- Superset 6.1.0's image runs Python 3.10 (its `base` label), not the
  3.11 its Dockerfile defaults to. The image keeps whatever upstream's
  has.
