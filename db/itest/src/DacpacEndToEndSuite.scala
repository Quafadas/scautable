package io.github.quafadas.scautable.db

import java.time.{LocalDate, LocalDateTime, LocalTime, OffsetDateTime, ZoneOffset}

import scalasql.MsSqlDialect.*

import io.github.quafadas.scautable.scalasql.*

/** Types from the fixture dacpac, rows from a live SQL Server with that dacpac published.
  *
  * Schema parity (GoldenSnapshotSuite) shows the dacpac and the server agree on `ColumnMeta`. This suite shows the types that `ColumnMeta` produces actually decode real rows,
  * through both `DB.tableDacpac` and scalasql's `DB.sqlTableDacpac`, and that the SQL each generates runs on SQL Server.
  *
  * Every fixture table is covered except `ComputedColumn` (rejected by the reader) and `OtherTypes` (`sql_variant` has no Scala type); `DacpacMacroSuite` checks both errors.
  */
class DacpacEndToEndSuite extends munit.FunSuite:

  private val server = new SqlServerFixture
  override def munitFixtures = Seq(server)

  private lazy val db = DB.connection[MsSqlServer]

  private val inserts = Seq(
    "INSERT INTO dbo.AliasTypes VALUES (1, 'XS123', 'XS456', NULL, N'sys')",
    "INSERT INTO dbo.BigIntIdentity (Label) VALUES ('big')",
    "INSERT INTO dbo.BinaryTypes (BinaryCol, VarBinaryCol, VarBinaryMaxCol, ImageCol, UniqueIdentifierCol) " +
      "VALUES (0x01, 0x0203, 0x04, 0x05, '6F9619FF-8B86-D011-B42D-00C04FC964FF')",
    "INSERT INTO dbo.DecimalIdentity (Label) VALUES (NULL)",
    "INSERT INTO dbo.IdentityTable (Name) VALUES (N'first')",
    "INSERT INTO dbo.Nullability VALUES (1, NULL, NULL, NULL, NULL)",
    "INSERT INTO dbo.NumericTypes VALUES (1, 2, 3, 4, 1, 1.5, 2.25, 3.5, 4.5, 5.5, 6.5, 7.5)",
    "INSERT INTO dbo.QuotedNames VALUES (1, 'sel', 2, 3)",
    "INSERT INTO dbo.StringTypes VALUES ('abc', 'v', 'vmax', N'nch', N'nv', N'nvmax', 'text', N'ntext')",
    "INSERT INTO dbo.TemporalTypes VALUES ('2024-01-02', '12:34:56.1234567', '2024-01-02T03:04:05', '2024-01-02T03:04:05.1234567', " +
      "'2024-01-02T03:04:00', '2024-01-02T03:04:05.1234567+02:00')",
    "INSERT INTO sales.Orders VALUES (1, N'Acme', NULL, '2024-01-02T03:04:05.123')"
  )

  // Seeded on first use: a suite's beforeAll runs before its fixtures start, so the connection is not open yet there.
  private lazy val seeded: Unit =
    val stmt = server().createStatement()
    try inserts.foreach(stmt.execute)
    finally stmt.close()
    end try
  end seeded

  override def beforeEach(context: BeforeEach): Unit = seeded

  private val time = LocalTime.of(12, 34, 56, 123456700)
  private val dateTime2 = LocalDateTime.of(2024, 1, 2, 3, 4, 5, 123456700)
  private val offset = OffsetDateTime.of(2024, 1, 2, 3, 4, 5, 123456700, ZoneOffset.ofHours(2))

  // ---------------------------------------------------------------------------
  // DB.tableDacpac: DbIterator over a plain SELECT
  // ---------------------------------------------------------------------------

  test("tableDacpac: AliasTypes") {
    val row = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "AliasTypes").toSeq.head
    assertEquals((row.Cusip, row.InheritedCusip, row.NullableCusip, row.SysNameCol), ("XS123", "XS456", None, "sys"))
  }

  test("tableDacpac: identity tables") {
    assertEquals(DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "BigIntIdentity").toSeq.map(r => (r.Id, r.Label)), Seq((1L, Some("big"))))
    assertEquals(
      DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "DecimalIdentity").toSeq.map(r => (r.Id, r.Label)),
      Seq((BigDecimal(1), None))
    )
    assertEquals(DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "IdentityTable").toSeq.map(r => (r.Id, r.Name)), Seq((1, "first")))
  }

  test("tableDacpac: BinaryTypes") {
    val row = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "BinaryTypes").toSeq.head
    assertEquals(row.BinaryCol.length, 16) // binary(16) pads with zeros
    assertEquals(row.VarBinaryCol.toSeq, Seq[Byte](2, 3))
    assertEquals(row.UniqueIdentifierCol, "6F9619FF-8B86-D011-B42D-00C04FC964FF")
    assertEquals(row.RowVersionCol.length, 8)
  }

  test("tableDacpac: Nullability") {
    val row = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "Nullability").toSeq.head
    assertEquals(row, (NotNullCol = 1, NullCol = None, DefaultCol = None, NullStringCol = None, NullDateCol = None))
  }

  test("tableDacpac: NumericTypes") {
    val row = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "NumericTypes").toSeq.head
    assertEquals((row.TinyIntCol, row.BigIntCol, row.BitCol, row.DecimalCol, row.MoneyCol), (1, 4L, true, BigDecimal("1.5000"), BigDecimal("3.5000")))
    assertEquals((row.FloatCol, row.Float24Col, row.RealCol), (5.5, 6.5f, 7.5f))
  }

  test("tableDacpac: QuotedNames") {
    val row = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "QuotedNames").toSeq.head
    assertEquals(row.toTuple, (1, "sel", 2, 3))
  }

  test("tableDacpac: StringTypes") {
    val row = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "StringTypes").toSeq.head
    assertEquals(row.toTuple, ("abc", "v", "vmax", "nch", "nv", "nvmax", "text", "ntext"))
  }

  test("tableDacpac: TemporalTypes") {
    val row = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "TemporalTypes").toSeq.head
    assertEquals(row.DateCol, LocalDate.of(2024, 1, 2))
    assertEquals(row.TimeCol, time)
    assertEquals(row.DateTime2Col, dateTime2)
    assertEquals(row.DateTimeOffsetCol, offset)
  }

  test("tableDacpac: sales.Orders") {
    val row = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "sales.Orders").toSeq.head
    assertEquals(row.toTuple, (1, "Acme", None, LocalDateTime.of(2024, 1, 2, 3, 4, 5, 123000000)))
  }

  // ---------------------------------------------------------------------------
  // DB.sqlTableDacpac: scalasql renders the SQL with MsSqlDialect
  // ---------------------------------------------------------------------------

  test("sqlTableDacpac: AliasTypes and identity tables") {
    assertEquals(db.run(DB.sqlTableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "AliasTypes").select).map(_.Cusip), Seq("XS123"))
    assertEquals(db.run(DB.sqlTableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "BigIntIdentity").select).map(_.Id), Seq(1L))
    assertEquals(db.run(DB.sqlTableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "DecimalIdentity").select).map(_.Id), Seq(BigDecimal(1)))
    assertEquals(db.run(DB.sqlTableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "IdentityTable").select).map(_.Name), Seq("first"))
  }

  test("sqlTableDacpac: BinaryTypes") {
    val row = db.run(DB.sqlTableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "BinaryTypes").select).head
    assertEquals(row.VarBinaryCol.array.toSeq, Seq[Byte](2, 3))
    assertEquals(row.RowVersionCol.array.length, 8)
  }

  test("sqlTableDacpac: Nullability and NumericTypes") {
    assertEquals(db.run(DB.sqlTableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "Nullability").select).map(_.NullDateCol), Seq(None))
    val numeric = db.run(DB.sqlTableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "NumericTypes").select).head
    assertEquals((numeric.TinyIntCol, numeric.BitCol, numeric.SmallMoneyCol, numeric.Float24Col), (1, true, BigDecimal("4.5000"), 6.5f))
  }

  test("sqlTableDacpac: QuotedNames") {
    val rows = db.run(DB.sqlTableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "QuotedNames").select)
    assertEquals(rows.map(_.toTuple), Seq((1, "sel", 2, 3)))
  }

  test("sqlTableDacpac: StringTypes") {
    val rows = db.run(DB.sqlTableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "StringTypes").select)
    assertEquals(rows.map(_.toTuple), Seq(("abc", "v", "vmax", "nch", "nv", "nvmax", "text", "ntext")))
  }

  test("sqlTableDacpac: TemporalTypes") {
    val row = db.run(DB.sqlTableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "TemporalTypes").select).head
    assertEquals((row.TimeCol, row.DateTime2Col, row.DateTimeOffsetCol), (time, dateTime2, offset))
  }

  test("sqlTableDacpac: sales.Orders with a filter pushed down") {
    val orders = DB.sqlTableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "sales.Orders")
    assertEquals(db.run(orders.select.filter(_.Customer === "Acme")).map(_.OrderId), Seq(1))
    assertEquals(db.run(orders.select.filter(_.Customer === "Nobody")), Seq.empty)
  }

end DacpacEndToEndSuite
