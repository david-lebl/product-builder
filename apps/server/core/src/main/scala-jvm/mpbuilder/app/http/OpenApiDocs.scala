package mpbuilder.app.http

import io.circe.syntax.*
import sttp.apispec.openapi.Info
import sttp.apispec.openapi.circe.*
import sttp.tapir.docs.openapi.OpenAPIDocsInterpreter

/** JVM OpenAPI 3 document generation via `tapir-openapi-docs`. */
private[http] object OpenApiDocs:
  def openApiJson(endpoints: ApiHttpServer.Endpoints): Option[String] =
    Some(
      OpenAPIDocsInterpreter()
        .serverEndpointsToOpenAPI(
          endpoints,
          Info(
            ApiHttpServer.ApiTitle,
            ApiHttpServer.ApiVersion,
            description = Some("Storefront (`/api/v1/storefront`) and Staff Backoffice (`/api/v1/admin`) BFF APIs.")
          )
        )
        .asJson
        .deepDropNullValues
        .noSpaces
    )
