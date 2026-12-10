package mpbuilder.httpclient

import org.scalajs.dom
import scala.scalajs.js

/** Where a production SPA finds the API (`/api/v1/…`). */
object ApiBase:

  /** `window.__API_BASE_URL__` when the host page sets it (an API on another origin, e.g. via `/env-config.js`),
    * otherwise the page's own origin — same-origin deployments need no configuration.
    */
  def fromPage: String = configured.getOrElse(dom.window.location.origin)

  /** The page-wide `window.__API_BASE_URL__` override, if set and non-blank. */
  def configured: Option[String] =
    try
      val v = dom.window.asInstanceOf[js.Dynamic].selectDynamic("__API_BASE_URL__")
      if js.isUndefined(v) || v == null then None else Option(v.toString.trim).filter(_.nonEmpty)
    catch case _: Throwable => None
