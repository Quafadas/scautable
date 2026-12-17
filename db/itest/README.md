# db.itest: SQL Server integration tests

These tests run against a real SQL Server 2022 started in Docker by Testcontainers. They are not part of the main CI run. `.github/workflows/dacpac-itest.yml` runs them on PRs that touch `db/` or `scalasql/` sources, and on demand.

```
./mill db.itest
```

Requires Docker and SqlPackage (`dotnet tool install -g microsoft.sqlpackage`, or set `SQLPACKAGE`).

## `golden_snapshot` failed?

**`GoldenSnapshotSuite` says `expected-live-schema.json is stale`.** The server or the mssql-jdbc driver now reports a column type differently. The image is `mssql/server:2022-latest`, so a new SQL Server update can cause this on a PR that changed nothing related.

1. Review the diff in the test output.
2. Regenerate the snapshot and commit it:
   ```
   SCAUTABLE_UPDATE_GOLDEN=true ./mill db.itest
   ```
3. Run `./mill db.test`. If `DacpacReaderSuite` now fails, fix the dacpac type mapping in `db/jvm/src` to match.

Never edit `db/test/resources/dacpac-fixture/expected-live-schema.json` by hand. It records what a live server reports.

**`Can't get Docker image`.** The image tag in `src/SqlServerFixture.scala` is not on MCR. Pick a tag listed at https://mcr.microsoft.com/v2/mssql/server/tags/list.

**You changed the fixture SQL** under `db/test/resources/dacpac-fixture/`. Rebuild `Fixture.dacpac` with `scripts/build-fixture-dacpac.sh` (needs the .NET SDK), then regenerate the snapshot as above.
