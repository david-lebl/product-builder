package mpbuilder.httpclient

import mpbuilder.storefront.StorefrontFacade
import mpbuilder.ui.components.NetworkActivity

/** Boot-time factory for the network-backed Storefront facade ("Mode B").
  *
  * {{{
  *   val sf = StorefrontHttpClients.storefront("https://api.printcraft.studio")
  *   StorefrontApp.render(state, networkActivity = Some(StorefrontHttpClients.activity.inFlight))
  * }}}
  */
object StorefrontHttpClients:

  /** Page-wide in-flight request counter shared by every client built with the default transport. */
  val activity: NetworkActivity = HttpTransport.activity

  /** Storefront over HTTP (OTP codes are delivered out-of-band, so there is no demo code lookup). */
  def storefront(baseUrl: String, transport: HttpTransport = HttpTransport.trackedDefault): StorefrontFacade =
    new HttpStorefrontFacade(transport, baseUrl)
