//! Artwork domain events (published on the `EventBus`; consumed by the customer-notification ACL).

use mp_shared::time::Instant;
use mp_shared::{ArtworkId, ComponentKey, DomainEvent, EmployeeId, NonEmptyString};

use crate::model::ArtworkOwner;

/// A file was uploaded: a new submission (`revision_number == 1`), a new revision, or a copied draft.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ArtworkUploaded {
    pub artwork_id: ArtworkId,
    pub owner: ArtworkOwner,
    pub component_key: ComponentKey,
    pub revision_number: i32,
    pub occurred_at: Instant,
}

impl DomainEvent for ArtworkUploaded {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ArtworkApproved {
    pub artwork_id: ArtworkId,
    pub owner: ArtworkOwner,
    pub approved_by: EmployeeId,
    pub occurred_at: Instant,
}

impl DomainEvent for ArtworkApproved {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

/// Staff asked the customer for a new revision of the file.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ArtworkChangesRequested {
    pub artwork_id: ArtworkId,
    pub owner: ArtworkOwner,
    pub component_key: ComponentKey,
    pub notes: NonEmptyString,
    pub occurred_at: Instant,
}

impl DomainEvent for ArtworkChangesRequested {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

/// Staff refused the file outright (it cannot be fixed by a small revision).
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ArtworkRejected {
    pub artwork_id: ArtworkId,
    pub owner: ArtworkOwner,
    pub component_key: ComponentKey,
    pub rejected_by: EmployeeId,
    pub reason: NonEmptyString,
    pub occurred_at: Instant,
}

impl DomainEvent for ArtworkRejected {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}
