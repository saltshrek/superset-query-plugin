# Sample functions

SQL functions (UDFs) for the dev stack's function sources, two in one
repository:

- `src/`: a small Trino plugin's worth, read from their annotations
  (`docs/features/018-function-catalogue.md`). Nothing here is compiled
  or run, so there's no build file.
- `oracle/`: Oracle functions as a Liquibase-deployed repository holds
  them: a Java call specification, a PL/SQL function and a package with
  an overload, in Liquibase formatted SQL
  (`docs/features/020-oracle-functions.md`). Its source reads only under
  `oracle/db/changelog`.

`dev/function-sources.json` hides `order_margin`
(`docs/features/021-hide-functions.md`), so it's in `src/` but not in
the catalogue.
