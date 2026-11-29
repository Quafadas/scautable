package io.github.quafadas.scautable.db

import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.util.zip.{ZipEntry, ZipOutputStream}

class DacpacReaderSuite extends munit.FunSuite:

  private val fixture: Path = Paths.get(getClass.getResource("/dacpac-fixture/Fixture.dacpac").toURI)
  private lazy val model = DacpacReader.read(fixture)

  // Recorded from mssql-jdbc 12.8.1 DatabaseMetaData.getColumns against SQL Server 2022 with the fixture deployed.
  // dbo.ComputedColumn is left out: the reader rejects computed columns by design.
  private val expected: Seq[(QualifiedName, Seq[ColumnMeta])] = Seq(
    QualifiedName("dbo", "AliasTypes") -> Seq(
      ColumnMeta("Id", 4, "int", false, 1),
      ColumnMeta("Cusip", 12, "cusip", false, 2),
      ColumnMeta("InheritedCusip", 12, "cusip", false, 3),
      ColumnMeta("NullableCusip", 12, "cusip", true, 4),
      ColumnMeta("SysNameCol", -9, "sysname", false, 5)
    ),
    QualifiedName("dbo", "BigIntIdentity") -> Seq(
      ColumnMeta("Id", -5, "bigint identity", false, 1),
      ColumnMeta("Label", 12, "varchar", true, 2)
    ),
    QualifiedName("dbo", "BinaryTypes") -> Seq(
      ColumnMeta("BinaryCol", -2, "binary", false, 1),
      ColumnMeta("VarBinaryCol", -3, "varbinary", false, 2),
      ColumnMeta("VarBinaryMaxCol", -3, "varbinary", false, 3),
      ColumnMeta("ImageCol", -4, "image", false, 4),
      ColumnMeta("UniqueIdentifierCol", 1, "uniqueidentifier", false, 5),
      ColumnMeta("RowVersionCol", -2, "timestamp", false, 6)
    ),
    QualifiedName("dbo", "DecimalIdentity") -> Seq(
      ColumnMeta("Id", 3, "decimal() identity", false, 1),
      ColumnMeta("Label", 12, "varchar", true, 2)
    ),
    QualifiedName("dbo", "IdentityTable") -> Seq(
      ColumnMeta("Id", 4, "int identity", false, 1),
      ColumnMeta("Name", -9, "nvarchar", false, 2)
    ),
    QualifiedName("dbo", "Nullability") -> Seq(
      ColumnMeta("NotNullCol", 4, "int", false, 1),
      ColumnMeta("NullCol", 4, "int", true, 2),
      ColumnMeta("DefaultCol", 4, "int", true, 3),
      ColumnMeta("NullStringCol", -9, "nvarchar", true, 4),
      ColumnMeta("NullDateCol", 91, "date", true, 5)
    ),
    QualifiedName("dbo", "NumericTypes") -> Seq(
      ColumnMeta("TinyIntCol", -6, "tinyint", false, 1),
      ColumnMeta("SmallIntCol", 5, "smallint", false, 2),
      ColumnMeta("IntCol", 4, "int", false, 3),
      ColumnMeta("BigIntCol", -5, "bigint", false, 4),
      ColumnMeta("BitCol", -7, "bit", false, 5),
      ColumnMeta("DecimalCol", 3, "decimal", false, 6),
      ColumnMeta("NumericCol", 2, "numeric", false, 7),
      ColumnMeta("MoneyCol", 3, "money", false, 8),
      ColumnMeta("SmallMoneyCol", 3, "smallmoney", false, 9),
      ColumnMeta("FloatCol", 8, "float", false, 10),
      ColumnMeta("Float24Col", 7, "real", false, 11),
      ColumnMeta("RealCol", 7, "real", false, 12)
    ),
    QualifiedName("dbo", "OtherTypes") -> Seq(
      ColumnMeta("XmlCol", -16, "xml", false, 1),
      ColumnMeta("SqlVariantCol", -150, "sql_variant", false, 2),
      ColumnMeta("HierarchyIdCol", -3, "hierarchyid", false, 3),
      ColumnMeta("GeographyCol", -3, "geography", false, 4),
      ColumnMeta("GeometryCol", -3, "geometry", false, 5)
    ),
    QualifiedName("dbo", "QuotedNames") -> Seq(
      ColumnMeta("Order Id", 4, "int", false, 1),
      ColumnMeta("Select", 12, "varchar", false, 2),
      ColumnMeta("Odd]Bracket", 4, "int", false, 3),
      ColumnMeta("Größe", 4, "int", false, 4)
    ),
    QualifiedName("dbo", "StringTypes") -> Seq(
      ColumnMeta("CharCol", 1, "char", false, 1),
      ColumnMeta("VarCharCol", 12, "varchar", false, 2),
      ColumnMeta("VarCharMaxCol", 12, "varchar", false, 3),
      ColumnMeta("NCharCol", -15, "nchar", false, 4),
      ColumnMeta("NVarCharCol", -9, "nvarchar", false, 5),
      ColumnMeta("NVarCharMaxCol", -9, "nvarchar", false, 6),
      ColumnMeta("TextCol", -1, "text", false, 7),
      ColumnMeta("NTextCol", -16, "ntext", false, 8)
    ),
    QualifiedName("dbo", "TemporalTypes") -> Seq(
      ColumnMeta("DateCol", 91, "date", false, 1),
      ColumnMeta("TimeCol", 92, "time", false, 2),
      ColumnMeta("DateTimeCol", 93, "datetime", false, 3),
      ColumnMeta("DateTime2Col", 93, "datetime2", false, 4),
      ColumnMeta("SmallDateTimeCol", 93, "smalldatetime", false, 5),
      ColumnMeta("DateTimeOffsetCol", -155, "datetimeoffset", false, 6)
    ),
    QualifiedName("sales", "Orders") -> Seq(
      ColumnMeta("OrderId", 4, "int", false, 1),
      ColumnMeta("Customer", -9, "nvarchar", false, 2),
      ColumnMeta("Amount", 3, "decimal", true, 3),
      ColumnMeta("PlacedAt", 93, "datetime2", false, 4)
    ),
  )

  test("reads every fixture table") {
    assertEquals(model.tables.keys.toSeq.sortBy(_.toString), (expected.map(_._1) :+ QualifiedName("dbo", "ComputedColumn")).sortBy(_.toString))
  }

  for (name, cols) <- expected do
    test(s"$name matches what the JDBC driver reports") {
      assertEquals(model.tables(name), Right(cols))
    }
  end for

  test("computed columns are rejected, naming table and column") {
    val err = model.tables(QualifiedName("dbo", "ComputedColumn")).left.getOrElse(fail("expected an error"))
    assert(err.contains("Column 'Total' of table 'dbo.ComputedColumn'"), err)
    assert(err.contains("computed columns are not supported"), err)
  }

  test("table lookup defaults to dbo and follows the case-insensitive collation") {
    assert(!model.caseSensitive)
    assertEquals(model.table(None, "identitytable").map(_.map(_.name)), Right(Seq("Id", "Name")))
    assertEquals(model.table(Some("SALES"), "orders").map(_.size), Right(4))
  }

  test("unknown table suggests near misses") {
    val err = model.table(None, "IdentityTabel").left.getOrElse(fail("expected an error"))
    assert(err.contains("Table 'dbo.IdentityTabel' not found in dacpac."), err)
    assert(err.contains("Did you mean one of: dbo.IdentityTable"), err)
    assert(model.table(Some("dbo"), "Orders").isLeft, "Orders lives in sales, not dbo")
  }

  test("parseName unescapes bracketed parts") {
    assertEquals(DacpacReader.parseName("[dbo].[QuotedNames].[Odd]]Bracket]"), Vector("dbo", "QuotedNames", "Odd]Bracket"))
    assertEquals(DacpacReader.parseName("[a]]].[b.c]"), Vector("a]", "b.c"))
  }

  // ---------------------------------------------------------------------------
  // Hand-built dacpacs for cases the SQL project cannot express
  // ---------------------------------------------------------------------------

  private def withDacpac[A](entries: (String, String)*)(f: Path => A): A =
    val path = Files.createTempFile("scautable", ".dacpac")
    try
      val zip = new ZipOutputStream(new FileOutputStream(path.toFile))
      try
        for (name, content) <- entries do
          zip.putNextEntry(new ZipEntry(name))
          zip.write(content.getBytes(StandardCharsets.UTF_8))
          zip.closeEntry()
        end for
      finally zip.close()
      end try
      f(path)
    finally Files.deleteIfExists(path)
    end try
  end withDacpac

  private def modelXml(caseSensitive: Boolean, columnType: String): String =
    s"""<?xml version="1.0" encoding="utf-8"?>
       |<DataSchemaModel CollationCaseSensitive="${if caseSensitive then "True" else "False"}" xmlns="http://schemas.microsoft.com/sqlserver/dac/Serialization/2012/02">
       |  <Model>
       |    <Element Type="SqlTable" Name="[dbo].[T]">
       |      <Relationship Name="Columns"><Entry>
       |        <Element Type="SqlSimpleColumn" Name="[dbo].[T].[V]">
       |          <Relationship Name="TypeSpecifier"><Entry><Element Type="SqlTypeSpecifier">
       |            <Relationship Name="Type"><Entry><References ExternalSource="BuiltIns" Name="$columnType" /></Entry></Relationship>
       |          </Element></Entry></Relationship>
       |        </Element>
       |      </Entry></Relationship>
       |    </Element>
       |  </Model>
       |</DataSchemaModel>""".stripMargin

  test("unknown types are an error naming table, column and type") {
    withDacpac("model.xml" -> modelXml(false, "[vector]")) { p =>
      assertEquals(
        DacpacReader.read(p).table(None, "T"),
        Left("Column 'V' of table 'dbo.T': SQL Server type [vector] is not supported by the dacpac reader.")
      )
    }
  }

  test("case-sensitive collations make lookup exact") {
    withDacpac("model.xml" -> modelXml(true, "[int]")) { p =>
      val m = DacpacReader.read(p)
      assert(m.table(None, "T").isRight)
      assert(m.table(None, "t").isLeft)
    }
  }

  test("modelHash depends on model.xml only") {
    val xml = modelXml(false, "[int]")
    val h1 = withDacpac("model.xml" -> xml, "Origin.xml" -> "<a/>")(DacpacReader.modelHash)
    val h2 = withDacpac("model.xml" -> xml, "Origin.xml" -> "<b/>")(DacpacReader.modelHash)
    val h3 = withDacpac("model.xml" -> modelXml(false, "[bigint]"))(DacpacReader.modelHash)
    assertEquals(h1, h2)
    assertNotEquals(h1, h3)
    assert(h1.matches("[0-9a-f]{64}"), h1)
  }

  test("missing file and non-dacpac files fail clearly") {
    val missing = intercept[IllegalArgumentException](DacpacReader.read(Paths.get("no-such.dacpac")))
    assert(missing.getMessage.contains("Dacpac not found"), missing.getMessage)

    val notZip = Files.createTempFile("scautable", ".dacpac")
    try
      Files.writeString(notZip, "not a zip")
      val ex = intercept[IllegalArgumentException](DacpacReader.read(notZip))
      assert(ex.getMessage.contains("not a dacpac"), ex.getMessage)
    finally Files.deleteIfExists(notZip)
    end try

    withDacpac("Origin.xml" -> "<a/>") { p =>
      val ex = intercept[IllegalArgumentException](DacpacReader.read(p))
      assert(ex.getMessage.contains("has no model.xml"), ex.getMessage)
    }
  }

end DacpacReaderSuite
