import { type CompanyLookupError, CustomerView, CzechBusinessIds, Ico, type RegisteredCompany } from '@mpb/customers-core'
import {
  CartView,
  type DeliveryOptionChoice,
  type DeliveryOptionQuote,
  type OrderCustomerSnapshot,
  type PaymentMethod,
} from '@mpb/ordering-core'
import {
  type Address,
  type AsyncResult,
  deepEqual,
  EmailAddress,
  err,
  NonEmptyString,
  ok,
  Result,
} from '@mpb/shared'
import {
  type CheckoutConfirmation,
  type CheckoutOptionsView,
  type CheckoutPrefill,
  type CheckoutPreview,
  type CheckoutSource,
  StorefrontError,
  type SubmitCheckoutCmd,
} from '@mpb/storefront-api'
import { type Ref, ref } from '@mpb/ui-kit'
import { CompanyLookup } from '@mpb/ui-shared'
import { batch } from 'solid-js'
import type { StorefrontState } from '../storefront-state.ts'
import type { SavedShippingAddress } from './shipping-choice.ts'

export type CompanyFieldError = 'Missing' | 'InvalidIco' | 'InvalidDic'

const companyErrorKeys: Record<CompanyFieldError, string> = {
  Missing: 'checkout-validation-error',
  InvalidIco: 'company-id-invalid-ico',
  InvalidDic: 'company-id-invalid-dic',
}

/** The shipping fee does not depend on the address, so previews are priced before one is typed. */
const previewAddress: Address = {
  street: NonEmptyString.unsafe('Preview Street 1'),
  city: NonEmptyString.unsafe('Prague'),
  postalCode: NonEmptyString.unsafe('11000'),
  countryCode: NonEmptyString.unsafe('CZ'),
}

const addressOf = (street: string, city: string, postal: string, country: string): Address | undefined => {
  const parts = Result.all([street, city, postal, country.toUpperCase()].map(NonEmptyString.of))
  if (!parts.ok) return undefined
  const [s, c, p, k] = parts.value
  return { street: s!, city: c!, postalCode: p!, countryCode: k! }
}

const optional = (raw: string): NonEmptyString | undefined => Result.toOption(NonEmptyString.of(raw))

const choiceOf = (option: DeliveryOptionQuote, shippingAddress: Address): DeliveryOptionChoice =>
  option.isPickup
    ? { _tag: 'ShopPickup', locationId: option.id }
    : { _tag: 'Courier', serviceId: option.id, shippingAddress }

/** Reactive state of one checkout (of the cart, or of a single quick-order item). */
export class CheckoutSession {
  readonly source: CheckoutSource
  readonly fullNameRef = ref('')
  readonly emailRef = ref('')
  readonly phoneRef = ref('')
  /** "Buying as a company": shows the company block (IČO first, ARES autofill) and sends its fields. */
  readonly companyModeRef = ref(false)
  readonly companyRef = ref('')
  readonly icoRef = ref('')
  readonly dicRef = ref('')
  readonly companyLookup: CompanyLookup.Controller
  readonly billStreetRef = ref('')
  readonly billCityRef = ref('')
  readonly billPostalRef = ref('')
  readonly billCountryRef = ref('CZ')
  readonly sameShipRef = ref(true)
  readonly shipStreetRef = ref('')
  readonly shipCityRef = ref('')
  readonly shipPostalRef = ref('')
  readonly shipCountryRef = ref('CZ')
  readonly savedShipRef = ref<readonly SavedShippingAddress[]>([])
  readonly optionsRef = ref<CheckoutOptionsView | undefined>(undefined)
  readonly selectedDeliv = ref<DeliveryOptionQuote | undefined>(undefined)
  readonly selectedPay = ref<PaymentMethod>('BankTransferQR')
  readonly promoOverride = ref('')
  readonly noteRef = ref('')
  readonly previewRef = ref<CheckoutPreview | undefined>(undefined)
  readonly errorRef = ref<string | undefined>(undefined)
  readonly submittingRef = ref(false)
  readonly confirmationRef = ref<CheckoutConfirmation | undefined>(undefined)
  readonly dockExpanded = ref(false)

  readonly #state: StorefrontState

  private constructor(state: StorefrontState, source: CheckoutSource) {
    this.#state = state
    this.source = source
    // A registry hit fills the company and its registered seat as the billing address (all still editable).
    this.companyLookup = CompanyLookup.Controller.over(
      this.icoRef,
      query => CheckoutSession.registryLookup(state, query),
      (company: RegisteredCompany) =>
        batch(() => {
          this.companyRef.set(company.legalName)
          this.dicRef.set(company.vatId ?? '')
          if (company.address) this.#setBilling(company.address)
        }),
    )
  }

  /** Opens a checkout of `source`: options, account prefill and the first preview. */
  static async init(state: StorefrontState, source: CheckoutSource): Promise<CheckoutSession> {
    const session = new CheckoutSession(state, source)
    const options = await state.client.getCheckoutOptions(state.sessionToken(), source, state.currency.peek())
    batch(() => {
      if (source._tag === 'FromCart') {
        const cart = state.cart.peek()
        session.promoOverride.set((cart && CartView.appliedPromoCode(cart)) ?? '')
      }
      if (!options.ok) return
      session.optionsRef.set(options.value)
      session.#reconcileSelections(options.value)
      session.applyPrefill(options.value.prefill)
    })
    await session.refreshPreview()
    return session
  }

  /** The storefront's registry lookup, its errors narrowed to lookup errors. */
  static async registryLookup(
    state: StorefrontState,
    query: string,
  ): AsyncResult<RegisteredCompany, CompanyLookupError> {
    return Result.mapError(await state.client.lookupCompany(state.sessionToken(), query), e =>
      e._tag === 'CompanyLookupFailure'
        ? e.error
        : { _tag: 'RegistryUnavailable', detail: StorefrontError.message(e) },
    )
  }

  /** Company-mode checks run before submit (the server enforces the same IČO / DIČ rules). */
  static companyError(
    companyMode: boolean,
    name: string,
    ico: string,
    dic: string,
    czech: boolean,
  ): CompanyFieldError | undefined {
    if (!companyMode) return undefined
    if (!name.trim() || !ico.trim()) return 'Missing'
    if (czech && !Ico.of(ico).ok) return 'InvalidIco'
    return czech && dic.trim() && !CzechBusinessIds.validateDic(dic).ok ? 'InvalidDic' : undefined
  }

  toggleDock(): void {
    this.dockExpanded.update(open => !open)
  }

  collapseDock(): void {
    this.dockExpanded.set(false)
  }

  /** Overwrites contact, billing and shipping fields with the values the account provides (the others stay). */
  applyPrefill(prefill: CheckoutPrefill): void {
    const put = (field: Ref<string>, value: string | undefined) => {
      if (value?.trim()) field.set(value)
    }
    const { customer, billingAddress: billing, shippingAddresses } = prefill
    const defaultAddress = customer && CustomerView.defaultShippingAddress(customer)
    batch(() => {
      this.savedShipRef.set(
        shippingAddresses.map(address => ({
          address,
          isDefault: defaultAddress !== undefined && deepEqual(address, defaultAddress),
        })),
      )
      if (customer) {
        const { contact, company } = customer
        put(this.fullNameRef, `${contact.firstName} ${contact.lastName}`)
        put(this.emailRef, contact.email)
        put(this.phoneRef, contact.phone)
        if (company) this.companyModeRef.set(true)
        put(this.companyRef, company?.legalName)
        put(this.icoRef, company?.registrationNumber)
        put(this.dicRef, company?.vatId)
      }
      if (billing) this.#setBilling(billing)
      const shipping = shippingAddresses[0]
      if (shipping && !(billing && deepEqual(shipping, billing))) this.selectSavedShipping(shipping)
    })
  }

  /** One-click pick of a saved delivery address: ships separately from billing and fills the shipping fields. */
  selectSavedShipping(a: Address): void {
    batch(() => {
      this.sameShipRef.set(false)
      this.shipStreetRef.set(a.street)
      this.shipCityRef.set(a.city)
      this.shipPostalRef.set(a.postalCode)
      this.shipCountryRef.set(a.countryCode)
    })
  }

  /** Switches to a one-off shipping address typed by hand (blank fields, country kept). */
  selectNewShipping(): void {
    batch(() => {
      this.sameShipRef.set(false)
      this.shipStreetRef.set('')
      this.shipCityRef.set('')
      this.shipPostalRef.set('')
    })
  }

  /** After the customer signs in on the checkout page: pulls the account prefill and re-prices for the account. */
  async applyAccountPrefill(): Promise<void> {
    const { client, currency } = this.#state
    const options = await client.getCheckoutOptions(this.#state.sessionToken(), this.source, currency.peek())
    if (options.ok) this.applyPrefill(options.value.prefill)
    await this.refreshPreview()
  }

  async refreshPreview(): Promise<void> {
    const { client } = this.#state
    const currency = this.#state.currency.peek()
    const token = this.#state.sessionToken()
    const promo = this.#promoCode()
    const options = await client.getCheckoutOptions(token, this.source, currency, promo)
    if (options.ok)
      batch(() => {
        this.optionsRef.set(options.value)
        this.#reconcileSelections(options.value)
      })
    const delivery = this.selectedDeliv.peek()
    const choice = delivery && choiceOf(delivery, previewAddress)
    const preview = await client.previewCheckout(token, this.source, currency, choice, promo)
    batch(() => {
      if (preview.ok) this.previewRef.set(preview.value)
      this.errorRef.set(preview.ok ? undefined : StorefrontError.message(preview.error))
    })
  }

  /** Applies the typed promo code. Cart checkouts also persist it on the cart (or remove it when the field is cleared)
   * so the cart drawer stays in sync; quick checkouts only use it as a per-order override.
   */
  async applyPromo(): Promise<void> {
    if (this.source._tag === 'FromCart') {
      const code = this.#promoCode()
      await (code === undefined ? this.#state.removeCartPromo() : this.#state.applyCartPromo(code))
    }
    await this.refreshPreview()
  }

  async submitOrder(): Promise<void> {
    batch(() => {
      this.errorRef.set(undefined)
      this.submittingRef.set(true)
    })
    const cmd = this.#validated()
    if (!cmd.ok) this.#showError(this.#state.i18n.now(cmd.error))
    else {
      const placed = await this.#state.client.submitCheckout(this.#state.sessionToken(), cmd.value)
      if (placed.ok) {
        batch(() => {
          this.collapseDock()
          this.confirmationRef.set(placed.value)
        })
        this.#state.onOrderPlaced(this.source)
      } else this.#showError(StorefrontError.message(placed.error))
    }
    this.submittingRef.set(false)
  }

  /** The order as the form describes it, or the translation key of what is wrong with it. */
  #validated(): Result<SubmitCheckoutCmd, string> {
    const company = this.companyModeRef.peek()
    const [name, ico, dic] = company ? [this.companyRef.peek(), this.icoRef.peek(), this.dicRef.peek()] : ['', '', '']
    const fullName = NonEmptyString.of(this.fullNameRef.peek())
    const email = EmailAddress.of(this.emailRef.peek().trim())
    const billingAddress = this.#billing()
    const delivery = this.selectedDeliv.peek()
    if (!fullName.ok || !email.ok || !billingAddress || !delivery) return err('checkout-validation-error')
    const czech = CzechBusinessIds.isCzech(this.billCountryRef.peek())
    const companyError = CheckoutSession.companyError(company, name, ico, dic, czech)
    if (companyError) return err(companyErrorKeys[companyError])
    const shippingAddress = this.sameShipRef.peek() || delivery.isPickup ? billingAddress : this.#shipping()
    if (!shippingAddress) return err('checkout-validation-error')

    const account = this.#state.session.peek().customer
    const customer: OrderCustomerSnapshot = {
      customerId: account?.id,
      segment: account?.segment ?? (company ? 'Business' : 'Individual'),
      fullName: fullName.value,
      email: email.value,
      phone: optional(this.phoneRef.peek()),
      companyName: optional(name),
      companyRegNo: optional(ico),
      vatId: optional(dic),
      language: this.#state.i18n.language.peek(),
    }
    return ok({
      source: this.source,
      customer,
      billingAddress,
      deliveryChoice: choiceOf(delivery, shippingAddress),
      paymentMethod: this.selectedPay.peek(),
      promoCode: this.#promoCode(),
      customerNote: this.noteRef.peek().trim() || undefined,
    })
  }

  #showError(message: string): void {
    batch(() => {
      this.errorRef.set(message)
      this.collapseDock()
    })
  }

  #promoCode = (): string | undefined => this.promoOverride.peek().trim() || undefined

  #billing = (): Address | undefined =>
    addressOf(this.billStreetRef.peek(), this.billCityRef.peek(), this.billPostalRef.peek(), this.billCountryRef.peek())

  #shipping = (): Address | undefined =>
    addressOf(this.shipStreetRef.peek(), this.shipCityRef.peek(), this.shipPostalRef.peek(), this.shipCountryRef.peek())

  #setBilling(a: Address): void {
    this.billStreetRef.set(a.street)
    this.billCityRef.set(a.city)
    this.billPostalRef.set(a.postalCode)
    this.billCountryRef.set(a.countryCode)
  }

  /** Keeps the delivery / payment selections valid after the available options change (e.g. sign-in / sign-out). */
  #reconcileSelections(options: CheckoutOptionsView): void {
    const available = options.deliveryOptions.filter(o => o.available)
    const chosen = this.selectedDeliv.peek()
    this.selectedDeliv.set(available.find(o => o.id === chosen?.id) ?? available[0])
    const payable = options.paymentOptions.filter(o => o.available)
    if (payable[0] && !payable.some(o => o.method === this.selectedPay.peek())) this.selectedPay.set(payable[0].method)
  }
}
