package mpbuilder.api

import zio.schema.*

/** Schemas shared by every BFF contract: all domain schemas plus the kernel's own wire types. */
object ApiKernelCodecs:
  export mpbuilder.json.DomainCodecs.given
  import mpbuilder.json.DomainCodecs.given

  given Schema[HealthStatus]       = DeriveSchema.gen
  given Schema[BeginUploadRequest] = DeriveSchema.gen
  // Flat objects tagged by `kind` (see the `@discriminatorName` / `@caseName` annotations on the types).
  given Schema[UploadInstruction] = DeriveSchema.gen
  given Schema[UploadReceipt]     = DeriveSchema.gen

  given apiErrorSchema[E](using Schema[E]): Schema[ApiError[E]] = DeriveSchema.gen[ApiError[E]]
