package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.*
import mpbuilder.artwork.*
import mpbuilder.json.JsonSupport.{*, given}
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given

/** JSON codecs for the public `artwork` model. */
object ArtworkCodecs:

  // Enums nested in other types: each needs its own codec (see JsonSupport).
  given JsonValueCodec[PreflightCheckKind]    = derived
  given JsonValueCodec[CheckOutcome]          = derived
  given JsonValueCodec[ArtworkOwner]          = derived
  given JsonValueCodec[ColorSpace]            = derived
  given JsonValueCodec[UploadId]              = stringOpaque("UploadId")(UploadId(_))(_.value)
  given JsonValueCodec[UploadOwner]           = derived
  given JsonValueCodec[UploadPurpose]         = derived
  given JsonValueCodec[PartNumber]            = intOpaque("PartNumber")(PartNumber(_))(_.value)
  given JsonValueCodec[UploadTarget]          = derived
  given JsonValueCodec[UploadTicket]          = derived
  given JsonValueCodec[ReceivedUpload]        = derived
  given JsonValueCodec[FileUpload]            = derived
  given JsonValueCodec[StoredFile]            = derived
  given JsonValueCodec[AssetFileMetadata]     = derived
  given JsonValueCodec[ExtractedFileSpecs]    = derived
  given JsonValueCodec[PreflightRequirement]  = derived
  given JsonValueCodec[PreflightReport]       = derived
  given JsonValueCodec[ArtworkStatus]         = derived
  given JsonValueCodec[ArtworkSource]         = derived
  given JsonValueCodec[ArtworkRevision]       = derived
  given JsonValueCodec[ArtworkSubmissionView] = derived
  given JsonValueCodec[ArtworkError]          = derived
