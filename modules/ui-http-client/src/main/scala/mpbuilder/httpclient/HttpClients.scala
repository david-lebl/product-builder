package mpbuilder.httpclient

import mpbuilder.admin.port.BackofficeClient
import mpbuilder.storefront.StorefrontFacade

/** Boot-time factory for the network-backed Kyo client ports ("Mode B").
  *
  * {{{
  *   val sf = HttpClients.storefront("https://api.printcraft.studio")
  * }}}
  */
object HttpClients:

  def backofficeFacade(baseUrl: String, transport: HttpTransport = HttpTransport.default): HttpBackofficeFacade =
    new HttpBackofficeFacade(transport, baseUrl)

  /** Storefront over HTTP (OTP codes are delivered out-of-band, so there is no demo code lookup). */
  def storefront(baseUrl: String, transport: HttpTransport = HttpTransport.default): StorefrontFacade =
    new HttpStorefrontFacade(transport, baseUrl)

  def backoffice(baseUrl: String): BackofficeClient =
    BackofficeClient.fromFacade(backofficeFacade(baseUrl))
