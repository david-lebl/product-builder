import type {
  ArtworkId,
  AsyncResult,
  Case,
  ComponentKey,
  Currency,
  CustomerId,
  Decimal,
  EmployeeId,
  Money,
  NonEmptyString,
  OrderId,
  Quantity,
  Shopper,
} from '@mpb/shared'
import type {
  BankAccountConfig,
  BankAccounts,
  CourierServiceOption,
  DeliveryOptionChoice,
  DeliveryOptionQuote,
  DeliverySelection,
  ShopPickupLocation,
} from './delivery.ts'
import type { DeliveryOptionId, OrderAccessKey, OrderLineId, OrderNumber } from './ids.ts'
import type { AppliedPromoSnapshot, CartLine, CartView } from './lines.ts'
import type {
  EditOrderLineCmd,
  OrderActor,
  OrderError,
  OrderFilter,
  OrderStatus,
  OrderView,
  PlaceOrderCmd,
} from './orders.ts'
import type { PaymentInstructions, PaymentMethod, PaymentOption, PaymentStatus } from './payment.ts'

/** The shopper's cart, created by the first `addLine`. */
export type CartService = {
  getCart(owner: Shopper): Promise<CartView | undefined>
  /** Adds a line, starting the shopper's cart if they have none. */
  addLine(owner: Shopper, line: CartLine): AsyncResult<CartView, OrderError>
  updateLineCopies(owner: Shopper, lineId: OrderLineId, copies: Quantity): AsyncResult<CartView, OrderError>
  /** Replaces the line with `line.lineId` (an edited configuration) in place. Fails with `CartLineNotFound`,
   * `CurrencyMismatch` against the other lines, or `ArtworkAlreadyInCart` when another line uses its artwork.
   */
  replaceLine(owner: Shopper, line: CartLine): AsyncResult<CartView, OrderError>
  /** Removes a line; `undefined` when it was the last one (the cart is gone). */
  removeLine(owner: Shopper, lineId: OrderLineId): AsyncResult<CartView | undefined, OrderError>
  clearCart(owner: Shopper): Promise<void>
  applyPromo(owner: Shopper, promo: AppliedPromoSnapshot): AsyncResult<CartView, OrderError>
  removePromo(owner: Shopper): Promise<CartView | undefined>
  /** Moves `from`'s cart to `to` (a guest signing in), merging into `to`'s cart when they already have one. Returns the
   * lines that could not join because `to`'s cart is in another currency.
   */
  transferCart(from: Shopper, to: Shopper): Promise<CartLine[]>
}

export type CheckoutOptionsService = {
  availableDeliveryOptions(
    currency: Currency,
    itemsNetSubtotal: Money,
    totalWeightGrams: Decimal | undefined,
    freeDeliveryPromo?: boolean,
  ): Promise<DeliveryOptionQuote[]>
  resolveDelivery(
    choice: DeliveryOptionChoice,
    currency: Currency,
    itemsNetSubtotal: Money,
    totalWeightGrams: Decimal | undefined,
    freeDeliveryPromo?: boolean,
  ): AsyncResult<DeliverySelection, OrderError>
  availablePaymentOptions(invoiceApproved: boolean, cardEnabled?: boolean): Promise<PaymentOption[]>
  generatePaymentInstructions(
    orderNumber: OrderNumber,
    method: PaymentMethod,
    grandTotalGross: Money,
    currency: Currency,
    invoiceDueDays?: number,
  ): Promise<PaymentInstructions>

  // Admin delivery & payment configuration
  listAllPickupLocations(): Promise<ShopPickupLocation[]>
  upsertPickupLocation(loc: ShopPickupLocation): Promise<ShopPickupLocation>
  deletePickupLocation(id: DeliveryOptionId): Promise<void>
  listAllCourierOptions(): Promise<CourierServiceOption[]>
  upsertCourierOption(opt: CourierServiceOption): Promise<CourierServiceOption>
  deleteCourierOption(id: DeliveryOptionId, currency: Currency): Promise<void>
  listBankAccounts(): Promise<BankAccounts>
  upsertBankAccount(currency: Currency, config: BankAccountConfig): Promise<BankAccountConfig>
}

type OrderResult = AsyncResult<OrderView, OrderError>

export type OrderService = {
  placeOrder(cmd: PlaceOrderCmd): OrderResult
  confirmPayment(orderId: OrderId, reference?: string): OrderResult
  markInProduction(orderId: OrderId): OrderResult
  markReadyForDispatch(orderId: OrderId): OrderResult
  markDispatched(orderId: OrderId): OrderResult
  complete(orderId: OrderId): OrderResult
  cancel(orderId: OrderId, reason: NonEmptyString): OrderResult
  getOrder(orderId: OrderId): AsyncResult<OrderView, Case<OrderError, 'OrderNotFound'>>
  /** The guest order opened by `key` (its e-mailed link). */
  getOrderByAccessKey(key: OrderAccessKey): OrderResult
  /** Links the guest order opened by `key` to an existing customer account and revokes its bearer link. Fails with
   * `OrderLinkNotFound` when `key` does not match an unlinked guest order.
   */
  linkGuestOrderToCustomer(key: OrderAccessKey, customerId: CustomerId, actor: OrderActor): OrderResult
  listOrdersByCustomer(customerId: CustomerId): Promise<OrderView[]>

  // Staff order intake & manual stage management
  /** Newest first. */
  listOrders(filter?: Partial<OrderFilter>): Promise<OrderView[]>
  acceptOrder(orderId: OrderId, by: EmployeeId, byName?: NonEmptyString, note?: string): OrderResult
  putOnHold(orderId: OrderId, by: EmployeeId, byName: NonEmptyString | undefined, reason: NonEmptyString): OrderResult
  resumeFromHold(orderId: OrderId, by: EmployeeId, byName?: NonEmptyString, note?: string): OrderResult
  advanceStage(
    orderId: OrderId,
    target: OrderStatus,
    by: EmployeeId,
    byName?: NonEmptyString,
    note?: string,
  ): OrderResult
  confirmPaymentByStaff(orderId: OrderId, by: EmployeeId, byName?: NonEmptyString, reference?: string): OrderResult
  markPaymentStatus(
    orderId: OrderId,
    status: PaymentStatus,
    by: EmployeeId,
    byName?: NonEmptyString,
    reference?: string,
  ): OrderResult
  editOrderLine(cmd: EditOrderLineCmd, by: EmployeeId, byName?: NonEmptyString): OrderResult
  cancelByStaff(
    orderId: OrderId,
    by: EmployeeId,
    byName: NonEmptyString | undefined,
    reason: NonEmptyString,
  ): OrderResult
  addInternalNote(
    orderId: OrderId,
    by: EmployeeId,
    byName: NonEmptyString | undefined,
    text: NonEmptyString,
  ): OrderResult
  attachArtwork(orderId: OrderId, lineIndex: number, componentKey: ComponentKey, artworkId: ArtworkId): OrderResult
  /** The customer edits a line's production instructions; allowed only while artwork uploads are open
   * (`OrderStatus.allowsCustomerArtworkUpload`). The change is recorded in the status history.
   */
  updateLineProductionNote(
    orderId: OrderId,
    lineId: OrderLineId,
    note: string | undefined,
    actor: OrderActor,
  ): OrderResult
}

/** The three ordering services built over one adapter family (in-memory or PostgreSQL). */
export type OrderingServices = {
  readonly carts: CartService
  readonly checkoutOptions: CheckoutOptionsService
  readonly orders: OrderService
}
