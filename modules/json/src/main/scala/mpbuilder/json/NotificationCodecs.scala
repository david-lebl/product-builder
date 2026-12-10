package mpbuilder.json

import kyo.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.notifications.*

/** Schemas for the public `notifications` model (channels, recipient addresses, rendered payloads). */
object NotificationCodecs:
  given Schema[NotificationId] = stringOpaque("NotificationId")(NotificationId(_))(_.value)

  given Schema[NotificationChannel] = Schema.derived
  given Schema[NotificationKind]    = Schema.derived
  given Schema[DeliveryStatus]      = Schema.derived
  given Schema[RecipientAddress]    = Schema.derived
  given Schema[Recipient]           = Schema.derived
  given Schema[RenderedMessage]     = Schema.derived
