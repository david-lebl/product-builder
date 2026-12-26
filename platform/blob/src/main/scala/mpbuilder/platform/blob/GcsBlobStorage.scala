package mpbuilder.platform
package blob

import cats.data.EitherT
import cats.effect.*
import cats.syntax.all.*
import fs2.Stream
import io.circe.{HCursor, Json}
import io.circe.parser.parse
import mpbuilder.shared.*
import org.http4s.{Header, Headers, Method, Request, Status, Uri}
import org.http4s.client.Client
import org.http4s.ember.client.EmberClientBuilder
import org.typelevel.ci.CIString
import org.typelevel.log4cats.LoggerFactory
import org.typelevel.log4cats.noop.NoOpFactory

import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.Path
import scala.concurrent.duration.*

/** Configuration for [[GcsBlobStorage]].
  *
  * Authentication precedence:
  *   1. `GCS_ACCESS_TOKEN` environment variable (Bearer token)
  *   2. When `endpoint` is set and neither credential option is provided, no `Authorization` header is sent (for local
  *      emulators such as `fake-gcs-server`).
  *   3. Otherwise an access token is fetched from the GCE metadata server (`metadata.google.internal`) and cached.
  */
final case class GcsBlobConfig(
    bucket: String,
    projectId: Option[String] = None,
    keyPrefix: Option[String] = None,
    credentialsFile: Option[Path] = None,
    credentialsJson: Option[String] = None,
    endpoint: Option[String] = None
):
  override def toString: String =
    s"GcsBlobConfig(bucket=$bucket, projectId=${projectId.getOrElse("-")}, prefix=${keyPrefix.getOrElse("-")}, " +
      s"credentialsFile=${credentialsFile.fold("-")(_.toString)}, " +
      s"credentialsJson=${credentialsJson.fold("-")(_ => "***")}, " +
      s"endpoint=${endpoint.getOrElse("-")})"

/** Cross-platform (JVM & Scala Native) Google Cloud Storage [[BlobStorage]] adapter over the GCS JSON v1 REST API
  * (`http4s-ember-client` + `circe`). Objects live under `keyPrefix` (if any) inside `bucket`; the content type is the
  * object's `Content-Type`.
  */
final class GcsBlobStorage(
    client: Client[IO],
    config: GcsBlobConfig,
    tokenCache: Ref[IO, Option[GcsBlobStorage.CachedToken]]
) extends BlobStorage:
  import GcsBlobStorage.*

  private val baseUrl: String =
    config.endpoint.map(_.stripSuffix("/")).getOrElse("https://storage.googleapis.com")

  private val encodedBucket: String =
    encodeSegment(config.bucket)

  private val normalizedPrefix: Option[String] =
    config.keyPrefix.map(_.trim.stripPrefix("/").stripSuffix("/")).filter(_.nonEmpty)

  private def objectName(key: BlobKey): String =
    normalizedPrefix.fold(key.value)(p => s"$p/${key.value}")

  private def encodeSegment(value: String): String =
    URLEncoder.encode(value, UTF_8.name()).replace("+", "%20")

  private def parseUri(url: String): EitherT[IO, BlobError, Uri] =
    EitherT.fromEither[IO](
      Uri.fromString(url).leftMap(pf => BlobError.StorageFailure(s"Invalid GCS URI '$url': ${pf.sanitized}"))
    )

  private def authHeader: IO[Option[Header.Raw]] =
    resolveAuthHeader(config, client, tokenCache)

  private def buildHeaders(extra: Header.Raw*): IO[Headers] =
    authHeader.map(auth => Headers(auth.toList ++ extra))

  private def liftHttp[A](fa: IO[A]): EitherT[IO, BlobError, A] =
    BlobStorage.attempt(
      fa.adaptError {
        case e: BlobStreamError => e
        case e: Exception       => BlobStreamError(toBlobError(e))
      }
    )

  override def put(key: BlobKey, contentType: MediaType, body: ByteStream): EitherT[IO, BlobError, BlobInfo] =
    val encodedName = encodeSegment(objectName(key))
    val url         = s"$baseUrl/upload/storage/v1/b/$encodedBucket/o?uploadType=media&name=$encodedName"
    for
      uri <- parseUri(url)
      res <- liftHttp {
        for
          headers <- buildHeaders(Header.Raw(CIString("Content-Type"), contentType.value))
          count   <- IO.ref(0L)
          counted  = body.chunks.evalTap(c => count.update(_ + c.size.toLong)).unchunks
          req      = Request[IO](Method.POST, uri, headers = headers).withBodyStream(counted)
          outcome <- client.run(req).use { response =>
            if response.status.isSuccess then
              response.body.compile.drain *> count.get.map(n => Right(BlobInfo(key, contentType, ByteSize.fromBytes(n))))
            else
              response.bodyText.compile.string.map(detail => Left(httpError("PUT", key.value, response.status, detail)))
          }
        yield outcome
      }
      info <- EitherT.fromEither[IO](res)
    yield info

  override def stat(key: BlobKey): EitherT[IO, BlobError, Option[BlobInfo]] =
    val encodedName = encodeSegment(objectName(key))
    val url         = s"$baseUrl/storage/v1/b/$encodedBucket/o/$encodedName"
    for
      uri <- parseUri(url)
      res <- liftHttp {
        buildHeaders().flatMap { headers =>
          val req = Request[IO](Method.GET, uri, headers = headers)
          client.run(req).use { response =>
            if response.status == Status.NotFound then response.body.compile.drain.as(Right(None))
            else if response.status.isSuccess then
              response.bodyText.compile.string.map(decodeObjectInfo(key, _).map(Some(_)))
            else
              response.bodyText.compile.string.map(detail => Left(httpError("GET", key.value, response.status, detail)))
          }
        }
      }
      info <- EitherT.fromEither[IO](res)
    yield info

  override def open(key: BlobKey): EitherT[IO, BlobError, Option[BlobContent]] =
    val encodedName = encodeSegment(objectName(key))
    val url         = s"$baseUrl/storage/v1/b/$encodedBucket/o/$encodedName?alt=media"
    for
      uri    <- parseUri(url)
      maybe  <- stat(key)
    yield maybe.map { info =>
      val stream: ByteStream =
        Stream
          .eval(buildHeaders())
          .flatMap { headers =>
            val req = Request[IO](Method.GET, uri, headers = headers)
            client.stream(req).flatMap { response =>
              if response.status == Status.NotFound then BlobStorage.raise(BlobError.NotFound(key))
              else if response.status.isSuccess then response.body
              else
                Stream
                  .eval(response.bodyText.compile.string)
                  .flatMap(detail => BlobStorage.raise(httpError("GET", key.value, response.status, detail)))
            }
          }
          .adaptError {
            case e: BlobStreamError => e
            case e: Exception       => BlobStreamError(toBlobError(e))
          }
      BlobContent(info, stream)
    }

  override def copy(from: BlobKey, to: BlobKey): EitherT[IO, BlobError, BlobInfo] =
    rewrite(from, to, contentType = None)

  override def move(from: BlobKey, to: BlobKey, contentType: MediaType): EitherT[IO, BlobError, BlobInfo] =
    for
      moved <- rewrite(from, to, contentType = Some(contentType))
      _     <- if from == to then Effects.unit[BlobError] else delete(from)
    yield moved.copy(contentType = contentType)

  override def delete(key: BlobKey): EitherT[IO, BlobError, Unit] =
    val encodedName = encodeSegment(objectName(key))
    val url         = s"$baseUrl/storage/v1/b/$encodedBucket/o/$encodedName"
    for
      uri <- parseUri(url)
      res <- liftHttp {
        buildHeaders().flatMap { headers =>
          val req = Request[IO](Method.DELETE, uri, headers = headers)
          client.run(req).use { response =>
            if response.status.isSuccess || response.status == Status.NotFound then
              response.body.compile.drain.as(Right(()))
            else
              response.bodyText.compile.string.map(detail =>
                Left(httpError("DELETE", key.value, response.status, detail))
              )
          }
        }
      }
      _ <- EitherT.fromEither[IO](res)
    yield ()

  private def rewrite(from: BlobKey, to: BlobKey, contentType: Option[MediaType]): EitherT[IO, BlobError, BlobInfo] =
    val encodedFrom = encodeSegment(objectName(from))
    val encodedTo   = encodeSegment(objectName(to))
    val baseRewrite =
      s"$baseUrl/storage/v1/b/$encodedBucket/o/$encodedFrom/rewriteTo/b/$encodedBucket/o/$encodedTo"
    val jsonBody = contentType.map(ct => Json.obj("contentType" -> Json.fromString(ct.value)).noSpaces)

    def step(rewriteToken: Option[String]): EitherT[IO, BlobError, BlobInfo] =
      val url = rewriteToken.fold(baseRewrite)(tok => s"$baseRewrite?rewriteToken=${encodeSegment(tok)}")
      for
        uri <- parseUri(url)
        res <- liftHttp {
          val extra = jsonBody.map(_ => Header.Raw(CIString("Content-Type"), "application/json")).toList
          buildHeaders(extra*).flatMap { headers =>
            val baseReq = Request[IO](Method.POST, uri, headers = headers)
            val req     = jsonBody.fold(baseReq)(body => baseReq.withBodyStream(Stream.emits(body.getBytes(UTF_8))))
            client.run(req).use { response =>
              if response.status == Status.NotFound then
                response.body.compile.drain.as(Left(BlobError.NotFound(from)))
              else if response.status.isSuccess then
                response.bodyText.compile.string.map(decodeRewriteResponse(to, _))
              else
                response.bodyText.compile.string.map(detail =>
                  Left(httpError("POST", from.value, response.status, detail))
                )
            }
          }
        }
        info <- EitherT.fromEither[IO](res).flatMap {
          case Left(nextToken) => step(Some(nextToken))
          case Right(doneInfo) => Effects.pure(doneInfo)
        }
      yield info

    step(None)

object GcsBlobStorage:

  private given LoggerFactory[IO] = NoOpFactory[IO]

  private val MetadataTokenUrl: String      =
    "http://metadata.google.internal/computeMetadata/v1/instance/service-accounts/default/token"
  private val RefreshMargin: FiniteDuration = 60.seconds
  private val DefaultTtl: FiniteDuration    = 300.seconds

  final case class CachedToken(token: String, expiresAt: FiniteDuration)

  /** A GCS REST client built from `config` for the lifetime of the resource (closed on release); an invalid
    * configuration fails the resource with the [[BlobError]] as a [[BlobStreamError]].
    */
  def make(config: GcsBlobConfig): Resource[IO, GcsBlobStorage] =
    if config.credentialsFile.isDefined && config.credentialsJson.isDefined then
      Resource.eval(
        IO.raiseError(
          BlobStreamError(BlobError.StorageFailure("Specify at most one of credentialsFile or credentialsJson"))
        )
      )
    else
      for
        client <- EmberClientBuilder.default[IO].build
        cache  <- Resource.eval(IO.ref(Option.empty[CachedToken]))
      yield new GcsBlobStorage(client, config, cache)

  private def resolveAuthHeader(
      config: GcsBlobConfig,
      client: Client[IO],
      cache: Ref[IO, Option[CachedToken]]
  ): IO[Option[Header.Raw]] =
    val envToken = sys.env.get("GCS_ACCESS_TOKEN").map(_.trim).filter(_.nonEmpty)
    envToken match
      case Some(token) =>
        IO.pure(Some(bearerHeader(token)))
      case None if config.endpoint.isDefined && config.credentialsFile.isEmpty && config.credentialsJson.isEmpty =>
        IO.pure(None)
      case None =>
        fetchMetadataToken(client, cache).map(t => Some(bearerHeader(t)))

  private def bearerHeader(token: String): Header.Raw =
    Header.Raw(CIString("Authorization"), s"Bearer $token")

  private def fetchMetadataToken(client: Client[IO], cache: Ref[IO, Option[CachedToken]]): IO[String] =
    Clock[IO].monotonic.flatMap { now =>
      cache.get.flatMap {
        case Some(cached) if now < cached.expiresAt =>
          IO.pure(cached.token)
        case _ =>
          for
            uri <- IO.fromEither(
              Uri.fromString(MetadataTokenUrl).leftMap(pf => new IllegalStateException(pf.sanitized))
            )
            req = Request[IO](Method.GET, uri).putHeaders(Header.Raw(CIString("Metadata-Flavor"), "Google"))
            (token, ttl) <- client.run(req).use { res =>
              res.bodyText.compile.string.flatMap { body =>
                if !res.status.isSuccess then
                  IO.raiseError(
                    BlobStreamError(
                      BlobError.StorageFailure(s"GCE metadata token request failed (${res.status.code}): $body")
                    )
                  )
                else
                  parseTokenResponse(body) match
                    case Right(result) => IO.pure(result)
                    case Left(err)     =>
                      IO.raiseError(BlobStreamError(BlobError.StorageFailure(s"Invalid GCE metadata token: $err")))
              }
            }
            nowAfter <- Clock[IO].monotonic
            expiresAt = nowAfter + (ttl - RefreshMargin).max(0.seconds)
            _ <- cache.set(Some(CachedToken(token, expiresAt)))
          yield token
      }
    }

  private def parseTokenResponse(body: String): Either[String, (String, FiniteDuration)] =
    for
      json  <- parse(body).leftMap(_.message)
      c      = json.hcursor
      token <- c.downField("access_token").as[String].leftMap(_.message)
      ttl    = c.downField("expires_in").as[Long].toOption.map(_.seconds).getOrElse(DefaultTtl)
    yield (token, ttl)

  private def decodeObjectInfo(key: BlobKey, body: String): Either[BlobError, BlobInfo] =
    parse(body)
      .leftMap(err => BlobError.StorageFailure(s"Invalid GCS JSON response: ${err.message}"))
      .flatMap(json => decodeMetadataCursor(key, json.hcursor))

  /** Decodes a GCS `rewriteTo` response: `Left(rewriteToken)` when another step is needed, `Right(BlobInfo)` when done. */
  private def decodeRewriteResponse(key: BlobKey, body: String): Either[BlobError, Either[String, BlobInfo]] =
    parse(body)
      .leftMap(err => BlobError.StorageFailure(s"Invalid GCS rewrite JSON response: ${err.message}"))
      .flatMap { json =>
        val c    = json.hcursor
        val done = c.downField("done").as[Boolean].getOrElse(true)
        if !done then
          c.downField("rewriteToken")
            .as[String]
            .map(Left(_))
            .leftMap(err => BlobError.StorageFailure(s"Incomplete GCS rewrite without token: ${err.message}"))
        else
          val targetCursor = c.downField("resource").focus.map(_.hcursor).getOrElse(c)
          decodeMetadataCursor(key, targetCursor).map(Right(_))
      }

  private def decodeMetadataCursor(key: BlobKey, cursor: HCursor): Either[BlobError, BlobInfo] =
    decodeSize(cursor)
      .leftMap(BlobError.StorageFailure(_))
      .map { size =>
        val contentType =
          cursor
            .downField("contentType")
            .as[Option[String]]
            .toOption
            .flatten
            .flatMap(MediaType(_).toOption)
            .getOrElse(MediaType.OctetStream)
        BlobInfo(key, contentType, ByteSize.fromBytes(size))
      }

  private def decodeSize(cursor: HCursor): Either[String, Long] =
    cursor.downField("size").focus match
      case None       => Right(0L)
      case Some(json) =>
        json.asString
          .map(s => s.toLongOption.toRight(s"Invalid GCS object size: '$s'"))
          .orElse(json.asNumber.flatMap(_.toLong).map(Right(_)))
          .getOrElse(Left(s"Invalid GCS object size: ${json.noSpaces}"))

  private def httpError(method: String, key: String, status: Status, detail: String): BlobError =
    val trimmed = detail.trim
    val msg     = if trimmed.nonEmpty then s"GCS $method '$key' (${status.code}): $trimmed"
                  else s"GCS $method '$key' failed with HTTP ${status.code}"
    BlobError.StorageFailure(msg)

  private[blob] def toBlobError(e: Exception): BlobError =
    val detail = Option(e.getMessage).map(_.trim).filter(_.nonEmpty).getOrElse(e.getClass.getSimpleName)
    BlobError.StorageFailure(detail)
