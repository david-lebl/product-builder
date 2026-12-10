package mpbuilder.json.schema

import zio.schema.*
import mpbuilder.artwork.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.shared.*
import mpbuilder.json.schema.SharedSchemas.given

/** OpenAPI schemas for the public `artwork` model. */
object ArtworkSchemas:
  given Schema[ArtworkOwner]          = DeriveSchema.gen
  given Schema[ColorSpace]            = DeriveSchema.gen
  given Schema[UploadId]              = stringOpaque("UploadId")(UploadId(_))(_.value)
  given Schema[UploadOwner]           = DeriveSchema.gen
  given Schema[UploadPurpose]         = DeriveSchema.gen
  given Schema[PartNumber]            = intOpaque("PartNumber")(PartNumber(_))(_.value)
  given Schema[UploadTarget]          = DeriveSchema.gen
  given Schema[UploadTicket]          = DeriveSchema.gen
  given Schema[ReceivedUpload]        = DeriveSchema.gen
  given Schema[FileUpload]            = DeriveSchema.gen
  given Schema[StoredFile]            = DeriveSchema.gen
  given Schema[AssetFileMetadata]     = DeriveSchema.gen
  given Schema[ExtractedFileSpecs]    = DeriveSchema.gen
  given Schema[PreflightRequirement]  = DeriveSchema.gen
  given Schema[PreflightReport]       = DeriveSchema.gen
  given Schema[ArtworkStatus]         = DeriveSchema.gen
  given Schema[ArtworkSource]         = DeriveSchema.gen
  given Schema[ArtworkRevision]       = DeriveSchema.gen
  given Schema[ArtworkSubmissionView] = DeriveSchema.gen
  given Schema[ArtworkError]          = DeriveSchema.gen
