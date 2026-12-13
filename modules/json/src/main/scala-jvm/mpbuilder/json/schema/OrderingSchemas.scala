package mpbuilder.json.schema

import zio.schema.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.shared.*
import mpbuilder.json.schema.SharedSchemas.given
import mpbuilder.ordering.*

/** OpenAPI schemas for the public `ordering` model (cart, checkout, orders, delivery settings). */
object OrderingSchemas:
  given Schema[OrderLineId]      = stringOpaque("OrderLineId")(OrderLineId(_))(_.value)
  given Schema[OrderNumber]      = stringOpaque("OrderNumber")(OrderNumber(_))(_.value)
  given Schema[OrderAccessKey]   = stringOpaque("OrderAccessKey")(OrderAccessKey(_))(_.value)
  given Schema[DeliveryOptionId] = stringOpaque("DeliveryOptionId")(DeliveryOptionId(_))(_.value)

  given Schema[OrderPriority]         = enumByName("OrderPriority", OrderPriority.values)
  given Schema[ComponentSnapshot]     = DeriveSchema.gen
  given Schema[ProductSnapshot]       = DeriveSchema.gen
  given Schema[LinePriceSnapshot]     = DeriveSchema.gen
  given Schema[AppliedPromoSnapshot]  = DeriveSchema.gen
  given Schema[ShopPickupLocation]    = DeriveSchema.gen
  given Schema[CourierServiceOption]  = DeriveSchema.gen
  given Schema[BankAccountConfig]     = DeriveSchema.gen
  given Schema[DeliveryOptionChoice]  = DeriveSchema.gen
  given Schema[DeliveryOptionQuote]   = DeriveSchema.gen
  given Schema[PaymentOption]         = DeriveSchema.gen
  given Schema[PaymentInstructions]   = DeriveSchema.gen
  given Schema[CartLine]              = DeriveSchema.gen
  given Schema[CartView]              = DeriveSchema.gen
  given Schema[OrderCustomerSnapshot] = DeriveSchema.gen
  given Schema[DeliverySelection]     = DeriveSchema.gen
  given Schema[PaymentMethod]         = DeriveSchema.gen
  given Schema[PaymentStatus]         = DeriveSchema.gen
  given Schema[PaymentRecord]         = DeriveSchema.gen
  given Schema[OrderStatus]           = DeriveSchema.gen
  given Schema[OrderStatusKind]       = DeriveSchema.gen
  given Schema[OrderActor]            = DeriveSchema.gen
  given Schema[OrderStatusEvent]      = DeriveSchema.gen
  given Schema[OrderInternalNote]     = DeriveSchema.gen
  given Schema[OrderFilter]           = DeriveSchema.gen
  given Schema[OrderLine]             = DeriveSchema.gen
  given Schema[OrderTotals]           = DeriveSchema.gen
  given Schema[OrderView]             = DeriveSchema.gen
  given Schema[PlaceOrderCmd]         = DeriveSchema.gen
  given Schema[EditOrderLineCmd]      = DeriveSchema.gen
  given Schema[OrderError]            = DeriveSchema.gen
