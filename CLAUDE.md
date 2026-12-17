# Scautable: Scala 3 Compile-Time Dataframe Library

ALWAYS reference these instructions first and fallback to search or bash commands only when you encounter unexpected information that does not match the info here.

Scautable is a Scala 3 project using the mill build tool. It is a lightweight dataframe library with the twist that it expects the "dataframe" in question to have its structure identified by the compiler, at compile time. A dataframe here is modelled as an `Iterator[NamedTuple[K, V]]` where `K` is a compile time constant tuple of strings representing column names.

## Working Effectively
  On windows, use `mill scautable.jvm.test`, on MacOS/Linux use `./mill scautable.jvm.test` to run commands. Note the absence of `./` on windows.

- **BUILDS**: Mill cold compilation takes 2 minutes or so. Tests take 1-3 minutes from cold. Set timeout to 2+ minutes.
- Compile all modules:
  - `./mill __.compile` -- Compiles all modules (JVM, JS, tests). Takes 3-5 minutes cold, fast cached. NEVER CANCEL.
- Compile specific platforms:
  - `./mill scautable.js.compile` -- Compile Scala.js target only
  - `./mill scautable.jvm.compile` -- Compile JVM target only
- Run tests:
  - `./mill scautable.test._` -- Run all tests (JVM and JS). Takes 2-3 minutes cold, fast cached. NEVER CANCEL.
- Database modules (JVM only):
  - `./mill db.test` -- `scautable-db`: `DB.table`, `DB.query`, `DB.tableDacpac`, schema snapshots, `DacpacReader`. Uses H2 and committed fixtures; no Docker, no .NET.
  - `./mill scalasql.test` -- `scautable-scalasql`: `DB.sqlTable`, `DB.sqlTableDacpac`, `DB.connection`. Also H2 only.
  - `./mill db.itest` -- Integration tests against SQL Server 2022 in Docker (Testcontainers). Needs Docker and SqlPackage (`dotnet tool install -g microsoft.sqlpackage`, or set `SQLPACKAGE`). Not part of the main CI run; `.github/workflows/dacpac-itest.yml` runs it when `db/` or `scalasql/` sources change.
  - `SCAUTABLE_UPDATE_GOLDEN=true ./mill db.itest` -- Regenerates `db/test/resources/dacpac-fixture/expected-live-schema.json` (what mssql-jdbc reports for each fixture table). Never edit that file by hand.
  - `scripts/build-fixture-dacpac.sh` -- Rebuilds the committed `Fixture.dacpac` from its SQL project after changing `db/test/resources/dacpac-fixture/**/*.sql`; `--check` fails if it is stale. Needs the .NET SDK.
- Format code:
  - `./mill mill mill.scalalib.scalafmt/` -- Format all code using scalafmt
- Generate documentation:
  - `./mill site.siteGen` -- Generate documentation site (takes 1-2 minutes cold, fast cached)

## Validation
- ALWAYS test CSV functionality after making changes to CSV parsing code
- Test both JVM and JS targets when making cross-platform changes
- Run `./mill scautable.test._` to validate all functionality
- Format code with `./mill mill.scalalib.scalafmt/` before committing and pushing
- Check that examples in `examples/` still compile after core changes

## Project Structure
```
scautable/
├── src/           -- Shared Scala source code (cross-platform)
├── src-jvm/       -- JVM-specific source code (Excel support, stats)
├── src-js/        -- JavaScript-specific source code (browser integration)
├── test/
│   ├── src/       -- Cross-platform tests (munit)
│   ├── src-jvm/   -- JVM-specific tests
│   └── resources/ -- Test data (CSV files, Excel files - 23 test files)
├── package.mill   -- Module build configuration
db/                -- scautable-db: compile-time schemas from JDBC, snapshots or a SQL Server dacpac
├── jvm/src/       -- DB macros, SchemaReader, SchemaSnapshot, DacpacReader, JdbcDecoder
├── test/          -- H2 tests; resources/dacpac-fixture holds the SQL project, Fixture.dacpac and the golden snapshot
└── itest/         -- SQL Server integration tests (Docker); unpublished
scalasql/          -- scautable-scalasql: scalasql NamedTupleTable from the same schema sources
examples/          -- Usage examples and demos
site/              -- Documentation and site generation
build.mill         -- Root build configuration
```

## Common Tasks
### Adding New CSV Tests
1. Add test CSV files to `scautable/test/resources/`
2. Create test cases in `scautable/test/src/` for cross-platform tests
3. Add JVM-specific tests in `scautable/test/src-jvm/` if needed
4. Run `./mill scautable.test._` to validate

## Code Guidelines
- Use munit for tests. Cross-platform tests go in `scautable/test/src`
- JVM-specific tests go in `scautable/test/src-jvm`
- Use Scala 3 syntax: given/using, extension methods, enum types
- Use inline methods for performance-critical code

## Key Dependencies
- Scala 3.7.2+
- Mill 1+ (requires Java 21)
- ScalaJS 1.19.0+
- Munit for testing
- scalatags for HTML generation
- OS-lib for file operations
- Apache POI for Excel support (JVM only)

## GitHub Actions CI
The project uses GitHub Actions for CI/CD:
- **Test job**: Compiles JS, JVM, and runs all tests
- **Publish job**: Publishes to Maven Central on tags
- **Site job**: Generates and deploys documentation to GitHub Pages
- All CI commands work despite local SSL issues

## Development Tips
- The library targets "small" data - tested up to 5 million rows
- CSV type inference happens at compile time
- Use `TypeInferrer.FromAllRows` for most accurate type detection
- Use `TypeInferrer.StringType` for fastest parsing when types aren't needed
- Excel support is JVM-only (uses Apache POI)
- Dacpac expectations come from a live SQL Server, never from guesswork: when changing the dacpac type mapping, regenerate the golden snapshot with `db.itest` rather than editing expected values
- `DB.connection` uses `ExactNamesConfig`: names are sent exactly as the schema reports them and quoted only when needed. Don't reintroduce scalasql's default camelCase-to-snake_case mapping
- Browser visualization features are JS-only

Answer all questions in the style of a friendly colleague that is an expert in dataframe libraries, Scala 3, and the requirements of a statistical library. Feel free to suggest popular APIs from successful libraries, e.g., Pandas, which expose clean APIs and clear functionality to consumers of this library.

## Cellar

When you need the API of a JVM dependency, use cellar. Always prefer cellar over hallucinating API signatures.

### Project-aware commands (run from project root)

For querying the current project's code and dependencies (auto-detects build tool):

    cellar get [--module <name>] <fqn>       # single symbol
    cellar list [--module <name>] <package>  # explore a package
    cellar search [--module <name>] <query>  # find by name

- Mill/sbt projects: `--module` is required (e.g. `--module lib`, `--module core`)
- scala-cli projects: `--module` is not supported (omit it)
- `--no-cache`: skip classpath cache, re-extract from build tool
- `--java-home`: override JRE classpath

### External commands (query arbitrary Maven coordinates)

For querying any published artifact by explicit coordinate:

    cellar get-external <coordinate> <fqn>       # single symbol
    cellar list-external <coordinate> <package>  # explore a package
    cellar search-external <coordinate> <query>  # find by name
    cellar get-source <coordinate> <fqn>         # source code
    cellar deps <coordinate>                     # dependency tree

Coordinates must be explicit: `group:artifact_3:version` (use `latest` for newest version).

### Workflow

1. **Don't know the package?** → `cellar search <query>` or `cellar search-external <coordinate> <query>`
2. **Know the package, not the type?** → `cellar list <package>` or `cellar list-external <coordinate> <package>`
3. **Know the type?** → `cellar get <fqn>` or `cellar get-external <coordinate> <fqn>`
4. **Need the source?** → `cellar get-source <coordinate> <fqn>`