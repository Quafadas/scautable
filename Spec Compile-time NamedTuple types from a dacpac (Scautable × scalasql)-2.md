# Spec: Compile-time NamedTuple types from a dacpac (Scautable × scalasql)

# Implementation plan: Scautable first

## What Scautable already has

The dacpac becomes a third schema source for macros that already exist, not a new feature from scratch. Read from `main` at commit `69af07f`: Mill 1.4.0, Scala 3.9.0, JVM 25.

| Piece | Where | Relevance |
| --- | --- | --- |
| `ColumnMeta(name, jdbcType, dbTypeName, nullable, position)` | `db/jvm/src/ColumnMeta.scala` | The schema currency every macro consumes. The dacpac reader should produce this. |
| `DB.table[F]` / `DB.query[F]` returning `DbIterator` | `db/jvm/src/DB.scala` | Schema chain: live JDBC, then JSON snapshot file, then classpath snapshot. |
| `SchemaSnapshot` (hand-rolled JSON) | `db/jvm/src/SchemaSnapshot.scala` | The "own schema" the dacpac replaces for SQL Server users. |
| `MsSqlServer` flavour | `db/jvm/src/DbFlavour.scala` | Already exists, mapped to `scalasql.MsSqlDialect`. |
| `DB.sqlTable[F]` returning `NamedTupleTable[N, Vals]` | `scalasql/jvm/src/DBExtension.scala` | The scalasql entry point. Column names pass through untransformed already. |
| `jdbcTypeToTypeRepr` and `readSchema` | Duplicated in `DB.scala` and `DBExtension.scala` | Must be shared before adding a third copy. |
| `SourceAnchor.projectRoot` / `relativeToSource` | `scautable/src/sourceAnchor.scala` | Path anchoring already used by CSV and Parquet, including `-Xmacro-settings:scautable.root=`. |
| `JdbcDecoder` instances | `db/jvm/src/JdbcDecoder.scala` | No `OffsetDateTime`; SQL Server `datetimeoffset` currently fails to map. |

Two consequences for the spec above. Path resolution (spec point 2) is already solved by SourceAnchor, so generated BuildInfo only needs to carry the hash. And the type mapping (spec Step 4) should not be new: the reader emits JDBC type codes and reuses the existing mapping.

## Where the code lands

No new published artifact. The reader needs only `java.util.zip` and `javax.xml`, and `ColumnMeta` already lives in `scautable-db`, so it goes there. The only new Mill module is an unpublished integration-test module, because it needs Docker.

| Path | New or changed | Contents |
| --- | --- | --- |
| `db/jvm/src/SchemaSource.scala` | New | `enum SchemaSource`: `Live`, `SnapshotFile`, `ClasspathSnapshot`. No `Dacpac` case: a dacpac is a single source looked up by schema and table, with its own near-miss errors, so the dacpac macros read it directly instead of going through the fallback chain. |
| `db/jvm/src/SchemaMacros.scala` | New | The single shared `readSchema` and `jdbcTypeToTypeRepr`, `private[scautable]` |
| `db/jvm/src/DacpacReader.scala` | New | `read(path): Map[QualifiedName, Seq[ColumnMeta]]` and `modelHash(path): String` |
| `db/jvm/src/DB.scala` | Changed | Uses `SchemaMacros`; adds `DB.tableDacpac[F]` returning `DbIterator` |
| `scalasql/jvm/src/DBExtension.scala` | Changed | Uses `SchemaMacros`; adds `DB.sqlTableDacpac[F]` returning `NamedTupleTable` |
| `db/test/resources/dacpac-fixture/` | New | `Fixture.sqlproj`, `dbo/Tables/*.sql`, the built `Fixture.dacpac`, and `expected-live-schema.json` (golden snapshot captured from a live SQL Server), all checked in |
| `db/itest/` | New Mill module | Testcontainers SQL Server: regenerates the golden snapshot and runs an end-to-end scalasql check; not published, not in the default test run |
| `examples/`, `site/` | Changed | A dacpac example and a docs page including the consumer-side Mill snippet |
| `.github/workflows/` | Changed | `setup-dotnet`, fixture rebuild check, and an itest job that runs on demand or when its inputs change |

The checked-in fixture dacpac and golden snapshot mean `./mill db.test` and `./mill scalasql.test` never need the .NET SDK or Docker. Only the fixture rebuild check and `db.itest` do, and neither is on the per-PR critical path.

Target user-facing API, mirroring the existing `DB.sqlTable`:

```scala
import io.github.quafadas.scautable.db.*
import io.github.quafadas.scautable.scalasql.*

val trades = DB.sqlTableDacpac[MsSqlServer](
  "database/bin/Release/IlsMarkets.dacpac", // SourceAnchor.projectRoot; absolute paths taken as-is
  "dbo.Trades",
  DacpacInfo.hash                          // optional; referencing it drives recompilation
)
val db = DB.connection[MsSqlServer]
db.run(trades.select.filter(_.cusip === "XS123"))
```

## Work packages

Seven PRs, each mergeable on its own. PR 1 is a pure refactor; PRs 2 and 3 can run in parallel; PR 4 produces the golden snapshot that PR 3's tests are checked against, and must land before the API ships. PR 5 is split: 5a closes type-mapping gaps that affect the live path too, and 5b adds the dacpac macros.

1. **Deduplicate schema macros (no behaviour change).**
   - Move `readSchema`, `loadFromClasspath` and `jdbcTypeToTypeRepr` from `DB.scala` and `DBExtension.scala` into `SchemaMacros`. Introduce `SchemaSource` and make the existing live → snapshot → classpath chain an explicit list of sources.
   - Done when: all existing `db` and `scalasql` tests pass unchanged, and `jdbcTypeToTypeRepr` exists exactly once.
2. **Fixture SQL project.**
   - `db/test/resources/dacpac-fixture/` with `Fixture.sqlproj` (Sql160) and one table per concern: every SQL Server type the reader must handle, nullable and `NOT NULL` variants, an identity column, a computed column, a non-`dbo` schema, and a column name needing quoting.
   - Check in the built `Fixture.dacpac` plus `scripts/build-fixture-dacpac.sh`. A CI job rebuilds it and fails if `model.xml` differs from the checked-in copy.
   - Done when: `dotnet build` of the fixture succeeds in CI and the dacpac is committed.
3. **`DacpacReader`.**
   - Unzip, StAX-parse `model.xml`, walk `SqlTable` elements and their column relationships, preserving declaration order for `position`.
   - Map each SQL Server type name to the `java.sql.Types` code and `dbTypeName` that the Microsoft JDBC driver reports for it, so `ColumnMeta` from a dacpac is indistinguishable from `ColumnMeta` from a live connection.
   - `modelHash`: SHA-256 of the `model.xml` entry only.
   - Done when: unit tests in `db.test` cover every fixture table; unknown types produce a clear error naming table, column and type.
4. **Golden live-schema snapshot (`db.itest`).**
   - The live server is used as an oracle, not as a per-PR gate. Once its answers are checked in, asking again on every CI run adds nothing until one of its inputs changes.
   - Generator: Testcontainers `mssql/server:2022`, publish the fixture dacpac with SqlPackage, call `SchemaSnapshot.fromTable` for every fixture table, and write the result with `SchemaSnapshot.write` to `db/test/resources/dacpac-fixture/expected-live-schema.json`. The JSON is checked in and reviewed like code.
   - Parity check in `db.test` (fast, no Docker, runs on every platform including Windows): for every fixture table, assert `DacpacReader.read(fixture)` equals `SchemaSnapshot.load(table, expected-live-schema.json)`, field by field. Nobody hand-writes expected `ColumnMeta` literals.
   - This replaces guessing about the type table: whatever the live driver reports is the contract, frozen in the golden file.
   - Drift detection: the itest job regenerates the snapshot and fails on any diff. Every input is pinned in the repo, so it runs only on `workflow_dispatch` and on PRs that change the mssql-jdbc version, the SQL Server image tag or the fixture; a scheduled run would add nothing. A driver bump that changes how a type is reported (for example `datetimeoffset` or `time`) then surfaces as a reviewable JSON diff, not as silent divergence between `DB.sqlTable` and `DB.sqlTableDacpac`.
   - Done when: the golden snapshot is committed, the `db.test` parity check passes for all fixture tables, and the itest job runs in CI on Linux runners on the triggers above.
5a. **Type-mapping gaps (live path and dacpac alike).**
   - Three fixture tables could not produce a Scala type through `DB.table` / `DB.sqlTable` even from a live server: `time` (JDBC `TIME`) and `datetimeoffset` (-155) had no mapping, and scalasql has no `TypeMapper[Array[Byte]]` for binary columns.
   - `TIME` maps to `LocalTime` and `datetimeoffset` to `OffsetDateTime`, with `JdbcDecoder` instances for both. In `DB.sqlTable` only, binary columns become `geny.Bytes`, which scalasql supports; `DB.table` keeps `Array[Byte]`. `sql_variant` stays a compile error with the existing `CAST` hint.
   - Done when: compile-time type tests cover the new mappings in `db.test` and `scalasql.test`, decoder tests run against H2, and a scalasql select reads `TIME` and binary columns back from H2.
5b. **Macros.**
   - `DB.tableDacpac[F](path, table, hash = "")` and `DB.sqlTableDacpac[F](path, table, hash = "")`. Each reads the table's columns with `DacpacReader` and passes them to the existing builders (`buildIteratorExpr`, `buildSqlTableExpr`); no `SchemaSource` case.
   - Path via `SourceAnchor.projectRoot`, except absolute paths (including Windows drive paths) are used as-is. This applies to the dacpac entry points only; `anchorRelative` keeps stripping a leading `/` for CSV and Parquet.
   - `hash` must be a compile-time constant (an `inline val`); anything else is a clear compile error. It is an overload rather than a default argument, because a default reaches the macro as a method call, not a constant. Without `hash`, incremental compilation does not know about the dacpac, so rebuilding it does not recompile its call sites. The docs must say so.
   - Parse each dacpac once per compiler run (cache keyed by path and file modification time). If `hash` is non-empty and differs from `modelHash`, abort with a "rebuild the dacpac" message.
   - Unknown table: reuse the existing near-miss suggestion logic over the dacpac's table names.
   - Done when: positive tests assert inferred types with `=:=`; `typeCheckErrors` tests cover unknown table, unmapped type, hash mismatch and missing file; an end-to-end check in `db.itest` reads rows through both `DB.tableDacpac` and `DB.sqlTableDacpac` for every fixture table except `ComputedColumn` and `OtherTypes` (both compile errors by design). This catches decoder and dialect gaps that schema parity alone does not. The itest workflow therefore also runs on changes under `db/jvm/src` and `scalasql/jvm/src`.
   - Found by the end-to-end check, so fixed here: `DB.connection` used scalasql's default `Config`, which maps camelCase to snake_case (`dbo.AliasTypes` became `dbo.alias_types`), and scalasql renders column names and labels unquoted (`Order Id`, `Select`). The new `ExactNamesConfig` passes names through and quotes only those that need it, in the flavour's style (`[...]` for SQL Server). This also fixes `DB.sqlTable` against a live server.
6. **Docs and example.**
   - Site page and an `examples/` entry. Include the consumer-side Mill snippet: a `Task.Sources` over the SQL project, a cached task running `dotnet build`, and a generated `DacpacInfo` object with `inline val hash`.
   - Update `CLAUDE.md` with the new module, commands, the .NET and Docker requirement for itest only, and how to regenerate the golden snapshot.
   - Done when: `./mill site.siteGen` renders the page and the example compiles in CI.

## Open questions: settled and remaining

Reading the repo settles most of the spec's open questions and changes two of its steps.

| Question from the spec | Answer |
| --- | --- |
| Build tool | Scautable uses Mill 1.4.0. The ILS application's build tool is still to confirm. |
| Name of the scalasql table type | `NamedTupleTable[N, Vals]`, returned by `DB.sqlTable[F]`. |
| Identity name mapping | Already handled: `tableColumnNameOverride` passes names through unchanged. |
| scalasql SQL Server dialect | Exists in scalasql 0.3.2 and is already wired to the `MsSqlServer` flavour. |
| Path resolution | Already solved by `SourceAnchor`; only absolute-path pass-through is new. |
| Spec Steps 3 to 5 | Superseded: the reader emits `ColumnMeta`, the existing mapping and builders are reused, and the golden live-schema snapshot defines types. |
