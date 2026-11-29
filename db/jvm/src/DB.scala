package io.github.quafadas.scautable.db

import scala.quoted.*

/** Entry point for compile-time database schema inference.
  *
  * ==Usage==
  *
  * {{{
  * // Read an entire table — schema inferred from live DB at compile time.
  * val countries = DB.table[H2]("country")
  * // countries: DbIterator[("iso3", "name", "population"), (String, String, Option[Long])]
  *
  * // Read with schema-qualified name (schema.table)
  * val c2 = DB.table[Postgres]("public.country")
  *
  * // Another database on the same server (catalog.schema.table)
  * val c3 = DB.table[MsSqlServer]("OtherDb.dbo.country")
  *
  * // Arbitrary SQL — no data is executed; schema comes from PreparedStatement.getMetaData.
  * val pop = DB.query[H2]("SELECT name, population FROM country WHERE population > 1000000")
  * }}}
  *
  * ==Connection resolution (macro expansion time)==
  *
  * The macro reads `SCAUTABLE_DB_URL`, `SCAUTABLE_DB_USER`, `SCAUTABLE_DB_PASSWORD` from the compiler's JVM system properties (`-DSCAUTABLE_DB_URL=...`) or, failing that, its
  * environment variables. If the live DB is unavailable it falls back to a JSON snapshot file (path controlled by `SCAUTABLE_DB_SNAPSHOT` or defaulting to
  * `scautable-db-schema.json`).
  *
  * ==Runtime connection==
  *
  * Generated code consults the same system properties / env vars at runtime — credentials are never baked into source.
  */
object DB:

  /** Infer the schema of `tableName` from the live database at compile time.
    *
    * `tableName` may be `"table"`, `"schema.table"` or `"catalog.schema.table"`. The catalog form reads from another database on the same server (e.g. SQL Server
    * `"OtherDb.dbo.Customers"`) over the one configured connection.
    */
  transparent inline def table[F <: DbFlavour](inline tableName: String): Any =
    ${ tableImpl[F]('tableName) }

  /** Infer the schema of an arbitrary SQL query at compile time.
    *
    * The query is **never executed** — only `PreparedStatement.getMetaData` is consulted.
    */
  transparent inline def query[F <: DbFlavour](inline sql: String): Any =
    ${ queryImpl[F]('sql) }

  // ---------------------------------------------------------------------------
  // Macro implementations
  // ---------------------------------------------------------------------------

  def tableImpl[F <: DbFlavour: Type](tableNameExpr: Expr[String])(using q: Quotes): Expr[Any] =
    import q.reflect.*

    val tableName = tableNameExpr.valueOrAbort

    val (catalog, schema, table) = parseTableName(tableName) match
      case Right(parts) => parts
      case Left(msg)    => report.throwError(msg)

    val cols = SchemaMacros.readSchema(s"table:$tableName", conn => SchemaReader.forTable(conn, catalog, schema, table))

    buildIteratorExpr(cols, buildTableSql(catalog, schema, table, cols))
  end tableImpl

  def queryImpl[F <: DbFlavour: Type](sqlExpr: Expr[String])(using q: Quotes): Expr[Any] =
    val sql = sqlExpr.valueOrAbort

    val cols = SchemaMacros.readSchema(s"query:$sql", conn => SchemaReader.forQuery(conn, sql))

    buildIteratorExpr(cols, sql)
  end queryImpl

  // ---------------------------------------------------------------------------
  // Private helpers (run inside the macro expansion, i.e. at compile time)
  // ---------------------------------------------------------------------------

  /** Split a table reference into `(catalog, schema, table)`.
    *
    * Accepts `table`, `schema.table` or `catalog.schema.table`. The three-part form reaches another database on the same server (SQL Server `OtherDb.dbo.Customers`, H2
    * `MYDB.PUBLIC.T`), provided the connecting login has access to it.
    */
  def parseTableName(tableName: String): Either[String, (Option[String], Option[String], String)] =
    tableName.split('.') match
      case parts if parts.exists(_.isEmpty) || tableName.endsWith(".") =>
        Left(s"Invalid table name: '$tableName'. Empty name part. Use 'table', 'schema.table' or 'catalog.schema.table'.")
      case Array(t)       => Right((None, None, t))
      case Array(s, t)    => Right((None, Some(s), t))
      case Array(c, s, t) => Right((Some(c), Some(s), t))
      case _              => Left(s"Invalid table name: '$tableName'. Use 'table', 'schema.table' or 'catalog.schema.table'.")
  end parseTableName

  /** Build the SQL `SELECT col1, col2 FROM [[catalog.]schema.]table` used at runtime. */
  private[db] def buildTableSql(catalog: Option[String], schema: Option[String], table: String, cols: Seq[ColumnMeta]): String =
    val quotedCols = cols.map(c => quoteIdentifier(c.name)).mkString(", ")
    val qualifiedTable = (catalog.toList ++ schema.toList :+ table).map(quoteIdentifier).mkString(".")
    s"SELECT $quotedCols FROM $qualifiedTable"
  end buildTableSql

  /** Wrap an identifier in double-quotes, escaping embedded double-quotes as per SQL standard. */
  private def quoteIdentifier(name: String): String =
    "\"" + name.replace("\"", "\"\"") + "\""
  end quoteIdentifier

  /** Splice the `Expr[DbIterator[K, V]]` from the inferred column metadata and SQL. */
  private def buildIteratorExpr(cols: Seq[ColumnMeta], sql: String)(using q: Quotes): Expr[Any] =
    import q.reflect.*

    val headers: List[String] = cols.map(_.name).toList

    // Build the K type (tuple of string literal types)
    val tupleExpr = Expr.ofTupleFromSeq(headers.map(Expr(_)))

    // Build the V type (tuple of Scala value types)
    val vTypeRepr: TypeRepr = SchemaMacros.tupleTypeOf(cols.map(SchemaMacros.jdbcTypeToTypeRepr))

    tupleExpr match
      case '{ $tup: hdrs } =>
        vTypeRepr.asType match
          case '[v] =>
            '{
              new DbIterator[hdrs & Tuple, v & Tuple](() =>
                val conn = ConnectionResolver.openConnection()
                val stmt = conn.createStatement()
                val rs = stmt.executeQuery(${ Expr(sql) })
                (conn, stmt, rs)
              )
            }
      case _ =>
        report.throwError("Internal error: could not construct K type from column headers.")
    end match
  end buildIteratorExpr

end DB
