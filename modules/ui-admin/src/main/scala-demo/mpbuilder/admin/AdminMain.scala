package mpbuilder.admin

import kyo.*
import mpbuilder.admin.port.BackofficeClient
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.customers.sample.SampleCompanyRegistry
import mpbuilder.sample.SampleShowcaseRuntime

/** Static in-memory demo Staff Backoffice SPA (`out/site/admin/`).
  *
  * Runs entirely client-side against `SampleShowcaseRuntime` + direct browser ARES lookup, with zero
  * dependency on `ui-http-client`. Used for GitHub Pages and `./scripts/dev.scala frontend`.
  */
object AdminMain extends KyoApp:

  /** Company autofill in the static demo: demo companies first, then the real ARES straight from the browser
    * (ARES answers with `Access-Control-Allow-Origin: *`), cached for the page's lifetime.
    */
  private def demoCompanyRegistry: CompanyRegistry < Sync =
    CompanyRegistry.cached(CompanyRegistry.orElse(SampleCompanyRegistry.registry, AresCompanyRegistry()))

  private def bootInMemoryClient: BackofficeClient < Async =
    demoCompanyRegistry
      .map(registry => SampleShowcaseRuntime.make(companyRegistry = registry))
      .map(rt => BackofficeClient.fromFacade(rt.backoffice))

  run {
    AdminBoot.runBackoffice(
      bootClient = bootInMemoryClient,
      networkActivity = None,
    )
  }
