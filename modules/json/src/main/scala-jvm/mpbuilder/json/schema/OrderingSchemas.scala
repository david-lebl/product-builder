package mpbuilder.json.schema

import sttp.tapir.Schema
import sttp.tapir.generic.auto.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.json.schema.SharedSchemas.given
import mpbuilder.ordering.*

/** OpenAPI schemas for the public `ordering` model (cart, checkout, orders, delivery settings). */
object OrderingSchemas:
  given Schema[OrderLineId]      = stringOpaque("OrderLineId")
  given Schema[OrderNumber]      = stringOpaque("OrderNumber")
  given Schema[OrderAccessKey]   = stringOpaque("OrderAccessKey")
  given Schema[DeliveryOptionId] = stringOpaque("DeliveryOptionId")

  given Schema[OrderPriority]         = enumByName("OrderPriority", OrderPriority.values)
  given Schema[ComponentSnapshot]     = Schema.derived
  given Schema[ProductSnapshot]       = Schema.derived
  given Schema[LinePriceSnapshot]     = Schema.derived
  given Schema[AppliedPromoSnapshot]  = Schema.derived
  given Schema[ShopPickupLocation]    = Schema.derived
  given Schema[CourierServiceOption]  = Schema.derived
  given Schema[BankAccountConfig]     = Schema.derived
  given Schema[DeliveryOptionChoice]  = Schema.derived
  given Schema[DeliveryOptionQuote]   = Schema.derived
  given Schema[PaymentOption]         = Schema.derived
  given Schema[PaymentInstructions]   = Schema.derived
  given Schema[CartLine]              = Schema.derived
  given Schema[CartView]              = Schema.derived
  given Schema[OrderCustomerSnapshot] = Schema.derived
  given Schema[DeliverySelection]     = Schema.derived
  given Schema[PaymentMethod]         = Schema.derived
  given Schema[PaymentStatus]         = Schema.derived
  given Schema[PaymentRecord]         = Schema.derived
  given Schema[OrderStatus]           = Schema.derived
  given Schema[OrderStatusKind]       = Schema.derived
  given Schema[OrderActor]            = Schema.derived
  given Schema[OrderStatusEvent]      = Schema.derived
  given Schema[OrderInternalNote]     = Schema.derived
  given Schema[OrderFilter]           = Schema.derived
  given Schema[OrderLine]             = Schema.derived
  given Schema[OrderTotals]           = Schema.derived
  given Schema[OrderView]             = Schema.derived
  given Schema[PlaceOrderCmd]         = Schema.derived
  given Schema[EditOrderLineCmd]      = Schema.derived
  given Schema[OrderError]            = Schema.derived
