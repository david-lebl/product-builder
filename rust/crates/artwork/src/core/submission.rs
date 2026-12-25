//! Scala `ArtworkSubmission` (the aggregate) and the `ArtworkRepository` port.

use async_trait::async_trait;
use serde::{Deserialize, Serialize};

use mp_shared::time::Instant;
use mp_shared::{
    ArtworkId, ComponentKey, DesignSnapshotId, EmployeeId, NonEmptyString, NonEmptyVec,
};

use crate::core::preflight;
use crate::error::ArtworkError;
use crate::model::{
    ArtworkOwner, ArtworkRevision, ArtworkSource, ArtworkStatus, ArtworkSubmissionView,
    AssetFileMetadata, ExtractedFileSpecs, PreflightReport, PreflightRequirement,
};

/// The artwork aggregate with its immutable revision history (Scala `private[artwork]`; public here so that seed /
/// demo data can be decoded and handed to [`memory::service`](crate::memory::service) /
/// [`db::seed_if_empty`](crate::db::seed_if_empty)).
///
/// JSON (the exporter's derived codec, `rust/crates/demo-data/data/artwork-submissions.json`):
/// `{"id", "owner", "componentKey", "versionIndex", "status", "revisions": [non-empty], "source"}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ArtworkSubmission {
    pub id: ArtworkId,
    pub owner: ArtworkOwner,
    pub component_key: ComponentKey,
    pub version_index: i32,
    pub status: ArtworkStatus,
    pub revisions: NonEmptyVec<ArtworkRevision>,
    #[serde(default)]
    pub source: ArtworkSource,
}

impl ArtworkSubmission {
    #[allow(clippy::too_many_arguments)] // mirrors the Scala `create` signature
    pub fn create(
        id: ArtworkId,
        owner: ArtworkOwner,
        component_key: ComponentKey,
        file: AssetFileMetadata,
        specs: ExtractedFileSpecs,
        requirement: Option<&PreflightRequirement>,
        now: Instant,
        version_index: i32,
        source: ArtworkSource,
    ) -> Result<ArtworkSubmission, ArtworkError> {
        if version_index < 1 {
            return Err(ArtworkError::InvalidVersionIndex { version_index });
        }
        let report = requirement.map(|r| preflight::evaluate(&specs, r, now));
        let status = Self::status_after(report.as_ref());
        let rev = ArtworkRevision {
            revision_number: 1,
            file,
            extracted_specs: specs,
            preflight: report,
            uploaded_at: now,
        };
        Ok(ArtworkSubmission {
            id,
            owner,
            component_key,
            version_index,
            status,
            revisions: NonEmptyVec::of(rev),
            source,
        })
    }

    /// Status after a file is uploaded: preflight result when a requirement was evaluated, else plain `Uploaded`.
    pub fn status_after(report: Option<&PreflightReport>) -> ArtworkStatus {
        match report {
            None => ArtworkStatus::Uploaded {},
            Some(r) if r.has_failures() => ArtworkStatus::PreflightFailed {},
            Some(_) => ArtworkStatus::PreflightPassed {},
        }
    }

    pub fn latest(&self) -> &ArtworkRevision {
        self.revisions.last()
    }

    pub fn next_revision_number(&self) -> i32 {
        self.revisions.len() as i32 + 1
    }

    /// Whether another revision may be added: not once approved, and not beyond `cap` revisions.
    pub fn check_revisable(&self, cap: Option<i32>) -> Result<(), ArtworkError> {
        match self.status {
            ArtworkStatus::OperatorApproved { .. } => Err(ArtworkError::AlreadyFinalized {
                id: self.id.clone(),
                status: self.status.clone(),
            }),
            _ => match cap.filter(|max| self.revisions.len() as i32 >= *max) {
                Some(max) => Err(ArtworkError::TooManyRevisions {
                    id: self.id.clone(),
                    max,
                }),
                None => Ok(()),
            },
        }
    }

    pub fn add_revision(
        &self,
        file: AssetFileMetadata,
        specs: ExtractedFileSpecs,
        requirement: Option<&PreflightRequirement>,
        now: Instant,
        cap: Option<i32>,
    ) -> Result<ArtworkSubmission, ArtworkError> {
        self.check_revisable(cap)?;
        let report = requirement.map(|r| preflight::evaluate(&specs, r, now));
        let status = Self::status_after(report.as_ref());
        let rev = ArtworkRevision {
            revision_number: self.next_revision_number(),
            file,
            extracted_specs: specs,
            preflight: report,
            uploaded_at: now,
        };
        let mut revisions = self.revisions.clone();
        revisions.push(rev);
        Ok(ArtworkSubmission {
            status,
            revisions,
            ..self.clone()
        })
    }

    pub fn with_preflight(
        &self,
        requirement: &PreflightRequirement,
        now: Instant,
    ) -> ArtworkSubmission {
        let report = preflight::evaluate(&self.latest().extracted_specs, requirement, now);
        let status = if report.has_failures() {
            ArtworkStatus::PreflightFailed {}
        } else {
            ArtworkStatus::PreflightPassed {}
        };
        let mut revisions = self.revisions.clone().into_vec();
        if let Some(last) = revisions.last_mut() {
            last.preflight = Some(report);
        }
        ArtworkSubmission {
            status,
            revisions: NonEmptyVec::from_vec(revisions).expect("non-empty revisions"),
            ..self.clone()
        }
    }

    pub fn approve(
        &self,
        operator_id: EmployeeId,
        override_failures: bool,
        now: Instant,
    ) -> Result<ArtworkSubmission, ArtworkError> {
        match self.status {
            ArtworkStatus::PreflightFailed {} if !override_failures => {
                Err(ArtworkError::CannotApproveFailedPreflight {
                    id: self.id.clone(),
                })
            }
            ArtworkStatus::Rejected { .. } => Err(ArtworkError::AlreadyFinalized {
                id: self.id.clone(),
                status: self.status.clone(),
            }),
            _ => Ok(self.with_status(ArtworkStatus::OperatorApproved {
                approved_by: operator_id,
                approved_at: now,
            })),
        }
    }

    pub fn request_changes(
        &self,
        notes: NonEmptyString,
    ) -> Result<ArtworkSubmission, ArtworkError> {
        self.unless_approved(ArtworkStatus::ChangesRequested { notes })
    }

    pub fn reject(&self, reason: NonEmptyString) -> Result<ArtworkSubmission, ArtworkError> {
        self.unless_approved(ArtworkStatus::Rejected { reason })
    }

    fn unless_approved(&self, status: ArtworkStatus) -> Result<ArtworkSubmission, ArtworkError> {
        match self.status {
            ArtworkStatus::OperatorApproved { .. } => Err(ArtworkError::AlreadyFinalized {
                id: self.id.clone(),
                status: self.status.clone(),
            }),
            _ => Ok(self.with_status(status)),
        }
    }

    fn with_status(&self, status: ArtworkStatus) -> ArtworkSubmission {
        ArtworkSubmission {
            status,
            ..self.clone()
        }
    }

    pub fn with_owner(&self, owner: ArtworkOwner) -> ArtworkSubmission {
        ArtworkSubmission {
            owner,
            ..self.clone()
        }
    }

    pub fn with_design_snapshot(&self, snapshot_id: DesignSnapshotId) -> ArtworkSubmission {
        match &self.source {
            ArtworkSource::DesignStudio { design_id, .. } => ArtworkSubmission {
                source: ArtworkSource::DesignStudio {
                    design_id: design_id.clone(),
                    snapshot_id: Some(snapshot_id),
                },
                ..self.clone()
            },
            ArtworkSource::CustomerUpload {} => self.clone(),
        }
    }

    pub fn to_view(&self) -> ArtworkSubmissionView {
        ArtworkSubmissionView {
            id: self.id.clone(),
            owner: self.owner.clone(),
            component_key: self.component_key.clone(),
            version_index: self.version_index,
            status: self.status.clone(),
            latest_revision: self.latest().clone(),
            revision_count: self.revisions.len() as i32,
            revisions: self.revisions.to_vec(),
            created_at: self.revisions.first().uploaded_at,
            source: self.source.clone(),
        }
    }
}

/// Persistence port for submissions (Scala `private[artwork] trait ArtworkRepository`).
#[async_trait]
pub(crate) trait ArtworkRepository: Send + Sync {
    async fn find_by_id(&self, id: &ArtworkId) -> Option<ArtworkSubmission>;
    async fn find_by_owner(&self, owner: &ArtworkOwner) -> Vec<ArtworkSubmission>;
    async fn save(&self, submission: &ArtworkSubmission);
    async fn delete(&self, id: &ArtworkId);
}
