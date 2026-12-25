//! The `Customer` aggregate (Scala `core/CustomerCore.scala`: `Customer` + its companion).

use indexmap::IndexSet;
use mp_shared::time::Instant;
use mp_shared::{Address, CustomerId, CustomerSegment, CustomerTier, EmployeeId, NonEmptyString};
use serde::{Deserialize, Serialize};

use crate::company_registry::CzechBusinessIds;
use crate::model::*;

/// Internal customer aggregate: enforces lifecycle transitions, the B2B company profile requirement and NetInvoice
/// eligibility.
///
/// Public (unlike Scala's `private[customers]`) so `mp-demo-data` can decode the exported seed
/// (`demo-data/data/customers.json`, the exporter's derived codec: same JSON shape as [`CustomerView`]) and hand
/// it to [`crate::memory::service`] / [`crate::db::seed_if_empty`]. Domain code outside this crate should go through
/// [`crate::CustomerService`].
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Customer {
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
    pub notes: Vec<AccountNote>,
    #[serde(default)]
    pub tags: IndexSet<String>,
    pub created_at: Instant,
    #[serde(default)]
    pub additional_contacts: Vec<ContactPerson>,
    pub default_shipping_index: Option<i32>,
    #[serde(default)]
    pub audit_log: Vec<CustomerAuditEntry>,
}

fn employee_actor(by: &Option<EmployeeId>, by_name: &Option<NonEmptyString>) -> CustomerActor {
    match by {
        Some(id) => CustomerActor::Employee {
            employee_id: id.clone(),
            name: by_name.clone(),
        },
        None => CustomerActor::System {},
    }
}

fn normalize_default_index(addrs: &[Address], idx: Option<i32>) -> Option<i32> {
    if addrs.is_empty() {
        None
    } else {
        idx.filter(|i| *i >= 0 && (*i as usize) < addrs.len())
            .or(Some(0))
    }
}

impl Customer {
    fn append_audit(&mut self, action: &str, summary: String, actor: CustomerActor, at: Instant) {
        self.audit_log.push(CustomerAuditEntry {
            action: action.to_string(),
            summary,
            actor,
            occurred_at: at,
        });
    }

    /// A new account from a registration command (Scala `Customer.register`).
    pub fn register(cmd: &RegisterCustomerCmd, now: Instant) -> Result<Customer, CustomerError> {
        let is_b2b = cmd.segment.is_b2b();
        if is_b2b && cmd.company.is_none() {
            return Err(CustomerError::CompanyProfileRequired {
                segment: cmd.segment,
            });
        }
        if !is_b2b && !cmd.additional_contacts.is_empty() {
            return Err(CustomerError::MultipleContactsNotAllowed {
                segment: cmd.segment,
            });
        }
        let company = Customer::normalize_company(&cmd.company, &cmd.billing_address)?;
        let initial_status = if cmd.segment == CustomerSegment::Individual {
            CustomerStatus::Active
        } else {
            CustomerStatus::PendingApproval
        };
        Ok(Customer {
            id: cmd.id.clone(),
            segment: cmd.segment,
            status: initial_status,
            tier: CustomerTier::Standard,
            company,
            contact: cmd.contact.clone(),
            billing_address: cmd.billing_address.clone(),
            shipping_addresses: cmd.shipping_addresses.clone(),
            payment_terms: PaymentTerms::PrepaidOnly {},
            notes: Vec::new(),
            tags: IndexSet::new(),
            created_at: now,
            additional_contacts: cmd.additional_contacts.clone(),
            default_shipping_index: normalize_default_index(
                &cmd.shipping_addresses,
                cmd.default_shipping_index,
            ),
            audit_log: vec![CustomerAuditEntry {
                action: "Registered".to_string(),
                summary: format!(
                    "Account registered ({:?}, initial status {initial_status})",
                    cmd.segment
                ),
                actor: CustomerActor::System {},
                occurred_at: now,
            }],
        })
    }

    /// Company identifiers normalised for the billing country (Czech IČO / DIČ must be valid).
    pub fn normalize_company(
        company: &Option<CompanyProfile>,
        billing: &Address,
    ) -> Result<Option<CompanyProfile>, CustomerError> {
        match company {
            None => Ok(None),
            Some(c) => {
                CzechBusinessIds::normalize_profile(c, billing.country_code.value()).map(Some)
            }
        }
    }

    pub fn approve(&self, actor: CustomerActor, at: Instant) -> Result<Customer, CustomerError> {
        match self.status {
            CustomerStatus::PendingApproval | CustomerStatus::Suspended => {
                let mut next = self.clone();
                next.status = CustomerStatus::Active;
                next.append_audit(
                    "Approved",
                    format!("Status changed from {} to Active", self.status),
                    actor,
                    at,
                );
                Ok(next)
            }
            other => Err(CustomerError::InvalidStatusTransition {
                id: self.id.clone(),
                from: other,
                to: CustomerStatus::Active,
            }),
        }
    }

    pub fn suspend(
        &self,
        reason: NonEmptyString,
        by: Option<EmployeeId>,
        by_name: Option<NonEmptyString>,
        at: Instant,
    ) -> Result<Customer, CustomerError> {
        let actor = employee_actor(&by, &by_name);
        match self.status {
            CustomerStatus::Active => {
                let mut next = self.clone();
                next.status = CustomerStatus::Suspended;
                next.payment_terms = PaymentTerms::PrepaidOnly {};
                let summary = format!("Account suspended: {reason}");
                next.notes.push(AccountNote {
                    text: reason,
                    created_at: at,
                    author_id: by,
                });
                next.append_audit("Suspended", summary, actor, at);
                Ok(next)
            }
            other => Err(CustomerError::InvalidStatusTransition {
                id: self.id.clone(),
                from: other,
                to: CustomerStatus::Suspended,
            }),
        }
    }

    pub fn deactivate(
        &self,
        reason: NonEmptyString,
        by: Option<EmployeeId>,
        by_name: Option<NonEmptyString>,
        at: Instant,
    ) -> Result<Customer, CustomerError> {
        let actor = employee_actor(&by, &by_name);
        match self.status {
            CustomerStatus::Deactivated => Err(CustomerError::InvalidStatusTransition {
                id: self.id.clone(),
                from: CustomerStatus::Deactivated,
                to: CustomerStatus::Deactivated,
            }),
            _ => {
                let mut next = self.clone();
                next.status = CustomerStatus::Deactivated;
                next.payment_terms = PaymentTerms::PrepaidOnly {};
                let summary = format!("Account deactivated: {reason}");
                next.notes.push(AccountNote {
                    text: reason,
                    created_at: at,
                    author_id: by,
                });
                next.append_audit("Deactivated", summary, actor, at);
                Ok(next)
            }
        }
    }

    pub fn add_note(
        &self,
        text: NonEmptyString,
        by: Option<EmployeeId>,
        by_name: Option<NonEmptyString>,
        at: Instant,
    ) -> Customer {
        let actor = employee_actor(&by, &by_name);
        let mut next = self.clone();
        next.notes.push(AccountNote {
            text,
            created_at: at,
            author_id: by,
        });
        next.append_audit("NoteAdded", "Internal note added".to_string(), actor, at);
        next
    }

    pub fn update_profile(
        &self,
        cmd: &UpdateCustomerProfileCmd,
        at: Instant,
    ) -> Result<Customer, CustomerError> {
        let is_b2b = self.segment.is_b2b();
        if is_b2b && cmd.company.is_none() {
            return Err(CustomerError::CompanyProfileRequired {
                segment: self.segment,
            });
        }
        if !is_b2b
            && cmd
                .additional_contacts
                .as_ref()
                .is_some_and(|c| !c.is_empty())
        {
            return Err(CustomerError::MultipleContactsNotAllowed {
                segment: self.segment,
            });
        }
        let next_company = Customer::normalize_company(&cmd.company, &cmd.billing_address)?;
        let next_contacts = cmd
            .additional_contacts
            .clone()
            .unwrap_or_else(|| self.additional_contacts.clone());
        let next_shipping = cmd
            .shipping_addresses
            .clone()
            .unwrap_or_else(|| self.shipping_addresses.clone());
        let next_def_idx = normalize_default_index(
            &next_shipping,
            cmd.default_shipping_index.or(self.default_shipping_index),
        );
        let mut diffs: Vec<String> = Vec::new();
        if next_company != self.company {
            diffs.push("company details".to_string());
        }
        if cmd.contact != self.contact {
            diffs.push("primary contact".to_string());
        }
        if next_contacts != self.additional_contacts {
            diffs.push(format!("additional contacts ({})", next_contacts.len()));
        }
        if cmd.billing_address != self.billing_address {
            diffs.push("billing address".to_string());
        }
        if next_shipping != self.shipping_addresses || next_def_idx != self.default_shipping_index {
            diffs.push(format!("delivery addresses ({})", next_shipping.len()));
        }
        if cmd.tags != self.tags {
            diffs.push("tags".to_string());
        }
        let summary = if diffs.is_empty() {
            "Profile saved (no field changes)".to_string()
        } else {
            format!("Updated {}", diffs.join(", "))
        };
        let mut next = self.clone();
        next.company = next_company;
        next.contact = cmd.contact.clone();
        next.billing_address = cmd.billing_address.clone();
        next.shipping_addresses = next_shipping;
        next.default_shipping_index = next_def_idx;
        next.additional_contacts = next_contacts;
        next.tags = cmd.tags.clone();
        next.append_audit("ProfileUpdated", summary, cmd.actor.clone(), at);
        Ok(next)
    }

    pub fn update_addresses(&self, cmd: &UpdateCustomerAddressesCmd, at: Instant) -> Customer {
        let summary = format!(
            "Billing: {}, {}; {} delivery address(es)",
            cmd.billing_address.street,
            cmd.billing_address.city,
            cmd.shipping_addresses.len()
        );
        let mut next = self.clone();
        next.billing_address = cmd.billing_address.clone();
        next.shipping_addresses = cmd.shipping_addresses.clone();
        next.default_shipping_index =
            normalize_default_index(&cmd.shipping_addresses, cmd.default_shipping_index);
        next.append_audit("AddressesUpdated", summary, cmd.actor.clone(), at);
        next
    }

    pub fn with_tier(&self, new_tier: CustomerTier, actor: CustomerActor, at: Instant) -> Customer {
        if new_tier == self.tier {
            return self.clone();
        }
        let mut next = self.clone();
        next.tier = new_tier;
        next.append_audit(
            "TierChanged",
            format!("Tier changed from {:?} to {new_tier:?}", self.tier),
            actor,
            at,
        );
        next
    }

    pub fn with_payment_terms(
        &self,
        terms: PaymentTerms,
        actor: CustomerActor,
        at: Instant,
    ) -> Result<Customer, CustomerError> {
        match &terms {
            PaymentTerms::PrepaidOnly {} => {
                let mut next = self.clone();
                next.payment_terms = PaymentTerms::PrepaidOnly {};
                next.append_audit(
                    "PaymentTermsChanged",
                    "Payment terms set to PrepaidOnly".to_string(),
                    actor,
                    at,
                );
                Ok(next)
            }
            PaymentTerms::NetInvoice {
                due_days,
                credit_limit,
            } => {
                let days = *due_days;
                if self.status != CustomerStatus::Active {
                    Err(CustomerError::NetInvoiceNotEligible {
                        id: self.id.clone(),
                        reason: format!("Customer status is {} (must be Active)", self.status),
                    })
                } else if self.segment == CustomerSegment::Individual {
                    Err(CustomerError::NetInvoiceNotEligible {
                        id: self.id.clone(),
                        reason: "Individual customers cannot use NetInvoice terms".to_string(),
                    })
                } else if days <= 0 || days > 90 {
                    Err(CustomerError::InvalidCreditTerms {
                        detail: format!("dueDays must be between 1 and 90, got {days}"),
                    })
                } else if !credit_limit.amount.is_positive() {
                    Err(CustomerError::InvalidCreditTerms {
                        detail: format!(
                            "creditLimit must be positive, got {}",
                            credit_limit.amount.value()
                        ),
                    })
                } else {
                    let summary = format!(
                        "Granted Net-{days} invoice terms (limit {} {})",
                        credit_limit.amount.value(),
                        credit_limit.currency
                    );
                    let mut next = self.clone();
                    next.payment_terms = terms;
                    next.append_audit("PaymentTermsChanged", summary, actor, at);
                    Ok(next)
                }
            }
        }
    }

    pub fn to_view(&self) -> CustomerView {
        CustomerView {
            id: self.id.clone(),
            segment: self.segment,
            status: self.status,
            tier: self.tier,
            company: self.company.clone(),
            contact: self.contact.clone(),
            billing_address: self.billing_address.clone(),
            shipping_addresses: self.shipping_addresses.clone(),
            payment_terms: self.payment_terms.clone(),
            tags: self.tags.clone(),
            created_at: self.created_at,
            notes: self.notes.clone(),
            additional_contacts: self.additional_contacts.clone(),
            default_shipping_index: self.default_shipping_index,
            audit_log: self.audit_log.clone(),
        }
    }
}

/// The aggregate behind a view (the two carry the same fields) — e.g. to seed a repository from
/// `customer-views.json`.
impl From<CustomerView> for Customer {
    fn from(v: CustomerView) -> Customer {
        Customer {
            id: v.id,
            segment: v.segment,
            status: v.status,
            tier: v.tier,
            company: v.company,
            contact: v.contact,
            billing_address: v.billing_address,
            shipping_addresses: v.shipping_addresses,
            payment_terms: v.payment_terms,
            notes: v.notes,
            tags: v.tags,
            created_at: v.created_at,
            additional_contacts: v.additional_contacts,
            default_shipping_index: v.default_shipping_index,
            audit_log: v.audit_log,
        }
    }
}
