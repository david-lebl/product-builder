//! Scala `02-o-memory` (`CustomerMemory`): the in-memory repository and the `CustomerService` over it.

use std::collections::BTreeMap;
use std::sync::{Arc, RwLock};

use async_trait::async_trait;
use mp_shared::{CustomerId, EmailAddress, EventBus, NonEmptyString};

use crate::company_registry::is_java_ws;
use crate::core::{Customer, CustomerRepository, CustomerServiceLive, search};
use crate::model::{CustomerFilter, CustomerService};

/// Customers by id (iterated in id order, so lookups that may match several customers pick the lowest id, like the
/// Postgres adapter's `ORDER BY id LIMIT 1`).
pub(crate) struct InMemoryCustomerRepository {
    customers: RwLock<BTreeMap<CustomerId, Customer>>,
}

fn strip_ws(raw: &str) -> String {
    raw.chars().filter(|c| !is_java_ws(*c)).collect()
}

impl InMemoryCustomerRepository {
    fn find(&self, p: impl Fn(&Customer) -> bool) -> Option<Customer> {
        self.customers
            .read()
            .expect("customers lock")
            .values()
            .find(|c| p(c))
            .cloned()
    }
}

#[async_trait]
impl CustomerRepository for InMemoryCustomerRepository {
    async fn find_by_id(&self, id: &CustomerId) -> Option<Customer> {
        self.customers
            .read()
            .expect("customers lock")
            .get(id)
            .cloned()
    }

    async fn find_by_email(&self, email: &EmailAddress) -> Option<Customer> {
        self.find(|c| &c.contact.email == email)
    }

    async fn find_by_registration_number(&self, reg_no: &NonEmptyString) -> Option<Customer> {
        let normalized = strip_ws(reg_no.value());
        self.find(|c| {
            c.company
                .as_ref()
                .is_some_and(|co| strip_ws(co.registration_number.value()) == normalized)
        })
    }

    async fn find_by_vat_id(&self, vat_id: &NonEmptyString) -> Option<Customer> {
        let normalized = strip_ws(vat_id.value()).to_uppercase();
        self.find(|c| {
            c.company
                .as_ref()
                .and_then(|co| co.vat_id.as_ref())
                .is_some_and(|v| strip_ws(v.value()).to_uppercase() == normalized)
        })
    }

    async fn search(&self, filter: &CustomerFilter) -> Vec<Customer> {
        search::apply(
            filter,
            self.customers.read().expect("customers lock").values(),
        )
    }

    async fn save(&self, customer: &Customer) {
        self.customers
            .write()
            .expect("customers lock")
            .insert(customer.id.clone(), customer.clone());
    }
}

/// The in-memory repository, starting from `initial` (Scala `CustomerMemory.repository`).
pub(crate) fn repository(initial: Vec<Customer>) -> InMemoryCustomerRepository {
    InMemoryCustomerRepository {
        customers: RwLock::new(initial.into_iter().map(|c| (c.id.clone(), c)).collect()),
    }
}

/// `CustomerService` over an in-memory repository seeded with `initial` (Scala
/// `CustomerMemory.service(eventBus, initial)`; pass `Vec::new()` for the Scala default).
pub fn service(event_bus: EventBus, initial: Vec<Customer>) -> Arc<dyn CustomerService> {
    CustomerServiceLive::make(Arc::new(repository(initial)), event_bus)
}
