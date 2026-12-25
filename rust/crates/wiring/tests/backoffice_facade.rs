//! Port of `BackofficeFacadeSpec`: staff RBAC, order intake lifecycle, catalog / pricing / customer / settings
//! management and staff artwork handling through `BackofficeFacade` (plus the storefront where Scala uses it).

mod common;

use common::*;
use mp_artwork::{ArtworkStatus, ColorSpace, FileUpload, UploadPurpose};
use mp_backoffice::{BackofficeError, MarginSimulationCmd, StaffArtworkUploadPayload};
use mp_catalog::CatalogError;
use mp_customers::{
    ContactPerson, CustomerActor, CustomerError, CustomerFilter, CustomerStatus, PaymentTerms,
    RegisterCustomerCmd, UpdateCustomerProfileCmd,
};
use mp_demo_data::{sample_customers, sample_identity};
use mp_identity::{CreateStaffCmd, EmployeeRole, RoleSet, SessionToken};
use mp_ordering::{
    BankAccountConfig, DeliveryOptionChoice, DeliveryOptionId, EditOrderLineCmd,
    OrderCustomerSnapshot, OrderFilter, OrderPriority, OrderStatus, PaymentInstructions,
    PaymentMethod, PaymentStatus, ShopPickupLocation,
};
use mp_pricing::{PromoBenefit, PromoCode, PromoConstraints, PromoLifecycleStatus};
use mp_shared::{
    Currency, CustomerId, CustomerSegment, CustomerTier, DiscountCodeId, EmployeeId, Language,
    LocalizedString, ManufacturingSpeed, MaterialId, Money, OrderId, Percentage, Price, Quantity,
};
use mp_storefront::{CheckoutSource, OrderAccess, QuickOrderItem, SubmitCheckoutCmd};
use mp_wiring::ShowcaseRuntime;
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;

fn admin_email() -> mp_shared::EmailAddress {
    sample_identity::admin_employee_principal().email
}
fn manager_email() -> mp_shared::EmailAddress {
    sample_identity::manager_employee_principal().email
}
fn prepress_email() -> mp_shared::EmailAddress {
    sample_identity::prepress_employee_principal().email
}
fn staff_pass() -> mp_shared::NonEmptyString {
    sample_identity::demo_employee_password()
}
fn customer_email() -> mp_shared::EmailAddress {
    email("jan@printshoppro.cz")
}
fn customer_pass() -> mp_shared::NonEmptyString {
    sample_identity::demo_customer_password()
}

fn roles(rs: &[EmployeeRole]) -> RoleSet {
    rs.iter().copied().collect()
}

async fn staff_token(rt: &ShowcaseRuntime, email: &mp_shared::EmailAddress) -> SessionToken {
    rt.backoffice
        .login_staff(email, &staff_pass())
        .await
        .unwrap()
        .session
        .token
}

#[tokio::test]
async fn enforces_staff_authentication_and_rbac_across_customer_prepress_manager_and_admin_roles() {
    let rt = runtime(true).await;
    let sf = &rt.storefront;
    let bo = &rt.backoffice;
    // A customer session is rejected by the backoffice
    let guest = sf.start_session().await;
    let cust_auth = sf
        .login_with_password(guest.token(), &customer_email(), &customer_pass())
        .await
        .unwrap()
        .session;
    let cust_dash = bo.get_dashboard_summary(cust_auth.token()).await;
    let cust_login = bo.login_staff(&customer_email(), &customer_pass()).await;

    // An invalid token is rejected
    let bad_tok = bo
        .get_dashboard_summary(&SessionToken::unchecked("non-existent-token"))
        .await;

    // Prepress: can view dashboard/orders and add an internal note; CANNOT accept / mutate catalog / manage staff
    let prep = staff_token(&rt, &prepress_email()).await;
    let prep_dash = bo.get_dashboard_summary(&prep).await.unwrap();
    let orders = bo
        .list_orders(&prep, &OrderFilter::default())
        .await
        .unwrap();
    let first_ord = orders[0].clone();
    let prep_acc = bo.accept_order(&prep, &first_ord.id, None).await;
    let prep_cat = bo
        .delete_material(&prep, &MaterialId::unchecked("non-existent"))
        .await;
    let prep_note = bo
        .add_order_internal_note(&prep, &first_ord.id, nes("Checked fonts"))
        .await
        .unwrap();

    // Manager: CAN list staff and edit catalog/customers, CANNOT create staff (Admin-only)
    let mgr = staff_token(&rt, &manager_email()).await;
    let staff = bo.list_staff_members(&mgr).await.unwrap();
    let mgr_add = bo
        .create_staff_member(
            &mgr,
            CreateStaffCmd {
                employee_id: EmployeeId::unchecked("emp-99"),
                display_name: nes("Unauth New"),
                email: email("unauth@printshop.cz"),
                roles: roles(&[EmployeeRole::Operator]),
                initial_password: nes("pass1234"),
            },
        )
        .await;

    // Admin: CAN create staff, update roles, deactivate
    let adm = staff_token(&rt, &admin_email()).await;
    let created = bo
        .create_staff_member(
            &adm,
            CreateStaffCmd {
                employee_id: EmployeeId::unchecked("emp-10"),
                display_name: nes("Jana Novotná"),
                email: email("jana@printshop.cz"),
                roles: roles(&[EmployeeRole::Operator]),
                initial_password: nes("newpass123"),
            },
        )
        .await
        .unwrap();
    let jana = bo
        .login_staff(&email("jana@printshop.cz"), &nes("newpass123"))
        .await
        .unwrap();
    let promoted = bo
        .update_staff_roles(
            &adm,
            &created.employee_id,
            roles(&[EmployeeRole::Operator, EmployeeRole::Prepress]),
        )
        .await
        .unwrap();
    let disabled = bo
        .set_staff_active(&adm, &created.employee_id, false)
        .await
        .unwrap();
    let blocked = bo
        .login_staff(&email("jana@printshop.cz"), &nes("newpass123"))
        .await;

    assert_eq!(
        cust_dash.err(),
        Some(BackofficeError::NotAnEmployeeSession {})
    );
    assert_eq!(
        cust_login.err(),
        Some(BackofficeError::NotAnEmployeeSession {})
    );
    assert!(bad_tok.is_err());
    assert!(prep_dash.total_orders >= 4);
    assert!(matches!(prep_acc, Err(BackofficeError::Forbidden { .. })));
    assert!(matches!(prep_cat, Err(BackofficeError::Forbidden { .. })));
    assert!(
        prep_note
            .internal_notes
            .iter()
            .any(|n| n.text.value() == "Checked fonts")
    );
    assert_eq!(staff.len(), 3);
    assert!(matches!(mgr_add, Err(BackofficeError::Forbidden { .. })));
    assert_eq!(jana.employee.employee_id, created.employee_id);
    assert_eq!(
        promoted.roles,
        roles(&[EmployeeRole::Operator, EmployeeRole::Prepress])
    );
    assert!(!disabled.is_active);
    assert!(blocked.is_err());
}

#[tokio::test]
async fn storefront_checkout_lands_in_order_intake_and_flows_through_the_full_manual_lifecycle() {
    let rt = runtime(true).await;
    let sf = &rt.storefront;
    let bo = &rt.backoffice;
    let adm = staff_token(&rt, &admin_email()).await;

    // 1. A customer configures the Business Cards preset and checks out through the storefront
    let cat = sf.get_catalog().await;
    let cmd = preset_cmd(
        &cat,
        &mp_seed::ids::business_cards(),
        None,
        "cfg-e2e-intake",
    );
    let _quote = sf
        .configure_and_quote(
            &cmd,
            Currency::CZK,
            ManufacturingSpeed::Standard,
            None,
            None,
            Language::En,
        )
        .await
        .unwrap();
    let item = QuickOrderItem::new(cmd, Currency::CZK);
    let guest = sf.start_session().await;
    let confirm = sf
        .submit_checkout(
            guest.token(),
            SubmitCheckoutCmd {
                source: CheckoutSource::QuickSingleLine { item },
                customer: OrderCustomerSnapshot::new(
                    None,
                    CustomerSegment::Individual,
                    nes("Tereza Horáková"),
                    email("tereza@example.cz"),
                ),
                billing_address: addr("Spálená 12", "Praha", "11000", "CZ"),
                delivery_choice: DeliveryOptionChoice::ShopPickup {
                    location_id: mp_demo_data::sample_delivery_catalog::shop_prague_id(),
                },
                payment_method: PaymentMethod::BankTransferQR,
                promo_code: None,
                customer_note: Some("Call when ready".into()),
            },
        )
        .await
        .unwrap();
    let order_id = confirm.order.id.clone();

    // 2. Staff sees it in the Order Intake queue immediately
    let intake = bo
        .list_orders(
            &adm,
            &OrderFilter {
                query: Some("Tereza".into()),
                ..OrderFilter::default()
            },
        )
        .await
        .unwrap();
    let accepted = bo
        .accept_order(&adm, &order_id, Some(nes("Artwork OK")))
        .await
        .unwrap();
    let paid = bo
        .confirm_order_payment(&adm, &order_id, Some(nes("TX-5501")))
        .await
        .unwrap();
    let held = bo
        .put_order_on_hold(&adm, &order_id, nes("Confirming paper finish"))
        .await
        .unwrap();
    let resumed = bo
        .resume_order_from_hold(&adm, &order_id, Some(nes("Customer confirmed silk")))
        .await
        .unwrap();
    let in_prod = bo
        .advance_order_stage(&adm, &order_id, OrderStatus::InProduction {}, None)
        .await
        .unwrap();
    let ready = bo
        .advance_order_stage(&adm, &order_id, OrderStatus::ReadyForDispatch {}, None)
        .await
        .unwrap();
    let done = bo
        .advance_order_stage(
            &adm,
            &order_id,
            OrderStatus::Completed {},
            Some(nes("Picked up")),
        )
        .await
        .unwrap();

    assert!(intake.iter().any(|o| o.id == order_id));
    assert_eq!(accepted.status, OrderStatus::Accepted {});
    assert_eq!(paid.payment.status, PaymentStatus::Confirmed);
    assert!(matches!(held.status, OrderStatus::OnHold { .. }));
    assert_eq!(resumed.status, OrderStatus::Accepted {});
    assert_eq!(in_prod.status, OrderStatus::InProduction {});
    assert_eq!(ready.status, OrderStatus::ReadyForDispatch {});
    assert_eq!(done.status, OrderStatus::Completed {});
    assert_eq!(done.status_history.len(), 8);
}

#[tokio::test]
async fn catalog_crud_enforces_entity_in_use_protection_and_reflects_live_edits_in_the_storefront()
{
    let rt = runtime(true).await;
    let sf = &rt.storefront;
    let bo = &rt.backoffice;
    let mgr = staff_token(&rt, &manager_email()).await;
    let initial = bo.get_catalog(&mgr).await.unwrap();
    // Deleting an actively used material fails with EntityInUse
    let in_use_id = initial
        .categories
        .values()
        .next()
        .unwrap()
        .components
        .first()
        .allowed_material_ids
        .iter()
        .next()
        .unwrap()
        .clone();
    let blocked = bo.delete_material(&mgr, &in_use_id).await;

    // Upserting a new material bumps the version and is visible in the storefront immediately
    let new_mat_id = MaterialId::unchecked("mat-bamboo-300");
    let mut new_mat = initial.materials.values().next().unwrap().clone();
    new_mat.id = new_mat_id.clone();
    new_mat.name = LocalizedString::new("Bamboo Paper 300g", "Bambusový papír 300g");
    let after_add = bo.upsert_material(&mgr, new_mat).await.unwrap();
    let sf_cat = sf.get_catalog().await;
    let after_del = bo.delete_material(&mgr, &new_mat_id).await.unwrap();

    assert!(matches!(
        blocked,
        Err(BackofficeError::CatalogFailure {
            error: CatalogError::EntityInUse { .. }
        })
    ));
    assert!(after_add.materials.contains_key(&new_mat_id));
    assert!(sf_cat.materials.contains_key(&new_mat_id));
    assert_ne!(after_add.version, initial.version);
    assert!(!after_del.materials.contains_key(&new_mat_id));
}

#[tokio::test]
async fn pricing_crud_promo_codes_live_margin_simulation_customer_approval_and_store_settings() {
    let rt = runtime(true).await;
    let bo = &rt.backoffice;
    let tok = staff_token(&rt, &manager_email()).await;

    // 1. Promo code CRUD
    let promos0 = bo.list_promo_codes(&tok).await.unwrap();
    let new_promo = PromoCode {
        id: DiscountCodeId::unchecked("promo-summer-26"),
        code: nes("SUMMER26"),
        benefit: PromoBenefit::PercentageOff {
            percent: Percentage::unchecked(Decimal::from(15)),
        },
        constraints: PromoConstraints::default(),
        is_active: true,
        created_at: mp_pricing::EPOCH,
    };
    bo.save_promo_code(&tok, new_promo.clone()).await.unwrap();
    let toggled = bo
        .set_promo_code_active(&tok, &new_promo.id, false)
        .await
        .unwrap();
    let promos1 = bo.list_promo_codes(&tok).await.unwrap();
    bo.delete_promo_code(&tok, &new_promo.id).await.unwrap();

    // 2. Margin simulation on the Business Cards preset
    let cat = bo.get_catalog(&tok).await.unwrap();
    let bc = &cat.categories[&mp_seed::ids::business_cards()];
    let sim = bo
        .simulate_margin(
            &tok,
            MarginSimulationCmd::new(
                bc.id.clone(),
                bc.presets[0].id.clone(),
                Quantity::unchecked(500),
                Currency::CZK,
            ),
        )
        .await
        .unwrap();

    // 3. Customer approval + tier + NetInvoice terms + note
    let pending = bo
        .list_customers(
            &tok,
            &CustomerFilter {
                status: Some(CustomerStatus::PendingApproval),
                ..CustomerFilter::default()
            },
        )
        .await
        .unwrap();
    let pend_id = sample_customers::pending_co_id();
    let approved = bo.approve_customer(&tok, &pend_id).await.unwrap();
    let gold = bo
        .change_customer_tier(&tok, &pend_id, CustomerTier::Gold)
        .await
        .unwrap();
    let credited = bo
        .grant_customer_payment_terms(
            &tok,
            &pend_id,
            PaymentTerms::NetInvoice {
                due_days: 14,
                credit_limit: Price::new(Money::lit("50000"), Currency::CZK),
            },
        )
        .await
        .unwrap();
    let noted = bo
        .add_customer_note(&tok, &pend_id, nes("Verified VAT registration"))
        .await
        .unwrap();
    let detail = bo.get_customer_detail(&tok, &pend_id).await.unwrap();

    // 4. Store delivery & bank settings CRUD
    let settings0 = bo.get_store_delivery_settings(&tok).await.unwrap();
    let new_shop = ShopPickupLocation {
        id: DeliveryOptionId::unchecked("shop-plzen"),
        name: LocalizedString::new("Plzeň — Republic Square 2", "Plzeň — náměstí Republiky 2"),
        address: LocalizedString::new(
            "Republic Square 2, 301 00 Plzeň",
            "náměstí Republiky 2, 301 00 Plzeň",
        ),
        opening_hours: None,
        is_active: true,
    };
    let shops1 = bo
        .upsert_pickup_location(&tok, new_shop.clone())
        .await
        .unwrap();
    let shops2 = bo.delete_pickup_location(&tok, &new_shop.id).await.unwrap();
    let banks1 = bo
        .upsert_bank_account(
            &tok,
            Currency::EUR,
            BankAccountConfig {
                iban: nes("DE89370400440532013000"),
                bic: Some(nes("COBADEFFXXX")),
                account_holder: nes("MP PrintShop s.r.o."),
            },
        )
        .await
        .unwrap();

    assert_eq!(promos1.len(), promos0.len() + 1);
    assert!(!toggled.is_active);
    assert!(sim.quote.net_total.value() > Decimal::ZERO);
    assert!(sim.margin.production_cost_net.value() >= Decimal::ZERO);
    assert!(pending.iter().any(|c| c.id == pend_id));
    assert_eq!(approved.status, CustomerStatus::Active);
    assert_eq!(gold.tier, CustomerTier::Gold);
    assert!(matches!(
        credited.payment_terms,
        PaymentTerms::NetInvoice { .. }
    ));
    assert!(
        noted
            .notes
            .iter()
            .any(|n| n.text.value() == "Verified VAT registration")
    );
    assert_eq!(detail.customer.id, pend_id);
    assert_eq!(shops1.len(), settings0.pickup_locations.len() + 1);
    assert_eq!(shops2.len(), settings0.pickup_locations.len());
    assert!(banks1.contains_key(&Currency::EUR));
}

#[tokio::test]
async fn customer_contacts_audit_trail_promo_lifecycle_order_priority_payment_line_edit_and_artwork_review()
 {
    at_time("2026-07-01T12:00:00Z", async {
        let rt = runtime(true).await;
        let bo = &rt.backoffice;
        let tok = staff_token(&rt, &manager_email()).await;

        // 1. A business customer profile edit with several contacts records an employee audit entry
        let psp = bo
            .get_customer_detail(&tok, &sample_customers::print_shop_pro_id())
            .await
            .unwrap()
            .customer;
        let extra = ContactPerson {
            phone: Some(nes("+420 777 111 222")),
            role_title: Some(nes("Billing Lead")),
            ..ContactPerson::new(nes("Eva"), nes("Nováková"), email("eva@printshoppro.cz"))
        };
        let mut contacts = psp.additional_contacts.clone();
        contacts.push(extra.clone());
        let edited = bo
            .update_customer_profile(
                &tok,
                UpdateCustomerProfileCmd {
                    additional_contacts: Some(contacts),
                    ..UpdateCustomerProfileCmd::new(
                        psp.id.clone(),
                        psp.company.clone(),
                        psp.contact.clone(),
                        psp.billing_address.clone(),
                        psp.tags.clone(),
                    )
                },
            )
            .await
            .unwrap();
        // An individual customer refuses additional contacts
        let indiv = bo
            .register_customer(
                &tok,
                RegisterCustomerCmd::new(
                    CustomerId::unchecked("cust-indiv-test"),
                    CustomerSegment::Individual,
                    None,
                    ContactPerson::new(
                        nes("Anna"),
                        nes("Svobodová"),
                        email("anna.indiv@example.cz"),
                    ),
                    psp.billing_address.clone(),
                ),
            )
            .await
            .unwrap();
        let indiv_bad = bo
            .update_customer_profile(
                &tok,
                UpdateCustomerProfileCmd {
                    additional_contacts: Some(vec![extra]),
                    ..UpdateCustomerProfileCmd::new(
                        indiv.id.clone(),
                        indiv.company.clone(),
                        indiv.contact.clone(),
                        indiv.billing_address.clone(),
                        indiv.tags.clone(),
                    )
                },
            )
            .await;

        // 2. Promo codes newest first + lifecycle classification
        let now = mp_shared::time::now();
        let fresh = PromoCode {
            id: DiscountCodeId::unchecked("promo-newest-99"),
            code: nes("NEWEST99"),
            benefit: PromoBenefit::PercentageOff {
                percent: Percentage::unchecked(Decimal::from(10)),
            },
            constraints: PromoConstraints {
                valid_until: Some(now + chrono::Duration::seconds(86400 * 30)),
                ..PromoConstraints::default()
            },
            is_active: true,
            created_at: mp_pricing::EPOCH,
        };
        bo.save_promo_code(&tok, fresh).await.unwrap();
        let promos = bo.list_promo_codes(&tok).await.unwrap();
        let statuses: Vec<PromoLifecycleStatus> =
            promos.iter().map(|p| p.lifecycle_status(now)).collect();

        // 3. Order priority, deadline, decoupled payment toggle, line editing & artwork rejection
        let ord2 = bo
            .get_order(&tok, &OrderId::unchecked("ord-seed-0902"))
            .await
            .unwrap();
        let paid = bo
            .mark_order_payment_status(
                &tok,
                &ord2.id,
                PaymentStatus::Confirmed,
                Some(nes("Manual bank match")),
            )
            .await
            .unwrap();
        let unpaid = bo
            .mark_order_payment_status(
                &tok,
                &ord2.id,
                PaymentStatus::Pending,
                Some(nes("Reverted")),
            )
            .await
            .unwrap();
        let line0 = ord2.lines.first().clone();
        let edited_ord = bo
            .edit_order_line(
                &tok,
                EditOrderLineCmd {
                    order_id: ord2.id.clone(),
                    line_id: line0.line_id.clone(),
                    run_quantity: None,
                    copies: Some(Quantity::unchecked(2)),
                    speed: Some(ManufacturingSpeed::Economy),
                    spec_note: Some(Some("Use Pantone 286C match".into())),
                },
            )
            .await
            .unwrap();
        let arts = bo
            .list_order_artwork(&tok, &OrderId::unchecked("ord-seed-0901"))
            .await
            .unwrap();
        let rejected = bo
            .reject_artwork(&tok, &arts[0].id, nes("Corrupted PDF"))
            .await
            .unwrap();

        assert!(
            edited
                .additional_contacts
                .iter()
                .any(|c| c.email.value() == "eva@printshoppro.cz")
        );
        assert!(
            edited.audit_log.iter().any(|e| e.action == "ProfileUpdated"
                && matches!(e.actor, CustomerActor::Employee { .. }))
        );
        assert!(matches!(
            indiv_bad,
            Err(BackofficeError::CustomerFailure {
                error: CustomerError::MultipleContactsNotAllowed { .. }
            })
        ));
        assert_eq!(promos[0].code.value(), "NEWEST99");
        for s in [
            PromoLifecycleStatus::Active,
            PromoLifecycleStatus::Expired,
            PromoLifecycleStatus::Exhausted,
            PromoLifecycleStatus::Inactive,
        ] {
            assert!(statuses.contains(&s), "{s:?}");
        }
        assert_eq!(ord2.priority(), OrderPriority::Urgent);
        assert_eq!(
            ord2.calculated_deadline(),
            ord2.placed_at + chrono::Duration::hours(24)
        );
        assert_eq!(paid.payment.status, PaymentStatus::Confirmed);
        assert_eq!(paid.status, ord2.status);
        assert_eq!(unpaid.payment.status, PaymentStatus::Pending);
        assert_eq!(edited_ord.priority(), OrderPriority::Economy);
        assert_eq!(edited_ord.lines.first().copies.value(), 2);
        assert_eq!(
            edited_ord.lines.first().spec_note.as_deref(),
            Some("Use Pantone 286C match")
        );
        assert!(edited_ord.totals.lines_net_total.value() > ord2.totals.lines_net_total.value());
        assert_eq!(
            rejected.status,
            ArtworkStatus::Rejected {
                reason: nes("Corrupted PDF")
            }
        );
    })
    .await
}

#[tokio::test]
async fn customer_self_service_address_editing_payment_instructions_and_artwork_reupload() {
    let rt = runtime(true).await;
    let sf = &rt.storefront;
    let guest = sf.start_session().await;
    let auth = sf
        .login_with_password(guest.token(), &customer_email(), &customer_pass())
        .await
        .unwrap()
        .session;
    let tok = auth.token().clone();
    let cust0 = auth.customer.clone().unwrap();

    // 1. Billing + several delivery addresses with a default index
    let mut new_bill = cust0.billing_address.clone();
    new_bill.street = nes("Na Příkopě 22");
    let deliv1 = addr("Křižíkova 10", "Praha", "18600", "CZ");
    let deliv2 = addr("Masarykova 5", "Brno", "60200", "CZ");
    let updated = sf
        .update_my_addresses(&tok, new_bill, vec![deliv1, deliv2.clone()], Some(1))
        .await
        .unwrap();

    // 2. Payment instructions of the unpaid order ord-seed-0902
    let orders = sf.list_my_orders(&tok).await.unwrap();
    let ord2 = orders
        .iter()
        .find(|o| o.id == OrderId::unchecked("ord-seed-0902"))
        .unwrap()
        .clone();
    let instr = sf
        .get_order_payment_instructions(&tok, &OrderAccess::Mine(ord2.id.clone()))
        .await
        .unwrap();
    let instr_ok = match &instr {
        PaymentInstructions::InvoiceScheduled {
            due_days,
            invoice_reference,
        } => *due_days > 0 && !invoice_reference.value().is_empty(),
        PaymentInstructions::BankTransferQR { amount, .. } => {
            *amount == ord2.totals.grand_total_gross
        }
        PaymentInstructions::CardPending { message, .. } => !message.is_empty(),
    };

    // 3. Order artworks; re-upload a corrected revision for the ChangesRequested artwork
    let arts0 = sf
        .list_order_artworks(&tok, &OrderAccess::Mine(ord2.id.clone()))
        .await
        .unwrap();
    let art0 = arts0[0].clone();
    let upload = pdf_payload(&**sf, &tok, "printshoppro-a5-flyers-cmyk-v2.pdf", None)
        .await
        .unwrap();
    let art1 = sf
        .reupload_order_artwork(&tok, &OrderAccess::Mine(ord2.id.clone()), &art0.id, upload)
        .await
        .unwrap();

    assert_eq!(updated.billing_address.street.value(), "Na Příkopě 22");
    assert_eq!(updated.shipping_addresses.len(), 2);
    assert_eq!(updated.default_shipping_index, Some(1));
    assert_eq!(updated.default_shipping_address(), Some(&deliv2));
    assert!(
        updated
            .audit_log
            .iter()
            .any(|e| matches!(e.actor, CustomerActor::CustomerSelf { .. }))
    );
    assert!(instr_ok);
    assert!(matches!(
        art0.status,
        ArtworkStatus::ChangesRequested { .. }
    ));
    assert_eq!(art1.revision_count, art0.revision_count + 1);
    assert_eq!(art1.status, ArtworkStatus::PreflightPassed {});
}

#[tokio::test]
async fn staff_artwork_management_revision_order_line_upload_rerun_preflight_and_customer_artworks()
{
    let rt = runtime(true).await;
    let bo = &rt.backoffice;
    let tok = staff_token(&rt, &admin_email()).await;

    // 1. The seeded customer Print Shop Pro has artworks across their seeded orders
    let cust_det = bo
        .get_customer_detail(&tok, &sample_customers::print_shop_pro_id())
        .await
        .unwrap();
    let ord2_id = OrderId::unchecked("ord-seed-0902");
    let arts0 = bo.list_order_artwork(&tok, &ord2_id).await.unwrap();
    let art0 = arts0[0].clone();

    // 2. Staff uploads a prepress-fixed revision → revision count + 1, preflight passes
    let fixed_pdf = stage_staff(
        &**bo,
        &tok,
        &pdf(),
        UploadPurpose::Original,
        "prepress-fixed-v3.pdf",
    )
    .await
    .unwrap();
    let fixed_svg = stage_staff(
        &**bo,
        &tok,
        &svg_preview(),
        UploadPurpose::Preview,
        "preview.svg",
    )
    .await
    .unwrap();
    let fixed_rev = bo
        .upload_staff_artwork_revision(
            &tok,
            &ord2_id,
            &art0.id,
            StaffArtworkUploadPayload {
                file: FileUpload::with_preview(fixed_pdf, fixed_svg),
                resolution_dpi: 300,
                bleed_mm: 3,
                color_space: ColorSpace::CMYK,
                page_count: Some(art0.latest_revision.extracted_specs.page_count),
                fonts_embedded: true,
            },
        )
        .await
        .unwrap();

    // 3. Re-running preflight re-evaluates cleanly
    let rerun = bo
        .rerun_artwork_preflight(&tok, &ord2_id, &art0.id)
        .await
        .unwrap();

    // 4. Staff uploads a new artwork directly onto an order line component
    let cover_pdf = stage_staff(
        &**bo,
        &tok,
        &pdf(),
        UploadPurpose::Original,
        "cover-spot-uv.pdf",
    )
    .await
    .unwrap();
    let added = bo
        .upload_staff_order_line_artwork(
            &tok,
            &ord2_id,
            0,
            mp_shared::ComponentKey::cover(),
            StaffArtworkUploadPayload {
                page_count: Some(2),
                ..StaffArtworkUploadPayload::new(FileUpload::new(cover_pdf))
            },
        )
        .await
        .unwrap();

    // 5. A staff member's uploads are their own: another staff member cannot claim them
    let other = staff_token(&rt, &prepress_email()).await;
    let foreign = stage_staff(
        &**bo,
        &other,
        &pdf(),
        UploadPurpose::Original,
        "prepress.pdf",
    )
    .await
    .unwrap();
    let stolen = bo
        .upload_staff_artwork_revision(
            &tok,
            &ord2_id,
            &art0.id,
            StaffArtworkUploadPayload::new(FileUpload::new(foreign.clone())),
        )
        .await;

    // 6. The seeded demo files are real bytes in the blob store
    let mut seeded = Vec::new();
    for e in &cust_det.artworks {
        for f in e.artwork.latest_revision.file.stored_files() {
            seeded.push((f.clone(), rt.blobs.stat(&f.key).await.unwrap()));
        }
    }

    // 7. The customer detail's artworks now include the new cover artwork
    let cust_det2 = bo
        .get_customer_detail(&tok, &sample_customers::print_shop_pro_id())
        .await
        .unwrap();

    assert!(!cust_det.artworks.is_empty());
    assert!(
        cust_det
            .artworks
            .iter()
            .all(|e| !e.order_number.value().is_empty())
    );
    assert!(
        !seeded.is_empty()
            && seeded.iter().all(|(f, info)| info
                .as_ref()
                .is_some_and(|i| i.size == f.size && i.content_type == f.format.media_type()))
    );
    assert_eq!(
        fixed_rev.latest_revision.file.file_name.value(),
        "prepress-fixed-v3.pdf"
    );
    assert_eq!(
        stolen.err(),
        Some(BackofficeError::ArtworkFailure {
            error: mp_artwork::ArtworkError::UploadNotFound { id: foreign }
        })
    );
    assert!(
        cust_det
            .artworks
            .iter()
            .all(|e| e.artwork.created_at != mp_pricing::EPOCH)
    );
    assert_eq!(fixed_rev.revision_count, art0.revision_count + 1);
    assert_eq!(
        fixed_rev.all_revisions().len() as i32,
        fixed_rev.revision_count
    );
    assert_eq!(fixed_rev.status, ArtworkStatus::PreflightPassed {});
    assert_eq!(rerun.revision_count, fixed_rev.revision_count);
    assert!(
        rerun
            .latest_revision
            .preflight
            .as_ref()
            .is_some_and(|p| p.is_clean_pass())
    );
    assert_eq!(rerun.status, ArtworkStatus::PreflightPassed {});
    assert_eq!(added.component_key, mp_shared::ComponentKey::cover());
    assert!(cust_det2.artworks.iter().any(|e| e.artwork.id == added.id));
}
