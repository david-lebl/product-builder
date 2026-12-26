package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.artwork.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.JsonSupport.given
import mpbuilder.json.SharedCodecs.given
import mpbuilder.shared.*

/** Codecs for the public `artwork` model. */
object ArtworkCodecs:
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
  given JsonValueCodec[PreflightCheckKind]    = derived
  given JsonValueCodec[CheckOutcome]          = derived
  given JsonValueCodec[PreflightCheckResult]  = derived
  given JsonValueCodec[PreflightReport]       = derived
  given JsonValueCodec[ArtworkStatus]         = derived
  given JsonValueCodec[ArtworkSource]         = derived
  given JsonValueCodec[ArtworkRevision]       = derived
  given JsonValueCodec[ArtworkSubmissionView] = derived
  given JsonValueCodec[ArtworkError]          = derived
