package mpbuilder.httpclient

import cats.effect.{IO, Ref}
import mpbuilder.api.{ApiError, UploadReceipt}
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.artwork.{ArtworkError, PartNumber, UploadId, UploadProgress}
import mpbuilder.backoffice.BackofficeError
import mpbuilder.backoffice.http.api.BackofficeApiCodecs.given
import mpbuilder.design.{AssetId, DesignError, ProductionFileRole, ProductionOutputId}
import mpbuilder.identity.SessionToken
import mpbuilder.json.JsonSupport
import mpbuilder.shared.*
import mpbuilder.storefront.StorefrontError
import mpbuilder.storefront.http.api.StorefrontApiCodecs.given
import mpbuilder.testkit.CESpec
import mpbuilder.ui.ports.NetworkActivity
import sttp.client4.impl.cats.CatsMonadAsyncError
import sttp.client4.testing.{BackendStub, ResponseStub}
import sttp.model.{Header, MediaType as SttpMediaType, Method, StatusCode}

/** Direct contract tests for the shared-Tapir HTTP clients (`TapirCaller`, `HttpBackend.tracked`, binary upload/download
  * endpoints, 204 No Content, typed `ApiError` decoding, and unexpected non-JSON server failures).
  */
class TapirCallerSpec extends CESpec:

  private val base  = "https://api.test"
  private val token = SessionToken.unsafe("tok-abc")

  private def stub = BackendStub(new CatsMonadAsyncError[IO])

  "Tapir HTTP clients" - {
    "clearCart sends DELETE with Bearer header and accepts 204 No Content" in {
      for
        seen <- IO.ref(Option.empty[(Method, String, Option[String])])
        backend = stub.whenAnyRequest.thenRespondF { req =>
          seen
            .set(Some((req.method, req.uri.toString, req.header("Authorization"))))
            .as(ResponseStub.adjust("", StatusCode.NoContent))
        }
        sf = HttpClients.storefront(base, backend)
        _        <- sf.clearCart(token).ok
        recorded <- seen.get
      yield assert(recorded == Some((Method.DELETE, s"$base/api/v1/storefront/cart/lines", Some("Bearer tok-abc"))))
    }

    "openDesignAsset decodes binary body and response headers through the shared endpoint" in {
      val pngBytes = Array[Byte](0x89.toByte, 0x50, 0x4e, 0x47, 1, 2, 3)
      val assetId  = AssetId.unsafe("ast-1")
      val backend  = stub.whenAnyRequest.thenRespondF { req =>
        assert(req.method == Method.GET)
        assert(req.uri.toString == s"$base/api/v1/storefront/designs/assets/ast-1")
        assert(req.header("Authorization").contains("Bearer tok-abc"))
        IO.pure(
          ResponseStub.adjust(
            pngBytes,
            StatusCode.Ok,
            List(
              Header.contentType(SttpMediaType.ImagePng),
              Header("Content-Disposition", """inline; filename="photo.png"""")
            )
          )
        )
      }
      val sf = HttpClients.storefront(base, backend)
      for
        (record, blob) <- sf.openDesignAsset(token, assetId).ok
        downloaded     <- BlobStorage.collect(blob.body).ok
      yield
        assert(record.id == assetId)
        assert(record.fileName.value == "photo.png")
        assert(record.format == FileFormat.Png)
        assert(downloaded.toSeq == pngBytes.toSeq)
    }

    "downloadProductionFile decodes binary PDF and propagates typed BackofficeError envelopes" in {
      val pdfBytes  = "%PDF-1.7\n%%EOF".getBytes("US-ASCII")
      val outId     = ProductionOutputId.unsafe("out-42")
      val okBackend = stub.whenAnyRequest.thenRespondF { req =>
        assert(req.method == Method.GET)
        assert(req.uri.toString == s"$base/api/v1/admin/production-outputs/out-42/files/Combined")
        IO.pure(
          ResponseStub.adjust(
            pdfBytes,
            StatusCode.Ok,
            List(
              Header.contentType(SttpMediaType.ApplicationPdf),
              Header("Content-Disposition", """attachment; filename="order-42.pdf"""")
            )
          )
        )
      }
      val notFoundErr: BackofficeError = BackofficeError.DesignFailure(DesignError.OutputNotFound(outId))
      val errBackend                   = stub.whenAnyRequest.thenRespond(
        ResponseStub.adjust(
          JsonSupport.toJson(ApiError(notFoundErr.message, notFoundErr)),
          StatusCode.NotFound
        )
      )
      for
        (file, blob) <- HttpClients
          .backoffice(base, okBackend)
          .downloadProductionFile(token, outId, ProductionFileRole.Combined)
          .ok
        downloaded <- BlobStorage.collect(blob.body).ok
        missing    <- HttpClients
          .backoffice(base, errBackend)
          .downloadProductionFile(token, outId, ProductionFileRole.Combined)
          .either
      yield
        assert(file.fileName.value == "order-42.pdf")
        assert(downloaded.toSeq == pdfBytes.toSeq)
        assert(missing == Left(notFoundErr))
    }

    "receiveUpload sends raw bytes via PUT and decodes UploadReceipt" in {
      val uploadId               = UploadId.unsafe("upl_" + "b" * 32)
      val payload                = Array[Byte](10, 20, 30, 40)
      val receipt: UploadReceipt = UploadReceipt.PartStored(uploadId, PartNumber(1).toOption.get)
      val backend                = stub.whenAnyRequest.thenRespondF { req =>
        assert(req.method == Method.PUT)
        assert(req.uri.toString == s"$base/api/v1/storefront/uploads/${uploadId.value}/parts/0")
        assert(req.header("Authorization").contains("Bearer tok-abc"))
        IO.pure(ResponseStub.adjust(JsonSupport.toJson(receipt), StatusCode.Ok))
      }
      for progress <- HttpClients
          .storefront(base, backend)
          .receiveUpload(token, uploadId, PartNumber.First, BlobStorage.streamOf(payload))
          .ok
      yield assert(progress == UploadProgress.PartStored(uploadId, PartNumber(1).toOption.get))
    }

    "raises a defect on unexpected non-JSON server responses and tracks NetworkActivity" in {
      val activity = new NetworkActivity
      for
        seenInFlight <- IO.ref(0)
        rawBackend = stub.whenAnyRequest.thenRespondF { _ =>
          seenInFlight.set(activity.inFlight).as(ResponseStub.adjust("gateway timeout", StatusCode.BadGateway))
        }
        tracked = HttpBackend.tracked(rawBackend, activity)
        result <- HttpClients.storefront(base, tracked).clearCart(token).value.attempt
        peak   <- seenInFlight.get
      yield
        assert(peak == 1)
        assert(activity.inFlight == 0)
        assert(result.isLeft)
        assert(result.left.exists(_.getMessage.contains("502")))
    }
  }
