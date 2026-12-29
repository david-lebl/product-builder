package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.JsonSupport.given
import mpbuilder.json.SharedCodecs.given
import mpbuilder.notifications.*

/** Codecs for the public `notifications` model (channels, recipient addresses, rendered payloads). */
object NotificationCodecs:
  given JsonValueCodec[NotificationId] = stringOpaque("NotificationId")(NotificationId(_))(_.value)

  given JsonValueCodec[NotificationChannel] = derived
  given JsonValueCodec[NotificationKind]    = derived
  given JsonValueCodec[DeliveryStatus]      = derived
  given JsonValueCodec[RecipientAddress]    = derived
  given JsonValueCodec[Recipient]           = derived
  given JsonValueCodec[RenderedMessage]     = derived
