//! Scala `core/CustomerCore.scala`: the `Customer` aggregate, the repository port, the reference search semantics
//! and `CustomerServiceLive`.

mod customer;
pub(crate) mod search;
mod service;

pub use customer::Customer;
pub(crate) use service::CustomerServiceLive;

use async_trait::async_trait;
use mp_shared::{CustomerId, EmailAddress, NonEmptyString};

use crate::model::CustomerFilter;

/// Persistence port (Scala `private[customers] trait CustomerRepository`).
#[async_trait]
pub(crate) trait CustomerRepository: Send + Sync {
    async fn find_by_id(&self, id: &CustomerId) -> Option<Customer>;
    async fn find_by_email(&self, email: &EmailAddress) -> Option<Customer>;
    async fn find_by_registration_number(&self, reg_no: &NonEmptyString) -> Option<Customer>;
    async fn find_by_vat_id(&self, vat_id: &NonEmptyString) -> Option<Customer>;
    /// Customers matching `filter` (semantics: [`search::matches`]), newest first.
    async fn search(&self, filter: &CustomerFilter) -> Vec<Customer>;
    async fn save(&self, customer: &Customer);
}
