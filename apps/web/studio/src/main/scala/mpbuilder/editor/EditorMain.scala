package mpbuilder.editor

import kyo.*
import mpbuilder.ui.shared.Cats
import mpbuilder.ui.shared.KyoOps.*
import mpbuilder.artwork.{PartNumber, UploadParts, UploadPurpose, UploadTarget}
import mpbuilder.design.*
import mpbuilder.editor.browser.{BrowserEditor, IndexedDbStores}
import mpbuilder.editor.i18n.EditorTranslations
import mpbuilder.httpclient.HttpClients
import mpbuilder.identity.SessionToken
import mpbuilder.shared.*
import mpbuilder.shared.ByteSize
import mpbuilder.storefront.{ShopperSession, StorefrontError, StorefrontFacade}
import mpbuilder.ui.kit.theme.KitTheme
import mpbuilder.ui.shared.theme.SharedTheme
import org.scalajs.dom
import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js
import scala.scalajs.js.typedarray.{ArrayBuffer, Int8Array, byteArray2Int8Array}

/** Standalone Design Studio page (`_site/editor/`): "My designs" + the editor.
  *
  * When connected to the backend API (`window.__API_BASE_URL__` or `?api=…`), designs sync automatically under the
  * shared storefront shopper session (`localStorage["mpbuilder.session"]`), used photos upload in the background to
  * private content-addressed storage, and cross-device designs load photos via authenticated asset fetch.
  * Otherwise (static GitHub Pages demo), everything persists locally in browser IndexedDB.
  */
object EditorMain extends KyoApp:

  import kyo.AllowUnsafe.embrace.danger

  private val SessionStorageKey = "mpbuilder.session"

  private def configuredApiBaseUrl(embedParam: Option[String]): Option[String] =
    embedParam.orElse {
      try
        val v = dom.window.asInstanceOf[js.Dynamic].selectDynamic("__API_BASE_URL__")
        if js.isUndefined(v) || v == null then None
        else Some(String.valueOf(v).trim).filter(_.nonEmpty)
      catch case _: Throwable => None
    }

  private def savedSessionToken: Option[SessionToken] =
    try Option(dom.window.localStorage.getItem(SessionStorageKey)).flatMap(SessionToken(_).toOption)
    catch case _: Throwable => None

  private def persistSessionToken(token: SessionToken): Unit < Sync =
    Sync.defer {
      try dom.window.localStorage.setItem(SessionStorageKey, token.value)
      catch case _: Throwable => ()
    }

  private def detectLanguage: Language =
    val saved = try Option(dom.window.localStorage.getItem("mpbuilder.lang"))
    catch case _: Throwable => None
    val raw = saved.orElse(Option(dom.window.navigator.language)).getOrElse("en").toLowerCase
    if raw.startsWith("cs") then Language.Cs else Language.En

  private def launchFromHash: EditorLaunch =
    dom.window.location.hash.stripPrefix("#").split('/').toList.filter(_.nonEmpty) match
      case "design" :: id :: _ => EditorLaunch(designId = Some(DesignId.unsafe(id)))
      case "new" :: kind :: _  =>
        DesignProductKind.values.find(_.toString.equalsIgnoreCase(kind)) match
          case Some(k) => EditorLaunch(product = Some(ProductBinding(k)))
          case None    => EditorLaunch()
      case _ => EditorLaunch()

  private def installPage(themeOverride: Option[String]): Unit =
    val theme = themeOverride.getOrElse(
      try Option(dom.window.localStorage.getItem(KitTheme.ThemeStorageKey)).getOrElse("system")
      catch case _: Throwable => "system"
    )
    dom.document.documentElement.setAttribute("data-theme", theme)
    val style = dom.document.createElement("style")
    style.textContent = KitTheme.documentCss + SharedTheme.documentCss
    val _ = dom.document.head.appendChild(style)
    BrowserEditor.installStyles()
    BrowserEditor.install()

  private def guardBoot(boot: Unit < (Async & Scope)): Unit < (Async & Scope) =
    Abort.run[Throwable](boot).map {
      case Result.Success(_) => Kyo.unit
      case Result.Failure(e) => reportBootFailure(e)
      case Result.Panic(e)   => reportBootFailure(e)
    }

  private def reportBootFailure(error: Throwable): Unit < Sync =
    Sync.defer {
      dom.console.error("Design Studio failed to start:", error.toString)
      try
        val hook = dom.window.asInstanceOf[js.Dynamic].selectDynamic("__mpBootFailed")
        if js.typeOf(hook) == "function" then
          val _ = hook.asInstanceOf[js.Function0[Any]]()
      catch case _: Throwable => ()
    }

  private final case class BackendSyncBundle(
      shopper: Shopper,
      sync: DesignSync,
      uploader: AssetUploader,
      assets: AssetResolver
  )

  private def bootBackend(baseUrl: String): Option[BackendSyncBundle] < Async =
    val client                                 = HttpClients.storefront(baseUrl)
    val resolveSession: ShopperSession < Async =
      savedSessionToken match
        case Some(tok) =>
          Abort.run[StorefrontError](Cats.get(client.currentSession(tok))).map {
            case Result.Success(s) => s
            case _                 => Cats.get(client.startSession).map(s => persistSessionToken(s.token).as(s))
          }
        case None =>
          Cats.get(client.startSession).map(s => persistSessionToken(s.token).as(s))

    Abort.run[Throwable](Abort.catching[Throwable](resolveSession)).map {
      case Result.Success(shopperSess) =>
        val tok     = shopperSess.token
        val shopper = shopperSess.session.shopper.getOrElse(Shopper.Guest(GuestId.unsafe(BrowserEditor.deviceId)))
        val sync    = makeDesignSync(client, tok)
        val up      = makeAssetUploader(client, tok)
        val res     = IndexedDbStores.assetResolverWithRemote(fetchRemoteAsset(client, tok))
        Some(BackendSyncBundle(shopper, sync, up, res))
      case _ => None
    }

  private def mapStorefrontDesignError(e: StorefrontError): DesignError = e match
    case StorefrontError.DesignFailure(de) => de
    case other                             => DesignError.StorageUnavailable(other.message)

  private def makeDesignSync(client: StorefrontFacade, token: SessionToken): DesignSync = new DesignSync:
    override def push(design: LocalDesign): Either[DesignProject, DesignProject] < (Async & Abort[DesignError]) =
      val p = design.project
      design.syncedRevision match
        case None =>
          Abort.run[StorefrontError](Cats.get(client.createDesign(token, p.id, p.name, p.document))).map {
            case Result.Success(created)                                                     => Right(created)
            case Result.Failure(StorefrontError.DesignFailure(_: DesignError.AlreadyExists)) =>
              Cats.get(client.getDesign(token, p.id)).mapAbort(mapStorefrontDesignError).map(Left(_))
            case Result.Failure(other) => Abort.fail(mapStorefrontDesignError(other))
            case p: Result.Panic       => Abort.get(p)
          }
        case Some(expectedRev) =>
          Abort.run[StorefrontError](Cats.get(client.saveDesign(token, p.id, expectedRev, p.name, p.document))).map {
            case Result.Success(saved)                                                          => Right(saved)
            case Result.Failure(StorefrontError.DesignFailure(_: DesignError.RevisionConflict)) =>
              Cats.get(client.getDesign(token, p.id)).mapAbort(mapStorefrontDesignError).map(Left(_))
            case Result.Failure(StorefrontError.DesignFailure(_: DesignError.NotFound)) =>
              Cats
                .get(client.createDesign(token, p.id, p.name, p.document))
                .mapAbort(mapStorefrontDesignError)
                .map(Right(_))
            case Result.Failure(other) => Abort.fail(mapStorefrontDesignError(other))
            case p: Result.Panic       => Abort.get(p)
          }

    override def list: List[DesignSummary] < (Async & Abort[DesignError]) =
      Cats.get(client.listMyDesigns(token)).mapAbort(mapStorefrontDesignError)

    override def pull(id: DesignId): DesignProject < (Async & Abort[DesignError]) =
      Cats.get(client.getDesign(token, id)).mapAbort(mapStorefrontDesignError)

    override def delete(id: DesignId): Unit < (Async & Abort[DesignError]) =
      Cats.get(client.deleteDesign(token, id)).mapAbort(mapStorefrontDesignError)

  private def makeAssetUploader(client: StorefrontFacade, token: SessionToken): AssetUploader = new AssetUploader:
    override def check(sha256s: List[Sha256Digest]): Map[Sha256Digest, DesignAssetRecord] < (Async & Abort[String]) =
      Cats.get(client.checkDesignAssets(token, sha256s)).mapAbort(_.message)

    override def upload(asset: ImageAsset): DesignAssetRecord < (Async & Abort[String]) =
      for
        blobOpt <- IndexedDbStores.getAssetBlob(asset.id)
        blob    <- Abort.get(blobOpt.toRight(s"Local bytes for '${asset.fileName}' not found"))
        bytes   <- readBlobBytes(blob)
        size = ByteSize.fromBytes(bytes.length.toLong)
        name = NonEmptyString(asset.fileName).toOption.getOrElse(NonEmptyString.unsafe("photo.png"))
        ticket <- Cats.get(client.beginUpload(token, UploadPurpose.DesignAsset, name, size)).mapAbort(_.message)
        _      <- ticket.target match
          case UploadTarget.ThroughApi(partSize) =>
            val parts = UploadParts(size, partSize)
            Kyo.foreachDiscard(parts.all) { part =>
              val off   = parts.offsetOf(part).toInt
              val len   = parts.sizeOf(part).map(_.toBytes.toInt).getOrElse(0)
              val slice = java.util.Arrays.copyOfRange(bytes, off, off + len)
              Cats
                .get(client.receiveUpload(token, ticket.id, part, BlobStorage.streamOf(slice)))
                .mapAbort(_.message)
                .unit
            }
          case UploadTarget.Direct(_) =>
            Abort.fail("Direct presigned asset upload not yet enabled in editor")
        record <- Cats
          .get(client.registerDesignAsset(token, ticket.id, asset.pixelWidth, asset.pixelHeight))
          .mapAbort(_.message)
      yield record

  private def readBlobBytes(blob: dom.Blob): Array[Byte] < Async =
    Async.fromFuture {
      blob
        .asInstanceOf[js.Dynamic]
        .arrayBuffer()
        .asInstanceOf[js.Promise[ArrayBuffer]]
        .toFuture
        .map(buf => new Int8Array(buf).toArray)
    }

  private def fetchRemoteAsset(client: StorefrontFacade, token: SessionToken)(
      asset: ImageAsset
  ): Option[dom.Blob] < Async =
    Abort.run[StorefrontError](Cats.get(client.openDesignAsset(token, asset.id))).map {
      case Result.Success((rec, content)) =>
        Abort.run[BlobError](Cats.get(BlobStorage.collect(content.body))).map {
          case Result.Success(bytes) =>
            val typed = byteArray2Int8Array(bytes)
            val opts  = js.Dynamic.literal(`type` = rec.format.mimeType).asInstanceOf[dom.BlobPropertyBag]
            Some(new dom.Blob(js.Array(typed.buffer), opts))
          case _ => None
        }
      case _ => None
    }

  run {
    guardBoot {
      val embed = EmbedProtocol.parse(launchFromHash)
      val lang  = embed.language.getOrElse(detectLanguage)
      for
        _       <- Sync.defer(installPage(embed.theme))
        _       <- UI.runStylesheet(KitTheme.bodyStylesheet ++ KitTheme.stylesheet ++ SharedTheme.stylesheet)
        i18n    <- EditorTranslations.init(lang)
        backend <- configuredApiBaseUrl(embed.apiBaseUrl) match
          case Some(url) => bootBackend(url)
          case None      => Kyo.lift(None)
        store = if IndexedDbStores.available then IndexedDbStores.designStore else null
        mem <- InMemoryDesignStore.make
        host = EditorHost(
          deviceId = BrowserEditor.deviceId,
          store = Option(store).getOrElse(mem),
          assets = backend.map(_.assets).getOrElse(IndexedDbStores.assetResolver),
          contourExtractor = BrowserEditor.contourExtractor,
          previewRasterizer = BrowserEditor.previewRasterizer,
          sync = backend.map(_.sync),
          assetUploader = backend.map(_.uploader),
          onClose = Option.when(embed.embedded)(() => Sync.defer(EmbedProtocol.postClose())),
          onComplete = Option.when(embed.embedded)((r: EditorResult) => Sync.defer(EmbedProtocol.postComplete(r))),
          completeLabelKey = "ve-complete-cart",
          customerId = embed.customerId,
          shopper = backend.map(_.shopper)
        )
        _ <- I18n.let(i18n.handle) {
          for
            ctrl <- EditorController.init(i18n, host, embed.launch)
            _    <- Sync.defer(
              EditorBridge.attach(
                ctrl,
                eff => { val _ = Sync.Unsafe.evalOrThrow(Fiber.initUnscoped(I18n.let(i18n.handle)(eff))) }
              )
            )
            _ <- UI.runMount(EditorApp.render(ctrl, embedded = true), "#app-root")
            _ <- Async.never
          yield ()
        }
      yield ()
    }
  }
