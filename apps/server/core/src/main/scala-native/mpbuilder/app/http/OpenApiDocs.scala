package mpbuilder.app.http

/** Scala Native OpenAPI 3 document provider.
  *
  * `tapir-openapi-docs` is JVM-only; build-time embedded OpenAPI generation is wired in Phase 4.
  */
private[http] object OpenApiDocs:
  def openApiJson(endpoints: ApiHttpServer.Endpoints): Option[String] = None
