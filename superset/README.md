# Patched Superset image

Superset 6.1.0 with small changes to its frontend that Waxwing's plugins
need. The image is a drop-in replacement for `apache/superset:6.1.0`:
the same Python, `superset` CLI, `superset` user (uid 1000),
entrypoints and configuration (`SUPERSET_CONFIG_PATH`,
`EXTENSIONS_PATH`, `ENABLE_EXTENSIONS`). Only its built frontend
assets differ. See `docs/features/017-superset-image.md`.

This folder stands alone. It doesn't depend on anything else in the
repository, so it can move to a repository of its own.

## Build

From the repository root:

    docker build -t waxwing-superset:6.1.0 superset

Or from a commit, with nothing checked out:

    git archive <commit>:superset | docker build -t waxwing-superset:6.1.0 -

Building needs network access (GitHub for Superset's source, npm for its
dependencies) and about 8 GB of memory for Docker, as Superset's own
frontend build does. The dev environment builds it for you
(`docker compose -f dev/compose.yaml up`).

`./image-test.sh` builds the image and checks it: run as upstream's
would be run, with its own config and command.

## Patches

`patches/*.patch` are applied in name order to apache/superset at the
commit upstream's 6.1.0 image was built from
(`c83fb2bb1dcfac41ac51bcebd82471f4a7180d18`, tag `6.1.0`). If one
doesn't apply, the build fails.

| Patch | What it adds |
|---|---|
| `0001-sqllab-left-sidebar-bottom.patch` | View location `sqllab.leftSidebarBottom`: SQL Lab's left panel split vertically, with extension views below the schema browser. |
| `0002-sqllab-same-millisecond-load.patch` | A fix: SQL Lab no longer stays on its loading spinner when its saved state and the server's answer carry the same millisecond. `<=` becomes `<` in `src/pages/SqlLab/index.tsx`. |

Patches may change only `superset-frontend/`; the image keeps upstream's
Python. A change to Superset's Python would need a full build of
Superset instead (see the spec's Decisions).

To add or change one, work in a clone of apache/superset at `6.1.0`,
then write the patch from there:

    git -C path/to/superset diff -- superset-frontend/<files> > patches/NNNN-short-name.patch
