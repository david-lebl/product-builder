import { StaffArtworkUploadPayload } from '@mpb/backoffice-api'
import { ProductionProfileId } from '@mpb/design-core'
import { EmployeeRole } from '@mpb/identity-core'
import { OrderStatus, PaymentStatus } from '@mpb/ordering-core'
import { AgreementTarget } from '@mpb/pricing-core'
import { ComponentKey, Currency, CustomerTier, DesignSnapshotId, EmailAddress, list, NonEmptyString } from '@mpb/shared'
import { z } from 'zod'

export const StaffLoginRequest = z.object({ email: EmailAddress, password: NonEmptyString })
export type StaffLoginRequest = z.infer<typeof StaffLoginRequest>

export const NoteRequest = z.object({ note: NonEmptyString.optional() })
export type NoteRequest = z.infer<typeof NoteRequest>

export const ReasonRequest = z.object({ reason: NonEmptyString })
export type ReasonRequest = z.infer<typeof ReasonRequest>

export const TextRequest = z.object({ text: NonEmptyString })
export type TextRequest = z.infer<typeof TextRequest>

export const AdvanceStageRequest = z.object({ target: OrderStatus, note: NonEmptyString.optional() })
export type AdvanceStageRequest = z.infer<typeof AdvanceStageRequest>

export const PaymentStatusRequest = z.object({ status: PaymentStatus, note: NonEmptyString.optional() })
export type PaymentStatusRequest = z.infer<typeof PaymentStatusRequest>

export const ApproveArtworkRequest = z.object({ overrideFailures: z.boolean().default(false) })
export type ApproveArtworkRequest = z.infer<typeof ApproveArtworkRequest>

export const StaffOrderLineArtworkRequest = z.object({
  lineIndex: z.int(),
  componentKey: ComponentKey,
  payload: StaffArtworkUploadPayload,
})
export type StaffOrderLineArtworkRequest = z.infer<typeof StaffOrderLineArtworkRequest>

export const DeleteAgreementRequest = z.object({ target: AgreementTarget, currency: Currency })
export type DeleteAgreementRequest = z.infer<typeof DeleteAgreementRequest>

export const ActiveRequest = z.object({ active: z.boolean() })
export type ActiveRequest = z.infer<typeof ActiveRequest>

export const TierRequest = z.object({ tier: CustomerTier })
export type TierRequest = z.infer<typeof TierRequest>

export const RolesRequest = z.object({ roles: list(EmployeeRole) })
export type RolesRequest = z.infer<typeof RolesRequest>

export const PasswordResetRequest = z.object({ email: EmailAddress, newPassword: NonEmptyString })
export type PasswordResetRequest = z.infer<typeof PasswordResetRequest>

export const GenerateProductionPdfRequest = z.object({
  snapshotId: DesignSnapshotId,
  profileId: ProductionProfileId,
})
export type GenerateProductionPdfRequest = z.infer<typeof GenerateProductionPdfRequest>
