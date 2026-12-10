package mpbuilder.json

import zio.schema.*
import mpbuilder.json.JsonSupport.*
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.manufacturing.*

/** Schemas for the parts of the `manufacturing` model surfaced through the BFF facades. */
object ManufacturingCodecs:
  given Schema[WorkflowId] = stringOpaque("WorkflowId")(WorkflowId(_))(_.value)
  given Schema[StepId]     = stringOpaque("StepId")(StepId(_))(_.value)

  given Schema[ManufacturingError] = DeriveSchema.gen
