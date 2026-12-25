//! Scala `CustomerApi.scala`: public models, commands, errors, domain events and the `CustomerService` port.

use std::fmt;

use async_trait::async_trait;
use indexmap::IndexSet;
use mp_shared::time::Instant;
use mp_shared::{
    Address, CustomerId, CustomerSegment, CustomerTier, DomainEvent, EmailAddress, EmployeeId,
    NonEmptyString, Price,
};
use serde::{Deserialize, Serialize};

mp_shared::named_enum! {
    /// Lifecycle status of a customer account. JSON: `"PendingApproval"`, `"Active"`, …
    pub enum CustomerStatus { PendingApproval, Active, Suspended, Deactivated }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CompanyProfile {
    pub legal_name: NonEmptyString,
    pub registration_number: NonEmptyString,
    pub vat_id: Option<NonEmptyString>,
    pub contact_person: NonEmptyString,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ContactPerson {
    pub first_name: NonEmptyString,
    pub last_name: NonEmptyString,
    pub email: EmailAddress,
    pub phone: Option<NonEmptyString>,
    pub role_title: Option<NonEmptyString>,
}

impl ContactPerson {
    /// A contact without phone / role title.
    pub fn new(first_name: NonEmptyString, last_name: NonEmptyString, email: EmailAddress) -> Self {
        ContactPerson {
            first_name,
            last_name,
            email,
            phone: None,
            role_title: None,
        }
    }
}

/// JSON: `{"PrepaidOnly":{}}` / `{"NetInvoice":{"dueDays":30,"creditLimit":{…}}}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum PaymentTerms {
    PrepaidOnly {},
    /// Net invoice credit terms — allowed only for Active Business/Agency customers.
    NetInvoice {
        due_days: i32,
        credit_limit: Price,
    },
}

/// Who performed an account change. JSON: `{"System":{}}`, `{"CustomerSelf":{…}}`, `{"Employee":{…}}`.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum CustomerActor {
    System {},
    CustomerSelf {
        customer_id: CustomerId,
        name: NonEmptyString,
    },
    Employee {
        employee_id: EmployeeId,
        name: Option<NonEmptyString>,
    },
}

/// Scala default actor: `System`.
impl Default for CustomerActor {
    fn default() -> Self {
        CustomerActor::System {}
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerAuditEntry {
    pub action: String,
    pub summary: String,
    pub actor: CustomerActor,
    pub occurred_at: Instant,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AccountNote {
    pub text: NonEmptyString,
    pub created_at: Instant,
    pub author_id: Option<EmployeeId>,
}

/// Public read view of a customer account (the internal `Customer` aggregate lives in `core`).
///
/// Contains ZERO pricing rules (owned by `pricing`) and ZERO auth credentials (owned by identity).
/// `tags` is a Scala `Set`: an [`IndexSet`] keeps the wire order and compares order-insensitively.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerView {
    pub id: CustomerId,
    pub segment: CustomerSegment,
    pub status: CustomerStatus,
    pub tier: CustomerTier,
    pub company: Option<CompanyProfile>,
    pub contact: ContactPerson,
    pub billing_address: Address,
    #[serde(default)]
    pub shipping_addresses: Vec<Address>,
    pub payment_terms: PaymentTerms,
    #[serde(default)]
    pub tags: IndexSet<String>,
    pub created_at: Instant,
    #[serde(default)]
    pub notes: Vec<AccountNote>,
    #[serde(default)]
    pub additional_contacts: Vec<ContactPerson>,
    pub default_shipping_index: Option<i32>,
    #[serde(default)]
    pub audit_log: Vec<CustomerAuditEntry>,
}

impl CustomerView {
    /// The selected delivery address, else the first one.
    pub fn default_shipping_address(&self) -> Option<&Address> {
        self.default_shipping_index
            .and_then(|i| usize::try_from(i).ok())
            .and_then(|i| self.shipping_addresses.get(i))
            .or_else(|| self.shipping_addresses.first())
    }

    /// An active company account: the customers that get B2B terms (higher artwork limits, agreements, …).
    pub fn is_active_b2b(&self) -> bool {
        self.status == CustomerStatus::Active && self.segment.is_b2b()
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CustomerFilter {
    pub status: Option<CustomerStatus>,
    pub segment: Option<CustomerSegment>,
    pub tier: Option<CustomerTier>,
    pub query: Option<String>,
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RegisterCustomerCmd {
    pub id: CustomerId,
    pub segment: CustomerSegment,
    pub company: Option<CompanyProfile>,
    pub contact: ContactPerson,
    pub billing_address: Address,
    #[serde(default)]
    pub additional_contacts: Vec<ContactPerson>,
    #[serde(default)]
    pub shipping_addresses: Vec<Address>,
    pub default_shipping_index: Option<i32>,
}

impl RegisterCustomerCmd {
    /// Scala defaults: no additional contacts, no shipping addresses, no default index.
    pub fn new(
        id: CustomerId,
        segment: CustomerSegment,
        company: Option<CompanyProfile>,
        contact: ContactPerson,
        billing_address: Address,
    ) -> Self {
        RegisterCustomerCmd {
            id,
            segment,
            company,
            contact,
            billing_address,
            additional_contacts: Vec::new(),
            shipping_addresses: Vec::new(),
            default_shipping_index: None,
        }
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateCustomerProfileCmd {
    pub id: CustomerId,
    pub company: Option<CompanyProfile>,
    pub contact: ContactPerson,
    pub billing_address: Address,
    #[serde(default)]
    pub tags: IndexSet<String>,
    /// `None` keeps the current additional contacts.
    pub additional_contacts: Option<Vec<ContactPerson>>,
    /// `None` keeps the current shipping addresses.
    pub shipping_addresses: Option<Vec<Address>>,
    pub default_shipping_index: Option<i32>,
    #[serde(default)]
    pub actor: CustomerActor,
}

impl UpdateCustomerProfileCmd {
    /// Scala defaults: keep contacts / addresses / default index, actor `System`.
    pub fn new(
        id: CustomerId,
        company: Option<CompanyProfile>,
        contact: ContactPerson,
        billing_address: Address,
        tags: IndexSet<String>,
    ) -> Self {
        UpdateCustomerProfileCmd {
            id,
            company,
            contact,
            billing_address,
            tags,
            additional_contacts: None,
            shipping_addresses: None,
            default_shipping_index: None,
            actor: CustomerActor::System {},
        }
    }
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateCustomerAddressesCmd {
    pub id: CustomerId,
    pub billing_address: Address,
    #[serde(default)]
    pub shipping_addresses: Vec<Address>,
    pub default_shipping_index: Option<i32>,
    #[serde(default)]
    pub actor: CustomerActor,
}

/// How a customer can be looked up. JSON: `{"Email":{"email":…}}`, `{"CompanyRegNo":{"registrationNumber":…}}`,
/// `{"VatId":{"vatId":…}}`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum CustomerIdentifier {
    Email { email: EmailAddress },
    CompanyRegNo { registration_number: NonEmptyString },
    VatId { vat_id: NonEmptyString },
}

/// Scala `toString` (`Email(jan@x.cz)`), embedded in [`CustomerError::NotFoundByIdentifier`]'s message.
impl fmt::Display for CustomerIdentifier {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            CustomerIdentifier::Email { email } => write!(f, "Email({email})"),
            CustomerIdentifier::CompanyRegNo {
                registration_number,
            } => write!(f, "CompanyRegNo({registration_number})"),
            CustomerIdentifier::VatId { vat_id } => write!(f, "VatId({vat_id})"),
        }
    }
}

/// Customer errors. JSON: wrapped (`{"NotFound":{"id":"c-1"}}`); [`CustomerError::message`] = Scala `message`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize, thiserror::Error)]
#[serde(rename_all_fields = "camelCase")]
#[error("{}", self.message())]
pub enum CustomerError {
    NotFound {
        id: CustomerId,
    },
    NotFoundByIdentifier {
        identifier: CustomerIdentifier,
    },
    EmailAlreadyRegistered {
        email: EmailAddress,
    },
    CustomerIdAlreadyExists {
        id: CustomerId,
    },
    CompanyProfileRequired {
        segment: CustomerSegment,
    },
    MultipleContactsNotAllowed {
        segment: CustomerSegment,
    },
    InvalidStatusTransition {
        id: CustomerId,
        from: CustomerStatus,
        to: CustomerStatus,
    },
    NetInvoiceNotEligible {
        id: CustomerId,
        reason: String,
    },
    InvalidCreditTerms {
        detail: String,
    },
    InvalidCompanyIdentifier {
        detail: String,
    },
}

impl CustomerError {
    pub fn message(&self) -> String {
        match self {
            CustomerError::NotFound { id } => format!("Customer '{id}' not found"),
            CustomerError::NotFoundByIdentifier { identifier } => {
                format!("Customer not found for identifier {identifier}")
            }
            CustomerError::EmailAlreadyRegistered { email } => {
                format!("Email '{email}' is already registered")
            }
            CustomerError::CustomerIdAlreadyExists { id } => {
                format!("Customer ID '{id}' is already in use")
            }
            CustomerError::CompanyProfileRequired { segment } => {
                format!("Company profile is required for {segment:?} customers")
            }
            CustomerError::MultipleContactsNotAllowed { segment } => format!(
                "Additional contact persons are only supported for Business and Agency accounts (got {segment:?})"
            ),
            CustomerError::InvalidStatusTransition { id, from, to } => {
                format!("Cannot transition customer '{id}' from {from} to {to}")
            }
            CustomerError::NetInvoiceNotEligible { id, reason } => {
                format!("Customer '{id}' is not eligible for NetInvoice terms: {reason}")
            }
            CustomerError::InvalidCreditTerms { detail } => {
                format!("Invalid credit terms: {detail}")
            }
            CustomerError::InvalidCompanyIdentifier { detail } => {
                format!("Invalid company identifier: {detail}")
            }
        }
    }
}

// ── Domain Events ────────────────────────────────────────────────────────────

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CustomerRegistered {
    pub customer_id: CustomerId,
    pub segment: CustomerSegment,
    pub tier: CustomerTier,
    pub occurred_at: Instant,
}

impl DomainEvent for CustomerRegistered {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CustomerApproved {
    pub customer_id: CustomerId,
    pub occurred_at: Instant,
}

impl DomainEvent for CustomerApproved {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CustomerTierChanged {
    pub customer_id: CustomerId,
    pub previous_tier: CustomerTier,
    pub new_tier: CustomerTier,
    pub occurred_at: Instant,
}

impl DomainEvent for CustomerTierChanged {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

// ── Public Inbound Port (Module API) ─────────────────────────────────────────

/// The customers module API (Scala `CustomerService`). Scala default arguments are explicit here: pass
/// `CustomerActor::System {}` / `None` / `&CustomerFilter::default()` for the Scala defaults.
#[async_trait]
pub trait CustomerService: Send + Sync {
    async fn register(&self, cmd: RegisterCustomerCmd) -> Result<CustomerView, CustomerError>;

    /// Fails only with [`CustomerError::NotFound`].
    async fn get_by_id(&self, id: &CustomerId) -> Result<CustomerView, CustomerError>;

    /// Fails only with [`CustomerError::NotFoundByIdentifier`].
    async fn find_by_identifier(
        &self,
        identifier: &CustomerIdentifier,
    ) -> Result<CustomerView, CustomerError>;

    /// Customers matching `filter`, newest first.
    async fn list_customers(&self, filter: &CustomerFilter) -> Vec<CustomerView>;

    async fn approve(
        &self,
        id: &CustomerId,
        actor: CustomerActor,
    ) -> Result<CustomerView, CustomerError>;

    async fn suspend(
        &self,
        id: &CustomerId,
        reason: NonEmptyString,
        by: Option<EmployeeId>,
        by_name: Option<NonEmptyString>,
    ) -> Result<CustomerView, CustomerError>;

    async fn deactivate(
        &self,
        id: &CustomerId,
        reason: NonEmptyString,
        by: Option<EmployeeId>,
        by_name: Option<NonEmptyString>,
    ) -> Result<CustomerView, CustomerError>;

    async fn change_tier(
        &self,
        id: &CustomerId,
        new_tier: CustomerTier,
        actor: CustomerActor,
    ) -> Result<CustomerView, CustomerError>;

    async fn grant_payment_terms(
        &self,
        id: &CustomerId,
        terms: PaymentTerms,
        actor: CustomerActor,
    ) -> Result<CustomerView, CustomerError>;

    async fn update_profile(
        &self,
        cmd: UpdateCustomerProfileCmd,
    ) -> Result<CustomerView, CustomerError>;

    async fn update_addresses(
        &self,
        cmd: UpdateCustomerAddressesCmd,
    ) -> Result<CustomerView, CustomerError>;

    async fn add_note(
        &self,
        id: &CustomerId,
        text: NonEmptyString,
        by: Option<EmployeeId>,
        by_name: Option<NonEmptyString>,
    ) -> Result<CustomerView, CustomerError>;
}
