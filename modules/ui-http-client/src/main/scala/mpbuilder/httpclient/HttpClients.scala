package mpbuilder.httpclient

import mpbuilder.admin.port.BackofficeClient
import mpbuilder.storefront.StorefrontFacade

/** Boot-time factory for the network-backed Kyo facades/clients ("Mode B").
  *
  * {{{
  *   val sf = HttpClients.storefront("https://api.printcraft.studio")
  * }}}
  */
object HttpClients:

  def storefrontFacade(baseUrl: String, transport: HttpTransport = HttpTransport.default): HttpStorefrontFacade =
    new HttpStorefrontFacade(transport, baseUrl)

  def backofficeFacade(baseUrl: String, transport: HttpTransport = HttpTransport.default): HttpBackofficeFacade =
    new HttpBackofficeFacade(transport, baseUrl)

  def storefront(baseUrl: String): StorefrontFacade =
    storefrontFacade(baseUrl)

  def backoffice(baseUrl: String): BackofficeClient =
    BackofficeClient.fromFacade(backofficeFacade(baseUrl))
