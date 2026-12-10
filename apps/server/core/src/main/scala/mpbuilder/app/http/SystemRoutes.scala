package mpbuilder.app.http

import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.api.ApiKernelSchemas.given
import mpbuilder.api.server.ApiServer.given
import mpbuilder.api.{ApiConventions, HealthStatus}
import mpbuilder.api.server.ApiServer.doc
import mpbuilder.artwork.StagingArea
import mpbuilder.design.{DesignAssetArea, ProductionArea}
import mpbuilder.shared.*
import zio.*
import zio.http.*
import zio.http.endpoint.Endpoint

/** Health/readiness probes, artwork blob downloads and the Swagger UI page. */
final class SystemRoutes(
    blobs: BlobStorage,
    storageLabel: String,
    version: String,
    readiness: => IO[String, Unit]
):
  private def status(s: String) = HealthStatus(s, storageLabel, version)

  private val healthz =
    Endpoint(Method.GET / "healthz").out[HealthStatus].doc("System", "Liveness probe")

  private val readyz =
    Endpoint(Method.GET / "readyz")
      .out[HealthStatus]
      .outError[HealthStatus](Status.ServiceUnavailable)
      .doc("System", "Readiness probe (database reachable)")

  def endpoints: List[Endpoint[?, ?, ?, ?, ?]] = List(healthz, readyz)

  val routes: Routes[Any, Response] = Routes(
    healthz.implement(_ => ZIO.succeed(status("ok"))),
    readyz.implement(_ => readiness.mapBoth(_ => status("unavailable"), _ => status("ready"))),
    // `GET /api/v1/blobs/<storage key…>` (`BlobPaths.download`) streams a stored file straight from the store —
    // never staged uploads (`staging/`), private Design Studio photo originals (`designs/`), or backoffice-only
    // manufacturing PDFs (`production/`), which require authenticated BFF download endpoints.
    Method.GET / "api" / ApiConventions.apiVersion / "blobs" / trailing -> handler { (path: Path, _: Request) =>
      BlobKey(path.segments.mkString("/")).filterOrElse(
        k => !StagingArea.contains(k) && !DesignAssetArea.contains(k) && !ProductionArea.contains(k),
        ()
      ) match
        case Left(_)    => ZIO.succeed(Response.notFound)
        case Right(key) =>
          blobs
            .open(key)
            .map {
              case Some(content) => SystemRoutes.serve(content)
              case None          => Response.notFound
            }
            .catchAll(e =>
              ZIO
                .logWarning(s"Blob download of '${key.value}' failed: ${e.message}")
                .as(Response.status(Status.ServiceUnavailable))
            )
    }
  )

object SystemRoutes:

  /** No scripts, plugins or network access for anything opened straight from the blob endpoint. */
  val BlobCsp: String = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox"

  /** The streaming response for a stored object: its stored type (verified when it was ingested), inline only for
    * [[FileFormat.inlineSafe]] types and as an attachment otherwise (SVG included), never sniffable, sandboxed.
    */
  def serve(content: BlobContent): Response =
    val (contentType, disposition) = servingHeaders(content.info)
    val base                       = mpbuilder.api.server.ApiServer.download(
      content,
      "Content-Disposition"          -> disposition,
      "X-Content-Type-Options"       -> "nosniff",
      "Cross-Origin-Resource-Policy" -> "cross-origin",
      "Cache-Control"                -> "private, max-age=3600"
    )
    // A sandbox CSP breaks the browsers' built-in PDF viewers; every other type gets it.
    if contentType == FileFormat.Pdf.mimeType then base else base.addHeader("Content-Security-Policy", BlobCsp)

  /** `Content-Type` and `Content-Disposition` for a stored object; the file name is the key's last segment. */
  def servingHeaders(info: BlobInfo): (String, String) =
    val inline   = FileFormat.fromMediaType(info.contentType).exists(_.inlineSafe)
    val fileName = info.key.fileName.replaceAll("[^A-Za-z0-9._-]", "_")
    (info.contentType.value, s"""${if inline then "inline" else "attachment"}; filename="$fileName"""")

  /** `/openapi.json` (the document generated from the endpoints) and the Swagger UI page at `/docs`. */
  def docs(openApiJson: String): Routes[Any, Response] = Routes(
    Method.GET / "openapi.json" -> handler(Response.json(openApiJson)),
    Method.GET / "docs"         -> handler(
      Response(
        headers = Headers(
          Header.ContentType(zio.http.MediaType.text.html, charset = Some(java.nio.charset.StandardCharsets.UTF_8))
        ),
        body = Body.fromString(swaggerUi)
      )
    )
  )

  /** Swagger UI (from a CDN) rendering the OpenAPI document generated from the endpoints. */
  val swaggerUi: String =
    """<!doctype html>
      |<html lang="en">
      |<head>
      |  <meta charset="utf-8"/>
      |  <meta name="viewport" content="width=device-width, initial-scale=1"/>
      |  <title>PrintCraft Platform API</title>
      |  <link rel="stylesheet" href="https://cdn.jsdelivr.net/npm/swagger-ui-dist@5.17.14/swagger-ui.css"/>
      |</head>
      |<body>
      |  <div id="swagger-ui"></div>
      |  <script src="https://cdn.jsdelivr.net/npm/swagger-ui-dist@5.17.14/swagger-ui-bundle.js"></script>
      |  <script>window.ui = SwaggerUIBundle({ url: "/openapi.json", dom_id: "#swagger-ui" });</script>
      |</body>
      |</html>
      |""".stripMargin
