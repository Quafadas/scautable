package io.github.quafadas.scautable.db

import java.nio.file.{Path, Paths}
import java.sql.{Connection, DriverManager}

import org.testcontainers.mssqlserver.MSSQLServerContainer

/** A SQL Server container with the fixture dacpac published to database [[SqlServerFixture.database]], as a suite-level munit fixture.
  *
  * Publishing uses SqlPackage, as a user's deployment would: set `SQLPACKAGE` to its path, or put `sqlpackage` on the `PATH`.
  */
class SqlServerFixture extends munit.Fixture[Connection]("sql-server"):

  private var container: MSSQLServerContainer = null
  private var conn: Connection = null

  def apply(): Connection = conn

  override def beforeAll(): Unit =
    container = new MSSQLServerContainer(SqlServerFixture.image).acceptLicense()
    container.start()
    publishDacpac()
    conn = DriverManager.getConnection(s"${container.getJdbcUrl};databaseName=${SqlServerFixture.database}", container.getUsername, container.getPassword)
  end beforeAll

  override def afterAll(): Unit =
    if conn != null then conn.close()
    end if
    if container != null then container.stop()
    end if
  end afterAll

  private def publishDacpac(): Unit =
    val sqlpackage = sys.env.getOrElse("SQLPACKAGE", "sqlpackage")
    val target =
      s"Server=${container.getHost},${container.getMappedPort(1433)};Initial Catalog=${SqlServerFixture.database};" +
        s"User ID=${container.getUsername};Password=${container.getPassword};Encrypt=False;TrustServerCertificate=True"
    val cmd = Seq(sqlpackage, "/Action:Publish", s"/SourceFile:${SqlServerFixture.dacpac}", s"/TargetConnectionString:$target")
    val exit = new ProcessBuilder(cmd*).inheritIO().start().waitFor()
    if exit != 0 then throw new IllegalStateException(s"SqlPackage publish failed with exit code $exit")
    end if
  end publishDacpac

end SqlServerFixture

object SqlServerFixture:

  /** Pinned so that a server update is a deliberate change that reruns the golden check. */
  val image = "mcr.microsoft.com/mssql/server:2022-CU28-ubuntu-22.04"

  val database = "Fixture"

  /** The fixture's source directory in `db/test/resources`, set by the build. A source path, not the classpath, so the golden file can be rewritten. */
  val fixtureDir: Path =
    Paths.get(sys.env.getOrElse("SCAUTABLE_DACPAC_FIXTURE_DIR", throw new IllegalStateException("SCAUTABLE_DACPAC_FIXTURE_DIR is not set; run via ./mill db.itest")))

  val dacpac: Path = fixtureDir.resolve("Fixture.dacpac")

end SqlServerFixture
