package mpbuilder.ui.files

import mpbuilder.shared.BlobKey

/** Download links for stored blobs. Pure and synchronous, so views can ask while rendering; `None` = this host
  * cannot link the object (then the UI shows a generated placeholder and hides download actions).
  *
  * Implementations: the static demo's browser blob store (`blob:` object URLs, `modules/ui-browser`); the HTTP
  * client (`apiBase + BlobPaths.download(key)`, `modules/ui-http-client`).
  */
trait BlobLinks:
  def url(key: BlobKey): Option[String]
