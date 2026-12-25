package mpbuilder.app.http

import mpbuilder.backoffice.BackofficeFacade
import mpbuilder.shared.{BlobStorage, Effects}
import mpbuilder.storefront.StorefrontFacade

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}

/** Build-time OpenAPI 3 generator invoked by Mill to embed `openapi.json` into the Scala Native server binary.
  *
  * Route builders only capture facades inside `serverLogic` lambdas and never dereference them while building endpoint
  * metadata, so null placeholders produce the exact OpenAPI document served by the JVM binary.
  */
object DumpOpenApiMain:
  def main(args: Array[String]): Unit =
    val outPath = Paths.get(args.headOption.getOrElse(sys.error("Expected output path argument")))
    val endpoints = ApiHttpServer.endpoints(
      storefront = null.asInstanceOf[StorefrontFacade],
      backoffice = null.asInstanceOf[BackofficeFacade],
      blobs = null.asInstanceOf[BlobStorage],
      storageLabel = "postgres",
      readiness = Effects.unit[String]
    )
    val json = OpenApiDocs.openApiJson(endpoints).getOrElse(sys.error("JVM OpenAPI generation returned None"))
    val _    = Files.createDirectories(outPath.getParent)
    val _    = Files.writeString(outPath, json, StandardCharsets.UTF_8)
