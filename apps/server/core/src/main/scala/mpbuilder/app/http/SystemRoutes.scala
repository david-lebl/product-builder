package mpbuilder.app.http

import mpbuilder.api.{ApiConventions, ApiTapir, HealthStatus}
import mpbuilder.api.server.ApiServer
import mpbuilder.artwork.StagingArea
import mpbuilder.design.{DesignAssetArea, ProductionArea}
import mpbuilder.shared.*
import sttp.model.StatusCode
import sttp.shared.Identity
import sttp.tapir.*
import sttp.tapir.server.ServerEndpoint

/** Health/readiness probes, artwork blob downloads and the Swagger UI page. */
final class SystemRoutes(
    blobs: BlobStorage,
    storageLabel: String,
    version: String,
    readiness: => Either[String, Unit]
):
  private def status(s: String) = HealthStatus(s, storageLabel, version)

  private val probeEndpoints: List[ServerEndpoint[Any, Identity]] = List(
    ApiTapir.SystemEndpoints.healthz.serverLogic[Identity](_ => Right(status("ok"))),
    ApiTapir.SystemEndpoints.readyz.serverLogic[Identity](_ =>
      readiness.left.map(_ => status("unavailable")).map(_ => status("ready"))
    )
  )

  def endpoints: List[AnyEndpoint] = ApiTapir.SystemEndpoints.all

  // `GET /api/v1/blobs/<storage key…>` (`BlobPaths.download`) streams a stored file straight from the store —
  // never staged uploads (`staging/`), private Design Studio photo originals (`designs/`), or backoffice-only
  // manufacturing PDFs (`production/`), which require authenticated BFF download endpoints.
  private val blobEndpoint: ServerEndpoint[Any, Identity] =
    endpoint.get
      .in("api" / ApiConventions.apiVersion / "blobs" / paths)
      .errorOut(statusCode)
      .out(inputStreamBody.and(headers))
      .serverLogic[Identity] { segments =>
        BlobKey(segments.mkString("/")).filterOrElse(
          k => !StagingArea.contains(k) && !DesignAssetArea.contains(k) && !ProductionArea.contains(k),
          ()
        ) match
          case Left(_)    => Left(StatusCode.NotFound)
          case Right(key) =>
            blobs.open(key) match
              case Right(Some(content)) =>
                val dl = SystemRoutes.serve(content)
                Right((dl.body, dl.headers))
              case Right(None) =>
                Left(StatusCode.NotFound)
              case Left(e) =>
                PlatformLog.warn(s"Blob download of '${key.value}' failed: ${e.message}")
                Left(StatusCode.ServiceUnavailable)
      }

  val serverEndpoints: List[ServerEndpoint[Any, Identity]] = probeEndpoints :+ blobEndpoint

object SystemRoutes:

  /** No scripts, plugins or network access for anything opened straight from the blob endpoint. */
  val BlobCsp: String = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox"

  /** The streaming response for a stored object: its stored type (verified when it was ingested), inline only for
    * [[FileFormat.inlineSafe]] types and as an attachment otherwise (SVG included), never sniffable, sandboxed.
    */
  def serve(content: BlobContent): ApiServer.Download =
    val (contentType, disposition) = servingHeaders(content.info)
    val base                       = ApiServer.download(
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
  def docs(openApiJson: String): List[ServerEndpoint[Any, Identity]] = List(
    endpoint.get.in("openapi.json").out(stringJsonBody).serverLogicSuccess[Identity](_ => openApiJson),
    endpoint.get.in("docs").out(htmlBodyUtf8).serverLogicSuccess[Identity](_ => swaggerUi)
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
