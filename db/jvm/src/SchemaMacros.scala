package io.github.quafadas.scautable.db

import java.sql.Connection

import scala.quoted.*

/** Compile-time schema helpers shared by the `db` macros (`DB.table`, `DB.query`) and the `scalasql` macros (`DB.sqlTable`).
  *
  * [[resolve]] is plain code so the source chain can be unit tested; [[readSchema]] and [[jdbcTypeToTypeRepr]] run inside a macro expansion.
  */
private[scautable] object SchemaMacros:

  /** Try each source in order and return the first schema found.
    *
    * @param key
    *   Snapshot key, e.g. `"table:country"` or `"query:SELECT ..."`.
    * @param live
    *   Reads the schema over a compile-time connection; only called for [[SchemaSource.Live]] when a URL is configured.
    * @return
    *   `Left` with a user-facing message if a live read fails or no source has the schema.
    */
  def resolve(
      key: String,
      live: Connection => Seq[ColumnMeta],
      sources: Seq[SchemaSource],
      lookup: String => Option[String] = ConnectionResolver.lookup
  ): Either[String, Seq[ColumnMeta]] =
    // Each source yields None to fall through, or Some(result) to stop. The iterator keeps later sources unevaluated.
    def attempt(source: SchemaSource): Option[Either[String, Seq[ColumnMeta]]] = source match
      case SchemaSource.Live =>
        ConnectionResolver.resolveAtCompileTime(lookup).map { (url, user, pass) =>
          // A configured connection that fails is an error, not a reason to fall back to a stale snapshot.
          try
            // openConnectionWith rather than DriverManager: during macro expansion the compiler JVM loads
            // project deps in a child classloader that DriverManager cannot see.
            val conn = ConnectionResolver.openConnectionWith(url, user, pass)
            try Right(live(conn))
            finally conn.close()
            end try
          catch case ex: Exception => Left(s"Schema read failed: ${ex.getMessage}")
        }
      case SchemaSource.SnapshotFile(path)              => SchemaSnapshot.load(key, path).map(Right(_))
      case SchemaSource.ClasspathSnapshot(resourceName) => loadFromClasspath(key, resourceName).map(Right(_))

    sources.iterator.flatMap(attempt).nextOption().getOrElse(Left(notFoundMessage(key, sources, lookup)))
  end resolve

  /** [[resolve]] inside a macro: aborts compilation with the error message on failure. */
  def readSchema(
      key: String,
      live: Connection => Seq[ColumnMeta],
      sources: Seq[SchemaSource] = SchemaSource.defaultChain()
  )(using q: Quotes): Seq[ColumnMeta] =
    import q.reflect.*
    resolve(key, live, sources) match
      case Right(cols) => cols
      case Left(msg)   => report.errorAndAbort(msg)
    end match
  end readSchema

  /** Load a snapshot from the compiler classpath (works for test compile resources). */
  private def loadFromClasspath(key: String, resourceName: String): Option[Seq[ColumnMeta]] =
    try
      val url = getClass.getClassLoader.getResource(resourceName)
      if url == null then None
      else
        val content = scala.io.Source.fromURL(url).mkString
        SchemaSnapshot.parseSnapshotJson(content, key)
      end if
    catch case _: Exception => None
  end loadFromClasspath

  private def notFoundMessage(key: String, sources: Seq[SchemaSource], lookup: String => Option[String]): String =
    val snapshotPath = sources
      .collectFirst { case SchemaSource.SnapshotFile(p) => p }
      .getOrElse(ConnectionResolver.snapshotPath(lookup))
    s"""Cannot infer DB schema for '$key': no live connection and no snapshot found.
       |
       |To fix, choose one of:
       |  A) Set system property or environment variable ${ConnectionResolver.urlEnvVar} to a JDBC URL
       |     (e.g. -D${ConnectionResolver.urlEnvVar}=... on the compiler's JVM).
       |     Optionally set ${ConnectionResolver.userEnvVar} and ${ConnectionResolver.passwordEnvVar}.
       |  B) Generate a snapshot file:
       |       SchemaSnapshot.write(conn, Map("$key" -> SchemaSnapshot.fromTable(conn, "...")))
       |     then commit '$snapshotPath' (or set ${ConnectionResolver.snapshotEnvVar}).
       |""".stripMargin
  end notFoundMessage

  /** `microsoft.sql.Types.DATETIMEOFFSET`: SQL Server's `datetimeoffset` keeps its offset, so it maps to `OffsetDateTime` rather than `Instant`. */
  private val MsSqlDateTimeOffset = -155

  /** Map a [[ColumnMeta]] to the Scala type of its column (wrapped in `Option` when nullable). */
  def jdbcTypeToTypeRepr(col: ColumnMeta)(using q: Quotes): q.reflect.TypeRepr =
    import q.reflect.*
    import java.sql.Types.*

    val base: TypeRepr = col.jdbcType match
      case TINYINT | SMALLINT | INTEGER                                                  => TypeRepr.of[Int]
      case BIGINT                                                                        => TypeRepr.of[Long]
      case REAL | FLOAT                                                                  => TypeRepr.of[Float]
      case DOUBLE                                                                        => TypeRepr.of[Double]
      case NUMERIC | DECIMAL                                                             => TypeRepr.of[BigDecimal]
      case BOOLEAN | BIT                                                                 => TypeRepr.of[Boolean]
      case CHAR | VARCHAR | LONGVARCHAR | NCHAR | NVARCHAR | LONGNVARCHAR | CLOB | NCLOB => TypeRepr.of[String]
      case DATE                                                                          => TypeRepr.of[java.time.LocalDate]
      case TIME                                                                          => TypeRepr.of[java.time.LocalTime]
      case TIMESTAMP                                                                     => TypeRepr.of[java.time.LocalDateTime]
      case TIMESTAMP_WITH_TIMEZONE                                                       => TypeRepr.of[java.time.Instant]
      case MsSqlDateTimeOffset                                                           => TypeRepr.of[java.time.OffsetDateTime]
      case BINARY | VARBINARY | LONGVARBINARY | BLOB                                     => TypeRepr.of[Array[Byte]]
      // UUID: Java UUID via OTHER or when dbTypeName = "uuid"
      case OTHER if col.dbTypeName == "uuid"  => TypeRepr.of[java.util.UUID]
      case OTHER if col.dbTypeName == "json"  => TypeRepr.of[String]
      case OTHER if col.dbTypeName == "jsonb" => TypeRepr.of[String]
      case other                              =>
        report.errorAndAbort(
          s"""Cannot map column '${col.name}' (JDBC type $other / DB type '${col.dbTypeName}') to a Scala type.
             |
             |Escape hatches:
             |  • Use DB.query with an explicit CAST in your SQL to convert to a supported type.
             |    Example: SELECT CAST(my_col AS VARCHAR) AS my_col FROM ...
             |  • Override the column type via a SQL alias to a supported JDBC type.
             |""".stripMargin
        )

    if col.nullable then TypeRepr.of[Option].appliedTo(base) else base
    end if
  end jdbcTypeToTypeRepr

  /** The tuple type `T1 *: T2 *: ... *: EmptyTuple` of `types`, in order. */
  def tupleTypeOf(using q: Quotes)(types: Seq[q.reflect.TypeRepr]): q.reflect.TypeRepr =
    import q.reflect.*
    types.foldRight(TypeRepr.of[EmptyTuple]) { (tpe, acc) =>
      TypeRepr.of[*:].appliedTo(List(tpe, acc))
    }
  end tupleTypeOf

end SchemaMacros
