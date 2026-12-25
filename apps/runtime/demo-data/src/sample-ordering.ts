import { BankAccountConfig, CourierServiceOption, DeliveryOptionId, ShopPickupLocation } from '@mpb/ordering-core'
import { Order } from '@mpb/ordering-core/ports'
import { Currency, enumDict, list } from '@mpb/shared'
import bankAccountsJson from './data/bank-accounts.json' with { type: 'json' }
import couriersJson from './data/couriers-by-currency.json' with { type: 'json' }
import ordersJson from './data/orders.json' with { type: 'json' }
import pickupsJson from './data/pickup-locations.json' with { type: 'json' }

/** Pickup points, couriers and bank accounts of the demo shop. */
export const SampleDeliveryCatalog = {
  shopPragueId: DeliveryOptionId.unsafe('shop-prague'),
  courierStandardId: DeliveryOptionId.unsafe('courier-standard'),
  courierExpressId: DeliveryOptionId.unsafe('courier-express'),
  pickupLocations: pickupsJson.map(p => ShopPickupLocation.parse(p)),
  courierOptionsByCurrency: enumDict(Currency, list(CourierServiceOption)).parse(couriersJson),
  bankAccounts: enumDict(Currency, BankAccountConfig).parse(bankAccountsJson),
}

export const SampleSeedOrders = { initialOrders: ordersJson.map(o => Order.parse(o)) }
