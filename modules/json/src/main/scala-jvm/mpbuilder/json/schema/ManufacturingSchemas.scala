package mpbuilder.json.schema

import sttp.tapir.Schema
import sttp.tapir.generic.auto.*
import mpbuilder.json.schema.SchemaSupport.*
import mpbuilder.json.schema.SharedSchemas.given
import mpbuilder.manufacturing.*

/** OpenAPI schemas for the parts of the `manufacturing` model surfaced through the BFF facades. */
object ManufacturingSchemas:
  given Schema[WorkflowId] = stringOpaque("WorkflowId")
  given Schema[StepId]     = stringOpaque("StepId")

  given Schema[ManufacturingError] = Schema.derived
