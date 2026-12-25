//! Port of `CustomerDomainSpec` (+ service-level checks of the remaining `CustomerService` operations).

use std::sync::Arc;

use chrono::{DateTime, Utc};
use indexmap::IndexSet;
use mp_customers::*;
use mp_shared::time::Instant;
use mp_shared::{
    Address, Currency, CustomerId, CustomerSegment, CustomerTier, EmailAddress, EmployeeId,
    EventBus, ManualClock, Money, NonEmptyString, Price,
};
use pretty_assertions::assert_eq;

fn now() -> Instant {
    "2026-03-10T10:00:00Z".parse::<DateTime<Utc>>().unwrap()
}

fn nes(s: &str) -> NonEmptyString {
    NonEmptyString::unchecked(s)
}

fn sample_address() -> Address {
    Address {
        street: nes("Václavské náměstí 1"),
        city: nes("Praha"),
        postal_code: nes("11000"),
        country_code: nes("CZ"),
    }
}

fn sample_company() -> CompanyProfile {
    CompanyProfile {
        legal_name: nes("PrintStudio s.r.o."),
        registration_number: nes("12345601"),
        vat_id: Some(nes("CZ12345601")),
        contact_person: nes("Jan Novák"),
    }
}

fn contact(email: &str) -> ContactPerson {
    ContactPerson::new(nes("Jan"), nes("Novák"), EmailAddress::unchecked(email))
}

fn services() -> (Arc<dyn CustomerService>, EventBus) {
    let bus = EventBus::new();
    (memory::service(bus.clone(), Vec::new()), bus)
}

#[test]
fn b2b_registration_requires_company_profile_and_starts_pending_individual_starts_active() {
    let b2b_no_company = RegisterCustomerCmd::new(
        CustomerId::unchecked("c-bad-b2b"),
        CustomerSegment::Business,
        None,
        contact("b2b@example.com"),
        sample_address(),
    );
    let b2b_ok = RegisterCustomerCmd {
        id: CustomerId::unchecked("c-b2b"),
        company: Some(sample_company()),
        ..b2b_no_company.clone()
    };
    let indiv = RegisterCustomerCmd::new(
        CustomerId::unchecked("c-ind"),
        CustomerSegment::Individual,
        None,
        contact("ind@example.com"),
        sample_address(),
    );
    assert_eq!(
        Customer::register(&b2b_no_company, now()),
        Err(CustomerError::CompanyProfileRequired {
            segment: CustomerSegment::Business
        })
    );
    assert_eq!(
        Customer::register(&b2b_ok, now()).map(|c| c.status),
        Ok(CustomerStatus::PendingApproval)
    );
    assert_eq!(
        Customer::register(&indiv, now()).map(|c| c.status),
        Ok(CustomerStatus::Active)
    );
}

#[test]
fn czech_company_identifiers_are_normalised_and_validated_foreign_ones_kept() {
    let reg = |reg_no: &str, vat: Option<&str>, country: &str| {
        Customer::register(
            &RegisterCustomerCmd::new(
                CustomerId::unchecked("c-ids"),
                CustomerSegment::Business,
                Some(CompanyProfile {
                    registration_number: nes(reg_no),
                    vat_id: vat.map(nes),
                    ..sample_company()
                }),
                contact("ids@co.cz"),
                Address {
                    country_code: nes(country),
                    ..sample_address()
                },
            ),
            now(),
        )
    };
    let ok = reg(" 270 74 358 ", Some("cz 27074358"), "CZ");
    assert_eq!(
        ok.as_ref().map(|c| c.company.as_ref().map(|co| (
            co.registration_number.value().to_string(),
            co.vat_id.as_ref().map(|v| v.value().to_string())
        ))),
        Ok(Some((
            "27074358".to_string(),
            Some("CZ27074358".to_string())
        )))
    );
    assert!(matches!(
        reg("27074359", None, "CZ"),
        Err(CustomerError::InvalidCompanyIdentifier { .. })
    ));
    assert!(matches!(
        reg("27074358", Some("DE123"), "CZ"),
        Err(CustomerError::InvalidCompanyIdentifier { .. })
    ));
    assert_eq!(
        reg("HRB 1234", Some("de 123456789"), "DE").map(|c| c
            .company
            .map(|co| co.registration_number.value().to_string())),
        Ok(Some("HRB1234".to_string()))
    );

    let bad_edit = ok.unwrap().update_profile(
        &UpdateCustomerProfileCmd::new(
            CustomerId::unchecked("c-ids"),
            Some(CompanyProfile {
                registration_number: nes("1234"),
                ..sample_company()
            }),
            contact("ids@co.cz"),
            sample_address(),
            IndexSet::new(),
        ),
        now(),
    );
    assert!(matches!(
        bad_edit,
        Err(CustomerError::InvalidCompanyIdentifier { .. })
    ));
}

#[test]
fn net_invoice_blocked_for_individual_or_pending_granted_to_active_business_revoked_on_suspend() {
    let net30 = PaymentTerms::NetInvoice {
        due_days: 30,
        credit_limit: Price::new(Money::from(50000), Currency::CZK),
    };
    let b2b = Customer::register(
        &RegisterCustomerCmd::new(
            CustomerId::unchecked("c-b2b"),
            CustomerSegment::Business,
            Some(sample_company()),
            contact("b2b@co.cz"),
            sample_address(),
        ),
        now(),
    )
    .unwrap();
    let indiv = Customer::register(
        &RegisterCustomerCmd::new(
            CustomerId::unchecked("c-ind"),
            CustomerSegment::Individual,
            None,
            contact("ind@co.cz"),
            sample_address(),
        ),
        now(),
    )
    .unwrap();

    let pending_fail = b2b.with_payment_terms(net30.clone(), CustomerActor::System {}, now());
    let indiv_fail = indiv.with_payment_terms(net30.clone(), CustomerActor::System {}, now());
    let active_b2b = b2b.approve(CustomerActor::System {}, now()).unwrap();
    let granted = active_b2b.with_payment_terms(net30.clone(), CustomerActor::System {}, now());
    let suspended = granted
        .as_ref()
        .unwrap()
        .suspend(nes("Overdue invoice"), None, None, now());

    assert!(pending_fail.is_err());
    assert!(indiv_fail.is_err());
    assert_eq!(granted.map(|c| c.payment_terms), Ok(net30));
    assert_eq!(
        suspended.as_ref().map(|c| c.status),
        Ok(CustomerStatus::Suspended)
    );
    assert_eq!(
        suspended.map(|c| c.payment_terms),
        Ok(PaymentTerms::PrepaidOnly {})
    );
}

#[tokio::test]
async fn service_enforces_duplicate_email_supports_email_ico_dic_lookup_and_emits_events() {
    let (svc, bus) = services();
    let events = bus.subscribe();
    let cmd = RegisterCustomerCmd::new(
        CustomerId::unchecked("c-1"),
        CustomerSegment::Agency,
        Some(sample_company()),
        contact("agency@studio.cz"),
        sample_address(),
    );
    let v1 = svc.register(cmd.clone()).await.unwrap();
    let dup = svc
        .register(RegisterCustomerCmd {
            id: CustomerId::unchecked("c-2"),
            ..cmd.clone()
        })
        .await;
    let dup_id = svc
        .register(RegisterCustomerCmd {
            contact: contact("other@studio.cz"),
            ..cmd.clone()
        })
        .await;
    let company = sample_company();
    let by_email = svc
        .find_by_identifier(&CustomerIdentifier::Email {
            email: cmd.contact.email.clone(),
        })
        .await
        .unwrap();
    let by_ico = svc
        .find_by_identifier(&CustomerIdentifier::CompanyRegNo {
            registration_number: company.registration_number.clone(),
        })
        .await
        .unwrap();
    let by_dic = svc
        .find_by_identifier(&CustomerIdentifier::VatId {
            vat_id: company.vat_id.clone().unwrap(),
        })
        .await
        .unwrap();
    let missing = svc
        .find_by_identifier(&CustomerIdentifier::CompanyRegNo {
            registration_number: nes("99999999"),
        })
        .await;
    let v2 = svc.approve(&v1.id, CustomerActor::System {}).await.unwrap();
    let drained = events.drain();

    assert_eq!(v1.status, CustomerStatus::PendingApproval);
    assert_eq!(
        dup,
        Err(CustomerError::EmailAlreadyRegistered {
            email: cmd.contact.email.clone()
        })
    );
    assert_eq!(
        dup_id,
        Err(CustomerError::CustomerIdAlreadyExists { id: cmd.id.clone() })
    );
    assert_eq!(by_email.id, v1.id);
    assert_eq!(by_ico.id, v1.id);
    assert_eq!(by_dic.id, v1.id);
    assert!(missing.is_err());
    assert_eq!(v2.status, CustomerStatus::Active);
    assert!(drained[0].is::<CustomerRegistered>());
    assert!(drained[1].is::<CustomerApproved>());
}

#[tokio::test]
async fn service_lifecycle_tier_terms_profile_addresses_and_notes() {
    ManualClock::run(now(), |clock| async move {
        let (svc, bus) = services();
        let events = bus.subscribe();
        let id = CustomerId::unchecked("c-9");
        let mut cmd = RegisterCustomerCmd::new(
            id.clone(),
            CustomerSegment::Business,
            Some(sample_company()),
            contact("b@co.cz"),
            sample_address(),
        );
        cmd.shipping_addresses = vec![sample_address()];
        cmd.default_shipping_index = Some(5);
        let v = svc.register(cmd).await.unwrap();
        assert_eq!(v.default_shipping_index, Some(0));
        assert_eq!(
            v.audit_log[0].summary,
            "Account registered (Business, initial status PendingApproval)"
        );
        assert_eq!(v.created_at, now());

        // Not found / invalid transitions
        assert_eq!(
            svc.get_by_id(&CustomerId::unchecked("nope")).await,
            Err(CustomerError::NotFound {
                id: CustomerId::unchecked("nope")
            })
        );
        assert_eq!(
            svc.suspend(&id, nes("x"), None, None).await,
            Err(CustomerError::InvalidStatusTransition {
                id: id.clone(),
                from: CustomerStatus::PendingApproval,
                to: CustomerStatus::Suspended
            })
        );

        clock.advance(chrono::Duration::minutes(1));
        let approved = svc
            .approve(
                &id,
                CustomerActor::Employee {
                    employee_id: EmployeeId::unchecked("emp-1"),
                    name: Some(nes("Boss")),
                },
            )
            .await
            .unwrap();
        assert_eq!(approved.status, CustomerStatus::Active);
        assert_eq!(
            approved.audit_log.last().unwrap().summary,
            "Status changed from PendingApproval to Active"
        );
        assert_eq!(
            approved.audit_log.last().unwrap().occurred_at,
            now() + chrono::Duration::minutes(1)
        );

        // Tier: unchanged tier → no event, no audit entry
        let same = svc
            .change_tier(&id, CustomerTier::Standard, CustomerActor::System {})
            .await
            .unwrap();
        assert_eq!(same.audit_log.len(), approved.audit_log.len());
        let gold = svc
            .change_tier(&id, CustomerTier::Gold, CustomerActor::System {})
            .await
            .unwrap();
        assert_eq!(gold.tier, CustomerTier::Gold);
        assert_eq!(
            gold.audit_log.last().unwrap().summary,
            "Tier changed from Standard to Gold"
        );
        let tier_events = events.drain_of::<CustomerTierChanged>();
        assert_eq!(tier_events.len(), 1);
        assert_eq!(tier_events[0].previous_tier, CustomerTier::Standard);
        assert_eq!(tier_events[0].new_tier, CustomerTier::Gold);

        // Payment terms
        let bad_days = svc
            .grant_payment_terms(
                &id,
                PaymentTerms::NetInvoice {
                    due_days: 91,
                    credit_limit: Price::new(Money::from(1), Currency::CZK),
                },
                CustomerActor::System {},
            )
            .await;
        assert_eq!(
            bad_days.unwrap_err().message(),
            "Invalid credit terms: dueDays must be between 1 and 90, got 91"
        );
        let bad_limit = svc
            .grant_payment_terms(
                &id,
                PaymentTerms::NetInvoice {
                    due_days: 30,
                    credit_limit: Price::new(Money::lit("0.00"), Currency::CZK),
                },
                CustomerActor::System {},
            )
            .await;
        assert_eq!(
            bad_limit.unwrap_err().message(),
            "Invalid credit terms: creditLimit must be positive, got 0.00"
        );
        let granted = svc
            .grant_payment_terms(
                &id,
                PaymentTerms::NetInvoice {
                    due_days: 14,
                    credit_limit: Price::new(Money::lit("100000"), Currency::CZK),
                },
                CustomerActor::System {},
            )
            .await
            .unwrap();
        assert_eq!(
            granted.audit_log.last().unwrap().summary,
            "Granted Net-14 invoice terms (limit 100000 CZK)"
        );

        // Profile: email collision, then a real edit
        let other = svc
            .register(RegisterCustomerCmd::new(
                CustomerId::unchecked("c-10"),
                CustomerSegment::Individual,
                None,
                contact("taken@co.cz"),
                sample_address(),
            ))
            .await
            .unwrap();
        assert_eq!(other.status, CustomerStatus::Active);
        let mut edit = UpdateCustomerProfileCmd::new(
            id.clone(),
            Some(sample_company()),
            contact("taken@co.cz"),
            sample_address(),
            IndexSet::from(["vip".to_string()]),
        );
        assert_eq!(
            svc.update_profile(edit.clone()).await,
            Err(CustomerError::EmailAlreadyRegistered {
                email: EmailAddress::unchecked("taken@co.cz")
            })
        );
        edit.contact = contact("new@co.cz");
        edit.additional_contacts = Some(vec![contact("extra@co.cz")]);
        let edited = svc.update_profile(edit.clone()).await.unwrap();
        assert_eq!(
            edited.audit_log.last().unwrap().summary,
            "Updated primary contact, additional contacts (1), tags"
        );
        let again = svc.update_profile(edit).await.unwrap();
        assert_eq!(
            again.audit_log.last().unwrap().summary,
            "Profile saved (no field changes)"
        );
        let indiv_contacts = svc
            .update_profile(UpdateCustomerProfileCmd {
                additional_contacts: Some(vec![contact("x@co.cz")]),
                ..UpdateCustomerProfileCmd::new(
                    other.id.clone(),
                    None,
                    contact("taken@co.cz"),
                    sample_address(),
                    IndexSet::new(),
                )
            })
            .await;
        assert_eq!(
            indiv_contacts,
            Err(CustomerError::MultipleContactsNotAllowed {
                segment: CustomerSegment::Individual
            })
        );

        // Addresses
        let addr = svc
            .update_addresses(UpdateCustomerAddressesCmd {
                id: id.clone(),
                billing_address: sample_address(),
                shipping_addresses: vec![sample_address(), sample_address()],
                default_shipping_index: Some(1),
                actor: CustomerActor::System {},
            })
            .await
            .unwrap();
        assert_eq!(addr.default_shipping_index, Some(1));
        assert_eq!(
            addr.audit_log.last().unwrap().summary,
            "Billing: Václavské náměstí 1, Praha; 2 delivery address(es)"
        );

        // Notes, suspend (revokes terms), deactivate twice
        let noted = svc
            .add_note(
                &id,
                nes("Hello"),
                Some(EmployeeId::unchecked("emp-2")),
                None,
            )
            .await
            .unwrap();
        assert_eq!(noted.notes.last().unwrap().text, nes("Hello"));
        assert_eq!(
            noted.audit_log.last().unwrap().actor,
            CustomerActor::Employee {
                employee_id: EmployeeId::unchecked("emp-2"),
                name: None
            }
        );
        let suspended = svc.suspend(&id, nes("Overdue"), None, None).await.unwrap();
        assert_eq!(suspended.payment_terms, PaymentTerms::PrepaidOnly {});
        assert_eq!(
            suspended.audit_log.last().unwrap().summary,
            "Account suspended: Overdue"
        );
        let deactivated = svc.deactivate(&id, nes("Gone"), None, None).await.unwrap();
        assert_eq!(deactivated.status, CustomerStatus::Deactivated);
        assert_eq!(
            svc.deactivate(&id, nes("Gone"), None, None).await,
            Err(CustomerError::InvalidStatusTransition {
                id: id.clone(),
                from: CustomerStatus::Deactivated,
                to: CustomerStatus::Deactivated
            })
        );

        // Listing: newest first, filtered
        let all = svc.list_customers(&CustomerFilter::default()).await;
        assert_eq!(
            all.iter().map(|c| c.id.value()).collect::<Vec<_>>(),
            vec!["c-10", "c-9"]
        );
        let active = svc
            .list_customers(&CustomerFilter {
                status: Some(CustomerStatus::Active),
                ..CustomerFilter::default()
            })
            .await;
        assert_eq!(active.len(), 1);
        assert_eq!(
            svc.list_customers(&CustomerFilter {
                query: Some("  NEW@co ".to_string()),
                ..CustomerFilter::default()
            })
            .await
            .len(),
            1
        );
    })
    .await
}

#[test]
fn view_helpers() {
    let mut c = Customer::register(
        &RegisterCustomerCmd::new(
            CustomerId::unchecked("c-1"),
            CustomerSegment::Business,
            Some(sample_company()),
            contact("a@b.cz"),
            sample_address(),
        ),
        now(),
    )
    .unwrap();
    assert!(!c.to_view().is_active_b2b());
    assert_eq!(c.to_view().default_shipping_address(), None);
    let mut other = sample_address();
    other.city = nes("Brno");
    c.shipping_addresses = vec![sample_address(), other.clone()];
    c.default_shipping_index = Some(1);
    c.status = CustomerStatus::Active;
    let v = c.to_view();
    assert!(v.is_active_b2b());
    assert_eq!(v.default_shipping_address(), Some(&other));
    assert_eq!(Customer::from(v.clone()), c);
}
