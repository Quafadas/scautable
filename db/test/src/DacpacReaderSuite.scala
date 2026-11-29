package io.github.quafadas.scautable.db

import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}
import java.util.zip.{ZipEntry, ZipOutputStream}

class DacpacReaderSuite extends munit.FunSuite:

  private val fixture: Path = Paths.get(getClass.getResource("/dacpac-fixture/Fixture.dacpac").toURI)
  private lazy val model = DacpacReader.read(fixture)

  // What mssql-jdbc's DatabaseMetaData.getColumns reports for each fixture table, captured from a live SQL Server by db.itest
  // (GoldenSnapshotSuite). Regenerate with SCAUTABLE_UPDATE_GOLDEN=true ./mill db.itest; never edit by hand.
  private val goldenPath: String = Paths.get(getClass.getResource("/dacpac-fixture/expected-live-schema.json").toURI).toString
  private val goldenKeys: Seq[String] =
    """"([^"]+)"\s*:\s*\[""".r.findAllMatchIn(Files.readString(Paths.get(goldenPath))).map(_.group(1)).toSeq

  // The reader rejects computed columns by design: a dacpac records only the expression, not its type.
  private val rejected = Set(QualifiedName("dbo", "ComputedColumn"))

  private def qualified(key: String): QualifiedName =
    val Array(schema, table) = key.split('.')
    QualifiedName(schema, table)
  end qualified

  test("reads every table the live server has") {
    assert(goldenKeys.nonEmpty, s"no tables in $goldenPath")
    assertEquals(model.tables.keys.toSeq.sortBy(_.toString), goldenKeys.map(qualified).sortBy(_.toString))
  }

  for key <- goldenKeys if !rejected.contains(qualified(key)) do
    test(s"$key matches what the JDBC driver reports") {
      val live = SchemaSnapshot.load(key, goldenPath).getOrElse(fail(s"$key missing from $goldenPath"))
      assertEquals(model.tables(qualified(key)), Right(live))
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
