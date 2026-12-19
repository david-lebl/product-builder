package mpbuilder.editor

import com.raquo.laminar.api.L.render
import mpbuilder.artwork.{PartNumber, UploadParts, UploadPurpose, UploadTarget}
import mpbuilder.design.*
import mpbuilder.editor.browser.{BrowserEditor, IndexedDbStores}
import mpbuilder.editor.i18n.EditorTranslations
import mpbuilder.httpclient.HttpClients
import mpbuilder.identity.SessionToken
import mpbuilder.shared.*
import mpbuilder.storefront.{ShopperSession, StorefrontError}
import mpbuilder.ui.files.StorefrontClient
import mpbuilder.ui.kit.components.FocusKeeper
import mpbuilder.ui.kit.reactive.*
import mpbuilder.ui.kit.theme.KitTheme
import mpbuilder.ui.shared.theme.SharedTheme
import org.scalajs.dom

import scala.concurrent.{ExecutionContext, Future}
import scala.scalajs.js
import scala.scalajs.js.typedarray.{ArrayBuffer, Int8Array, byteArray2Int8Array}
import scala.util.control.NonFatal

/** Standalone Design Studio page (`_site/editor/`): "My designs" + the editor. */
object EditorMain:

  private given ExecutionContext = scala.concurrent.ExecutionContext.Implicits.global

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

  private def persistSessionToken(token: SessionToken): Unit =
    try dom.window.localStorage.setItem(SessionStorageKey, token.value)
    catch case _: Throwable => ()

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

  private def reportBootFailure(error: Throwable): Unit =
    dom.console.error("Design Studio failed to start:", error.toString)
    try
      val hook = dom.window.asInstanceOf[js.Dynamic].selectDynamic("__mpBootFailed")
      if js.typeOf(hook) == "function" then
        val _ = hook.asInstanceOf[js.Function0[Any]]()
    catch case _: Throwable => ()

  private final case class BackendSyncBundle(
      shopper: Shopper,
      sync: DesignSync,
      uploader: AssetUploader,
      assets: AssetResolver
  )

  private def bootBackend(baseUrl: String): Future[Option[BackendSyncBundle]] =
    val client = HttpClients.storefront(baseUrl)
    def fresh: Future[ShopperSession] =
      client.startSession.map { s =>
        persistSessionToken(s.token)
        s
      }
    val resolveSession: Future[ShopperSession] =
      savedSessionToken match
        case Some(tok) =>
          client.currentSession(tok).flatMap {
            case Right(sess) => Future.successful(sess)
            case Left(_)     => fresh
          }
        case None => fresh

    resolveSession
      .map { shopperSess =>
        val tok     = shopperSess.token
        val shopper = shopperSess.session.shopper.getOrElse(Shopper.Guest(GuestId.unsafe(BrowserEditor.deviceId)))
        val sync    = makeDesignSync(client, tok)
        val up      = makeAssetUploader(client, tok)
        val res     = IndexedDbStores.assetResolverWithRemote(fetchRemoteAsset(client, tok))
        Some(BackendSyncBundle(shopper, sync, up, res))
      }
      .recover { case NonFatal(_) => None }

  private def mapStorefrontDesignError(e: StorefrontError): DesignError = e match
    case StorefrontError.DesignFailure(de) => de
    case other                             => DesignError.StorageUnavailable(other.message)

  private def makeDesignSync(client: StorefrontClient, token: SessionToken): DesignSync = new DesignSync:
    override def push(design: LocalDesign): Future[Either[DesignError, Either[DesignProject, DesignProject]]] =
      val p = design.project
      design.syncedRevision match
        case None =>
          client.createDesign(token, p.id, p.name, p.document).flatMap {
            case Right(created) => Future.successful(Right(Right(created)))
            case Left(StorefrontError.DesignFailure(_: DesignError.AlreadyExists)) =>
              client.getDesign(token, p.id).map(_.left.map(mapStorefrontDesignError).map(Left(_)))
            case Left(other) => Future.successful(Left(mapStorefrontDesignError(other)))
          }
        case Some(expectedRev) =>
          client.saveDesign(token, p.id, expectedRev, p.name, p.document).flatMap {
            case Right(saved) => Future.successful(Right(Right(saved)))
            case Left(StorefrontError.DesignFailure(_: DesignError.RevisionConflict)) =>
              client.getDesign(token, p.id).map(_.left.map(mapStorefrontDesignError).map(Left(_)))
            case Left(StorefrontError.DesignFailure(_: DesignError.NotFound)) =>
              client.createDesign(token, p.id, p.name, p.document).map(_.left.map(mapStorefrontDesignError).map(Right(_)))
            case Left(other) => Future.successful(Left(mapStorefrontDesignError(other)))
          }

    override def list: Future[Either[DesignError, List[DesignSummary]]] =
      client.listMyDesigns(token).map(_.left.map(mapStorefrontDesignError))

    override def pull(id: DesignId): Future[Either[DesignError, DesignProject]] =
      client.getDesign(token, id).map(_.left.map(mapStorefrontDesignError))

    override def delete(id: DesignId): Future[Either[DesignError, Unit]] =
      client.deleteDesign(token, id).map(_.left.map(mapStorefrontDesignError))

  private def makeAssetUploader(client: StorefrontClient, token: SessionToken): AssetUploader = new AssetUploader:
    override def check(sha256s: List[Sha256Digest]): Future[Either[String, Map[Sha256Digest, DesignAssetRecord]]] =
      client.checkDesignAssets(token, sha256s).map(_.left.map(_.message))

    override def upload(asset: ImageAsset): Future[Either[String, DesignAssetRecord]] =
      IndexedDbStores.getAssetBlob(asset.id).flatMap {
        case None       => Future.successful(Left(s"Local bytes for '${asset.fileName}' not found"))
        case Some(blob) =>
          readBlobBytes(blob).flatMap { bytes =>
            val size = ByteSize.fromBytes(bytes.length.toLong)
            val name = NonEmptyString(asset.fileName).toOption.getOrElse(NonEmptyString.unsafe("photo.png"))
            client.beginUpload(token, UploadPurpose.DesignAsset, name, size).flatMap {
              case Left(err)     => Future.successful(Left(err.message))
              case Right(ticket) =>
                val sent: Future[Either[String, Unit]] = ticket.target match
                  case UploadTarget.ThroughApi(partSize) =>
                    val parts = UploadParts(size, partSize)
                    parts.all.foldLeft(Future.successful[Either[String, Unit]](Right(()))) { (accF, part) =>
                      accF.flatMap {
                        case Left(e)  => Future.successful(Left(e))
                        case Right(_) =>
                          val off   = parts.offsetOf(part).toInt
                          val len   = parts.sizeOf(part).map(_.toBytes.toInt).getOrElse(0)
                          val slice = java.util.Arrays.copyOfRange(bytes, off, off + len)
                          client
                            .receiveUpload(token, ticket.id, part, BlobStorage.streamOf(slice))
                            .map(_.left.map(_.message).map(_ => ()))
                      }
                    }
                  case UploadTarget.Direct(_) =>
                    Future.successful(Left("Direct presigned asset upload not yet enabled in editor"))
                sent.flatMap {
                  case Left(e)  => Future.successful(Left(e))
                  case Right(_) =>
                    client
                      .registerDesignAsset(token, ticket.id, asset.pixelWidth, asset.pixelHeight)
                      .map(_.left.map(_.message))
                }
            }
          }
      }

  private def readBlobBytes(blob: dom.Blob): Future[Array[Byte]] =
    blob.asInstanceOf[js.Dynamic].arrayBuffer().asInstanceOf[js.Promise[ArrayBuffer]].toFuture.map { buf =>
      new Int8Array(buf).toArray
    }

  private def fetchRemoteAsset(client: StorefrontClient, token: SessionToken)(
      asset: ImageAsset
  ): Future[Option[dom.Blob]] =
    client
      .openDesignAsset(token, asset.id)
      .map {
        case Left(_)               => None
        case Right((rec, content)) =>
          BlobStorage.collect(content.body).toOption.map { bytes =>
            val typed = byteArray2Int8Array(bytes)
            val opts  = js.Dynamic.literal(`type` = rec.format.mimeType).asInstanceOf[dom.BlobPropertyBag]
            new dom.Blob(js.Array(typed.buffer), opts)
          }
      }
      .recover { case NonFatal(_) => None }

  def main(args: Array[String]): Unit =
    val boot = Future
      .delegate {
        val embed = EmbedProtocol.parse(launchFromHash)
        val lang  = embed.language.getOrElse(detectLanguage)
        installPage(embed.theme)
        injectCss(KitTheme.bodyCss + "\n" + KitTheme.css + "\n" + SharedTheme.css)
        val i18n     = EditorTranslations.init(lang)
        val backendF = configuredApiBaseUrl(embed.apiBaseUrl) match
          case Some(url) => bootBackend(url)
          case None      => Future.successful(None)
        backendF.flatMap { backend =>
          val store = if IndexedDbStores.available then IndexedDbStores.designStore else null
          val mem   = InMemoryDesignStore.make()
          val host  = EditorHost(
            deviceId = BrowserEditor.deviceId,
            store = Option(store).getOrElse(mem),
            assets = backend.map(_.assets).getOrElse(IndexedDbStores.assetResolver),
            contourExtractor = BrowserEditor.contourExtractor,
            previewRasterizer = BrowserEditor.previewRasterizer,
            sync = backend.map(_.sync),
            assetUploader = backend.map(_.uploader),
            onClose = Option.when(embed.embedded)(() => EmbedProtocol.postClose()),
            onComplete = Option.when(embed.embedded)((r: EditorResult) => EmbedProtocol.postComplete(r)),
            completeLabelKey = "ve-complete-cart",
            customerId = embed.customerId,
            shopper = backend.map(_.shopper)
          )
          EditorController.init(i18n, host, embed.launch).map { ctrl =>
            EditorBridge.attach(ctrl)
            val container = dom.document.querySelector("#app-root")
            container.innerHTML = ""
            val _ = render(container, EditorApp.render(ctrl, embedded = true))
          }
        }
      }
      .recover { case NonFatal(err) => reportBootFailure(err) }
    val _ = boot
