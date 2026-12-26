package mpbuilder.json

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.json.JsonSupport.*
import mpbuilder.json.JsonSupport.given
import mpbuilder.json.SharedCodecs.given
import mpbuilder.manufacturing.*
import mpbuilder.shared.*

/** Codecs for the parts of the `manufacturing` model surfaced through the BFF facades. */
object ManufacturingCodecs:
  given JsonValueCodec[WorkflowId] = stringOpaque("WorkflowId")(WorkflowId(_))(_.value)
  given JsonValueCodec[StepId]     = stringOpaque("StepId")(StepId(_))(_.value)

  given JsonValueCodec[StepStatus]         = derived
  given JsonValueCodec[StationType]        = derived
  given JsonValueCodec[MachineStatus]      = derived
  given JsonValueCodec[ManufacturingError] = derived
