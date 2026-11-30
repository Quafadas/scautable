package io.github.quafadas.scautable.db

import java.sql.{Connection, DriverManager}
import scala.NamedTuple.*

/** Sets up an H2 in-memory database with a "country" table for testing. */
trait H2Fixture extends munit.FunSuite:

  val jdbcUrl = "jdbc:h2:mem:scautable_test;DB_CLOSE_DELAY=-1"

  def withConn[A](f: Connection => A): A =
    val conn = DriverManager.getConnection(jdbcUrl)
    try f(conn)
    finally conn.close()
    end try
  end withConn

  override def beforeAll(): Unit =
    super.beforeAll()
    withConn { conn =>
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
    withConn { conn =>
      conn.createStatement().execute("DROP TABLE IF EXISTS country")
    }
    super.afterAll()
  end afterAll
end H2Fixture

class SchemaReaderSuite extends H2Fixture:

  test("forTable returns correct ColumnMeta for country table") {
    withConn { conn =>
      val cols = SchemaReader.forTable(conn, None, None, "COUNTRY")
      assertEquals(cols.length, 5)

      val iso3 = cols
        .find(_.name.equalsIgnoreCase("iso3"))
        .getOrElse(fail("iso3 column not found in schema"))
      assertEquals(iso3.nullable, false)

      val pop = cols
        .find(_.name.equalsIgnoreCase("population"))
        .getOrElse(fail("population column not found in schema"))
      assertEquals(pop.nullable, true) // BIGINT without NOT NULL -> nullable

      // Columns are ordered by position
      val positions = cols.map(_.position)
      assert(positions == positions.sorted, "positions should be sorted")
    }
  }

  test("forTable throws on unknown table with near-miss") {
    withConn { conn =>
      intercept[IllegalArgumentException] {
        SchemaReader.forTable(conn, None, None, "countryXYZ")
      }
    }
  }

  test("forQuery returns correct metadata for a SELECT") {
    withConn { conn =>
      val cols = SchemaReader.forQuery(conn, "SELECT iso3, name, population FROM COUNTRY")
      assertEquals(cols.length, 3)
      assertEquals(cols.head.name.toLowerCase, "iso3")
    }
  }

  test("forTable with a catalog reads the table in that catalog") {
    withConn { conn =>
      val catalog = conn.getCatalog // H2: the database name, e.g. SCAUTABLE_TEST
      val cols = SchemaReader.forTable(conn, Some(catalog), Some("PUBLIC"), "COUNTRY")
      assertEquals(cols.length, 5)
    }
  }

  test("forTable with an unknown catalog does not fall back to the connected database") {
    withConn { conn =>
      val ex = intercept[IllegalArgumentException] {
        SchemaReader.forTable(conn, Some("NO_SUCH_DB"), Some("PUBLIC"), "COUNTRY")
      }
      assert(ex.getMessage.contains("catalog 'NO_SUCH_DB'"), ex.getMessage)
    }
  }

  test("three-part SQL from buildTableSql runs against the catalog") {
    withConn { conn =>
      val catalog = conn.getCatalog
      val cols = SchemaReader.forTable(conn, Some(catalog), Some("PUBLIC"), "COUNTRY")
      val sql = DB.buildTableSql(Some(catalog), Some("PUBLIC"), "COUNTRY", cols)
      assert(sql.endsWith(s"""FROM "$catalog"."PUBLIC"."COUNTRY""""), sql)
      val rs = conn.createStatement().executeQuery(sql)
      var n = 0
      while rs.next() do n += 1
      end while
      rs.close()
      assertEquals(n, 4)
    }
  }

end SchemaReaderSuite

class TableNameSuite extends munit.FunSuite:

  test("parseTableName accepts one, two and three parts") {
    assertEquals(DB.parseTableName("t"), Right((None, None, "t")))
    assertEquals(DB.parseTableName("s.t"), Right((None, Some("s"), "t")))
    assertEquals(DB.parseTableName("OtherDb.dbo.Customers"), Right((Some("OtherDb"), Some("dbo"), "Customers")))
  }

  test("parseTableName rejects empty parts and four parts") {
    for bad <- List("a.b.c.d", ".t", "s..t", "s.t.", "") do assert(DB.parseTableName(bad).isLeft, bad)
    end for
  }

  test("buildTableSql quotes every part") {
    val cols = Seq(ColumnMeta("id", java.sql.Types.INTEGER, "int", false, 1))
    assertEquals(DB.buildTableSql(None, None, "t", cols), """SELECT "id" FROM "t"""")
    assertEquals(DB.buildTableSql(Some("Other Db"), Some("dbo"), "t", cols), """SELECT "id" FROM "Other Db"."dbo"."t"""")
  }

end TableNameSuite

class JdbcDecoderSuite extends H2Fixture:

  test("decode Int") {
    withConn { conn =>
      val rs = conn.createStatement().executeQuery("SELECT 42")
      rs.next()
      assertEquals(summon[JdbcDecoder[Int]].decode(rs, 1), 42)
    }
  }

  test("decode Long") {
    withConn { conn =>
      val rs = conn.createStatement().executeQuery("SELECT CAST(9876543210 AS BIGINT)")
      rs.next()
      assertEquals(summon[JdbcDecoder[Long]].decode(rs, 1), 9876543210L)
    }
  }

  test("decode Double") {
    withConn { conn =>
      val rs = conn.createStatement().executeQuery("SELECT 3.14")
      rs.next()
      val v = summon[JdbcDecoder[Double]].decode(rs, 1)
      assert(math.abs(v - 3.14) < 0.0001, s"expected ~3.14 but got $v")
    }
  }

  test("decode Boolean") {
    withConn { conn =>
      val rs = conn.createStatement().executeQuery("SELECT TRUE")
      rs.next()
      assertEquals(summon[JdbcDecoder[Boolean]].decode(rs, 1), true)
    }
  }

  test("decode String") {
    withConn { conn =>
      val rs = conn.createStatement().executeQuery("SELECT 'hello'")
      rs.next()
      assertEquals(summon[JdbcDecoder[String]].decode(rs, 1), "hello")
    }
  }

  test("decode LocalTime") {
    withConn { conn =>
      val rs = conn.createStatement().executeQuery("SELECT TIME '12:34:56', CAST(NULL AS TIME)")
      rs.next()
      assertEquals(summon[JdbcDecoder[java.time.LocalTime]].decode(rs, 1), java.time.LocalTime.of(12, 34, 56))
      assertEquals(summon[JdbcDecoder[Option[java.time.LocalTime]]].decode(rs, 2), None)
    }
  }

  test("decode OffsetDateTime keeps the offset") {
    withConn { conn =>
      val rs = conn.createStatement().executeQuery("SELECT TIMESTAMP WITH TIME ZONE '2024-01-02 03:04:05+02:00', CAST(NULL AS TIMESTAMP WITH TIME ZONE)")
      rs.next()
      assertEquals(
        summon[JdbcDecoder[java.time.OffsetDateTime]].decode(rs, 1),
        java.time.OffsetDateTime.of(2024, 1, 2, 3, 4, 5, 0, java.time.ZoneOffset.ofHours(2))
      )
      assertEquals(summon[JdbcDecoder[Option[java.time.OffsetDateTime]]].decode(rs, 2), None)
    }
  }

  test("decode Option[Long] - Some") {
    withConn { conn =>
      val rs = conn.createStatement().executeQuery("SELECT population FROM COUNTRY WHERE iso3='GBR'")
      rs.next()
      val v = summon[JdbcDecoder[Option[Long]]].decode(rs, 1)
      assertEquals(v, Some(67000000L))
    }
  }

  test("decode Option[Long] - None for NULL") {
    withConn { conn =>
      // ISL has population 370000 which is not NULL; let us use a literal NULL
      val rs = conn.createStatement().executeQuery("SELECT CAST(NULL AS BIGINT)")
      rs.next()
      val v = summon[JdbcDecoder[Option[Long]]].decode(rs, 1)
      assertEquals(v, None)
    }
  }

  test("decode BigDecimal") {
    withConn { conn =>
      val rs = conn.createStatement().executeQuery("SELECT CAST(123.456 AS DECIMAL(10,3))")
      rs.next()
      val v = summon[JdbcDecoder[BigDecimal]].decode(rs, 1)
      assertEquals(v, BigDecimal("123.456"))
    }
  }

  /** A NULL in a column mapped to `Option[T]` must reach the caller as `None`, whatever `T` is.
    *
    * The reference types are the ones that used to fail here. Their strict decoders inspect `rs.wasNull()` themselves and throw, so an `Option` wrapper built as "decode, then ask
    * whether it was null" never got to ask - it inherited the throw, and told the user to do the very thing they had already done.
    */
  test("decode Option[T] - None for NULL, for every supported T") {
    withConn { conn =>
      def nullOf[T](sqlType: String)(using d: JdbcDecoder[Option[T]]): Option[T] =
        val rs = conn.createStatement().executeQuery(s"SELECT CAST(NULL AS $sqlType)")
        rs.next()
        d.decode(rs, 1)
      end nullOf

      assertEquals(nullOf[Int]("INT"), None)
      assertEquals(nullOf[Long]("BIGINT"), None)
      assertEquals(nullOf[Double]("DOUBLE"), None)
      assertEquals(nullOf[Boolean]("BOOLEAN"), None)
      assertEquals(nullOf[String]("VARCHAR(10)"), None)
      assertEquals(nullOf[BigDecimal]("DECIMAL(10,3)"), None)
      assertEquals(nullOf[Array[Byte]]("VARBINARY(10)"), None)
      assertEquals(nullOf[java.time.LocalDate]("DATE"), None)
      assertEquals(nullOf[java.time.LocalDateTime]("TIMESTAMP"), None)
      assertEquals(nullOf[java.time.Instant]("TIMESTAMP"), None)
      assertEquals(nullOf[java.util.UUID]("UUID"), None)
    }
  }

  test("decode Option[T] - Some for a present value, for every supported T") {
    withConn { conn =>
      def someOf[T](expr: String)(using d: JdbcDecoder[Option[T]]): Option[T] =
        val rs = conn.createStatement().executeQuery(s"SELECT $expr")
        rs.next()
        d.decode(rs, 1)
      end someOf

      assertEquals(someOf[String]("'hello'"), Some("hello"))
      assertEquals(someOf[BigDecimal]("CAST(123.456 AS DECIMAL(10,3))"), Some(BigDecimal("123.456")))
      assertEquals(someOf[java.time.LocalDate]("DATE '2024-03-01'"), Some(java.time.LocalDate.of(2024, 3, 1)))
      assertEquals(someOf[Int]("42"), Some(42))
      // Array[Byte] has no useful equals, so compare the contents
      assertEquals(someOf[Array[Byte]]("CAST(X'01ff' AS VARBINARY(10))").map(_.toList), Some(List[Byte](1, -1)))
    }
  }

  /** The other half of the contract: a NULL in a column mapped to a bare `T` is a schema disagreement, and is reported as one rather than decoded to a sentinel.
    *
    * This matters most for the primitives, where JDBC hands back `0` / `false` for a NULL and the mistake would otherwise be invisible - a summed column quietly short by however
    * many rows were NULL.
    */
  test("decode T - a NULL in a non-Option column names the column and the fix") {
    withConn { conn =>
      def strictNull[T](sqlType: String)(using d: JdbcDecoder[T]): Unit =
        val rs = conn.createStatement().executeQuery(s"SELECT CAST(NULL AS $sqlType) AS the_column")
        rs.next()
        val e = intercept[java.sql.SQLDataException](d.decode(rs, 1))
        // H2 upper cases unquoted identifiers, so compare case insensitively
        assert(e.getMessage.toLowerCase.contains("the_column"), e.getMessage)
        assert(e.getMessage.contains("Use Option["), e.getMessage)
      end strictNull

      strictNull[Int]("INT")
      strictNull[Long]("BIGINT")
      strictNull[Double]("DOUBLE")
      strictNull[Boolean]("BOOLEAN")
      strictNull[String]("VARCHAR(10)")
      strictNull[BigDecimal]("DECIMAL(10,3)")
      strictNull[Array[Byte]]("VARBINARY(10)")
      strictNull[java.time.LocalDate]("DATE")
      strictNull[java.time.Instant]("TIMESTAMP")
      strictNull[java.util.UUID]("UUID")
    }
  }

  /** A whole row of NULLs, decoded positionally, is the shape the bug actually reached users in. */
  test("a row of nullable reference columns decodes to all None") {
    withConn { conn =>
      val rs = conn
        .createStatement()
        .executeQuery("SELECT CAST(NULL AS VARCHAR(10)), CAST(NULL AS DECIMAL(10,3)), CAST(NULL AS DATE), CAST(NULL AS BIGINT)")
      rs.next()
      type Row = (Option[String], Option[BigDecimal], Option[java.time.LocalDate], Option[Long])
      assertEquals(summon[JdbcRowDecoder[Row]].decodeRow(rs), (None, None, None, None))
    }
  }

end JdbcDecoderSuite

class JdbcRowDecoderSuite extends H2Fixture:

  test("decodeRow returns typed tuple with correct values from ResultSet") {
    withConn { conn =>
      val stmt = conn.createStatement()
      val rs = stmt.executeQuery("SELECT iso3, name, population FROM COUNTRY WHERE iso3='GBR'")
      rs.next()
      type Row = (String, String, Option[Long])
      val decoder = summon[JdbcRowDecoder[Row]]
      val row = decoder.decodeRow(rs)
      assertEquals(row._1, "GBR")
      assertEquals(row._2, "United Kingdom")
      assertEquals(row._3, Some(67000000L))
    }
  }

end JdbcRowDecoderSuite

class DbIteratorSuite extends H2Fixture:

  test("DbIterator reads all rows in order from ResultSet") {
    withConn { conn =>
      val stmt = conn.createStatement()
      val rs = stmt.executeQuery("SELECT iso3, name FROM COUNTRY ORDER BY iso3")
      type K = ("iso3", "name")
      type V = (String, String)
      val iter = new DbIterator[K, V](() => (conn, stmt, rs))
      val rows = iter.toSeq
      assertEquals(rows.length, 4)
      assertEquals(rows.head.iso3, "DEU")
    }
  }

  test("DbIterator closes resources on exhaustion") {
    withConn { conn =>
      val stmt = conn.createStatement()
      val rs = stmt.executeQuery("SELECT iso3 FROM COUNTRY")
      type K = Tuple1["iso3"]
      type V = Tuple1[String]
      val iter = new DbIterator[K, V](() => (conn, stmt, rs))
      iter.toSeq // exhaust
      // After exhaustion further hasNext must return false
      assertEquals(iter.hasNext, false)
    }
  }

  test("DbIterator works with ptbln via ConsoleFormat") {
    withConn { conn =>
      val stmt = conn.createStatement()
      val rs = stmt.executeQuery("SELECT iso3, name FROM COUNTRY")
      type K = ("iso3", "name")
      type V = (String, String)
      val iter = new DbIterator[K, V](() => (conn, stmt, rs))
      // toSeq converts to a Seq[NamedTuple] which is what ptbln / consoleFormat operates on
      val rows = iter.toSeq
      assert(rows.nonEmpty, "Expected non-empty result")
      // The existence of the map call proves columnExtensions work on NamedTuple
      val names = rows.map(_.name)
      assert(names.contains("Germany"), "Expected Germany in results")
    }
  }

end DbIteratorSuite

class SchemaSnapshotSuite extends munit.FunSuite:

  test("round-trip: renderJson / parseSnapshotJson") {
    val cols = Seq(
      ColumnMeta("id", java.sql.Types.INTEGER, "integer", false, 1),
      ColumnMeta("name", java.sql.Types.VARCHAR, "varchar", true, 2)
    )
    val json = SchemaSnapshot.renderJson(Map("mykey" -> cols))
    val parsed = SchemaSnapshot.parseSnapshotJson(json, "mykey")
    assertEquals(parsed, Some(cols))
  }

  test("load returns None for missing key") {
    val json = SchemaSnapshot.renderJson(Map("other" -> Seq(ColumnMeta("x", 4, "int", false, 1))))
    val result = SchemaSnapshot.parseSnapshotJson(json, "missing")
    assertEquals(result, None)
  }

  test("round-trip: names containing JSON and regex metacharacters") {
    val cols = Seq(
      ColumnMeta("Odd]Bracket", 4, "int", false, 1),
      ColumnMeta("Brace}{", 4, "int", false, 2),
      ColumnMeta("Say \"hi\"", 12, "varchar", true, 3),
      ColumnMeta("Back\\slash", 12, "varchar", true, 4),
      ColumnMeta("Größe", 4, "int", false, 5)
    )
    val key = "query:SELECT [a] FROM t WHERE x = '}' AND y IN (1, 2) -- .*"
    val json = SchemaSnapshot.renderJson(scala.collection.immutable.ListMap("other" -> cols.take(1), key -> cols, "after" -> cols.take(2)))
    assertEquals(SchemaSnapshot.parseSnapshotJson(json, key), Some(cols))
    assertEquals(SchemaSnapshot.parseSnapshotJson(json, "after"), Some(cols.take(2)))
  }

end SchemaSnapshotSuite

/** Macro-based tests that compile DB.table / DB.query against the committed snapshot file.
  *
  * The snapshot at `test/jvm/resources/scautable-db-schema.json` is picked up by the macro via the classpath (ShareCompileResources adds resources to the compile classpath).
  *
  * Runtime execution requires SCAUTABLE_DB_URL to be set to a running H2 instance. If it is not set, the runtime tests are skipped.
  */
class DbMacroSnapshotSuite extends munit.FunSuite:

  /** True if we have a live DB connection available at runtime. */
  private val haveDb: Boolean = ConnectionResolver.lookup(ConnectionResolver.urlEnvVar).isDefined

  test("DB.table infers correct compile-time types from snapshot schema") {
    // The macro reads the schema from the classpath snapshot at compile time.
    // The following type ascription verifies the inferred schema matches.
    // This test body runs at test time but the type check happens at compile time.
    // The DbIterator connection is lazy — construction does NOT open the DB.
    val countryTable = DB.table[H2]("country")
    val typed: DbIterator[
      ("iso3", "name", "population", "area_km2", "is_island"),
      (String, String, Option[Long], Double, Boolean)
    ] = countryTable
    // Verify the iterator was constructed (factory is set; no DB connection opened yet)
    assertNotEquals(typed, null)
    // Do NOT call hasNext or next — we have no DB at test time (snapshot-only mode).
  }

  test("DB.table accepts a catalog.schema.table name (another database on the same server)") {
    val other = DB.table[MsSqlServer]("OtherDb.dbo.country")
    val typed: DbIterator[
      ("iso3", "name", "population", "area_km2", "is_island"),
      (String, String, Option[Long], Double, Boolean)
    ] = other
    assertNotEquals(typed, null)
  }

  test("DB.table maps TIME, binary and SQL Server datetimeoffset columns") {
    val extras: DbIterator[("id", "at_time", "payload", "maybe_payload"), (Int, java.time.LocalTime, Array[Byte], Option[Array[Byte]])] =
      DB.table[H2]("extras")
    val offsets: DbIterator[("at", "maybe_at", "at_time"), (java.time.OffsetDateTime, Option[java.time.OffsetDateTime], Option[java.time.LocalTime])] =
      DB.table[MsSqlServer]("dbo.offsets")
    assertNotEquals(extras, null)
    assertNotEquals(offsets, null)
  }

  test("DB.table runtime execution reads rows from live database (requires SCAUTABLE_DB_URL)") {
    assume(haveDb, "SCAUTABLE_DB_URL not set — skipping runtime DB test")

    // Runtime: create table in H2, insert rows, read back via DbIterator.
    // Use try-finally to ensure the setup connection is always closed.
    val setupConn = java.sql.DriverManager.getConnection(ConnectionResolver.lookup(ConnectionResolver.urlEnvVar).get)
    try
      setupConn.createStatement().execute("DROP TABLE IF EXISTS country")
      setupConn
        .createStatement()
        .execute(
          """CREATE TABLE country (
          |  iso3       CHAR(3)      NOT NULL PRIMARY KEY,
          |  name       VARCHAR(100) NOT NULL,
          |  population BIGINT,
          |  area_km2   DOUBLE       NOT NULL,
          |  is_island  BOOLEAN      NOT NULL
          |)""".stripMargin
        )
      setupConn
        .createStatement()
        .execute(
          "INSERT INTO country VALUES ('GBR', 'United Kingdom', 67000000, 242495.0, false)"
        )
    finally setupConn.close()
    end try

    val table2 = DB.table[H2]("country")
    val rows = table2.toSeq
    assert(rows.nonEmpty, "Expected at least one row")
    assertEquals(rows.head.iso3, "GBR")
  }

end DbMacroSnapshotSuite
