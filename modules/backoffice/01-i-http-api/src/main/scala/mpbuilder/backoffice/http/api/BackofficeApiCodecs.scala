package mpbuilder.backoffice
package http.api

import io.circe.*
import io.circe.derivation.ConfiguredCodec
import mpbuilder.json.JsonSupport.given

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

/** circe codecs for Backoffice BFF models, request bodies and the error envelope. */
object BackofficeApiCodecs:
  export mpbuilder.api.ApiKernelCodecs.given

  given Codec[BackofficeError]              = ConfiguredCodec.derived
  given Codec[StaffArtworkUploadPayload]    = ConfiguredCodec.derived
  given Codec[StaffAuthResult]              = ConfiguredCodec.derived
  given Codec[BackofficeDashboardSummary]   = ConfiguredCodec.derived
  given Codec[CustomerArtworkEntry]         = ConfiguredCodec.derived
  given Codec[CustomerDetailView]           = ConfiguredCodec.derived
  given Codec[MarginSimulationCmd]          = ConfiguredCodec.derived
  given Codec[MarginSimulationResult]       = ConfiguredCodec.derived
  given Codec[StoreDeliverySettingsView]    = ConfiguredCodec.derived
  given Codec[StaffLoginRequest]            = ConfiguredCodec.derived
  given Codec[NoteRequest]                  = ConfiguredCodec.derived
  given Codec[ReasonRequest]                = ConfiguredCodec.derived
  given Codec[TextRequest]                  = ConfiguredCodec.derived
  given Codec[AdvanceStageRequest]          = ConfiguredCodec.derived
  given Codec[PaymentStatusRequest]         = ConfiguredCodec.derived
  given Codec[ApproveArtworkRequest]        = ConfiguredCodec.derived
  given Codec[StaffOrderLineArtworkRequest] = ConfiguredCodec.derived
  given Codec[DeleteAgreementRequest]       = ConfiguredCodec.derived
  given Codec[ActiveRequest]                = ConfiguredCodec.derived
  given Codec[TierRequest]                  = ConfiguredCodec.derived
  given Codec[RolesRequest]                 = ConfiguredCodec.derived
  given Codec[PasswordResetRequest]         = ConfiguredCodec.derived
  given Codec[GenerateProductionPdfRequest] = ConfiguredCodec.derived
