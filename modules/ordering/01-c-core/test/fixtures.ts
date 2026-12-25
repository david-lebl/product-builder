import {
  type Address,
  ArtworkId,
  CategoryId,
  ComponentKey,
  type Currency,
  CustomerId,
  type DecimalInput,
  Dimension2D,
  dec,
  EmailAddress,
  FinishId,
  LocalizedString,
  MaterialId,
  Money,
  NonEmptyString,
  NonNegativeMm,
  OrderId,
  PricelistId,
  PrintingMethodId,
  Quantity,
  QuoteId,
  TaxRate,
  Version,
  VersionCount,
} from '@mpb/shared'
import {
  type CartLine,
  type CourierServiceOption,
  DeliveryOptionId,
  InkSnapshot,
  type OrderCustomerSnapshot,
  type OrderLine,
  OrderLineId,
  OrderNumber,
  type PlaceOrderCmd,
  type ShopPickupLocation,
} from '../src/index.ts'
import {
  type Cart,
  type CartRepository,
  type DeliveryCatalogRepository,
  type Order,
  type OrderRepository,
  OrderSearch,
} from '../src/ports.ts'

export const text = NonEmptyString.unsafe

export const address: Address = {
  street: text('Karlova 12'),
  city: text('Praha'),
  postalCode: text('11000'),
  countryCode: text('CZ'),
}

export const customer: OrderCustomerSnapshot = {
  customerId: CustomerId.unsafe('cust-1'),
  segment: 'Business',
  fullName: text('Petra Svobodová'),
  email: EmailAddress.unsafe('petra@agency.cz'),
  companyName: text('Agency s.r.o.'),
  language: 'Cs',
}
export const guest: OrderCustomerSnapshot = {
  ...customer,
  customerId: undefined,
  segment: 'Individual',
  companyName: undefined,
}

export function sampleLine(
  id: string,
  { currency = 'CZK' as Currency, net = 100 as DecimalInput, taxRate = TaxRate.czStandard, art = 'art-1' } = {},
): OrderLine {
  const netAmount = Money.unsafe(net)
  const taxAmount = TaxRate.taxOnNet(taxRate, netAmount)
  const size = Dimension2D.unsafeMm(90, 50)
  return {
    lineId: OrderLineId.unsafe(id),
    product: {
      categoryId: CategoryId.unsafe('business-cards'),
      categoryName: LocalizedString.make('Business Cards'),
      catalogVersion: Version.unsafe('2026.1'),
      components: [
        {
          key: ComponentKey.Main,
          materialId: MaterialId.unsafe('art-350'),
          materialName: LocalizedString.make('Art 350g'),
          printingMethodId: PrintingMethodId.unsafe('digital'),
          ink: InkSnapshot.cmyk4_4,
          finishes: [
            {
              finishId: FinishId.unsafe('matte-lam'),
              name: LocalizedString.make('Matte Lamination'),
              finishType: 'Lamination',
              side: 'Both',
            },
          ],
          flatSize: size,
          finishedSize: size,
          sheetsUsed: 25,
        },
      ],
      specs: {
        dimensions: { _tag: 'Flat2D', size },
        orientation: 'Landscape',
        bleed: NonNegativeMm.unsafe(3),
        deliveryFormat: { _tag: 'CutSingles' },
      },
    },
    runQuantity: Quantity.unsafe(500),
    versionCount: VersionCount.unsafe(5),
    speed: 'Standard',
    price: {
      quoteId: QuoteId.unsafe(`q-${id}`),
      pricelistId: PricelistId.unsafe('czk-2026'),
      pricelistVersion: Version.unsafe('2026.1'),
      currency,
      netAmount,
      taxRate,
      taxAmount,
      grossAmount: Money.add(netAmount, taxAmount),
    },
    artworkIds: { [ComponentKey.Main]: ArtworkId.unsafe(art) },
    copies: Quantity.one,
  }
}

/** A cart line without artwork, unless `art` names one. */
export const cartLine = (
  id: string,
  { art, ...rest }: { currency?: Currency; net?: DecimalInput; taxRate?: TaxRate; art?: string } = {},
): CartLine => {
  const line = sampleLine(id, { ...rest, ...(art !== undefined && { art }) })
  return art === undefined ? { ...line, artworkIds: {} } : line
}

export const placeCmd = (id: string, number: string, over: Partial<PlaceOrderCmd> = {}): PlaceOrderCmd => ({
  orderId: OrderId.unsafe(id),
  orderNumber: OrderNumber.unsafe(number),
  customer,
  billingAddress: address,
  delivery: { _tag: 'ShopPickup', locationId: text('prague-hq') },
  paymentMethod: 'BankTransferQR',
  invoiceApproved: false,
  lines: [sampleLine('l1', { net: 1000 })],
  ...over,
})

export function cartRepository(): CartRepository {
  const carts = new Map<string, Cart>()
  return {
    find: async owner => carts.get(JSON.stringify(owner)),
    save: async cart => void carts.set(JSON.stringify(cart.owner), cart),
    delete: async owner => void carts.delete(JSON.stringify(owner)),
  }
}

export function orderRepository(): OrderRepository {
  const orders = new Map<OrderId, Order>()
  return {
    findById: async id => orders.get(id),
    findByAccessKey: async key => orders.values().find(o => o.accessKey === key),
    search: async filter => OrderSearch.apply(filter, orders.values()),
    save: async order => void orders.set(order.id, order),
  }
}

const pickup: ShopPickupLocation = {
  id: DeliveryOptionId.unsafe('shop-prague'),
  name: LocalizedString.make('Prague HQ', 'Praha HQ'),
  address: LocalizedString.make('Wenceslas Sq 1', 'Václavské nám. 1'),
  isActive: true,
}
const courier: CourierServiceOption = {
  id: DeliveryOptionId.unsafe('courier-standard'),
  name: LocalizedString.make('Standard Courier', 'Standardní kurýr'),
  estimatedDelivery: LocalizedString.make('2-3 days', '2-3 dny'),
  feeNet: Money.unsafe('100.00'),
  currency: 'CZK',
  taxRate: TaxRate.czStandard,
  freeShippingThresholdNet: Money.unsafe('5000.00'),
  maxWeightGrams: dec(20000),
  isActive: true,
}

/** One pickup location, one CZK courier and one bank account; read-only. */
export const deliveryCatalog: DeliveryCatalogRepository = {
  pickupLocations: async () => [pickup],
  savePickupLocation: async () => {},
  deletePickupLocation: async () => {},
  courierOptions: async currency => (currency === 'CZK' ? [courier] : []),
  allCourierOptions: async () => [courier],
  saveCourierOption: async () => {},
  deleteCourierOption: async () => {},
  bankAccount: async () => ({ iban: text('CZ6508000000192000145399'), accountHolder: text('PrintShop s.r.o.') }),
  allBankAccounts: async () => ({}),
  saveBankAccount: async () => {},
}
