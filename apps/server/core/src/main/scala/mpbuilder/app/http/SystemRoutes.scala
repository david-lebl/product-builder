package mpbuilder.app.http

import kyo.*
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.api.{ApiConventions, HealthStatus}
import mpbuilder.artwork.StagingArea
import mpbuilder.design.{DesignAssetArea, ProductionArea}
import mpbuilder.shared.*

/** Health/readiness probes, artwork blob downloads and the Swagger UI page. */
final class SystemRoutes(
    blobs: BlobStorage,
    storageLabel: String,
    version: String,
    readiness: => Unit < (Async & Abort[String])
):
  private def status(s: String) = HealthStatus(s, storageLabel, version)

  val handlers: Seq[HttpHandler[?, ?, ?]] = Seq(
    HttpRoute
      .getRaw("healthz")
      .response(_.bodyJson[HealthStatus])
      .metadata(_.tag("System").summary("Liveness probe"))
      .handler(_ => HttpResponse.ok(status("ok"))),
    HttpRoute
      .getRaw("readyz")
      .response(_.bodyJson[HealthStatus])
      .metadata(_.tag("System").summary("Readiness probe (database reachable)"))
      .handler { _ =>
        Abort.run[String](readiness).map {
          case Result.Success(_) => HttpResponse.ok(status("ready"))
          case _                 => HttpResponse.halt(HttpResponse.serviceUnavailable)
        }
      },
    // `GET /api/v1/blobs/<storage key…>` (`BlobPaths.download`) streams a stored file straight from the store —
    // never staged uploads (`staging/`), private Design Studio photo originals (`designs/`), or backoffice-only
    // manufacturing PDFs (`production/`), which require authenticated BFF download endpoints.
    HttpRoute
      .getRaw("api" / ApiConventions.apiVersion / "blobs" / HttpPath.Rest("key"))
      .response(_.bodyStream)
      .metadata(_.tag("System").summary("Download a stored artwork file"))
      .handler { req =>
        BlobKey(req.fields.key).filterOrElse(
          k => !StagingArea.contains(k) && !DesignAssetArea.contains(k) && !ProductionArea.contains(k),
          ()
        ) match
          case Left(_)    => HttpResponse.halt(HttpResponse.notFound)
          case Right(key) =>
            Abort.run[BlobError](blobs.open(key)).map {
              case Result.Success(Some(content)) => SystemRoutes.serve(content)
              case Result.Success(None)          => HttpResponse.halt(HttpResponse.notFound)
              case other                         =>
                Log
                  .warn(s"Blob download of '${key.value}' failed: $other")
                  .andThen(HttpResponse.halt(HttpResponse.serviceUnavailable))
            }
      },
    HttpRoute
      .getRaw("docs")
      .response(_.bodyText)
      .metadata(_.tag("System").summary("Swagger UI"))
      .handler(_ => HttpResponse.ok(SystemRoutes.swaggerUi).setHeader("Content-Type", "text/html; charset=utf-8"))
  )

object SystemRoutes:

  /** No scripts, plugins or network access for anything opened straight from the blob endpoint. */
  val BlobCsp: String = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox"

  /** The streaming response for a stored object: its stored type (verified when it was ingested), inline only for
    * [[FileFormat.inlineSafe]] types and as an attachment otherwise (SVG included), never sniffable, sandboxed.
    *
    * kyo-http frames streamed bodies with `Transfer-Encoding: chunked`, which rules out a `Content-Length` header.
    */
  def serve(content: BlobContent)(using Frame): HttpResponse["body" ~ Stream[Span[Byte], Async]] =
    val (contentType, disposition) = servingHeaders(content.info)
    val base                       = HttpResponse.ok
      .addField("body", bodyOf(content))
      .setHeader("Content-Type", contentType)
      .setHeader("Content-Disposition", disposition)
      .setHeader("X-Content-Type-Options", "nosniff")
      .setHeader("Cross-Origin-Resource-Policy", "cross-origin")
      .cacheControl("private, max-age=3600")
    // A sandbox CSP breaks the browsers' built-in PDF viewers; every other type gets it.
    if contentType == FileFormat.Pdf.mimeType then base else base.setHeader("Content-Security-Policy", BlobCsp)

  /** `Content-Type` and `Content-Disposition` for a stored object; the file name is the key's last segment. */
  def servingHeaders(info: BlobInfo): (String, String) =
    val inline   = FileFormat.fromMediaType(info.contentType).exists(_.inlineSafe)
    val fileName = info.key.fileName.replaceAll("[^A-Za-z0-9._-]", "_")
    (info.contentType.value, s"""${if inline then "inline" else "attachment"}; filename="$fileName"""")

  /** The object's bytes; a store failure mid-transfer can no longer change the status, so it ends the response
    * (logged by the server) and the client sees a truncated body.
    */
  private def bodyOf(content: BlobContent)(using Frame): Stream[Span[Byte], Async] =
    Stream(
      Abort.recoverOrThrow[Unit, BlobError, Nothing, Emit[Chunk[Span[Byte]]] & Async](e =>
        throw new java.io.IOException(s"Reading '${content.info.key.value}' failed: ${e.message}")
      )(content.body.emit)
    )

  /** Swagger UI (from a CDN) rendering the OpenAPI document kyo-http generates from the routes. */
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
