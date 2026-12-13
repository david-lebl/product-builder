package mpbuilder.json.schema

import sttp.tapir.Schema
import sttp.tapir.generic.auto.*
import mpbuilder.artwork.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.json.schema.SharedSchemas.given

/** OpenAPI schemas for the public `artwork` model. */
object ArtworkSchemas:
  given Schema[ArtworkOwner]          = Schema.derived
  given Schema[ColorSpace]            = Schema.derived
  given Schema[UploadId]              = stringOpaque("UploadId")
  given Schema[UploadOwner]           = Schema.derived
  given Schema[UploadPurpose]         = Schema.derived
  given Schema[PartNumber]            = intOpaque("PartNumber")
  given Schema[UploadTarget]          = Schema.derived
  given Schema[UploadTicket]          = Schema.derived
  given Schema[ReceivedUpload]        = Schema.derived
  given Schema[FileUpload]            = Schema.derived
  given Schema[StoredFile]            = Schema.derived
  given Schema[AssetFileMetadata]     = Schema.derived
  given Schema[ExtractedFileSpecs]    = Schema.derived
  given Schema[PreflightRequirement]  = Schema.derived
  given Schema[PreflightCheckResult]  = Schema.derived
  given Schema[PreflightReport]       = Schema.derived
  given Schema[ArtworkStatus]         = Schema.derived
  given Schema[ArtworkSource]         = Schema.derived
  given Schema[ArtworkRevision]       = Schema.derived
  given Schema[ArtworkSubmissionView] = Schema.derived
  given Schema[ArtworkError]          = Schema.derived
