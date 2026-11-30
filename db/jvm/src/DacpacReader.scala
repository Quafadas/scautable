package io.github.quafadas.scautable.db

import java.io.InputStream
import java.nio.file.{Files, Path}
import java.security.MessageDigest
import java.util.zip.{ZipException, ZipFile}
import javax.xml.stream.{XMLInputFactory, XMLStreamConstants, XMLStreamReader}

import scala.collection.immutable.ListMap

/** A schema-qualified table name, e.g. `dbo.Trades`. */
final case class QualifiedName(schema: String, table: String):
  override def toString: String = s"$schema.$table"
end QualifiedName

/** The tables of a dacpac, in declaration order.
  *
  * Each table maps to its columns, or to an error if any column cannot be described (a computed column, or a type the reader does not know). Errors are per table so that one
  * unsupported table does not stop the others being used.
  */
final case class DacpacModel(tables: ListMap[QualifiedName, Either[String, Seq[ColumnMeta]]], caseSensitive: Boolean):

  /** Look up a table; `schema` defaults to `dbo`. Matching follows the model's collation (case-insensitive unless the dacpac says otherwise). */
  def table(schema: Option[String], table: String): Either[String, Seq[ColumnMeta]] =
    lookup(schema, table).map(_._2)

  /** As [[table]], also returning the table's name as the dacpac spells it, for generating SQL. */
  def lookup(schema: Option[String], table: String): Either[String, (QualifiedName, Seq[ColumnMeta])] =
    val wanted = QualifiedName(schema.getOrElse(DacpacReader.defaultSchema), table)
    def same(a: String, b: String) = if caseSensitive then a == b else a.equalsIgnoreCase(b)
    tables
      .collectFirst { case (name, cols) if same(name.schema, wanted.schema) && same(name.table, wanted.table) => cols.map(name -> _) }
      .getOrElse {
        val candidates = SchemaReader.nearMisses(tables.keys.map(_.toString).toSeq, wanted.toString)
        val hint = if candidates.nonEmpty then s"\n  Did you mean one of: ${candidates.mkString(", ")}?" else ""
        Left(s"Table '$wanted' not found in dacpac.$hint")
      }
  end lookup
end DacpacModel

/** Reads table schemas from a SQL Server dacpac (the build output of a SQL project) without a database.
  *
  * Only `model.xml` inside the dacpac is read. Each column becomes the [[ColumnMeta]] that the Microsoft JDBC driver reports for it from `DatabaseMetaData.getColumns`, so a schema
  * from a dacpac is interchangeable with one read from a live connection by [[SchemaReader.forTable]].
  */
object DacpacReader:

  val defaultSchema: String = "dbo"

  /** Parse every table in the dacpac at `path`.
    *
    * @throws IllegalArgumentException
    *   if the file is missing or is not a dacpac.
    */
  def read(path: Path): DacpacModel =
    withModelXml(path)(parse)

  /** SHA-256 (lower-case hex) of the dacpac's `model.xml`. Other entries carry build timestamps, so this changes only when the schema does. */
  def modelHash(path: Path): String =
    withModelXml(path) { in =>
      MessageDigest.getInstance("SHA-256").digest(in.readAllBytes()).map(b => f"$b%02x").mkString
    }

  // ---------------------------------------------------------------------------
  // Type mapping: what mssql-jdbc reports from getColumns (DATA_TYPE, TYPE_NAME)
  // ---------------------------------------------------------------------------

  // Codes from microsoft.sql.Types, which have no java.sql.Types equivalent.
  private val DateTimeOffset = -155
  private val SqlVariant = -150

  /** Built-in type name (lower case, no schema) to `(jdbcType, dbTypeName)`. `precision` only matters for `float`. */
  private def builtIn(name: String, precision: Option[Int]): Option[(Int, String)] =
    import java.sql.Types.*
    name match
      case "tinyint"                                              => Some((TINYINT, name))
      case "smallint"                                             => Some((SMALLINT, name))
      case "int"                                                  => Some((INTEGER, name))
      case "bigint"                                               => Some((BIGINT, name))
      case "bit"                                                  => Some((BIT, name))
      case "decimal" | "money" | "smallmoney"                     => Some((DECIMAL, name))
      case "numeric"                                              => Some((NUMERIC, name))
      case "float" if precision.exists(_ <= 24)                   => Some((REAL, "real")) // SQL Server stores float(1..24) as real
      case "float"                                                => Some((DOUBLE, name))
      case "real"                                                 => Some((REAL, name))
      case "char" | "uniqueidentifier"                            => Some((CHAR, name))
      case "varchar"                                              => Some((VARCHAR, name))
      case "nchar"                                                => Some((NCHAR, name))
      case "nvarchar" | "sysname"                                 => Some((NVARCHAR, name))
      case "text"                                                 => Some((LONGVARCHAR, name))
      case "ntext" | "xml"                                        => Some((LONGNVARCHAR, name))
      case "date"                                                 => Some((DATE, name))
      case "time"                                                 => Some((TIME, name))
      case "datetime" | "datetime2" | "smalldatetime"             => Some((TIMESTAMP, name))
      case "datetimeoffset"                                       => Some((DateTimeOffset, name))
      case "binary"                                               => Some((BINARY, name))
      case "rowversion" | "timestamp"                             => Some((BINARY, "timestamp"))
      case "varbinary" | "hierarchyid" | "geography" | "geometry" => Some((VARBINARY, name))
      case "image"                                                => Some((LONGVARBINARY, name))
      case "sql_variant"                                          => Some((SqlVariant, name))
      case _                                                      => None
    end match
  end builtIn

  // ---------------------------------------------------------------------------
  // model.xml -> DacpacModel
  // ---------------------------------------------------------------------------

  private def parse(in: InputStream): DacpacModel =
    val (caseSensitive, elements) = readElements(in)
    val aliases = elements.filter(_.attr("Type").contains("SqlUserDefinedDataType")).flatMap(e => e.attr("Name").map(_ -> e)).toMap
    val tables = elements.filter(_.attr("Type").contains("SqlTable")).flatMap { t =>
      parseName(t.attr("Name").getOrElse("")) match
        case Vector(schema, table) =>
          val name = QualifiedName(schema, table)
          Some(name -> tableColumns(name, t, aliases))
        case _ => None
    }
    DacpacModel(ListMap.from(tables), caseSensitive)
  end parse

  private def tableColumns(table: QualifiedName, t: Node, aliases: Map[String, Node]): Either[String, Seq[ColumnMeta]] =
    val results = t.related("Columns").filter(_.tag == "Element").zipWithIndex.map((c, i) => column(table, c, i + 1, aliases))
    val errors = results.collect { case Left(e) => e }
    if errors.nonEmpty then Left(errors.mkString("\n")) else Right(results.collect { case Right(c) => c })
    end if
  end tableColumns

  private def column(table: QualifiedName, c: Node, position: Int, aliases: Map[String, Node]): Either[String, ColumnMeta] =
    val name = parseName(c.attr("Name").getOrElse("")).lastOption.getOrElse("")
    def unsupported(why: String) = Left(s"Column '$name' of table '$table': $why")

    c.attr("Type") match
      case Some("SqlSimpleColumn") =>
        val spec = c.related("TypeSpecifier").headOption
        val ref = spec.flatMap(_.related("Type").find(_.tag == "References"))
        val precision = spec.flatMap(_.property("Precision")).flatMap(_.toIntOption)
        val identity = c.property("IsIdentity").contains("True")

        // Built-in types resolve directly; anything else must be an alias type (CREATE TYPE ... FROM ...).
        val resolved: Option[(Int, String)] = ref.flatMap { r =>
          val refName = r.attr("Name").getOrElse("")
          val simple = parseName(refName).lastOption.getOrElse("").toLowerCase
          if r.attr("ExternalSource").contains("BuiltIns") then builtIn(simple, precision)
          else
            aliases.get(refName).flatMap { alias =>
              val baseRef = alias.related("Type").find(_.tag == "References").flatMap(_.attr("Name")).getOrElse("")
              val basePrecision = alias.property("Precision").flatMap(_.toIntOption)
              // getColumns reports an alias column with its base type's code but the alias's own name.
              builtIn(parseName(baseRef).lastOption.getOrElse("").toLowerCase, basePrecision)
                .map((t, _) => (t, simple))
            }
          end if
        }

        resolved match
          case Some((jdbcType, typeName)) =>
            // DacFx writes IsNullable="False" for every NOT NULL column, including NOT NULL inherited from an alias type.
            val nullable = !c.property("IsNullable").contains("False")
            val dbTypeName =
              if !identity then typeName
              else if typeName == "decimal" || typeName == "numeric" then s"$typeName() identity"
              else s"$typeName identity"
            Right(ColumnMeta(name, jdbcType, dbTypeName, nullable, position))
          case None =>
            val typeName = ref.flatMap(_.attr("Name")).getOrElse("<missing>")
            unsupported(s"SQL Server type $typeName is not supported by the dacpac reader.")
        end match

      case Some("SqlComputedColumn") =>
        unsupported("computed columns are not supported; a dacpac records only the expression, not its type.")
      case other =>
        unsupported(s"unsupported column kind ${other.getOrElse("<missing>")}.")
    end match
  end column

  /** Split a bracketed multi-part name such as `[dbo].[Odd]]Name]` into its unescaped parts. */
  private[db] def parseName(s: String): Vector[String] =
    val parts = Vector.newBuilder[String]
    val sb = new StringBuilder
    var i = 0
    while i < s.length do
      if s(i) == '[' then
        sb.clear()
        i += 1
        var done = false
        while !done && i < s.length do
          if s(i) == ']' && i + 1 < s.length && s(i + 1) == ']' then
            sb += ']'
            i += 2
          else if s(i) == ']' then
            done = true
            i += 1
          else
            sb += s(i)
            i += 1
        end while
        parts += sb.result()
      else i += 1 // the '.' separator
    end while
    parts.result()
  end parseName

  // ---------------------------------------------------------------------------
  // Streaming XML: keep only the top-level elements we need as small trees
  // ---------------------------------------------------------------------------

  private final case class Node(tag: String, attrs: Map[String, String], children: Vector[Node]):
    def attr(name: String): Option[String] = attrs.get(name)

    def property(name: String): Option[String] =
      children.find(n => n.tag == "Property" && n.attr("Name").contains(name)).flatMap(_.attr("Value"))

    /** The elements and references under `<Relationship Name=name><Entry>...`. */
    def related(name: String): Vector[Node] =
      children
        .filter(n => n.tag == "Relationship" && n.attr("Name").contains(name))
        .flatMap(_.children.filter(_.tag == "Entry"))
        .flatMap(_.children)
  end Node

  private val keptTypes = Set("SqlTable", "SqlUserDefinedDataType")

  /** Returns the model's case sensitivity and its top-level tables and alias types. Everything else (procedures, views, ...) is skipped without being built. */
  private def readElements(in: InputStream): (Boolean, Vector[Node]) =
    val factory = XMLInputFactory.newFactory()
    factory.setProperty(XMLInputFactory.SUPPORT_DTD, false)
    factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
    val r = factory.createXMLStreamReader(in)
    try
      var caseSensitive = false
      val kept = Vector.newBuilder[Node]
      var depth = 0
      while r.hasNext do
        r.next() match
          case XMLStreamConstants.START_ELEMENT =>
            depth += 1
            if depth == 1 then caseSensitive = Option(r.getAttributeValue(null, "CollationCaseSensitive")).contains("True")
            // DataSchemaModel (1) > Model (2) > Element (3)
            else if depth == 3 then
              if r.getLocalName == "Element" && keptTypes.contains(r.getAttributeValue(null, "Type")) then kept += readNode(r)
              else skip(r)
              end if
              depth -= 1
            end if
          case XMLStreamConstants.END_ELEMENT => depth -= 1
          case _                              => ()
      end while
      (caseSensitive, kept.result())
    finally r.close()
    end try
  end readElements

  /** Build the subtree rooted at the current START_ELEMENT; returns positioned on its END_ELEMENT. Text content is ignored. */
  private def readNode(r: XMLStreamReader): Node =
    val tag = r.getLocalName
    val attrs = (0 until r.getAttributeCount).map(i => r.getAttributeLocalName(i) -> r.getAttributeValue(i)).toMap
    val children = Vector.newBuilder[Node]
    var open = true
    while open do
      r.next() match
        case XMLStreamConstants.START_ELEMENT => children += readNode(r)
        case XMLStreamConstants.END_ELEMENT   => open = false
        case _                                => ()
    end while
    Node(tag, attrs, children.result())
  end readNode

  /** Skip the subtree rooted at the current START_ELEMENT; returns positioned on its END_ELEMENT. */
  private def skip(r: XMLStreamReader): Unit =
    var depth = 1
    while depth > 0 do
      r.next() match
        case XMLStreamConstants.START_ELEMENT => depth += 1
        case XMLStreamConstants.END_ELEMENT   => depth -= 1
        case _                                => ()
    end while
  end skip

  private def withModelXml[A](path: Path)(f: InputStream => A): A =
    if !Files.isRegularFile(path) then throw new IllegalArgumentException(s"Dacpac not found: $path")
    end if
    val zip =
      try new ZipFile(path.toFile)
      catch case e: ZipException => throw new IllegalArgumentException(s"'$path' is not a dacpac (not a zip archive): ${e.getMessage}")
    try
      val entry = Option(zip.getEntry("model.xml")).getOrElse(throw new IllegalArgumentException(s"'$path' is not a dacpac: it has no model.xml."))
      val in = zip.getInputStream(entry)
      try f(in)
      finally in.close()
      end try
    finally zip.close()
    end try
  end withModelXml

end DacpacReader
