package io.github.quafadas.scautable.db

import java.nio.file.{Files, Path, Paths}
import java.util.concurrent.ConcurrentHashMap

import scala.quoted.*

import io.github.quafadas.scautable.SourceAnchor

/** Compile-time schema lookup from a dacpac, shared by `DB.tableDacpac` and `DB.sqlTableDacpac`. */
private[scautable] object DacpacMacros:

  /** A parsed dacpac and its model hash. */
  private final case class Parsed(model: DacpacModel, hash: String)

  /** Keyed by path, modification time and size, so a rebuilt dacpac is parsed again but many call sites in one compiler run parse it once. A long-lived compile server keeps the
    * entries; a stale one is never served because a rebuild changes the key.
    */
  private val cache = new ConcurrentHashMap[(Path, Long, Long), Parsed]()

  private def parse(path: Path): Parsed =
    val key = (path, Files.getLastModifiedTime(path).toMillis, Files.size(path))
    cache.computeIfAbsent(key, _ => Parsed(DacpacReader.read(path), DacpacReader.modelHash(path)))
  end parse

  /** Resolve `pathExpr` and `tableNameExpr` to the table's name as the dacpac spells it and its columns, aborting compilation with a clear message on any failure. */
  def columns(pathExpr: Expr[String], tableNameExpr: Expr[String], hashExpr: Expr[String])(using q: Quotes): (QualifiedName, Seq[ColumnMeta]) =
    import q.reflect.*

    val tableName = tableNameExpr.valueOrAbort
    val expectedHash = hashExpr.value.getOrElse(
      report.errorAndAbort(
        "The dacpac hash must be a compile-time constant, such as an `inline val` in generated build info, or a string literal.",
        hashExpr
      )
    )

    val (schema, table) = DB.parseTableName(tableName) match
      case Right((None, schema, table)) => (schema, table)
      case Right((Some(_), schema, t))  =>
        report.errorAndAbort(s"A dacpac describes one database, so '$tableName' cannot name another. Use '${schema.fold(t)(s => s"$s.$t")}'.", tableNameExpr)
      case Left(msg) => report.errorAndAbort(msg, tableNameExpr)

    val path = resolve(pathExpr.valueOrAbort)
    if !Files.isRegularFile(path) then report.errorAndAbort(s"Dacpac not found: $path", pathExpr)
    end if

    val parsed =
      try parse(path)
      catch case e: IllegalArgumentException => report.errorAndAbort(e.getMessage, pathExpr)

    if expectedHash.nonEmpty && expectedHash != parsed.hash then
      report.errorAndAbort(
        s"""The dacpac at $path has changed since this code was generated: its model hash is ${parsed.hash}, but the code expects $expectedHash.
           |Rebuild the dacpac and the code that records its hash (e.g. a generated DacpacInfo), then compile again.""".stripMargin,
        hashExpr
      )
    end if

    parsed.model.lookup(schema, table) match
      case Right(found) => found
      case Left(msg)    => report.errorAndAbort(s"$msg\n  (dacpac: $path)", tableNameExpr)
    end match
  end columns

  /** Absolute paths are used as given; relative ones resolve against the project root, as for CSV and Parquet. */
  private def resolve(path: String)(using Quotes): Path =
    val p = Paths.get(path)
    if p.isAbsolute then p.normalize else SourceAnchor.projectRoot(path).absolutePath
    end if
  end resolve

end DacpacMacros
