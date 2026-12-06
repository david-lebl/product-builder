package mpbuilder.httpclient

import kyo.*
import mpbuilder.admin.port.BackofficeClient
import mpbuilder.storefront.StorefrontFacade
import mpbuilder.ui.components.NetworkActivity

/** Boot-time factory for the network-backed Kyo client ports ("Mode B").
  *
  * {{{
  *   val sf = HttpClients.storefront("https://api.printcraft.studio")
  *   StorefrontApp.render(state, networkActivity = Some(HttpClients.activity.inFlight))
  * }}}
  */
object HttpClients:

  /** Page-wide in-flight request counter shared by every client built with the default transport. */
  val activity: NetworkActivity =
    import AllowUnsafe.embrace.danger
    NetworkActivity.unsafeInit()

  /** The platform transport, counted in [[activity]]. */
  def defaultTransport: HttpTransport = HttpTransport.tracked(HttpTransport.default, activity)

  def backofficeFacade(baseUrl: String, transport: HttpTransport = defaultTransport): HttpBackofficeFacade =
    new HttpBackofficeFacade(transport, baseUrl)

  /** Storefront over HTTP (OTP codes are delivered out-of-band, so there is no demo code lookup). */
  def storefront(baseUrl: String, transport: HttpTransport = defaultTransport): StorefrontFacade =
    new HttpStorefrontFacade(transport, baseUrl)

  def backoffice(baseUrl: String, transport: HttpTransport = defaultTransport): BackofficeClient =
    BackofficeClient.fromFacade(backofficeFacade(baseUrl, transport))
