package mpbuilder.json

import io.circe.*
import io.circe.derivation.ConfiguredCodec
import mpbuilder.json.JsonSupport.*
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.json.JsonSupport.given
import mpbuilder.manufacturing.*

/** Codecs for the parts of the `manufacturing` model surfaced through the BFF facades. */
object ManufacturingCodecs:
  given Codec[WorkflowId] = stringOpaque("WorkflowId")(WorkflowId(_))(_.value)
  given Codec[StepId]     = stringOpaque("StepId")(StepId(_))(_.value)

  given Codec[StepStatus]         = ConfiguredCodec.derived
  given Codec[StationType]        = ConfiguredCodec.derived
  given Codec[MachineStatus]      = ConfiguredCodec.derived
  given Codec[ManufacturingError] = ConfiguredCodec.derived
