package io.github.quafadas.scautable.db

import java.time.{LocalDate, LocalDateTime, LocalTime, OffsetDateTime}

import scala.compiletime.testing.typeCheckErrors

/** Compile-time tests for `DB.tableDacpac` against the committed fixture dacpac. No database is involved: constructing a `DbIterator` never connects. */
class DacpacMacroSuite extends munit.FunSuite:

  // Paths are relative to the project root.

  test("column names and types for every supported fixture table") {
    val aliasTypes: DbIterator[("Id", "Cusip", "InheritedCusip", "NullableCusip", "SysNameCol"), (Int, String, String, Option[String], String)] =
      DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "AliasTypes")
    val bigIntIdentity: DbIterator[("Id", "Label"), (Long, Option[String])] =
      DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "BigIntIdentity")
    val binaryTypes: DbIterator[
      ("BinaryCol", "VarBinaryCol", "VarBinaryMaxCol", "ImageCol", "UniqueIdentifierCol", "RowVersionCol"),
      (Array[Byte], Array[Byte], Array[Byte], Array[Byte], String, Array[Byte])
    ] = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "BinaryTypes")
    val decimalIdentity: DbIterator[("Id", "Label"), (BigDecimal, Option[String])] =
      DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "DecimalIdentity")
    val identityTable: DbIterator[("Id", "Name"), (Int, String)] =
      DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "IdentityTable")
    val nullability: DbIterator[
      ("NotNullCol", "NullCol", "DefaultCol", "NullStringCol", "NullDateCol"),
      (Int, Option[Int], Option[Int], Option[String], Option[LocalDate])
    ] = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "Nullability")
    val numericTypes: DbIterator[
      (
          "TinyIntCol",
          "SmallIntCol",
          "IntCol",
          "BigIntCol",
          "BitCol",
          "DecimalCol",
          "NumericCol",
          "MoneyCol",
          "SmallMoneyCol",
          "FloatCol",
          "Float24Col",
          "RealCol"
      ),
      (Int, Int, Int, Long, Boolean, BigDecimal, BigDecimal, BigDecimal, BigDecimal, Double, Float, Float)
    ] = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "NumericTypes")
    val quotedNames: DbIterator[("Order Id", "Select", "Odd]Bracket", "Größe"), (Int, String, Int, Int)] =
      DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "QuotedNames")
    val stringTypes: DbIterator[
      ("CharCol", "VarCharCol", "VarCharMaxCol", "NCharCol", "NVarCharCol", "NVarCharMaxCol", "TextCol", "NTextCol"),
      (String, String, String, String, String, String, String, String)
    ] = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "StringTypes")
    val temporalTypes: DbIterator[
      ("DateCol", "TimeCol", "DateTimeCol", "DateTime2Col", "SmallDateTimeCol", "DateTimeOffsetCol"),
      (LocalDate, LocalTime, LocalDateTime, LocalDateTime, LocalDateTime, OffsetDateTime)
    ] = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "TemporalTypes")
    val orders: DbIterator[("OrderId", "Customer", "Amount", "PlacedAt"), (Int, String, Option[BigDecimal], LocalDateTime)] =
      DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "sales.Orders")

    val all = Seq(aliasTypes, bigIntIdentity, binaryTypes, decimalIdentity, identityTable, nullability, numericTypes, quotedNames, stringTypes, temporalTypes, orders)
    assert(all.forall(_ != null))
  }

  test("table lookup defaults to dbo and follows the dacpac's case-insensitive collation") {
    val t: DbIterator[("Id", "Name"), (Int, String)] = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "dbo.identitytable")
    val u: DbIterator[("Id", "Name"), (Int, String)] = DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "IDENTITYTABLE")
    assert(t != null && u != null)
  }

  test("a matching hash compiles") {
    val t: DbIterator[("Id", "Name"), (Int, String)] = DB.tableDacpac[MsSqlServer](
      "db/test/resources/dacpac-fixture/Fixture.dacpac",
      "IdentityTable",
      "bc88b6134fc0610c5ca2f332cb881c545c75120a5528c27e52be799b1a73e5d5"
    )
    assert(t != null)
  }

  private def assertError(errors: List[scala.compiletime.testing.Error], expected: String*)(using munit.Location): Unit =
    assert(errors.nonEmpty, "expected a compile error")
    val message = errors.map(_.message).mkString("\n")
    expected.foreach(e => assert(message.contains(e), message))
  end assertError

  test("unknown table suggests near misses") {
    assertError(
      typeCheckErrors("""DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "IdentityTabel")"""),
      "Table 'dbo.IdentityTabel' not found in dacpac.",
      "Did you mean one of: dbo.IdentityTable",
      "Fixture.dacpac"
    )
  }

  test("a computed column names table and column") {
    assertError(
      typeCheckErrors("""DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "ComputedColumn")"""),
      "Column 'Total' of table 'dbo.ComputedColumn'",
      "computed columns are not supported"
    )
  }

  test("a type with no Scala mapping names the column") {
    assertError(
      typeCheckErrors("""DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "OtherTypes")"""),
      "Cannot map column 'SqlVariantCol'"
    )
  }

  test("a hash mismatch asks for a rebuild") {
    assertError(
      typeCheckErrors("""DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "IdentityTable", "0000")"""),
      "has changed since this code was generated",
      "bc88b6134fc0610c5ca2f332cb881c545c75120a5528c27e52be799b1a73e5d5",
      "Rebuild the dacpac"
    )
  }

  test("a hash that is not a compile-time constant is rejected") {
    assertError(
      typeCheckErrors("""{ val h = "abc".reverse; DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "IdentityTable", h) }"""),
      "must be a compile-time constant"
    )
  }

  test("a missing dacpac names the resolved path") {
    assertError(
      typeCheckErrors("""DB.tableDacpac[MsSqlServer]("db/test/resources/no-such.dacpac", "IdentityTable")"""),
      "Dacpac not found:",
      "db/test/resources/no-such.dacpac"
    )
  }

  test("a three-part name is rejected: a dacpac is one database") {
    assertError(
      typeCheckErrors("""DB.tableDacpac[MsSqlServer]("db/test/resources/dacpac-fixture/Fixture.dacpac", "OtherDb.dbo.IdentityTable")"""),
      "A dacpac describes one database",
      "Use 'dbo.IdentityTable'"
    )
  }

end DacpacMacroSuite
