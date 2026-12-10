package mpbuilder.json.schema

import zio.schema.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.shared.*
import mpbuilder.json.schema.SharedSchemas.given
import mpbuilder.manufacturing.*

/** OpenAPI schemas for the parts of the `manufacturing` model surfaced through the BFF facades. */
object ManufacturingSchemas:
  given Schema[WorkflowId] = stringOpaque("WorkflowId")(WorkflowId(_))(_.value)
  given Schema[StepId]     = stringOpaque("StepId")(StepId(_))(_.value)

  given Schema[ManufacturingError] = DeriveSchema.gen
