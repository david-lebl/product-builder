package mpbuilder.ui.storefront

import com.raquo.laminar.api.L
import com.raquo.laminar.api.L.{Span as _, *, given}
import kyo.{Signal as _, Var as _, *}
import mpbuilder.ui.kit.dsl.*
import mpbuilder.ui.kit.state.Ref
import mpbuilder.shared.{DesignId, Language}
import mpbuilder.ui.configurator.{DesignArtwork, DesignOnlineRequest}
import mpbuilder.ui.kit.i18n.AppI18n
import org.scalajs.dom
import scala.scalajs.js

/** "Design online": opens the Design Studio page (`editor/`, a separate Scala.js bundle) in a full-screen iframe and
  * attaches the confirmed design as the component's artwork. The storefront bundle only carries this glue; the
  * protocol is documented in `mpbuilder.editor.EmbedProtocol` (`apps/web/studio`).
  */
object DesignStudioFrame:

  /** @param apiBaseUrl
    *   passed to the studio as `?api=…` so designs sync to the server; `None` keeps them in the browser
    */
  def open(state: StorefrontState, appI18n: AppI18n[Language], apiBaseUrl: Option[String])(
      req: DesignOnlineRequest
  ): Unit < Async =
    for
      lang     <- appI18n.currentLanguage
      customer <- state.currentCustomer.current
      _        <- Sync.defer {
        import kyo.AllowUnsafe.embrace.danger
        def enc(v: String): String = js.URIUtils.encodeURIComponent(v)
        val theme                  = Option(dom.document.documentElement.getAttribute("data-theme")).getOrElse("system")
        val cutParam: Option[String] =
          if req.finishIds.exists(_.value.toLowerCase.contains("kiss")) then Some("kiss-cut")
          else if req.finishIds.exists(f =>
              f.value.toLowerCase.contains("die") || f.value.toLowerCase.contains("contour")
            )
          then Some("die-cut")
          else None
        val params = List(
          "embed"     -> "1",
          "v"         -> "1",
          "lang"      -> lang.code,
          "theme"     -> theme,
          "category"  -> req.categoryId.value,
          "component" -> req.componentKey.value,
          "title"     -> s"${req.categoryName} · ${req.componentLabel}",
          "w"         -> req.trimSize.width.value.toString,
          "h"         -> req.trimSize.height.value.toString
        ) ++ req.pageCount.map(p => "pages" -> p.toString) ++
          req.designId.map(d => "design" -> d.value) ++
          cutParam.map(c => "cut" -> c) ++
          customer.map(c => "customer" -> c.id.value) ++
          apiBaseUrl.map(url => "api" -> url)
        val src = StorefrontBoot.DesignStudioHref + "?" + params.map((k, v) => s"$k=${enc(v)}").mkString("&")

        val frame = dom.document.createElement("iframe").asInstanceOf[dom.HTMLIFrameElement]
        frame.src = src
        frame.title = "Design Studio"
        frame.setAttribute("allow", "clipboard-write")
        frame.style.cssText = "position:fixed;inset:0;width:100vw;height:100vh;border:0;z-index:200;background:#F6F7FB"
        dom.document.body.appendChild(frame)
        dom.document.body.style.overflow = "hidden"

        lazy val listener: js.Function1[dom.MessageEvent, Unit] = (ev: dom.MessageEvent) =>
          if ev.origin == dom.window.location.origin && ev.source == frame.contentWindow then
            val data = ev.data.asInstanceOf[js.Dynamic]
            val kind = if js.isUndefined(data) || data == null then "" else String.valueOf(data.selectDynamic("type"))
            def closeFrame(): Unit =
              dom.window.removeEventListener("message", listener)
              if frame.parentNode != null then { val _ = frame.parentNode.removeChild(frame) }
              dom.document.body.style.overflow = ""
            kind match
              case "mpbuilder.editor.close"    => closeFrame()
              case "mpbuilder.editor.complete" =>
                val d      = data.selectDynamic("design")
                val minDpi = d.selectDynamic("minimumDpi")
                // The proof arrives as a base64 `data:` URL: decoded to bytes once, here, then uploaded like a
                // dropped file (progress and errors show in the component's drop zone).
                val art = DesignArtwork.decodeProof(String.valueOf(d.selectDynamic("proofDataUrl"))).map { proof =>
                  DesignArtwork(
                    designId = DesignId.unsafe(String.valueOf(d.selectDynamic("id"))),
                    name = String.valueOf(d.selectDynamic("name")),
                    proofSvg = proof,
                    minimumDpi =
                      if js.isUndefined(minDpi) || minDpi == null then None
                      else Some(minDpi.asInstanceOf[Double].toInt),
                    bleedMm = d.selectDynamic("bleedMm").asInstanceOf[Double],
                    pageCount = d.selectDynamic("pageCount").asInstanceOf[Double].toInt,
                    trimSize = req.trimSize,
                    syncedToServer = apiBaseUrl.isDefined
                  )
                }
                closeFrame()
                val eff = {
                  art match
                    case Some(design) => state.attachDesignArtwork(req.componentKey, design)
                    case None         => appI18n.now("cfg-design-attach-failed").flatMap(state.showToast)
                }
                val _ = Sync.Unsafe.evalOrThrow(Fiber.initUnscoped(eff))
              case _ => ()
        dom.window.addEventListener("message", listener)
      }
    yield ()
end DesignStudioFrame
