//! Scala `CustomerServiceLive`.

use std::sync::Arc;

use async_trait::async_trait;
use mp_shared::{CustomerId, CustomerTier, EmployeeId, EventBus, NonEmptyString, time};

use crate::core::{Customer, CustomerRepository};
use crate::model::*;

pub(crate) struct CustomerServiceLive {
    repo: Arc<dyn CustomerRepository>,
    event_bus: EventBus,
}

impl CustomerServiceLive {
    pub(crate) fn make(
        repo: Arc<dyn CustomerRepository>,
        event_bus: EventBus,
    ) -> Arc<dyn CustomerService> {
        Arc::new(CustomerServiceLive { repo, event_bus })
    }

    async fn load(&self, id: &CustomerId) -> Result<Customer, CustomerError> {
        self.repo
            .find_by_id(id)
            .await
            .ok_or_else(|| CustomerError::NotFound { id: id.clone() })
    }
}

#[async_trait]
impl CustomerService for CustomerServiceLive {
    async fn register(&self, cmd: RegisterCustomerCmd) -> Result<CustomerView, CustomerError> {
        let now = time::now();
        if self.repo.find_by_id(&cmd.id).await.is_some() {
            return Err(CustomerError::CustomerIdAlreadyExists { id: cmd.id });
        }
        if self.repo.find_by_email(&cmd.contact.email).await.is_some() {
            return Err(CustomerError::EmailAlreadyRegistered {
                email: cmd.contact.email,
            });
        }
        let customer = Customer::register(&cmd, now)?;
        self.repo.save(&customer).await;
        self.event_bus
            .publish(CustomerRegistered {
                customer_id: customer.id.clone(),
                segment: customer.segment,
                tier: customer.tier,
                occurred_at: now,
            })
            .await;
        Ok(customer.to_view())
    }

    async fn get_by_id(&self, id: &CustomerId) -> Result<CustomerView, CustomerError> {
        self.load(id).await.map(|c| c.to_view())
    }

    async fn find_by_identifier(
        &self,
        identifier: &CustomerIdentifier,
    ) -> Result<CustomerView, CustomerError> {
        let found = match identifier {
            CustomerIdentifier::Email { email } => self.repo.find_by_email(email).await,
            CustomerIdentifier::CompanyRegNo {
                registration_number,
            } => {
                self.repo
                    .find_by_registration_number(registration_number)
                    .await
            }
            CustomerIdentifier::VatId { vat_id } => self.repo.find_by_vat_id(vat_id).await,
        };
        found
            .map(|c| c.to_view())
            .ok_or_else(|| CustomerError::NotFoundByIdentifier {
                identifier: identifier.clone(),
            })
    }

    async fn list_customers(&self, filter: &CustomerFilter) -> Vec<CustomerView> {
        self.repo
            .search(filter)
            .await
            .iter()
            .map(Customer::to_view)
            .collect()
    }

    async fn approve(
        &self,
        id: &CustomerId,
        actor: CustomerActor,
    ) -> Result<CustomerView, CustomerError> {
        let now = time::now();
        let updated = self.load(id).await?.approve(actor, now)?;
        self.repo.save(&updated).await;
        self.event_bus
            .publish(CustomerApproved {
                customer_id: updated.id.clone(),
                occurred_at: now,
            })
            .await;
        Ok(updated.to_view())
    }

    async fn suspend(
        &self,
        id: &CustomerId,
        reason: NonEmptyString,
        by: Option<EmployeeId>,
        by_name: Option<NonEmptyString>,
    ) -> Result<CustomerView, CustomerError> {
        let now = time::now();
        let updated = self.load(id).await?.suspend(reason, by, by_name, now)?;
        self.repo.save(&updated).await;
        Ok(updated.to_view())
    }

    async fn deactivate(
        &self,
        id: &CustomerId,
        reason: NonEmptyString,
        by: Option<EmployeeId>,
        by_name: Option<NonEmptyString>,
    ) -> Result<CustomerView, CustomerError> {
        let now = time::now();
        let updated = self.load(id).await?.deactivate(reason, by, by_name, now)?;
        self.repo.save(&updated).await;
        Ok(updated.to_view())
    }

    async fn change_tier(
        &self,
        id: &CustomerId,
        new_tier: CustomerTier,
        actor: CustomerActor,
    ) -> Result<CustomerView, CustomerError> {
        let now = time::now();
        let customer = self.load(id).await?;
        let prev = customer.tier;
        let updated = customer.with_tier(new_tier, actor, now);
        self.repo.save(&updated).await;
        if prev != new_tier {
            self.event_bus
                .publish(CustomerTierChanged {
                    customer_id: updated.id.clone(),
                    previous_tier: prev,
                    new_tier,
                    occurred_at: now,
                })
                .await;
        }
        Ok(updated.to_view())
    }

    async fn grant_payment_terms(
        &self,
        id: &CustomerId,
        terms: PaymentTerms,
        actor: CustomerActor,
    ) -> Result<CustomerView, CustomerError> {
        let now = time::now();
        let updated = self.load(id).await?.with_payment_terms(terms, actor, now)?;
        self.repo.save(&updated).await;
        Ok(updated.to_view())
    }

    async fn update_profile(
        &self,
        cmd: UpdateCustomerProfileCmd,
    ) -> Result<CustomerView, CustomerError> {
        let now = time::now();
        let customer = self.load(&cmd.id).await?;
        if cmd.contact.email != customer.contact.email {
            let existing = self.repo.find_by_email(&cmd.contact.email).await;
            if existing.is_some_and(|e| e.id != cmd.id) {
                return Err(CustomerError::EmailAlreadyRegistered {
                    email: cmd.contact.email,
                });
            }
        }
        let updated = customer.update_profile(&cmd, now)?;
        self.repo.save(&updated).await;
        Ok(updated.to_view())
    }

    async fn update_addresses(
        &self,
        cmd: UpdateCustomerAddressesCmd,
    ) -> Result<CustomerView, CustomerError> {
        let now = time::now();
        let updated = self.load(&cmd.id).await?.update_addresses(&cmd, now);
        self.repo.save(&updated).await;
        Ok(updated.to_view())
    }

    async fn add_note(
        &self,
        id: &CustomerId,
        text: NonEmptyString,
        by: Option<EmployeeId>,
        by_name: Option<NonEmptyString>,
    ) -> Result<CustomerView, CustomerError> {
        let now = time::now();
        let updated = self.load(id).await?.add_note(text, by, by_name, now);
        self.repo.save(&updated).await;
        Ok(updated.to_view())
    }
}
