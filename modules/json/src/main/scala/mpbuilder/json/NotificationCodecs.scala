package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.*
import mpbuilder.json.JsonSupport.{*, given}
import mpbuilder.json.SharedCodecs.given
import mpbuilder.notifications.*

/** JSON codecs for the public `notifications` model (channels, recipient addresses, rendered payloads). */
object NotificationCodecs:

  // Enums nested in other types: each needs its own codec (see JsonSupport).
  given JsonValueCodec[OrderPage]           = derived
  given JsonValueCodec[DeliveryInfo]        = derived
  given JsonValueCodec[PaymentInfo]         = derived
  given JsonValueCodec[NotificationContent] = derived
  given JsonValueCodec[NotificationError]   = derived
  given JsonValueCodec[NotificationId]      = stringOpaque("NotificationId")(NotificationId(_))(_.value)

  given JsonValueCodec[NotificationChannel] = derived
  given JsonValueCodec[NotificationKind]    = derived
  given JsonValueCodec[DeliveryStatus]      = derived
  given JsonValueCodec[RecipientAddress]    = derived
  given JsonValueCodec[Recipient]           = derived
  given JsonValueCodec[RenderedMessage]     = derived
