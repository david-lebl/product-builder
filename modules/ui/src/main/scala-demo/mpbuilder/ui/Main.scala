package mpbuilder.ui

import kyo.*
import mpbuilder.customers.CompanyRegistry
import mpbuilder.customers.ares.AresCompanyRegistry
import mpbuilder.customers.sample.SampleCompanyRegistry
import mpbuilder.sample.SampleShowcaseRuntime

/** Static in-memory demo Storefront SPA (`#/catalog`, `#/builder`, `#/checkout`, `#/account`).
  *
  * Runs entirely client-side against `SampleShowcaseRuntime` + direct browser ARES lookup, with zero
  * dependency on `ui-http-client` or HTTP wire codecs. Used for GitHub Pages and `./scripts/dev.scala frontend`.
  */
object Main extends KyoApp:

  /** Company autofill in the static demo: demo companies first, then the real ARES straight from the browser
    * (ARES answers with `Access-Control-Allow-Origin: *`), cached for the page's lifetime.
    */
  private def demoCompanyRegistry: CompanyRegistry < Sync =
    CompanyRegistry.cached(CompanyRegistry.orElse(SampleCompanyRegistry.registry, AresCompanyRegistry()))

  private def bootInMemoryClient: StorefrontBoot.ClientBundle < Async =
    demoCompanyRegistry
      .map(registry => SampleShowcaseRuntime.make(companyRegistry = registry))
      .map(rt => (rt.storefront, rt.otpInbox.codeFor))

  run {
    StorefrontBoot.runStorefront(
      bootClient = bootInMemoryClient,
      networkActivity = None,
    )
  }
