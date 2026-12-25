import { type Currency, type Decimal, Decimals, err, Money, NonEmptyString, ok, TaxRate } from '@mpb/shared'
import type { BankAccountConfig, CourierServiceOption, DeliveryOptionQuote, ShopPickupLocation } from './delivery.ts'
import type { DeliveryCatalogRepository } from './ports.ts'
import type { CheckoutOptionsService } from './services.ts'

/** Used while the shop has not configured an account for the currency. */
const defaultAccount: BankAccountConfig = {
  iban: NonEmptyString.unsafe('CZ6508000000192000145399'),
  bic: NonEmptyString.unsafe('GIBACZPX'),
  accountHolder: NonEmptyString.unsafe('PrintShop s.r.o.'),
}

const pickupQuote = (loc: ShopPickupLocation, currency: Currency): DeliveryOptionQuote => ({
  id: loc.id,
  isPickup: true,
  name: loc.name,
  description: loc.address,
  feeNet: Money.zero,
  taxRate: TaxRate.zero,
  feeGross: Money.zero,
  currency,
  freeShippingApplied: false,
  available: true,
})

const courierQuote = (
  svc: CourierServiceOption,
  itemsNet: Money,
  weight: Decimal | undefined,
  freeDeliveryPromo: boolean,
): DeliveryOptionQuote => {
  const max = svc.maxWeightGrams
  const tooHeavy = max !== undefined && weight?.gt(max)
  const free =
    freeDeliveryPromo || (svc.freeShippingThresholdNet !== undefined && itemsNet.gte(svc.freeShippingThresholdNet))
  const feeNet = free ? Money.zero : Money.rounded(svc.feeNet)
  return {
    id: svc.id,
    isPickup: false,
    name: svc.name,
    description: svc.estimatedDelivery,
    feeNet,
    taxRate: svc.taxRate,
    feeGross: TaxRate.netToGross(svc.taxRate, feeNet),
    currency: svc.currency,
    freeShippingApplied: free && Money.isPositive(svc.feeNet),
    available: !tooHeavy,
    unavailableReason: tooHeavy
      ? `Shipment weight (${Decimals.ceil(weight!)} g) exceeds courier limit (${Decimals.ceil(max)} g)`
      : undefined,
  }
}

export function createCheckoutOptionsService({
  delivery,
}: {
  readonly delivery: DeliveryCatalogRepository
}): CheckoutOptionsService {
  const courierQuotes = async (
    currency: Currency,
    itemsNet: Money,
    weight: Decimal | undefined,
    freeDeliveryPromo: boolean,
  ) =>
    (await delivery.courierOptions(currency))
      .filter(c => c.isActive)
      .map(c => courierQuote(c, itemsNet, weight, freeDeliveryPromo))

  return {
    async availableDeliveryOptions(currency, itemsNetSubtotal, totalWeightGrams, freeDeliveryPromo = false) {
      const pickups = (await delivery.pickupLocations()).filter(l => l.isActive).map(l => pickupQuote(l, currency))
      return [...pickups, ...(await courierQuotes(currency, itemsNetSubtotal, totalWeightGrams, freeDeliveryPromo))]
    },

    async resolveDelivery(choice, currency, itemsNetSubtotal, totalWeightGrams, freeDeliveryPromo = false) {
      if (choice._tag === 'ShopPickup') {
        const { locationId } = choice
        const loc = (await delivery.pickupLocations()).find(l => l.id === locationId && l.isActive)
        return loc
          ? ok({ _tag: 'ShopPickup', locationId: NonEmptyString.unsafe(loc.id) })
          : err({ _tag: 'DeliveryOptionNotFound', optionId: locationId })
      }
      const { serviceId, shippingAddress } = choice
      const quotes = await courierQuotes(currency, itemsNetSubtotal, totalWeightGrams, freeDeliveryPromo)
      const quote = quotes.find(q => q.id === serviceId)
      if (!quote) return err({ _tag: 'DeliveryOptionNotFound', optionId: serviceId })
      if (!quote.available)
        return err({
          _tag: 'DeliveryOptionUnavailable',
          optionId: serviceId,
          reason: quote.unavailableReason ?? 'Unavailable',
        })
      return ok({
        _tag: 'Courier',
        serviceId: NonEmptyString.unsafe(quote.id),
        shippingAddress,
        shippingFeeNet: quote.feeNet,
        shippingTaxRate: quote.taxRate,
      })
    },

    availablePaymentOptions: async (invoiceApproved, cardEnabled = false) => [
      { method: 'BankTransferQR', available: true },
      {
        method: 'Card',
        available: cardEnabled,
        unavailableReason: cardEnabled ? undefined : 'Online card payment coming soon',
      },
      {
        method: 'InvoiceOnAccount',
        available: invoiceApproved,
        unavailableReason: invoiceApproved
          ? undefined
          : 'Available only for approved corporate accounts with NetInvoice terms',
      },
    ],

    async generatePaymentInstructions(orderNumber, method, grandTotalGross, currency, invoiceDueDays = 14) {
      switch (method) {
        case 'BankTransferQR': {
          const { iban, bic, accountHolder } = (await delivery.bankAccount(currency)) ?? defaultAccount
          // Czech variable symbols are numeric, at most 10 digits.
          const variableSymbol = NonEmptyString.unsafe(orderNumber.replace(/\D/g, '').slice(-10) || '0')
          const amount = Money.rounded(grandTotalGross)
          return {
            _tag: 'BankTransferQR',
            iban,
            bic,
            accountHolder,
            variableSymbol,
            amount,
            currency,
            qrPayload: `SPD*1.0*ACC:${iban}*AM:${amount.toFixed(2)}*CC:${currency}*X-VS:${variableSymbol}*MSG:Order ${orderNumber}`,
          }
        }
        case 'Card':
          return { _tag: 'CardPending', message: 'Redirect to card payment gateway' }
        case 'InvoiceOnAccount':
          return {
            _tag: 'InvoiceScheduled',
            dueDays: invoiceDueDays,
            invoiceReference: NonEmptyString.unsafe(orderNumber),
          }
      }
    },

    listAllPickupLocations: () => delivery.pickupLocations(),
    async upsertPickupLocation(loc) {
      await delivery.savePickupLocation(loc)
      return loc
    },
    deletePickupLocation: id => delivery.deletePickupLocation(id),
    listAllCourierOptions: () => delivery.allCourierOptions(),
    async upsertCourierOption(opt) {
      await delivery.saveCourierOption(opt)
      return opt
    },
    deleteCourierOption: (id, currency) => delivery.deleteCourierOption(id, currency),
    listBankAccounts: () => delivery.allBankAccounts(),
    async upsertBankAccount(currency, config) {
      await delivery.saveBankAccount(currency, config)
      return config
    },
  }
}
