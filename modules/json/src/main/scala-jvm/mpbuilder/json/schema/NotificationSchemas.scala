package mpbuilder.json.schema

import sttp.tapir.Schema
import sttp.tapir.generic.auto.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.json.schema.SharedSchemas.given
import mpbuilder.notifications.*

/** OpenAPI schemas for the public `notifications` model (channels, recipient addresses, rendered payloads). */
object NotificationSchemas:
  given Schema[NotificationId] = stringOpaque("NotificationId")

  given Schema[NotificationChannel] = Schema.derived
  given Schema[NotificationKind]    = Schema.derived
  given Schema[DeliveryStatus]      = Schema.derived
  given Schema[RecipientAddress]    = Schema.derived
  given Schema[Recipient]           = Schema.derived
  given Schema[RenderedMessage]     = Schema.derived
