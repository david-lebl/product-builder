package mpbuilder.json

import io.circe.*
import io.circe.derivation.ConfiguredCodec
import mpbuilder.artwork.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.json.JsonSupport.given

/** Codecs for the public `artwork` model. */
object ArtworkCodecs:
  given Codec[ArtworkOwner]          = ConfiguredCodec.derived
  given Codec[ColorSpace]            = ConfiguredCodec.derived
  given Codec[UploadId]              = stringOpaque("UploadId")(UploadId(_))(_.value)
  given Codec[UploadOwner]           = ConfiguredCodec.derived
  given Codec[UploadPurpose]         = ConfiguredCodec.derived
  given Codec[PartNumber]            = intOpaque("PartNumber")(PartNumber(_))(_.value)
  given Codec[UploadTarget]          = ConfiguredCodec.derived
  given Codec[UploadTicket]          = ConfiguredCodec.derived
  given Codec[ReceivedUpload]        = ConfiguredCodec.derived
  given Codec[FileUpload]            = ConfiguredCodec.derived
  given Codec[StoredFile]            = ConfiguredCodec.derived
  given Codec[AssetFileMetadata]     = ConfiguredCodec.derived
  given Codec[ExtractedFileSpecs]    = ConfiguredCodec.derived
  given Codec[PreflightRequirement]  = ConfiguredCodec.derived
  given Codec[PreflightCheckKind]    = ConfiguredCodec.derived
  given Codec[CheckOutcome]          = ConfiguredCodec.derived
  given Codec[PreflightCheckResult]  = ConfiguredCodec.derived
  given Codec[PreflightReport]       = ConfiguredCodec.derived
  given Codec[ArtworkStatus]         = ConfiguredCodec.derived
  given Codec[ArtworkSource]         = ConfiguredCodec.derived
  given Codec[ArtworkRevision]       = ConfiguredCodec.derived
  given Codec[ArtworkSubmissionView] = ConfiguredCodec.derived
  given Codec[ArtworkError]          = ConfiguredCodec.derived
