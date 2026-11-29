package io.github.quafadas.scautable.db

import java.nio.file.Files

class SchemaSourceSuite extends munit.FunSuite:

  private val key = "table:country"
  private val liveCols = Seq(ColumnMeta("from_live", java.sql.Types.INTEGER, "int", false, 1))
  private val noEnv: String => Option[String] = _ => None
  private val h2Env: String => Option[String] = Map(ConnectionResolver.urlEnvVar -> "jdbc:h2:mem:schema_source_test").get

  private val classpath = SchemaSource.ClasspathSnapshot(SchemaSnapshot.defaultSnapshotPath)

  private def withSnapshotFile[A](cols: Seq[ColumnMeta])(f: String => A): A =
    val path = Files.createTempFile("scautable-snapshot", ".json")
    try
      SchemaSnapshot.write(Map(key -> cols), path.toString)
      f(path.toString)
    finally Files.deleteIfExists(path)
    end try
  end withSnapshotFile

  test("defaultChain is live, then snapshot file, then classpath") {
    assertEquals(
      SchemaSource.defaultChain(noEnv),
      Seq(SchemaSource.Live, SchemaSource.SnapshotFile(SchemaSnapshot.defaultSnapshotPath), classpath)
    )
  }

  test("defaultChain honours SCAUTABLE_DB_SNAPSHOT") {
    val env = Map(ConnectionResolver.snapshotEnvVar -> "custom.json").get
    assert(SchemaSource.defaultChain(env).contains(SchemaSource.SnapshotFile("custom.json")))
  }

  test("Live is skipped when no URL is configured") {
    val result = SchemaMacros.resolve(key, _ => fail("live should not be called"), Seq(SchemaSource.Live, classpath), noEnv)
    assertEquals(result.map(_.map(_.name)), Right(Seq("iso3", "name", "population", "area_km2", "is_island")))
  }

  test("Live wins over snapshots when a URL is configured") {
    val result = SchemaMacros.resolve(key, _ => liveCols, Seq(SchemaSource.Live, classpath), h2Env)
    assertEquals(result, Right(liveCols))
  }

  test("a failing live read is an error, not a fall through") {
    val result = SchemaMacros.resolve(key, _ => throw new IllegalArgumentException("boom"), Seq(SchemaSource.Live, classpath), h2Env)
    assertEquals(result, Left("Schema read failed: boom"))
  }

  test("snapshot file is tried before the classpath snapshot") {
    withSnapshotFile(liveCols) { path =>
      val result = SchemaMacros.resolve(key, _ => Nil, Seq(SchemaSource.SnapshotFile(path), classpath), noEnv)
      assertEquals(result, Right(liveCols))
    }
  }

  test("missing snapshot file falls through to the next source") {
    val result = SchemaMacros.resolve(key, _ => Nil, Seq(SchemaSource.SnapshotFile("does-not-exist.json"), classpath), noEnv)
    assert(result.isRight, result)
  }

  test("no source yields a message naming the key and snapshot path") {
    val result = SchemaMacros.resolve("table:nope", _ => Nil, Seq(SchemaSource.Live, SchemaSource.SnapshotFile("missing.json"), classpath), noEnv)
    val msg = result.left.getOrElse(fail("expected an error"))
    assert(msg.contains("Cannot infer DB schema for 'table:nope'"), msg)
    assert(msg.contains("'missing.json'"), msg)
  }

end SchemaSourceSuite
