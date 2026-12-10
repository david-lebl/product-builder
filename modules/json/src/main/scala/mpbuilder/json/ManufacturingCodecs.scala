package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.*
import mpbuilder.json.JsonSupport.{*, given}
import mpbuilder.shared.*
import mpbuilder.json.SharedCodecs.given
import mpbuilder.manufacturing.*

/** JSON codecs for the parts of the `manufacturing` model surfaced through the BFF facades. */
object ManufacturingCodecs:

  // Enums nested in other types: each needs its own codec (see JsonSupport).
  given JsonValueCodec[StationType]        = derived
  given JsonValueCodec[MachineStatus]      = derived
  given JsonValueCodec[PrintStationKind]   = derived
  given JsonValueCodec[FinishingOperation] = derived
  given JsonValueCodec[StepStatus]         = derived
  given JsonValueCodec[WorkflowStatus]     = derived
  given JsonValueCodec[Priority]           = derived
  given JsonValueCodec[PackagingType]      = derived
  given JsonValueCodec[WorkflowId]         = stringOpaque("WorkflowId")(WorkflowId(_))(_.value)
  given JsonValueCodec[StepId]             = stringOpaque("StepId")(StepId(_))(_.value)

  given JsonValueCodec[ManufacturingError] = derived
