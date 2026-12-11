package mpbuilder.json

import io.circe.*
import io.circe.derivation.ConfiguredCodec
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.JsonSupport.given
import mpbuilder.json.SharedCodecs.given
import mpbuilder.notifications.*

/** Codecs for the public `notifications` model (channels, recipient addresses, rendered payloads). */
object NotificationCodecs:
  given Codec[NotificationId] = stringOpaque("NotificationId")(NotificationId(_))(_.value)

  given Codec[NotificationChannel] = ConfiguredCodec.derived
  given Codec[NotificationKind]    = ConfiguredCodec.derived
  given Codec[DeliveryStatus]      = ConfiguredCodec.derived
  given Codec[RecipientAddress]    = ConfiguredCodec.derived
  given Codec[Recipient]           = ConfiguredCodec.derived
  given Codec[RenderedMessage]     = ConfiguredCodec.derived
