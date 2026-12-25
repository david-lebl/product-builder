package mpbuilder.platform
package db

/** On Scala Native (no Testcontainers), falls back to a local PostgreSQL on `127.0.0.1:5432` when
  * `TEST_DATABASE_URL` is not set.
  */
private[db] object PostgresTestServer:
  def defaultServer: PostgresTestSupport.Server =
    PostgresTestSupport.Server("127.0.0.1", 5432, PostgresTestSupport.user, PostgresTestSupport.password)
