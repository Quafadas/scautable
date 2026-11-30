package io.github.quafadas.scautable.scalasql

import scalasql.H2Dialect
import scalasql.H2Dialect.*
import scalasql.DbClient
import java.sql.DriverManager
import scala.NamedTuple.*
import io.github.quafadas.scautable.db.H2 as ScautableH2

/** Sets up an H2 in-memory database with a "country" table for scalasql tests. */
trait H2FixtureScalasql extends munit.FunSuite:

  val jdbcUrl = "jdbc:h2:mem:scautable_scalasql_test;DB_CLOSE_DELAY=-1"

  def withConn[A](f: java.sql.Connection => A): A =
    val conn = DriverManager.getConnection(jdbcUrl)
    try f(conn)
    finally conn.close()
    end try
  end withConn

  /** A scalasql DbClient using the test H2 database.
    *
    * Configuration: identity columnNameMapper so exact DB column names are preserved.
    */
  lazy val dbClient: DbClient.Connection =
    DbClient.Connection(
      java.sql.DriverManager.getConnection(jdbcUrl, "", ""),
      new scalasql.Config:
        override def columnNameMapper(v: String): String = v
        override def tableNameMapper(v: String): String = v
        override def logSql(sql: String, file: String, line: Int): Unit = ()
    )(using H2Dialect)

  lazy val db = dbClient.getAutoCommitClientConnection

  override def beforeAll(): Unit =
    super.beforeAll()
    withConn { conn =>
      conn.createStatement().execute("DROP TABLE IF EXISTS country")
      conn
        .createStatement()
        .execute(
          """CREATE TABLE IF NOT EXISTS country (
            |  iso3       CHAR(3)      NOT NULL,
            |  name       VARCHAR(100) NOT NULL,
            |  population BIGINT,
            |  area_km2   DOUBLE       NOT NULL,
            |  is_island  BOOLEAN      NOT NULL
            |)""".stripMargin
        )
      conn
        .createStatement()
        .execute(
          """INSERT INTO country (iso3, name, population, area_km2, is_island) VALUES
            |  ('GBR', 'United Kingdom',  67000000, 242495.0, false),
            |  ('ISL', 'Iceland',            370000,  103000.0, true),
            |  ('NZL', 'New Zealand',       5000000,  268000.0, true),
            |  ('DEU', 'Germany',          83000000,  357114.0, false)
            |""".stripMargin
        )
    }
  end beforeAll

  override def afterAll(): Unit =
    db.close()
    withConn { conn =>
      conn.createStatement().execute("DROP TABLE IF EXISTS country")
    }
    super.afterAll()
  end afterAll
end H2FixtureScalasql

// ---------------------------------------------------------------------------
// Phase 2 spike: hard-coded country table
// Risk coverage:
//   R1 — TableQueryable works (now via NTQueryableRow, no <: Product bound)
//   R2 — Generic combinators: select, filter, map, sortBy, take, drop
//   R3 — Write path: insert.values, update, delete
//   R4 — Identifier fidelity: exact DB column names, no camelCase mapping
//   R6 — Arity: 25-column table
// ---------------------------------------------------------------------------

class NamedTupleTableSuite extends H2FixtureScalasql:

  // Hard-coded table object — Phase 2 spike (no macro)
  type CountryNames = ("iso3", "name", "population", "area_km2", "is_island")
  type CountryVals = (String, String, Option[Long], Double, Boolean)

  object country extends NamedTupleTable[CountryNames, CountryVals]("country")

  // --- R1: basic select ---

  test("R1: select all returns 4 rows") {
    val rows = db.run(country.select)
    assertEquals(rows.length, 4)
  }

  test("R1: row fields accessible by name") {
    val rows = db.run(country.select)
    val firstIso: String = rows.head.iso3
    val firstPop: Option[Long] = rows.head.population
    assert(firstIso.nonEmpty, "iso3 should be non-empty")
    assert(firstPop.isDefined || firstPop.isEmpty, "population can be Some or None")
  }

  // --- R2: generic combinators ---

  test("R2: filter by boolean column") {
    val islands = db.run(country.select.filter(_.is_island === true))
    assertEquals(islands.length, 2)
    assert(islands.forall(_.is_island), "all rows should have is_island = true")
  }

  test("R2: filter by String column") {
    val result = db.run(country.select.filter(_.iso3 === "GBR"))
    assertEquals(result.length, 1)
    assertEquals(result.head.name, "United Kingdom")
  }

  test("R2: filter by nullable Long column (Option[Long])") {
    val result = db.run(country.select.filter(_.population.get > 1_000_000L))
    assert(result.nonEmpty)
    assert(result.forall(_.population.exists(_ > 1_000_000L)))
  }

  test("R2: map to single column projection") {
    val result = db.run(country.select.map(c => c.name))
    assertEquals(result.length, 4)
    assert(result.contains("Germany"), s"Expected Germany in $result")
  }

  test("R2: sortBy + take") {
    val result = db.run(country.select.sortBy(_.iso3).take(2))
    assertEquals(result.length, 2)
    assertEquals(result.head.iso3, "DEU") // DEU is first alphabetically
  }

  test("db.stream writes straight to CSV via writeCsvGenerator") {
    import io.github.quafadas.scautable.CSVWriterExtensions.*
    val out = db
      .stream(country.select.filter(_.is_island === true).sortBy(_.iso3))
      .writeCsvGenerator(path = Some(os.temp(suffix = ".csv")))
    assertEquals(
      os.read(out),
      "iso3,name,population,area_km2,is_island\nISL,Iceland,370000,103000.0,true\nNZL,New Zealand,5000000,268000.0,true\n"
    )
  }

  // --- R3: write path ---

  test("R3: insert.columns then select") {
    db.run(
      country.insert.columns(
        _.iso3 := "AUS",
        _.name := "Australia",
        _.population := Some(26_000_000L),
        _.area_km2 := 7_692_024.0,
        _.is_island := true
      )
    )
    val result = db.run(country.select.filter(_.iso3 === "AUS"))
    assertEquals(result.length, 1)
    assertEquals(result.head.name, "Australia")
    // cleanup
    db.run(country.delete(_.iso3 === "AUS"))
  }

  test("R3: update single column") {
    db.run(country.update(_.iso3 === "ISL").set(_.population := Some(400_000L)))
    val result = db.run(country.select.filter(_.iso3 === "ISL"))
    assertEquals(result.head.population, Some(400_000L))
    // restore
    db.run(country.update(_.iso3 === "ISL").set(_.population := Some(370_000L)))
  }

  test("R3: delete with filter") {
    db.run(
      country.insert.columns(
        _.iso3 := "TST",
        _.name := "TestLand",
        _.population := None,
        _.area_km2 := 1.0,
        _.is_island := false
      )
    )
    val countBefore = db.run(country.select).length
    db.run(country.delete(_.iso3 === "TST"))
    val countAfter = db.run(country.select).length
    assertEquals(countAfter, countBefore - 1)
  }

  // --- R4: identifier fidelity ---

  test("R4: underscore column names preserved (area_km2, is_island)") {
    val result = db.run(country.select)
    assert(result.nonEmpty)
    assert(result.exists(_.area_km2 > 0.0), "area_km2 field should be accessible and non-zero")
    assert(result.exists(_.is_island), "is_island field should be accessible")
  }

  // --- R6: arity check ---

  test("R6: 25-column table compiles and reads correctly") {
    withConn { conn =>
      conn.createStatement().execute("DROP TABLE IF EXISTS wide")
      conn
        .createStatement()
        .execute(
          """CREATE TABLE wide (
          |  c01 INT, c02 INT, c03 INT, c04 INT, c05 INT,
          |  c06 INT, c07 INT, c08 INT, c09 INT, c10 INT,
          |  c11 INT, c12 INT, c13 INT, c14 INT, c15 INT,
          |  c16 INT, c17 INT, c18 INT, c19 INT, c20 INT,
          |  c21 INT, c22 INT, c23 INT, c24 INT, c25 INT
          |)""".stripMargin
        )
      conn
        .createStatement()
        .execute(
          "INSERT INTO wide VALUES (1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,21,22,23,24,25)"
        )
    }
    type WN = (
        "c01",
        "c02",
        "c03",
        "c04",
        "c05",
        "c06",
        "c07",
        "c08",
        "c09",
        "c10",
        "c11",
        "c12",
        "c13",
        "c14",
        "c15",
        "c16",
        "c17",
        "c18",
        "c19",
        "c20",
        "c21",
        "c22",
        "c23",
        "c24",
        "c25"
    )
    type WV = (Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int, Int)
    object wide extends NamedTupleTable[WN, WV]("wide")
    val rows = db.run(wide.select)
    assertEquals(rows.length, 1)
    assertEquals(rows.head.c01, 1)
    assertEquals(rows.head.c25, 25)
    withConn(conn => conn.createStatement().execute("DROP TABLE IF EXISTS wide"))
  }

end NamedTupleTableSuite

// ---------------------------------------------------------------------------
// Phase 3: DB.sqlTable macro test (uses committed snapshot for compile-time schema)
// ---------------------------------------------------------------------------

class DbSqlTableSuite extends H2FixtureScalasql:
  import io.github.quafadas.scautable.db.DB
  import io.github.quafadas.scautable.db.H2 as DbH2

  // The macro reads schema from the classpath snapshot at compile time.
  // This import makes `DB.sqlTable` extension available:
  // (it's defined in DBExtension.scala in this same package)

  test("DB.sqlTable compile-time types match expected schema") {
    // macro expands at compile time using the snapshot; constructing the table never connects
    val countries = DB.sqlTable[DbH2]("country")
    val liveDb = DB.connection[DbH2]
    // Verify compile-time type ascription
    val typed: NamedTupleTable[
      ("iso3", "name", "population", "area_km2", "is_island"),
      (String, String, Option[Long], Double, Boolean)
    ] = countries
    assertNotEquals(typed, null)
    assertNotEquals(liveDb, null)
  }

  test("DB.sqlTable maps binary columns to geny.Bytes, TIME and datetimeoffset to java.time") {
    val extras: NamedTupleTable[("id", "at_time", "payload", "maybe_payload"), (Int, java.time.LocalTime, geny.Bytes, Option[geny.Bytes])] =
      DB.sqlTable[DbH2]("extras")
    val offsets: NamedTupleTable[("at", "maybe_at", "at_time"), (java.time.OffsetDateTime, Option[java.time.OffsetDateTime], Option[java.time.LocalTime])] =
      DB.sqlTable[DbH2]("dbo.offsets")
    assertNotEquals(offsets, null)

    withConn { conn =>
      conn.createStatement().execute("DROP TABLE IF EXISTS extras")
      conn.createStatement().execute("CREATE TABLE extras (id INTEGER NOT NULL, at_time TIME NOT NULL, payload VARBINARY(16) NOT NULL, maybe_payload VARBINARY(16))")
      conn.createStatement().execute("INSERT INTO extras VALUES (1, TIME '12:34:56', X'CAFE', NULL)")
    }
    try
      val rows = db.run(extras.select)
      assertEquals(rows.length, 1)
      assertEquals(rows.head.at_time, java.time.LocalTime.of(12, 34, 56))
      assertEquals(rows.head.payload.array.toSeq, Seq(0xca.toByte, 0xfe.toByte))
      assertEquals(rows.head.maybe_payload, None)
    finally withConn(_.createStatement().execute("DROP TABLE IF EXISTS extras"))
    end try
  }

  test("DB.sqlTable runtime execution (requires SCAUTABLE_DB_URL)") {
    assume(sys.env.contains("SCAUTABLE_DB_URL"), "SCAUTABLE_DB_URL not set — skipping")
    val countries = DB.sqlTable[DbH2]("country")
    val liveDb = DB.connection[DbH2]
    val rows = liveDb.run(countries.select)
    assert(rows.nonEmpty, "Expected rows from runtime DB")
  }

  test("DB.sqlTable accepts catalog.schema.table and renders it qualified") {
    val other = DB.sqlTable[DbH2]("OtherDb.dbo.country")
    assertEquals(other.ntSchema, "OtherDb.dbo")
    assertEquals(other.ntName, "country")
    val sql = dbClient.renderSql(other.select)
    assert(sql.contains("FROM OtherDb.dbo.\""), sql) // qualifier verbatim, table escaped by the dialect
  }

  test("a catalog-qualified NamedTupleTable reads rows over the same connection") {
    val catalog = withConn(_.getCatalog) // H2: the database name
    object qualified
        extends NamedTupleTable[("iso3", "name", "population", "area_km2", "is_island"), (String, String, Option[Long], Double, Boolean)](
          "COUNTRY",
          s"$catalog.PUBLIC"
        )
    assertEquals(db.run(qualified.select).length, 4)
  }

end DbSqlTableSuite

// ---------------------------------------------------------------------------
// FlavourDialect resolution: each DbFlavour marker resolves to the expected
// scalasql dialect object.
// ---------------------------------------------------------------------------

class FlavourDialectSuite extends munit.FunSuite:
  import io.github.quafadas.scautable.db.{H2 as DbH2, Postgres as DbPostgres, MsSqlServer as DbMsSqlServer}

  test("H2 flavour resolves to scalasql.H2Dialect") {
    assertEquals(summon[FlavourDialect[DbH2]].dialect, scalasql.H2Dialect)
  }

  test("Postgres flavour resolves to scalasql.PostgresDialect") {
    assertEquals(summon[FlavourDialect[DbPostgres]].dialect, scalasql.PostgresDialect)
  }

  test("MsSqlServer flavour resolves to scalasql.MsSqlDialect") {
    assertEquals(summon[FlavourDialect[DbMsSqlServer]].dialect, scalasql.MsSqlDialect)
  }
end FlavourDialectSuite

// ---------------------------------------------------------------------------
// DB.sqlTableDacpac: schema from the committed fixture dacpac, no connection.
// ---------------------------------------------------------------------------

class DbSqlTableDacpacSuite extends H2FixtureScalasql:
  import io.github.quafadas.scautable.db.DB
  import io.github.quafadas.scautable.db.MsSqlServer as DbMsSqlServer

  test("DB.sqlTableDacpac infers names and scalasql column types") {
    val binary: NamedTupleTable[
      ("BinaryCol", "VarBinaryCol", "VarBinaryMaxCol", "ImageCol", "UniqueIdentifierCol", "RowVersionCol"),
      (geny.Bytes, geny.Bytes, geny.Bytes, geny.Bytes, String, geny.Bytes)
    ] = DB.sqlTableDacpac[DbMsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "BinaryTypes")
    val temporal: NamedTupleTable[
      ("DateCol", "TimeCol", "DateTimeCol", "DateTime2Col", "SmallDateTimeCol", "DateTimeOffsetCol"),
      (java.time.LocalDate, java.time.LocalTime, java.time.LocalDateTime, java.time.LocalDateTime, java.time.LocalDateTime, java.time.OffsetDateTime)
    ] = DB.sqlTableDacpac[DbMsSqlServer](
      "db/test/resources/dacpac-fixture/Fixture.dacpac",
      "TemporalTypes",
      "bc88b6134fc0610c5ca2f332cb881c545c75120a5528c27e52be799b1a73e5d5"
    )
    assert(binary != null && temporal != null)
  }

  test("DB.sqlTableDacpac qualifies the table with its schema as the dacpac spells it") {
    val orders = DB.sqlTableDacpac[DbMsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "SALES.orders")
    assertEquals(orders.ntSchema, "sales")
    assertEquals(orders.ntName, "Orders")
    val identity = DB.sqlTableDacpac[DbMsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "IdentityTable")
    assertEquals(identity.ntSchema, "dbo")
  }

  test("DB.sqlTableDacpac reports dacpac errors at compile time") {
    val errors = scala.compiletime.testing.typeCheckErrors(
      """DB.sqlTableDacpac[DbMsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "IdentityTable", "0000")"""
    )
    assert(errors.exists(_.message.contains("has changed since this code was generated")), errors.map(_.message).mkString("\n"))
  }

end DbSqlTableDacpacSuite

class ExactNamesConfigSuite extends munit.FunSuite:
  import io.github.quafadas.scautable.db.{DB, MsSqlServer as DbMsSqlServer}
  import scalasql.MsSqlDialect.*

  private val msSql = new ExactNamesConfig(summon[FlavourDialect[DbMsSqlServer]].quoteIdentifier)

  test("plain names pass through unchanged, including camelCase") {
    assertEquals(msSql.columnNameMapper("AliasTypes"), "AliasTypes")
    assertEquals(msSql.tableNameMapper("AliasTypes"), "AliasTypes")
    assertEquals(msSql.columnNameMapper("area_km2"), "area_km2")
    assertEquals(msSql.renderColumnLabel(Seq("iso3")), "iso3")
  }

  test("names that are not plain identifiers, or are reserved, are quoted in the dialect's style") {
    assertEquals(msSql.columnNameMapper("Order Id"), "[Order Id]")
    assertEquals(msSql.columnNameMapper("Select"), "[Select]")
    assertEquals(msSql.columnNameMapper("Odd]Bracket"), "[Odd]]Bracket]")
    assertEquals(msSql.columnNameMapper("Größe"), "[Größe]")
    val h2 = new ExactNamesConfig(summon[FlavourDialect[io.github.quafadas.scautable.db.H2]].quoteIdentifier)
    assertEquals(h2.columnNameMapper("Say \"hi\""), "\"Say \"\"hi\"\"\"")
  }

  test("select labels are quoted as a whole after scalasql's own prefixing") {
    assertEquals(msSql.renderColumnLabel(Seq("Order Id")), "[Order Id]")
    assertEquals(msSql.renderColumnLabel(Seq("1st")), "res_1st")
    assertEquals(msSql.renderColumnLabel(Nil), "res")
  }

  test("rendered SQL for a table whose columns need quoting") {
    val t = DB.sqlTableDacpac[DbMsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "QuotedNames")
    val conn = java.sql.DriverManager.getConnection("jdbc:h2:mem:render")
    val client = scalasql.DbClient.Connection(conn, msSql)(using scalasql.MsSqlDialect)
    try
      assertNoDiff(
        client.renderSql(t.select.filter(_.Select === "a")),
        "SELECT QuotedNames0.[Order Id] AS [Order Id], QuotedNames0.[Select] AS [Select], QuotedNames0.[Odd]]Bracket] AS [Odd]]Bracket], " +
          "QuotedNames0.[Größe] AS [Größe] FROM dbo.[QuotedNames] QuotedNames0 WHERE (QuotedNames0.[Select] = ?)"
      )
    finally conn.close()
    end try
  }

end ExactNamesConfigSuite
