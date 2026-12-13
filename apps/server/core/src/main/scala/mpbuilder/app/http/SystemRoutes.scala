package mpbuilder.app.http

import cats.data.EitherT
import cats.effect.IO
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.api.server.ApiSchemas.given
import mpbuilder.api.server.ApiServer.octets
import mpbuilder.api.{ApiConventions, HealthStatus}
import mpbuilder.artwork.StagingArea
import mpbuilder.design.{DesignAssetArea, ProductionArea}
import mpbuilder.shared.*
import sttp.capabilities.fs2.Fs2Streams
import sttp.model.{Header, StatusCode}
import sttp.tapir.*
import sttp.tapir.generic.auto.*
import sttp.tapir.json.circe.*
import sttp.tapir.server.ServerEndpoint

/** Health/readiness probes, artwork blob downloads and the Swagger UI page. */
final class SystemRoutes(
    blobs: BlobStorage,
    storageLabel: String,
    version: String,
    readiness: => EitherT[IO, String, Unit]
):
  private def status(s: String) = HealthStatus(s, storageLabel, version)

  private val system = endpoint.tag("System")

  val endpoints: List[ServerEndpoint[Fs2Streams[IO], IO]] = List(
    system.get
      .in("healthz")
      .out(jsonBody[HealthStatus])
      .summary("Liveness probe")
      .serverLogicSuccess(_ => IO.pure(status("ok"))),
    system.get
      .in("readyz")
      .out(jsonBody[HealthStatus])
      .errorOut(statusCode(StatusCode.ServiceUnavailable))
      .summary("Readiness probe (database reachable)")
      .serverLogic(_ => readiness.value.map(_.left.map(_ => ()).map(_ => status("ready")))),
    // `GET /api/v1/blobs/<storage key…>` (`BlobPaths.download`) streams a stored file straight from the store —
    // never staged uploads (`staging/`), private Design Studio photo originals (`designs/`), or backoffice-only
    // manufacturing PDFs (`production/`), which require authenticated BFF download endpoints.
    system.get
      .in("api" / ApiConventions.apiVersion / "blobs" / paths)
      .out(headers)
      .out(octets)
      .errorOut(statusCode)
      .summary("Download a stored artwork file")
      .serverLogic { segments =>
        BlobKey(segments.mkString("/")).filterOrElse(
          k => !StagingArea.contains(k) && !DesignAssetArea.contains(k) && !ProductionArea.contains(k),
          ()
        ) match
          case Left(_)    => IO.pure(Left(StatusCode.NotFound))
          case Right(key) =>
            blobs.open(key).value.flatMap {
              case Right(Some(content)) => IO.pure(Right((SystemRoutes.servingHeaderList(content.info), content.body)))
              case Right(None)          => IO.pure(Left(StatusCode.NotFound))
              case Left(error)          =>
                Log
                  .warn(s"Blob download of '${key.value}' failed: ${error.message}")
                  .as(Left(StatusCode.ServiceUnavailable))
            }
      },
    system.get
      .in("docs")
      .out(htmlBodyUtf8)
      .summary("Swagger UI")
      .serverLogicSuccess(_ => IO.pure(SystemRoutes.swaggerUi))
  )

object SystemRoutes:

  /** No scripts, plugins or network access for anything opened straight from the blob endpoint. */
  val BlobCsp: String = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox"

  /** The response headers for a stored object: its stored type (verified when it was ingested), inline only for
    * [[FileFormat.inlineSafe]] types and as an attachment otherwise (SVG included), never sniffable, sandboxed.
    * Streamed bodies are chunked, so there is no `Content-Length`.
    */
  def servingHeaderList(info: BlobInfo): List[Header] =
    val (contentType, disposition) = servingHeaders(info)
    val base                       = List(
      Header("Content-Type", contentType),
      Header("Content-Disposition", disposition),
      Header("X-Content-Type-Options", "nosniff"),
      Header("Cross-Origin-Resource-Policy", "cross-origin"),
      Header("Cache-Control", "private, max-age=3600")
    )
    // A sandbox CSP breaks the browsers' built-in PDF viewers; every other type gets it.
    if contentType == FileFormat.Pdf.mimeType then base else base :+ Header("Content-Security-Policy", BlobCsp)

  /** `Content-Type` and `Content-Disposition` for a stored object; the file name is the key's last segment. */
  def servingHeaders(info: BlobInfo): (String, String) =
    val inline   = FileFormat.fromMediaType(info.contentType).exists(_.inlineSafe)
    val fileName = info.key.fileName.replaceAll("[^A-Za-z0-9._-]", "_")
    (info.contentType.value, s"""${if inline then "inline" else "attachment"}; filename="$fileName"""")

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
