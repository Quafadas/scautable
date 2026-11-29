package io.github.quafadas.scautable.db

import java.nio.charset.StandardCharsets
import java.nio.file.Files

import scala.collection.immutable.ListMap
import scala.collection.mutable.ArrayBuffer

/** Captures what mssql-jdbc reports for every fixture table and compares it with the committed golden snapshot, which `DacpacReaderSuite` checks the dacpac reader against.
  *
  * A difference means the driver or server now reports a type differently. Review it, then regenerate with `SCAUTABLE_UPDATE_GOLDEN=true ./mill db.itest` and fix the reader if
  * `db.test` then fails.
  */
class GoldenSnapshotSuite extends munit.FunSuite:

  private val server = new SqlServerFixture
  override def munitFixtures = Seq(server)

  test("golden live-schema snapshot matches the live server") {
    val conn = server()
    val tables = ArrayBuffer.empty[String]
    val rs = conn.getMetaData.getTables(null, null, "%", Array("TABLE"))
    while rs.next() do
      val schema = rs.getString("TABLE_SCHEM")
      if schema != "sys" && schema != "INFORMATION_SCHEMA" then tables += s"$schema.${rs.getString("TABLE_NAME")}"
      end if
    end while
    rs.close()

    val live = ListMap.from(tables.sorted.map(t => t -> SchemaSnapshot.fromTable(conn, t)))
    val rendered = SchemaSnapshot.renderJson(live) + "\n"
    val golden = SqlServerFixture.fixtureDir.resolve("expected-live-schema.json")

    if sys.env.get("SCAUTABLE_UPDATE_GOLDEN").contains("true") then
      Files.writeString(golden, rendered, StandardCharsets.UTF_8)
      println(s"Wrote $golden")
    else
      val committed = if Files.exists(golden) then Files.readString(golden, StandardCharsets.UTF_8) else ""
      assertNoDiff(committed, rendered, s"$golden is stale. Regenerate it with SCAUTABLE_UPDATE_GOLDEN=true ./mill db.itest and commit the result.")
    end if
  }

end GoldenSnapshotSuite
