package mpbuilder.api

import zio.Chunk
import zio.schema.*
import zio.schema.annotation.discriminatorName

/** OpenAPI schemas of the kernel's wire types (the JSON itself: [[ApiKernelCodecs]]), plus every domain schema. */
object ApiKernelSchemas:
  export mpbuilder.json.schema.DomainSchemas.given
  import mpbuilder.json.schema.DomainSchemas.given

  given Schema[HealthStatus]       = DeriveSchema.gen
  given Schema[BeginUploadRequest] = DeriveSchema.gen

  given Schema[UploadInstruction] =
    DeriveSchema.gen[UploadInstruction] match
      case e: Schema.Enum2[?, ?, UploadInstruction] @unchecked =>
        e.copy(
          case1 = e.case1.copy(id = "parts"),
          case2 = e.case2.copy(id = "single"),
          annotations = e.annotations :+ discriminatorName("kind")
        )
  given Schema[UploadReceipt] =
    DeriveSchema.gen[UploadReceipt] match
      case e: Schema.Enum2[?, ?, UploadReceipt] @unchecked =>
        e.copy(
          case1 = e.case1.copy(id = "partStored"),
          case2 = e.case2.copy(id = "complete"),
          annotations = e.annotations :+ discriminatorName("kind")
        )

  given apiErrorSchema[E](using Schema[E]): Schema[ApiError[E]] = DeriveSchema.gen[ApiError[E]]
