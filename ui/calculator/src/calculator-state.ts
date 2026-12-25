import type { ProductCatalog } from '@mpb/catalog-core'
import type { Language } from '@mpb/shared'
import type { ProductBuilderQuoteResult, StorefrontFacade } from '@mpb/storefront-api'
import { ConfiguratorController, type ConfiguratorHost, type DraftConfig } from '@mpb/ui-configurator'
import { type AppI18n, ref } from '@mpb/ui-kit'
import type { CalculatorConfig } from './calculator-config.ts'

/** State of the calculator widget: the shared configurator (without a session) and the "order by e-mail" form. */
export class CalculatorState {
  readonly configurator: ConfiguratorController
  readonly host: ConfiguratorHost
  /** The configuration being requested by e-mail, while its dialog is open. */
  readonly emailRequest = ref<{ draft: DraftConfig; quote: ProductBuilderQuoteResult } | undefined>(undefined)
  readonly recipient = ref('orders@printcraft.studio')
  readonly senderName = ref('')
  readonly senderEmail = ref('')
  readonly note = ref('')
  readonly copied = ref(false)

  constructor(client: StorefrontFacade, catalog: ProductCatalog, i18n: AppI18n<Language>, config: CalculatorConfig) {
    this.configurator = new ConfiguratorController({
      client,
      catalog,
      i18n,
      currency: () => config.initialCurrency,
      sessionToken: () => undefined,
      initialCategoryId: config.initialCategoryId,
    })
    if (config.orderEmail) this.recipient.set(config.orderEmail)
    this.host = {
      _tag: 'Calculator',
      orderEmail: config.orderEmail,
      onRequestEmailOrder: (draft, quote) => {
        this.copied.set(false)
        this.emailRequest.set({ draft, quote })
      },
    }
  }

  static async init(
    client: StorefrontFacade,
    i18n: AppI18n<Language>,
    config: CalculatorConfig,
  ): Promise<CalculatorState> {
    return new CalculatorState(client, await client.getCatalog(), i18n, config)
  }
}
