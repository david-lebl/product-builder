package mpbuilder.json.schema

import zio.schema.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.json.schema.SharedSchemas.given
import mpbuilder.notifications.*

/** OpenAPI schemas for the public `notifications` model (channels, recipient addresses, rendered payloads). */
object NotificationSchemas:
  given Schema[NotificationId] = stringOpaque("NotificationId")(NotificationId(_))(_.value)

  given Schema[NotificationChannel] = DeriveSchema.gen
  given Schema[NotificationKind]    = DeriveSchema.gen
  given Schema[DeliveryStatus]      = DeriveSchema.gen
  given Schema[RecipientAddress]    = DeriveSchema.gen
  given Schema[Recipient]           = DeriveSchema.gen
  given Schema[RenderedMessage]     = DeriveSchema.gen
