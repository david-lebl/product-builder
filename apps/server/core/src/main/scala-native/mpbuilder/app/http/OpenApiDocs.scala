package mpbuilder.app.http

/** Scala Native OpenAPI 3 document provider: serves the OpenAPI JSON generated at build time by `DumpOpenApiMain`. */
private[http] object OpenApiDocs:
  def openApiJson(endpoints: ApiHttpServer.Endpoints): Option[String] =
    Some(EmbeddedOpenApi.json)
