package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.JsonSupport.given
import mpbuilder.json.SharedCodecs.given
import mpbuilder.ordering.*
import mpbuilder.shared.*

/** Codecs for the public `ordering` model (cart, checkout, orders, delivery settings). */
object OrderingCodecs:
  given JsonValueCodec[OrderLineId]      = stringOpaque("OrderLineId")(OrderLineId(_))(_.value)
  given JsonValueCodec[OrderNumber]      = stringOpaque("OrderNumber")(OrderNumber(_))(_.value)
  given JsonValueCodec[OrderAccessKey]   = stringOpaque("OrderAccessKey")(OrderAccessKey(_))(_.value)
  given JsonValueCodec[DeliveryOptionId] = stringOpaque("DeliveryOptionId")(DeliveryOptionId(_))(_.value)

  given sideInkProcessCodec: JsonValueCodec[SideInkSnapshot.Process]       = derived
  given sideInkSpecialInkCodec: JsonValueCodec[SideInkSnapshot.SpecialInk] = derived
  given finishSideCodec: JsonValueCodec[FinishSnapshot.Side]               = derived
  given finishFoilColorCodec: JsonValueCodec[FinishSnapshot.FoilColor]     = derived
  given finishParamsCodec: JsonValueCodec[FinishSnapshot.Params]           = derived
  given JsonValueCodec[SideInkSnapshot]                                    = derived
  given JsonValueCodec[InkSnapshot]                                        = derived
  given JsonValueCodec[FinishSnapshot]                                     = derived
  given JsonValueCodec[ComponentSnapshot]                                  = derived
  // Named: these nested types share simple names with catalog types (`Orientation`, `FoldType`, …).
  given snapshotDimensionsCodec: JsonValueCodec[ProductSpecSnapshot.Dimensions]         = derived
  given snapshotOrientationCodec: JsonValueCodec[ProductSpecSnapshot.Orientation]       = derived
  given snapshotFoldTypeCodec: JsonValueCodec[ProductSpecSnapshot.FoldType]             = derived
  given snapshotBindingMethodCodec: JsonValueCodec[ProductSpecSnapshot.BindingMethod]   = derived
  given snapshotBindingCodec: JsonValueCodec[ProductSpecSnapshot.Binding]               = derived
  given snapshotDeliveryFormatCodec: JsonValueCodec[ProductSpecSnapshot.DeliveryFormat] = derived
  given JsonValueCodec[ProductSpecSnapshot]                                             = derived
  given JsonValueCodec[ProductSnapshot]                                                 = derived
  given JsonValueCodec[LinePriceSnapshot]                                               = derived
  given JsonValueCodec[AppliedPromoSnapshot]                                            = derived
  given JsonValueCodec[ShopPickupLocation]                                              = derived
  given JsonValueCodec[CourierServiceOption]                                            = derived
  given JsonValueCodec[BankAccountConfig]                                               = derived
  given JsonValueCodec[DeliveryOptionChoice]                                            = derived
  given JsonValueCodec[DeliveryOptionQuote]                                             = derived
  given JsonValueCodec[PaymentOption]                                                   = derived
  given JsonValueCodec[PaymentInstructions]                                             = derived
  given JsonValueCodec[CartLine]                                                        = derived
  given JsonValueCodec[CartView]                                                        = derived
  given JsonValueCodec[OrderCustomerSnapshot]                                           = derived
  given JsonValueCodec[DeliverySelection]                                               = derived
  given JsonValueCodec[PaymentMethod]                                                   = derived
  given JsonValueCodec[PaymentStatus]                                                   = derived
  given JsonValueCodec[PaymentRecord]                                                   = derived
  given JsonValueCodec[OrderStatus]                                                     = derived
  given JsonValueCodec[OrderStatusKind]                                                 = derived
  given JsonValueCodec[OrderActor]                                                      = derived
  given JsonValueCodec[OrderStatusEvent]                                                = derived
  given JsonValueCodec[OrderInternalNote]                                               = derived
  given JsonValueCodec[OrderFilter]                                                     = derived
  given JsonValueCodec[OrderPriority]                                                   = derived
  given JsonValueCodec[OrderLine]                                                       = derived
  given JsonValueCodec[OrderTotals]                                                     = derived
  given JsonValueCodec[OrderView]                                                       = derived
  given JsonValueCodec[PlaceOrderCmd]                                                   = derived
  given JsonValueCodec[EditOrderLineCmd]                                                = derived
  given JsonValueCodec[OrderError]                                                      = derived
