package mpbuilder.platform
package db

import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName

private[db] object PostgresTestServer:
  def defaultServer: PostgresTestSupport.Server =
    val container = new PostgreSQLContainer(
      DockerImageName.parse(PostgresTestSupport.image).asCompatibleSubstituteFor("postgres")
    )
    container
      .withUsername(PostgresTestSupport.user)
      .withPassword(PostgresTestSupport.password)
      .withDatabaseName("postgres")
      .start()
    PostgresTestSupport.Server(
      container.getHost,
      container.getMappedPort(5432),
      PostgresTestSupport.user,
      PostgresTestSupport.password
    )
