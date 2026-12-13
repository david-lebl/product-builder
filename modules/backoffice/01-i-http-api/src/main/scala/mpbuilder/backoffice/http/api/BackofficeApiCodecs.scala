package mpbuilder.backoffice
package http.api

import zio.schema.*

import mpbuilder.artwork.*
import mpbuilder.catalog.*
import mpbuilder.customers.*
import mpbuilder.design.*
import mpbuilder.identity.*
import mpbuilder.ordering.*
import mpbuilder.pricing.*
import mpbuilder.shared.*

/** zio-schema codecs for Backoffice BFF models, request bodies and the error envelope. */
object BackofficeApiCodecs:
  export mpbuilder.api.ApiKernelCodecs.given
  import mpbuilder.api.ApiKernelCodecs.given

  given Schema[BackofficeError]              = DeriveSchema.gen
  given Schema[StaffArtworkUploadPayload]    = DeriveSchema.gen
  given Schema[StaffAuthResult]              = DeriveSchema.gen
  given Schema[BackofficeDashboardSummary]   = DeriveSchema.gen
  given Schema[CustomerDetailView]           = DeriveSchema.gen
  given Schema[MarginSimulationCmd]          = DeriveSchema.gen
  given Schema[MarginSimulationResult]       = DeriveSchema.gen
  given Schema[StoreDeliverySettingsView]    = DeriveSchema.gen
  given Schema[StaffLoginRequest]            = DeriveSchema.gen
  given Schema[NoteRequest]                  = DeriveSchema.gen
  given Schema[ReasonRequest]                = DeriveSchema.gen
  given Schema[TextRequest]                  = DeriveSchema.gen
  given Schema[AdvanceStageRequest]          = DeriveSchema.gen
  given Schema[PaymentStatusRequest]         = DeriveSchema.gen
  given Schema[ApproveArtworkRequest]        = DeriveSchema.gen
  given Schema[StaffOrderLineArtworkRequest] = DeriveSchema.gen
  given Schema[DeleteAgreementRequest]       = DeriveSchema.gen
  given Schema[ActiveRequest]                = DeriveSchema.gen
  given Schema[TierRequest]                  = DeriveSchema.gen
  given Schema[RolesRequest]                 = DeriveSchema.gen
  given Schema[PasswordResetRequest]         = DeriveSchema.gen
  given Schema[GenerateProductionPdfRequest] = DeriveSchema.gen
