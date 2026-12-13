package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.*
import mpbuilder.json.JsonSupport.{*, given}
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.ordering.*

/** JSON codecs for the public `ordering` model (cart, checkout, orders, delivery settings). */
object OrderingCodecs:

  // Enums nested in other types: each needs its own codec (see JsonSupport).
  given finishSnapshotSideCodec: JsonValueCodec[FinishSnapshot.Side]                               = derived
  given finishSnapshotFoilColorCodec: JsonValueCodec[FinishSnapshot.FoilColor]                     = derived
  given finishSnapshotParamsCodec: JsonValueCodec[FinishSnapshot.Params]                           = derived
  given sideInkSnapshotProcessCodec: JsonValueCodec[SideInkSnapshot.Process]                       = derived
  given sideInkSnapshotSpecialInkCodec: JsonValueCodec[SideInkSnapshot.SpecialInk]                 = derived
  given productSpecSnapshotOrientationCodec: JsonValueCodec[ProductSpecSnapshot.Orientation]       = derived
  given productSpecSnapshotFoldTypeCodec: JsonValueCodec[ProductSpecSnapshot.FoldType]             = derived
  given productSpecSnapshotDimensionsCodec: JsonValueCodec[ProductSpecSnapshot.Dimensions]         = derived
  given productSpecSnapshotBindingMethodCodec: JsonValueCodec[ProductSpecSnapshot.BindingMethod]   = derived
  given productSpecSnapshotDeliveryFormatCodec: JsonValueCodec[ProductSpecSnapshot.DeliveryFormat] = derived
  given JsonValueCodec[OrderLineId]      = stringOpaque("OrderLineId")(OrderLineId(_))(_.value)
  given JsonValueCodec[OrderNumber]      = stringOpaque("OrderNumber")(OrderNumber(_))(_.value)
  given JsonValueCodec[OrderAccessKey]   = stringOpaque("OrderAccessKey")(OrderAccessKey(_))(_.value)
  given JsonValueCodec[DeliveryOptionId] = stringOpaque("DeliveryOptionId")(DeliveryOptionId(_))(_.value)

  given JsonValueCodec[OrderPriority]         = enumByName("OrderPriority", OrderPriority.values)
  given JsonValueCodec[ComponentSnapshot]     = derived
  given JsonValueCodec[ProductSnapshot]       = derived
  given JsonValueCodec[LinePriceSnapshot]     = derived
  given JsonValueCodec[AppliedPromoSnapshot]  = derived
  given JsonValueCodec[ShopPickupLocation]    = derived
  given JsonValueCodec[CourierServiceOption]  = derived
  given JsonValueCodec[BankAccountConfig]     = derived
  given JsonValueCodec[DeliveryOptionChoice]  = derived
  given JsonValueCodec[DeliveryOptionQuote]   = derived
  given JsonValueCodec[PaymentOption]         = derived
  given JsonValueCodec[PaymentInstructions]   = derived
  given JsonValueCodec[CartLine]              = derived
  given JsonValueCodec[CartView]              = derived
  given JsonValueCodec[OrderCustomerSnapshot] = derived
  given JsonValueCodec[DeliverySelection]     = derived
  given JsonValueCodec[PaymentMethod]         = derived
  given JsonValueCodec[PaymentStatus]         = derived
  given JsonValueCodec[PaymentRecord]         = derived
  given JsonValueCodec[OrderStatus]           = derived
  given JsonValueCodec[OrderStatusKind]       = derived
  given JsonValueCodec[OrderActor]            = derived
  given JsonValueCodec[OrderStatusEvent]      = derived
  given JsonValueCodec[OrderInternalNote]     = derived
  given JsonValueCodec[OrderFilter]           = derived
  given JsonValueCodec[OrderLine]             = derived
  given JsonValueCodec[OrderTotals]           = derived
  given JsonValueCodec[OrderView]             = derived
  given JsonValueCodec[PlaceOrderCmd]         = derived
  given JsonValueCodec[EditOrderLineCmd]      = derived
  given JsonValueCodec[OrderError]            = derived
