package io.github.quafadas.scautable.db

/** A place the schema macros can read [[ColumnMeta]] from at compile time.
  *
  * Macros try an ordered list of sources and take the first one that yields columns. See [[SchemaSource.defaultChain]] for the chain used by `DB.table`, `DB.query` and
  * `DB.sqlTable`.
  */
private[scautable] enum SchemaSource:

  /** A live JDBC connection configured via `SCAUTABLE_DB_URL` (system property or env var). Skipped when no URL is set; a failure once connected is a hard error, not a fall
    * through to the next source.
    */
  case Live

  /** A JSON snapshot file on the filesystem, as written by [[SchemaSnapshot.write]]. */
  case SnapshotFile(path: String)

  /** A JSON snapshot resource on the compiler classpath (e.g. test resources). */
  case ClasspathSnapshot(resourceName: String)
end SchemaSource

private[scautable] object SchemaSource:

  /** Live connection, then the snapshot file (`SCAUTABLE_DB_SNAPSHOT` or the default path), then the classpath snapshot. Evaluated at macro expansion time. */
  def defaultChain(lookup: String => Option[String] = ConnectionResolver.lookup): Seq[SchemaSource] =
    Seq(
      Live,
      SnapshotFile(ConnectionResolver.snapshotPath(lookup)),
      ClasspathSnapshot(SchemaSnapshot.defaultSnapshotPath)
    )
end SchemaSource
