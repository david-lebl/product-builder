//! Scala `01-i-http-api`: the URL layout of the Staff Backoffice BFF (`BackofficeApi`) and its request bodies
//! (`BackofficeApiModels`). The response bodies are the facade models (`crate::models`) and the context types; the
//! Scala `BackofficeApiCodecs` are the serde derives.

use mp_api_kernel::conventions;
use mp_artwork::{PartNumber, UploadId};
use mp_design::{ProductionFileRole, ProductionOutputId, ProductionProfileId};
use mp_identity::RoleSet;
use mp_ordering::{OrderStatus, PaymentStatus};
use mp_pricing::AgreementTarget;
use mp_shared::{
    ComponentKey, Currency, CustomerTier, DesignSnapshotId, EmailAddress, NonEmptyString,
};
use serde::{Deserialize, Serialize};

use crate::models::StaffArtworkUploadPayload;

/// Scala `BackofficeApi`: `/api/v1/admin` paths. Every endpoint except login requires
/// `Authorization: Bearer <staff SessionToken>`.
pub struct BackofficeApi;

impl BackofficeApi {
    /// `/api/v1/admin`.
    pub const BASE: &'static str = "/api/v1/admin";

    /// Scala `seg`: one URL-encoded path segment.
    pub fn seg(raw: &str) -> String {
        conventions::segment(raw)
    }

    /// Scala `path(segments*)`: `BASE` + `/`-joined segments (already encoded).
    pub fn path(segments: &[&str]) -> String {
        let mut out = Self::BASE.to_string();
        for s in segments {
            out.push('/');
            out.push_str(s);
        }
        out
    }

    /// Prefix of the part URLs of a staged upload sent through the API: `PUT {upload_parts(id)}{n}`.
    pub fn upload_parts(id: &UploadId) -> String {
        Self::path(&["uploads", &Self::seg(id.value()), "parts"]) + "/"
    }

    /// Where part `part` of a staged upload is `PUT` when it travels through the API.
    pub fn upload_part(id: &UploadId, part: PartNumber) -> String {
        format!("{}{}", Self::upload_parts(id), part.value())
    }

    /// Staff-authenticated download URL for a generated manufacturing PDF file.
    pub fn production_file_download(
        output_id: &ProductionOutputId,
        role: ProductionFileRole,
    ) -> String {
        Self::path(&[
            "production-outputs",
            &Self::seg(output_id.value()),
            "files",
            &Self::seg(role.name()),
        ])
    }
}

// ── Request bodies (Scala `BackofficeApiModels`) ─────────────────────────────

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StaffLoginRequest {
    pub email: EmailAddress,
    pub password: NonEmptyString,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NoteRequest {
    pub note: Option<NonEmptyString>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ReasonRequest {
    pub reason: NonEmptyString,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TextRequest {
    pub text: NonEmptyString,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AdvanceStageRequest {
    pub target: OrderStatus,
    pub note: Option<NonEmptyString>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PaymentStatusRequest {
    pub status: PaymentStatus,
    pub note: Option<NonEmptyString>,
}

#[derive(Debug, Clone, PartialEq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ApproveArtworkRequest {
    #[serde(default)]
    pub override_failures: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StaffOrderLineArtworkRequest {
    pub line_index: i32,
    pub component_key: ComponentKey,
    pub payload: StaffArtworkUploadPayload,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DeleteAgreementRequest {
    pub target: AgreementTarget,
    pub currency: Currency,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ActiveRequest {
    pub active: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TierRequest {
    pub tier: CustomerTier,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RolesRequest {
    #[serde(default)]
    pub roles: RoleSet,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PasswordResetRequest {
    pub email: EmailAddress,
    pub new_password: NonEmptyString,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct GenerateProductionPdfRequest {
    pub snapshot_id: DesignSnapshotId,
    pub profile_id: ProductionProfileId,
}
