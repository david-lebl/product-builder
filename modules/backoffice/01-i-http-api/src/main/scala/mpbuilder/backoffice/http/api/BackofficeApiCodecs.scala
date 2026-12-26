package mpbuilder.backoffice
package http.api

import com.github.plokhotnyuk.jsoniter_scala.core.JsonValueCodec
import mpbuilder.json.JsonSupport.derived

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

/** jsoniter-scala codecs for Backoffice BFF models, request bodies and the error envelope. */
object BackofficeApiCodecs:
  export mpbuilder.api.ApiKernelCodecs.given

  given JsonValueCodec[BackofficeError]              = derived
  given JsonValueCodec[StaffArtworkUploadPayload]    = derived
  given JsonValueCodec[StaffAuthResult]              = derived
  given JsonValueCodec[BackofficeDashboardSummary]   = derived
  given JsonValueCodec[CustomerArtworkEntry]         = derived
  given JsonValueCodec[CustomerDetailView]           = derived
  given JsonValueCodec[MarginSimulationCmd]          = derived
  given JsonValueCodec[MarginSimulationResult]       = derived
  given JsonValueCodec[StoreDeliverySettingsView]    = derived
  given JsonValueCodec[StaffLoginRequest]            = derived
  given JsonValueCodec[NoteRequest]                  = derived
  given JsonValueCodec[ReasonRequest]                = derived
  given JsonValueCodec[TextRequest]                  = derived
  given JsonValueCodec[AdvanceStageRequest]          = derived
  given JsonValueCodec[PaymentStatusRequest]         = derived
  given JsonValueCodec[ApproveArtworkRequest]        = derived
  given JsonValueCodec[StaffOrderLineArtworkRequest] = derived
  given JsonValueCodec[DeleteAgreementRequest]       = derived
  given JsonValueCodec[ActiveRequest]                = derived
  given JsonValueCodec[TierRequest]                  = derived
  given JsonValueCodec[RolesRequest]                 = derived
  given JsonValueCodec[PasswordResetRequest]         = derived
  given JsonValueCodec[GenerateProductionPdfRequest] = derived
