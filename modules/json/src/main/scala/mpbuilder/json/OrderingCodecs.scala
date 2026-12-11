package mpbuilder.json

import io.circe.*
import io.circe.derivation.ConfiguredCodec
import mpbuilder.json.JsonSupport.*
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.json.JsonSupport.given
import mpbuilder.ordering.*

/** Codecs for the public `ordering` model (cart, checkout, orders, delivery settings). */
object OrderingCodecs:
  given Codec[OrderLineId]      = stringOpaque("OrderLineId")(OrderLineId(_))(_.value)
  given Codec[OrderNumber]      = stringOpaque("OrderNumber")(OrderNumber(_))(_.value)
  given Codec[OrderAccessKey]   = stringOpaque("OrderAccessKey")(OrderAccessKey(_))(_.value)
  given Codec[DeliveryOptionId] = stringOpaque("DeliveryOptionId")(DeliveryOptionId(_))(_.value)

  given sideInkProcessCodec: Codec[SideInkSnapshot.Process]       = ConfiguredCodec.derived
  given sideInkSpecialInkCodec: Codec[SideInkSnapshot.SpecialInk] = ConfiguredCodec.derived
  given finishSideCodec: Codec[FinishSnapshot.Side]               = ConfiguredCodec.derived
  given finishFoilColorCodec: Codec[FinishSnapshot.FoilColor]     = ConfiguredCodec.derived
  given finishParamsCodec: Codec[FinishSnapshot.Params]           = ConfiguredCodec.derived
  given Codec[SideInkSnapshot]                                    = ConfiguredCodec.derived
  given Codec[InkSnapshot]                                        = ConfiguredCodec.derived
  given Codec[FinishSnapshot]                                     = ConfiguredCodec.derived
  given Codec[ComponentSnapshot]                                  = ConfiguredCodec.derived
  // Named: these nested types share simple names with catalog types (`Orientation`, `FoldType`, …).
  given snapshotDimensionsCodec: Codec[ProductSpecSnapshot.Dimensions]         = ConfiguredCodec.derived
  given snapshotOrientationCodec: Codec[ProductSpecSnapshot.Orientation]       = ConfiguredCodec.derived
  given snapshotFoldTypeCodec: Codec[ProductSpecSnapshot.FoldType]             = ConfiguredCodec.derived
  given snapshotBindingMethodCodec: Codec[ProductSpecSnapshot.BindingMethod]   = ConfiguredCodec.derived
  given snapshotBindingCodec: Codec[ProductSpecSnapshot.Binding]               = ConfiguredCodec.derived
  given snapshotDeliveryFormatCodec: Codec[ProductSpecSnapshot.DeliveryFormat] = ConfiguredCodec.derived
  given Codec[ProductSpecSnapshot]                                             = ConfiguredCodec.derived
  given Codec[ProductSnapshot]                                                 = ConfiguredCodec.derived
  given Codec[LinePriceSnapshot]                                               = ConfiguredCodec.derived
  given Codec[AppliedPromoSnapshot]                                            = ConfiguredCodec.derived
  given Codec[ShopPickupLocation]                                              = ConfiguredCodec.derived
  given Codec[CourierServiceOption]                                            = ConfiguredCodec.derived
  given Codec[BankAccountConfig]                                               = ConfiguredCodec.derived
  given Codec[DeliveryOptionChoice]                                            = ConfiguredCodec.derived
  given Codec[DeliveryOptionQuote]                                             = ConfiguredCodec.derived
  given Codec[PaymentOption]                                                   = ConfiguredCodec.derived
  given Codec[PaymentInstructions]                                             = ConfiguredCodec.derived
  given Codec[CartLine]                                                        = ConfiguredCodec.derived
  given Codec[CartView]                                                        = ConfiguredCodec.derived
  given Codec[OrderCustomerSnapshot]                                           = ConfiguredCodec.derived
  given Codec[DeliverySelection]                                               = ConfiguredCodec.derived
  given Codec[PaymentMethod]                                                   = ConfiguredCodec.derived
  given Codec[PaymentStatus]                                                   = ConfiguredCodec.derived
  given Codec[PaymentRecord]                                                   = ConfiguredCodec.derived
  given Codec[OrderStatus]                                                     = ConfiguredCodec.derived
  given Codec[OrderStatusKind]                                                 = ConfiguredCodec.derived
  given Codec[OrderActor]                                                      = ConfiguredCodec.derived
  given Codec[OrderStatusEvent]                                                = ConfiguredCodec.derived
  given Codec[OrderInternalNote]                                               = ConfiguredCodec.derived
  given Codec[OrderFilter]                                                     = ConfiguredCodec.derived
  given Codec[OrderPriority]                                                   = ConfiguredCodec.derived
  given Codec[OrderLine]                                                       = ConfiguredCodec.derived
  given Codec[OrderTotals]                                                     = ConfiguredCodec.derived
  given Codec[OrderView]                                                       = ConfiguredCodec.derived
  given Codec[PlaceOrderCmd]                                                   = ConfiguredCodec.derived
  given Codec[EditOrderLineCmd]                                                = ConfiguredCodec.derived
  given Codec[OrderError]                                                      = ConfiguredCodec.derived
