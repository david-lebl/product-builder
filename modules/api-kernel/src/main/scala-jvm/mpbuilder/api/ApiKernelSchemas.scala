package mpbuilder.api

import sttp.tapir.Schema

/** OpenAPI schemas of the kernel's wire types (the JSON itself: [[ApiKernelCodecs]]), plus every domain schema. */
object ApiKernelSchemas:
  export mpbuilder.json.schema.DomainSchemas.given
  import mpbuilder.json.schema.DomainSchemas.given

  given Schema[HealthStatus]       = Schema.derived
  given Schema[BeginUploadRequest] = Schema.derived
  given Schema[UploadInstruction]  = Schema.derived
  given Schema[UploadReceipt]      = Schema.derived

  given apiErrorSchema[E](using Schema[E]): Schema[ApiError[E]] = Schema.derived
