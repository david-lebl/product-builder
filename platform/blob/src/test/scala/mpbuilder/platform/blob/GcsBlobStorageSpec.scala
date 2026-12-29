package mpbuilder.platform
package blob

import cats.effect.*
import mpbuilder.shared.*
import mpbuilder.testkit.*
import org.http4s.{HttpApp, Method, Request, Response, Status}
import org.http4s.client.Client

/** The GCS JSON API as [[GcsBlobStorage]] reads and writes it, over a stubbed HTTP client. */
class GcsBlobStorageSpec extends CESpec:

  private def key(s: String): BlobKey = BlobKey(s).toOption.get

  private def storage(respond: Request[IO] => IO[Response[IO]]): IO[GcsBlobStorage] =
    IO.ref(Option.empty[GcsBlobStorage.CachedToken]).map { cache =>
      new GcsBlobStorage(
        Client.fromHttpApp(HttpApp[IO](respond)),
        GcsBlobConfig("bucket", endpoint = Some("http://gcs.test")),
        cache
      )
    }

  private def json(body: String): IO[Response[IO]] =
    IO.pure(Response[IO](Status.Ok).withBodyStream(fs2.Stream.emits(body.getBytes("UTF-8"))))

  private def stat(body: String): IO[Either[BlobError, Option[BlobInfo]]] =
    storage(_ => json(body)).flatMap(_.stat(key("a.pdf")).value)

  "GcsBlobStorage JSON" - {
    "reads the string-encoded size and content type, skipping unknown fields" in {
      stat("""{"kind":"storage#object","metadata":{"x":[1]},"size":"5368709120","contentType":"application/pdf"}""")
        .map(r => assert(r == Right(Some(BlobInfo(key("a.pdf"), MediaType.Pdf, ByteSize.fromBytes(5368709120L))))))
    }

    "defaults an object without size and content type" in {
      stat("{}").map(r => assert(r == Right(Some(BlobInfo(key("a.pdf"), MediaType.OctetStream, ByteSize.fromBytes(0L))))))
    }

    "turns malformed JSON into a storage failure" in {
      stat("""{"size":"many"}""").map {
        case Left(BlobError.StorageFailure(msg)) => assert(msg.startsWith("Invalid GCS JSON response"))
        case other                               => fail(s"unexpected $other")
      }
    }

    "follows rewrite tokens and sends the new content type on a move" in {
      for
        seen  <- IO.ref(List.empty[(Method, Option[String], String)])
        store <- storage { req =>
          val token = req.uri.query.params.get("rewriteToken")
          req.bodyText.compile.string.flatMap(body => seen.update(_ :+ (req.method, token, body))) *>
            (if req.method == Method.DELETE then json("")
             else if token.isEmpty then json("""{"kind":"storage#rewriteResponse","done":false,"rewriteToken":"t/1"}""")
             else json("""{"done":true,"resource":{"size":"42","contentType":"application/pdf"}}"""))
        }
        moved <- store.move(key("staging/a"), key("final/a.pdf"), MediaType.Pdf).ok
        calls <- seen.get
      yield
        val body = """{"contentType":"application/pdf"}"""
        assert(moved == BlobInfo(key("final/a.pdf"), MediaType.Pdf, ByteSize.fromBytes(42L)))
        assert(calls == List((Method.POST, None, body), (Method.POST, Some("t/1"), body), (Method.DELETE, None, "")))
    }

    "fails an unfinished rewrite without a token" in {
      storage(_ => json("""{"done":false}""")).flatMap(_.copy(key("a"), key("b")).value).map { r =>
        assert(r == Left(BlobError.StorageFailure("Incomplete GCS rewrite without token")))
      }
    }
  }
