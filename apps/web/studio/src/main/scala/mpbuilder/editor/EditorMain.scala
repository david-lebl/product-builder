package mpbuilder.editor

import com.raquo.laminar.api.L.render
import zio.*
import mpbuilder.ui.kit.components.FocusKeeper
import mpbuilder.ui.kit.reactive.*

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
import scala.scalajs.js
import scala.scalajs.js.typedarray.{ArrayBuffer, Int8Array, byteArray2Int8Array}

/** Standalone Design Studio page (`_site/editor/`): "My designs" + the editor.
  *
  * When connected to the backend API (`window.__API_BASE_URL__` or `?api=…`), designs sync automatically under the
  * shared storefront shopper session (`localStorage["mpbuilder.session"]`), used photos upload in the background to
  * private content-addressed storage, and cross-device designs load photos via authenticated asset fetch.
  * Otherwise (static GitHub Pages demo), everything persists locally in browser IndexedDB.
  */
object EditorMain:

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

  private def persistSessionToken(token: SessionToken): UIO[Unit] =
    ZIO.succeed {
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

  private def injectCss(css: String): Unit =
    val style = dom.document.createElement("style")
    style.textContent = css
    val _ = dom.document.head.appendChild(style)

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
    FocusKeeper.install()

  private def guardBoot(boot: ZIO[Scope, Throwable, Unit]): URIO[Scope, Unit] =
    boot.catchAllCause(cause => if cause.isInterruptedOnly then ZIO.unit else reportBootFailure(cause.squash))

  private def reportBootFailure(error: Throwable): UIO[Unit] =
    ZIO.succeed {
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

  private def bootBackend(baseUrl: String): UIO[Option[BackendSyncBundle]] =
    val client                              = HttpClients.storefront(baseUrl)
    val fresh: UIO[ShopperSession]          = client.startSession.tap(s => persistSessionToken(s.token))
    val resolveSession: UIO[ShopperSession] =
      savedSessionToken match
        case Some(tok) => client.currentSession(tok).orElse(fresh)
        case None      => fresh

    resolveSession.exit.map {
      case Exit.Success(shopperSess) =>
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
    override def push(design: LocalDesign): IO[DesignError, Either[DesignProject, DesignProject]] =
      val p = design.project
      design.syncedRevision match
        case None =>
          client.createDesign(token, p.id, p.name, p.document).map(Right(_)).catchAll {
            case StorefrontError.DesignFailure(_: DesignError.AlreadyExists) =>
              client.getDesign(token, p.id).mapError(mapStorefrontDesignError).map(Left(_))
            case other => ZIO.fail(mapStorefrontDesignError(other))
          }
        case Some(expectedRev) =>
          client.saveDesign(token, p.id, expectedRev, p.name, p.document).map(Right(_)).catchAll {
            case StorefrontError.DesignFailure(_: DesignError.RevisionConflict) =>
              client.getDesign(token, p.id).mapError(mapStorefrontDesignError).map(Left(_))
            case StorefrontError.DesignFailure(_: DesignError.NotFound) =>
              client
                .createDesign(token, p.id, p.name, p.document)
                .mapError(mapStorefrontDesignError)
                .map(Right(_))
            case other => ZIO.fail(mapStorefrontDesignError(other))
          }

    override def list: IO[DesignError, List[DesignSummary]] =
      client.listMyDesigns(token).mapError(mapStorefrontDesignError)

    override def pull(id: DesignId): IO[DesignError, DesignProject] =
      client.getDesign(token, id).mapError(mapStorefrontDesignError)

    override def delete(id: DesignId): IO[DesignError, Unit] =
      client.deleteDesign(token, id).mapError(mapStorefrontDesignError)

  private def makeAssetUploader(client: StorefrontFacade, token: SessionToken): AssetUploader = new AssetUploader:
    override def check(sha256s: List[Sha256Digest]): IO[String, Map[Sha256Digest, DesignAssetRecord]] =
      client.checkDesignAssets(token, sha256s).mapError(_.message)

    override def upload(asset: ImageAsset): IO[String, DesignAssetRecord] =
      for
        blobOpt <- IndexedDbStores.getAssetBlob(asset.id)
        blob    <- ZIO.fromEither(blobOpt.toRight(s"Local bytes for '${asset.fileName}' not found"))
        bytes   <- readBlobBytes(blob)
        size = ByteSize.fromBytes(bytes.length.toLong)
        name = NonEmptyString(asset.fileName).toOption.getOrElse(NonEmptyString.unsafe("photo.png"))
        ticket <- client.beginUpload(token, UploadPurpose.DesignAsset, name, size).mapError(_.message)
        _      <- ticket.target match
          case UploadTarget.ThroughApi(partSize) =>
            val parts = UploadParts(size, partSize)
            ZIO.foreachDiscard(parts.all) { part =>
              val off   = parts.offsetOf(part).toInt
              val len   = parts.sizeOf(part).map(_.toBytes.toInt).getOrElse(0)
              val slice = java.util.Arrays.copyOfRange(bytes, off, off + len)
              client
                .receiveUpload(token, ticket.id, part, BlobStorage.streamOf(slice))
                .mapError(_.message)
                .unit
            }
          case UploadTarget.Direct(_) =>
            ZIO.fail("Direct presigned asset upload not yet enabled in editor")
        record <- client
          .registerDesignAsset(token, ticket.id, asset.pixelWidth, asset.pixelHeight)
          .mapError(_.message)
      yield record

  private def readBlobBytes(blob: dom.Blob): UIO[Array[Byte]] =
    ZIO
      .fromPromiseJS(blob.asInstanceOf[js.Dynamic].arrayBuffer().asInstanceOf[js.Promise[ArrayBuffer]])
      .map(buf => new Int8Array(buf).toArray)
      .orDie

  private def fetchRemoteAsset(client: StorefrontFacade, token: SessionToken)(
      asset: ImageAsset
  ): UIO[Option[dom.Blob]] =
    client
      .openDesignAsset(token, asset.id)
      .flatMap((rec, content) =>
        BlobStorage.collect(content.body).map { bytes =>
          val typed = byteArray2Int8Array(bytes)
          val opts  = js.Dynamic.literal(`type` = rec.format.mimeType).asInstanceOf[dom.BlobPropertyBag]
          new dom.Blob(js.Array(typed.buffer), opts)
        }
      )
      .option

  def main(args: Array[String]): Unit =
    val boot = guardBoot {
      val embed = EmbedProtocol.parse(launchFromHash)
      val lang  = embed.language.getOrElse(detectLanguage)
      for
        _       <- ZIO.succeed(installPage(embed.theme))
        _       <- ZIO.succeed(injectCss(KitTheme.bodyCss + "\n" + KitTheme.css + "\n" + SharedTheme.css))
        i18n    <- EditorTranslations.init(lang)
        backend <- configuredApiBaseUrl(embed.apiBaseUrl) match
          case Some(url) => bootBackend(url)
          case None      => ZIO.succeed(None)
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
          onClose = Option.when(embed.embedded)(() => ZIO.succeed(EmbedProtocol.postClose())),
          onComplete = Option.when(embed.embedded)((r: EditorResult) => ZIO.succeed(EmbedProtocol.postComplete(r))),
          completeLabelKey = "ve-complete-cart",
          customerId = embed.customerId,
          shopper = backend.map(_.shopper)
        )
        ctrl <- EditorController.init(i18n, host, embed.launch)
        _    <- ZIO.succeed(EditorBridge.attach(ctrl, eff => UiRuntime.run(eff)))
        _    <- ZIO.attempt {
          val container = dom.document.querySelector("#app-root")
          container.innerHTML = ""
          val _ = render(container, EditorApp.render(ctrl, embedded = true))
        }
      yield ()
    }
    // The page's loads live in this scope for as long as the page is open.
    UiRuntime.run(ZIO.scoped(boot *> ZIO.never))
