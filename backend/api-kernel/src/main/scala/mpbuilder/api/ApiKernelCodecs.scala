package mpbuilder.api

import kyo.*

/** Schemas shared by every BFF contract: all domain schemas plus the kernel's own wire types. */
object ApiKernelCodecs:
  export mpbuilder.json.DomainCodecs.given

  given Schema[HealthStatus]                         = Schema.derived
  given Schema[BeginUploadRequest]                   = Schema.derived
  given Schema[UploadInstruction] =
    Schema.derived[UploadInstruction].discriminator("kind").variantNames("Parts" -> "parts", "Single" -> "single")
  given Schema[UploadReceipt] =
    Schema.derived[UploadReceipt].discriminator("kind").variantNames("PartStored" -> "partStored", "Complete" -> "complete")
  given apiErrorSchema[E: Schema]: Schema[ApiError[E]] = Schema.derived
