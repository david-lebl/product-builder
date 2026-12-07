package mpbuilder.httpclient

import mpbuilder.admin.port.BackofficeClient
import mpbuilder.ui.components.NetworkActivity

/** Boot-time factory for the network-backed Backoffice client port ("Mode B").
  *
  * {{{
  *   val bo = BackofficeHttpClients.backoffice("https://api.printcraft.studio")
  *   BackofficeApp.render(state, networkActivity = Some(BackofficeHttpClients.activity.inFlight))
  * }}}
  */
object BackofficeHttpClients:

  /** Page-wide in-flight request counter shared by every client built with the default transport. */
  val activity: NetworkActivity = HttpTransport.activity

  def backofficeFacade(baseUrl: String, transport: HttpTransport = HttpTransport.trackedDefault): HttpBackofficeFacade =
    new HttpBackofficeFacade(transport, baseUrl)

  def backoffice(baseUrl: String, transport: HttpTransport = HttpTransport.trackedDefault): BackofficeClient =
    BackofficeClient.fromFacade(backofficeFacade(baseUrl, transport))
