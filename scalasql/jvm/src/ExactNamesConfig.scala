package io.github.quafadas.scautable.scalasql

/** The scalasql `Config` used by `DB.connection` and `DB.sqlConnectionAndTable`: table and column names are sent to the database exactly as the schema reported them.
  *
  * scalasql's default mappers turn camelCase into snake_case, which would render a SQL Server table `dbo.AliasTypes` as `dbo.alias_types`. Names inferred from a database (or a
  * dacpac) are already the database's own, so they are not mapped.
  *
  * scalasql also renders column names and select labels raw. A name that is not a plain identifier, or is a reserved word (`Order Id`, `Select`, `Odd]Bracket`), is therefore
  * quoted with `quoteIdentifier`. Plain names are left unquoted, so databases that fold unquoted names (H2, PostgreSQL) still match them case-insensitively as before.
  */
final class ExactNamesConfig(quoteIdentifier: String => String) extends scalasql.Config:
  override def tableNameMapper(v: String): String = v
  override def columnNameMapper(v: String): String = quoteIfNeeded(v)

  // Labels follow scalasql's own rules (a "res" prefix where needed, tokens joined by "_"), then are quoted as a whole. Subqueries refer to the same quoted label.
  override def renderColumnLabel(tokens: Seq[String]): String = quoteIfNeeded(super.renderColumnLabel(tokens))

  private def quoteIfNeeded(name: String): String =
    if ExactNamesConfig.isPlain(name) then name else quoteIdentifier(name)
end ExactNamesConfig

object ExactNamesConfig:

  private val identifier = "[A-Za-z_][A-Za-z0-9_]*".r

  /** True if `name` can appear unquoted in SQL on every supported database. */
  def isPlain(name: String): Boolean =
    identifier.matches(name) && !reserved.contains(name.toUpperCase)

  /** Reserved in at least one of SQL Server, PostgreSQL or H2. A name in this set is quoted even though it matches the identifier pattern. */
  private val reserved: Set[String] = Set(
    "ADD", "ALL", "ALTER", "AND", "ANY", "ARRAY", "AS", "ASC", "AUTHORIZATION", "BACKUP", "BEGIN", "BETWEEN", "BOTH", "BREAK", "BROWSE", "BULK", "BY", "CASCADE", "CASE",
    "CAST", "CHECK", "CHECKPOINT", "CLOSE", "CLUSTERED", "COALESCE", "COLLATE", "COLUMN", "COMMIT", "COMPUTE", "CONSTRAINT", "CONTAINS", "CONTAINSTABLE", "CONTINUE",
    "CONVERT", "CREATE", "CROSS", "CURRENT", "CURRENT_CATALOG", "CURRENT_DATE", "CURRENT_PATH", "CURRENT_ROLE", "CURRENT_SCHEMA", "CURRENT_TIME", "CURRENT_TIMESTAMP",
    "CURRENT_USER", "CURSOR", "DATABASE", "DAY", "DBCC", "DEALLOCATE", "DECLARE", "DEFAULT", "DELETE", "DENY", "DESC", "DISK", "DISTINCT", "DISTRIBUTED", "DO", "DOUBLE",
    "DROP", "DUMP", "ELSE", "END", "ERRLVL", "ESCAPE", "EXCEPT", "EXEC", "EXECUTE", "EXISTS", "EXIT", "EXTERNAL", "FALSE", "FETCH", "FILE", "FILLFACTOR", "FOR",
    "FOREIGN", "FREETEXT", "FREETEXTTABLE", "FROM", "FULL", "FUNCTION", "GOTO", "GRANT", "GROUP", "GROUPS", "HAVING", "HOLDLOCK", "HOUR", "IDENTITY", "IDENTITYCOL",
    "IDENTITY_INSERT", "IF", "ILIKE", "IN", "INDEX", "INNER", "INSERT", "INTERSECT", "INTERVAL", "INTO", "IS", "JOIN", "KEY", "KILL", "LEADING", "LEFT", "LIKE",
    "LIMIT", "LINENO", "LOAD", "LOCALTIME", "LOCALTIMESTAMP", "MERGE", "MINUS", "MINUTE", "MONTH", "NATIONAL", "NATURAL", "NOCHECK", "NONCLUSTERED", "NOT", "NULL",
    "NULLIF", "OF", "OFF", "OFFSET", "OFFSETS", "ON", "OPEN", "OPENDATASOURCE", "OPENQUERY", "OPENROWSET", "OPENXML", "OPTION", "OR", "ORDER", "OUTER", "OVER",
    "PERCENT", "PIVOT", "PLAN", "PRECISION", "PRIMARY", "PRINT", "PROC", "PROCEDURE", "PUBLIC", "QUALIFY", "RAISERROR", "READ", "READTEXT", "RECONFIGURE", "REFERENCES",
    "REGEXP", "REPLICATION", "RESTORE", "RESTRICT", "RETURN", "REVERT", "REVOKE", "RIGHT", "ROLLBACK", "ROW", "ROWCOUNT", "ROWGUIDCOL", "ROWNUM", "ROWS", "RULE",
    "SAVE", "SCHEMA", "SECOND", "SECURITYAUDIT", "SELECT", "SESSION_USER", "SET", "SETUSER", "SHUTDOWN", "SOME", "STATISTICS", "SYMMETRIC", "SYSTEM_USER",
    "SYSTEM_TIME", "TABLE", "TABLESAMPLE", "TEXTSIZE", "THEN", "TO", "TOP", "TRAILING", "TRAN", "TRANSACTION", "TRIGGER", "TRUE", "TRUNCATE", "TRY_CONVERT",
    "TSEQUAL", "UESCAPE", "UNION", "UNIQUE", "UNKNOWN", "UNPIVOT", "UPDATE", "UPDATETEXT", "USE", "USER", "USING", "VALUE", "VALUES", "VARYING", "VIEW", "WAITFOR",
    "WHEN", "WHERE", "WHILE", "WINDOW", "WITH", "WITHIN", "WRITETEXT", "YEAR", "_ROWID_"
  )

end ExactNamesConfig
