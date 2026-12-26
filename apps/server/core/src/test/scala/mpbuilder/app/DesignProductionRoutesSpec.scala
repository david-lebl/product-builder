package mpbuilder.app

import kyo.*
import kyo.test.*
import mpbuilder.api.{BeginUploadRequest, BlobPaths, UploadInstruction}
import mpbuilder.api.ApiKernelCodecs.given
import mpbuilder.app.http.{ApiHttpServer, HttpConfig, Throttles}
import mpbuilder.artwork.*
import mpbuilder.backoffice.StaffAuthResult
import mpbuilder.backoffice.http.api.{BackofficeApi, GenerateProductionPdfRequest, StaffLoginRequest}
import mpbuilder.backoffice.http.api.BackofficeApiCodecs.given
import mpbuilder.catalog.*
import mpbuilder.design.*
import mpbuilder.json.DesignCodecs.given
import mpbuilder.json.JsonSupport
import mpbuilder.ordering.*
import mpbuilder.sample.SampleShowcaseRuntime
import mpbuilder.shared.*
import mpbuilder.storefront.*
import mpbuilder.storefront.http.api.*
import mpbuilder.storefront.http.api.StorefrontApiCodecs.given

import java.nio.charset.StandardCharsets

/** End-to-end HTTP tests for Design Studio session sync, private photo asset uploads, checkout snapshot freezing,
  * auto-generated default manufacturing PDFs, multi-RIP backoffice generation (RasterLink & Summa GoSign Split),
  * and strict customer vs backoffice download isolation.
  */
class DesignProductionRoutesSpec extends Test[Any]:

  private val policy = ArtworkStoragePolicy.default

  /** Minimal valid 1x1 PNG bytes (sniffed as FileFormat.Png). */
  private val samplePng: Array[Byte] = Array[Byte](
    0x89.toByte,
    0x50,
    0x4e,
    0x47,
    0x0d,
    0x0a,
    0x1a,
    0x0a,
    0x00,
    0x00,
    0x00,
    0x0d,
    0x49,
    0x48,
    0x44,
    0x52,
    0x00,
    0x00,
    0x00,
    0x01,
    0x00,
    0x00,
    0x00,
    0x01,
    0x08,
    0x02,
    0x00,
    0x00,
    0x00,
    0x90.toByte,
    0x77,
    0x53,
    0xde.toByte,
    0x00,
    0x00,
    0x00,
    0x0c,
    0x49,
    0x44,
    0x41,
    0x54,
    0x08,
    0xd7.toByte,
    0x63,
    0xf8.toByte,
    0xcf.toByte,
    0xc0.toByte,
    0x00,
    0x00,
    0x03,
    0x01,
    0x01,
    0x00,
    0x18,
    0xdd.toByte,
    0x8d.toByte,
    0xb0.toByte,
    0x00,
    0x00,
    0x00,
    0x00,
    0x49,
    0x45,
    0x4e,
    0x44,
    0xae.toByte,
    0x42,
    0x60,
    0x82.toByte
  )

  private final case class Reply(status: Int, body: Array[Byte], headers: Map[String, String]):
    def text: String = new String(body, StandardCharsets.UTF_8)

  private def authHeaders(token: Option[String], extra: (String, String)*): Seq[(String, String)] =
    token.map(t => "Authorization" -> s"Bearer $t").toSeq ++ extra

  private val inspectedHeaders = List(
    "content-type",
    "content-disposition",
    "x-content-type-options",
    "content-security-policy"
  )

  private def extractHeaders(h: HttpHeaders): Map[String, String] =
    inspectedHeaders.flatMap(name => h.get(name).toOption.map(name -> _)).toMap

  private def get(base: String, path: String, token: Option[String] = None)(using Frame): Reply < Async =
    HttpClient
      .getBinaryResponse(base + path, authHeaders(token), failOnError = false)
      .map(r => Reply(r.status.code, r.fields.body.toArray, extractHeaders(r.headers)))
      .orPanic

  private def postEmpty(base: String, path: String, token: Option[String] = None)(using Frame): Reply < Async =
    HttpClient
      .postBinaryResponse(base + path, Span.empty[Byte], authHeaders(token), failOnError = false)
      .map(r => Reply(r.status.code, r.fields.body.toArray, extractHeaders(r.headers)))
      .orPanic

  private def postJson(base: String, path: String, json: String, token: Option[String] = None)(using
      Frame
  ): Reply < Async =
    HttpClient
      .postBinaryResponse(
        base + path,
        Span.fromUnsafe(json.getBytes(StandardCharsets.UTF_8)),
        authHeaders(token, "Content-Type" -> "application/json"),
        failOnError = false
      )
      .map(r => Reply(r.status.code, r.fields.body.toArray, extractHeaders(r.headers)))
      .orPanic

  private def putJson(base: String, path: String, json: String, token: String)(using Frame): Reply < Async =
    HttpClient
      .putBinaryResponse(
        base + path,
        Span.fromUnsafe(json.getBytes(StandardCharsets.UTF_8)),
        authHeaders(Some(token), "Content-Type" -> "application/json"),
        failOnError = false
      )
      .map(r => Reply(r.status.code, r.fields.body.toArray, extractHeaders(r.headers)))
      .orPanic

  private def putBytes(base: String, path: String, bytes: Array[Byte], token: String)(using Frame): Reply < Async =
    HttpClient
      .putBinaryResponse(
        base + path,
        Span.fromUnsafe(bytes),
        authHeaders(Some(token), "Content-Type" -> "application/octet-stream"),
        failOnError = false
      )
      .map(r => Reply(r.status.code, r.fields.body.toArray, extractHeaders(r.headers)))
      .orPanic

  private def serve()(using Frame): (String, DesignProductionService) < (Async & Scope & Abort[Any]) =
    for
      rt <- SampleShowcaseRuntime.make(storagePolicy = policy)
      config = ApiHttpServer.serverConfig(HttpConfig(host = "127.0.0.1", port = 0), policy)
      server <- HttpServer.init(config)(
        ApiHttpServer.handlers(rt.storefront, rt.backoffice, rt.blobs, "memory", Kyo.unit, Throttles.off, policy)*
      )
    yield (s"http://127.0.0.1:${server.port}", rt.production)

  private def uploadOnePart(base: String, token: String, purpose: UploadPurpose, fileName: String, bytes: Array[Byte])(
      using
      Frame,
      AssertScope
  ): UploadId < Async =
    for
      beginRes <- postJson(
        base,
        StorefrontApi.path("uploads"),
        JsonSupport.toJson(
          BeginUploadRequest(purpose, NonEmptyString.unsafe(fileName), ByteSize.fromBytes(bytes.length.toLong))
        ),
        Some(token)
      )
      inst = JsonSupport.fromJsonUnsafe[UploadInstruction](beginRes.text)
      putRes <- putBytes(base, StorefrontApi.uploadPart(inst.uploadId, PartNumber.First), bytes, token)
    yield
      assert(beginRes.status == 201, beginRes.text)
      assert(putRes.status == 200, putRes.text)
      inst.uploadId

  "Design Studio & Manufacturing PDF HTTP flow" - {
    "full lifecycle: guest design + photo dedup -> login transfer -> checkout auto-PDF -> multi-RIP backoffice download & customer isolation"
      .timeout(2.minutes) in {
      Scope.run {
        val sha        = Sha256.digest(samplePng)
        val assetId    = DesignAssetRecord.idForSha256(sha)
        val stickerDoc = DesignTemplates.blank(TemplateContext(Language.En, 2027), DesignProductKind.Sticker)
        val imgLocal   = ImageAsset(
          assetId,
          "logo.png",
          "image/png",
          1000,
          1000,
          samplePng.length.toLong,
          Some(sha.value),
          AssetStorage.DeviceOnly
        )
        val elId              = DesignIds.freshElementId(stickerDoc)
        val docWithLocalPhoto = DesignOps.addElement(
          DesignOps.addAsset(stickerDoc, imgLocal),
          stickerDoc.pages.head.id,
          DesignElement(elId, Placement(10, 10, 60, 60), ElementContent.Image(Some(assetId)))
        )
        val designId = DesignId.unsafe("design-e2e-sticker")

        for
          (base, production) <- serve()

          // 1. Guest starts session, creates design, uploads photo via DesignAsset staged upload
          guestRes <- postEmpty(base, StorefrontApi.path("session"))
          guestTok = JsonSupport.fromJsonUnsafe[ShopperSession](guestRes.text).token.value

          createRes <- postJson(
            base,
            StorefrontApi.path("designs"),
            JsonSupport.toJson(CreateDesignRequest(designId, "Die-Cut Logo Sticker", docWithLocalPhoto)),
            Some(guestTok)
          )
          created = JsonSupport.fromJsonUnsafe[DesignProject](createRes.text)

          // Upload design photo asset and verify dedup check
          assetUploadId <- uploadOnePart(base, guestTok, UploadPurpose.DesignAsset, "logo.png", samplePng)
          regRes        <- postJson(
            base,
            StorefrontApi.path("designs", "assets"),
            JsonSupport.toJson(RegisterDesignAssetRequest(assetUploadId, 1000, 1000)),
            Some(guestTok)
          )
          assetRec = JsonSupport.fromJsonUnsafe[DesignAssetRecord](regRes.text)

          dedupRes <- postJson(
            base,
            StorefrontApi.path("designs", "assets", "check"),
            JsonSupport.toJson(CheckDesignAssetsRequest(List(sha))),
            Some(guestTok)
          )
          dedup = JsonSupport.fromJsonUnsafe[CheckDesignAssetsResponse](dedupRes.text)

          // Verify public /api/v1/blobs/ refuses private designs/assets/* keys!
          publicAssetGet <- get(base, BlobPaths.download(assetRec.storageKey))

          // 2. Guest logs in as B2B customer -> design and photo asset transfer to customer
          loginRes <- postJson(
            base,
            StorefrontApi.path("auth", "login"),
            JsonSupport.toJson(
              PasswordLoginRequest(EmailAddress.unsafe("jan@printshoppro.cz"), NonEmptyString.unsafe("demo1234"))
            ),
            Some(guestTok)
          )
          custTok = JsonSupport.fromJsonUnsafe[SignedIn](loginRes.text).session.token.value

          // Cross-device: customer lists designs and fetches private photo via authenticated storefront route
          listRes       <- get(base, StorefrontApi.path("designs"), Some(custTok))
          authedAsset   <- get(base, StorefrontApi.designAssetDownload(assetRec.id), Some(custTok))
          unauthedAsset <- get(base, StorefrontApi.designAssetDownload(assetRec.id))

          // 3. Attach Design Studio preview PNG as draft artwork (still has DeviceOnly photo in saved design -> checkout must block!)
          proofUploadId <- uploadOnePart(base, custTok, UploadPurpose.Original, "sticker-preview.png", samplePng)
          draftArtRes   <- postJson(
            base,
            StorefrontApi.path("artwork", "drafts"),
            JsonSupport.toJson(
              DraftArtworkRequest(
                componentKey = ComponentKey.Main,
                expectedTrimSize = Dimension2D(PositiveMm.unsafe(80), PositiveMm.unsafe(80)),
                payload = ArtworkUploadPayload(
                  file = FileUpload(proofUploadId, None),
                  resolutionDpi = 300,
                  bleedMm = 2,
                  colorSpace = ColorSpace.RGB,
                  pageCount = Some(1),
                  designId = Some(designId)
                )
              )
            ),
            Some(custTok)
          )
          draftArt = JsonSupport.fromJsonUnsafe[ArtworkSubmissionView](draftArtRes.text)

          // Configure a quick order item with this Design Studio draft artwork
          catRes <- get(base, StorefrontApi.path("catalog"))
          cat        = JsonSupport.fromJsonUnsafe[ProductCatalog](catRes.text)
          stickerCat = cat.categories.values.find(_.id.value == "cat-stickers").get
          preset     = stickerCat.presets.head
          cfgCmd     = ConfigureProductCmd(
            configurationId = ConfigurationId.unsafe("cfg-e2e-stk"),
            categoryId = stickerCat.id,
            components = preset.components.map { cp =>
              ComponentSelection(cp.key, cp.materialId, cp.printingMethodId, cp.inkConfiguration, cp.finishes)
            },
            specs = preset.defaultSpecs
          )
          quickItem = QuickOrderItem(
            cmd = cfgCmd,
            currency = Currency.CZK,
            speed = ManufacturingSpeed.Standard,
            copies = Quantity.one,
            artworkIds = Map(ComponentKey.Main -> draftArt.id)
          )
          optsRes <- postJson(
            base,
            StorefrontApi.path("checkout", "options"),
            JsonSupport.toJson(CheckoutOptionsRequest(CheckoutSource.QuickSingleLine(quickItem), Currency.CZK)),
            Some(custTok)
          )
          opts        = JsonSupport.fromJsonUnsafe[CheckoutOptionsView](optsRes.text)
          pickupId    = opts.deliveryOptions.find(_.isPickup).get.id
          checkoutCmd = SubmitCheckoutCmd(
            source = CheckoutSource.QuickSingleLine(quickItem),
            customer = OrderCustomerSnapshot(
              customerId = None,
              segment = CustomerSegment.Business,
              fullName = NonEmptyString.unsafe("Jan Novak"),
              email = EmailAddress.unsafe("jan@printshoppro.cz")
            ),
            billingAddress = Address(
              NonEmptyString.unsafe("Main 1"),
              NonEmptyString.unsafe("Prague"),
              NonEmptyString.unsafe("11000"),
              NonEmptyString.unsafe("CZ")
            ),
            deliveryChoice = DeliveryOptionChoice.ShopPickup(pickupId),
            paymentMethod = PaymentMethod.BankTransferQR
          )

          // Checkout MUST fail with 409 PendingAssetUploads while saved design still has DeviceOnly photo
          blockedCheckout <- postJson(
            base,
            StorefrontApi.path("checkout"),
            JsonSupport.toJson(checkoutCmd),
            Some(custTok)
          )

          // Save design with Uploaded asset storage -> checkout succeeds & auto-generates RasterLink PDF!
          docUploaded = docWithLocalPhoto.copy(assets =
            Vector(imgLocal.copy(storage = AssetStorage.Uploaded(assetRec.storageKey.value)))
          )
          saveRes <- putJson(
            base,
            StorefrontApi.path("designs", StorefrontApi.seg(designId.value)),
            JsonSupport.toJson(SaveDesignRequest(created.revision + 1, "Die-Cut Logo Sticker", docUploaded)),
            custTok
          )
          okCheckout <- postJson(
            base,
            StorefrontApi.path("checkout"),
            JsonSupport.toJson(checkoutCmd),
            Some(custTok)
          )
          _       = assert(saveRes.status == 200, s"saveRes=${saveRes.status}: ${saveRes.text}")
          _       = assert(okCheckout.status == 200, s"okCheckout=${okCheckout.status}: ${okCheckout.text}")
          conf    = JsonSupport.fromJsonUnsafe[CheckoutConfirmation](okCheckout.text)
          orderId = conf.order.id

          // 4. Staff logs into Backoffice -> sees snapshot & auto-generated Mimaki RasterLink output
          staffLogin <- postJson(
            base,
            BackofficeApi.path("auth", "login"),
            JsonSupport.toJson(
              StaffLoginRequest(EmailAddress.unsafe("admin@printshop.cz"), NonEmptyString.unsafe("staff1234"))
            )
          )
          staffTok = JsonSupport.fromJsonUnsafe[StaffAuthResult](staffLogin.text).session.token.value

          profilesRes <- get(base, BackofficeApi.path("production-profiles"), Some(staffTok))
          profiles = JsonSupport.fromJsonUnsafe[List[ProductionProfile]](profilesRes.text)

          snapsRes <- get(
            base,
            BackofficeApi.path("orders", BackofficeApi.seg(orderId.value), "design-snapshots"),
            Some(staffTok)
          )
          snaps = JsonSupport.fromJsonUnsafe[List[DesignSnapshot]](snapsRes.text)

          outsRes <- get(
            base,
            BackofficeApi.path("orders", BackofficeApi.seg(orderId.value), "production-outputs"),
            Some(staffTok)
          )
          initialOuts = JsonSupport.fromJsonUnsafe[List[ProductionOutput]](outsRes.text)
          queuedOut   = initialOuts.head

          // Background PDF worker drains the queued checkout job outside the checkout request
          dispatchReport <- production.processQueued()
          readyOutsRes   <- get(
            base,
            BackofficeApi.path("orders", BackofficeApi.seg(orderId.value), "production-outputs"),
            Some(staffTok)
          )
          readyOuts = JsonSupport.fromJsonUnsafe[List[ProductionOutput]](readyOutsRes.text)
          autoOut   = readyOuts.head

          // 5. Security verification: customers and public blob URLs CANNOT download manufacturing PDFs!
          publicPdfGet <- get(base, BlobPaths.download(autoOut.files.head.blobKey))
          custAdminGet <- get(
            base,
            BackofficeApi.productionFileDownload(autoOut.id, ProductionFileRole.Combined),
            Some(custTok)
          )
          anonAdminGet <- get(base, BackofficeApi.productionFileDownload(autoOut.id, ProductionFileRole.Combined))

          // 6. Staff re-generates for Summa GoSign (Split Print + Cut) and downloads BOTH PDFs!
          gsGenRes <- postJson(
            base,
            BackofficeApi.path("orders", BackofficeApi.seg(orderId.value), "production-outputs"),
            JsonSupport.toJson(
              GenerateProductionPdfRequest(snaps.head.id, ProductionProfiles.SummaGoSignSplit.id)
            ),
            Some(staffTok)
          )
          gsOut = JsonSupport.fromJsonUnsafe[ProductionOutput](gsGenRes.text)

          gsPrintDl <- get(base, BackofficeApi.productionFileDownload(gsOut.id, ProductionFileRole.Print), Some(staffTok))
          gsCutDl   <- get(base, BackofficeApi.productionFileDownload(gsOut.id, ProductionFileRole.Cut), Some(staffTok))
        yield
          assert(createRes.status == 200 && regRes.status == 200 && dedupRes.status == 200)
          assert(dedup.assets.map(_.id) == List(assetRec.id))
          assert(publicAssetGet.status == 404)
          assert(loginRes.status == 200 && listRes.status == 200 && listRes.text.contains(designId.value))
          assert(authedAsset.status == 200 && authedAsset.body.sameElements(samplePng))
          assert(unauthedAsset.status == 401)
          assert(draftArtRes.status == 200 && draftArt.source == ArtworkSource.DesignStudio(designId, None))
          assert(blockedCheckout.status == 409 && blockedCheckout.text.contains("PendingAssetUploads"))
          assert(saveRes.status == 200, saveRes.text)
          assert(okCheckout.status == 200, okCheckout.text)
          assert(profiles.exists(_.ripProvider == RipProvider.RasterLink))
          assert(profiles.exists(_.ripProvider == RipProvider.GoSign))
          assert(snaps.size == 1 && snaps.head.designId == designId)
          assert(
            initialOuts.size == 1 && queuedOut.ripProvider == RipProvider.RasterLink &&
              queuedOut.status == ProductionOutputStatus.Queued && queuedOut.files.isEmpty
          )
          assert(dispatchReport == ProductionDispatchReport(processed = 1, ready = 1, failed = 0))
          assert(
            readyOuts.size == 1 && autoOut.ripProvider == RipProvider.RasterLink &&
              autoOut.status == ProductionOutputStatus.Ready && autoOut.files.nonEmpty
          )
          // Strict customer isolation
          assert(publicPdfGet.status == 404)
          assert(custAdminGet.status == 403)
          assert(anonAdminGet.status == 401)
          // Backoffice GoSign split download
          assert(
            gsGenRes.status == 200 && gsOut.files.map(_.role) == List(ProductionFileRole.Print, ProductionFileRole.Cut)
          )
          assert(
            gsPrintDl.status == 200 && new String(gsPrintDl.body, StandardCharsets.ISO_8859_1).startsWith("%PDF-1.4")
          )
          assert(gsCutDl.status == 200 && new String(gsCutDl.body, StandardCharsets.ISO_8859_1).startsWith("%PDF-1.4"))
          assert(gsPrintDl.headers.get("content-type").contains("application/pdf"))
          assert(gsCutDl.headers.get("content-disposition").exists(_.contains("attachment")))
      }
    }
  }
