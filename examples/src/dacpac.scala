package dacpacexample

import io.github.quafadas.scautable.db.*
import io.github.quafadas.scautable.scalasql.*
import io.github.quafadas.table.*
import scalasql.MsSqlDialect.*

/** Typed tables from a SQL Server dacpac: the fixture in db/test/resources/dacpac-fixture, located and hashed by the build (see `dacpacInfo` in examples/package.mill).
  *
  * Compiling needs no database. Running needs SCAUTABLE_DB_URL / _USER / _PASSWORD pointing at a SQL Server with the dacpac published, and mssql-jdbc on the classpath.
  */
@main def dacpacOrders(): Unit =
  // scalasql: the filter runs on the server.
  val orders = DB.sqlTableDacpac[MsSqlServer](DacpacInfo.path, "sales.Orders", DacpacInfo.hash)
  val db = DB.connection[MsSqlServer]
  val acme = db.run(orders.select.filter(_.Customer === "Acme").sortBy(_.PlacedAt).desc)
  acme.ptbln

  // Plain iterator: one SELECT of every column, then scautable's own column operations.
  val temporal = DB.tableDacpac[MsSqlServer](DacpacInfo.path, "TemporalTypes", DacpacInfo.hash)
  temporal.toSeq.ptbln
end dacpacOrders
