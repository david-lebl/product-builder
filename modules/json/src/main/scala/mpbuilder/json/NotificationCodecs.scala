package mpbuilder.json

import zio.schema.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.notifications.*

/** Schemas for the public `notifications` model (channels, recipient addresses, rendered payloads). */
object NotificationCodecs:
  given Schema[NotificationId] = stringOpaque("NotificationId")(NotificationId(_))(_.value)

  given Schema[NotificationChannel] = DeriveSchema.gen
  given Schema[NotificationKind]    = DeriveSchema.gen
  given Schema[DeliveryStatus]      = DeriveSchema.gen
  given Schema[RecipientAddress]    = DeriveSchema.gen
  given Schema[Recipient]           = DeriveSchema.gen
  given Schema[RenderedMessage]     = DeriveSchema.gen
