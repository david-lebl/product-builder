//! Port of `modules/ordering/02-o-db/src/test/scala/mpbuilder/ordering/db/OrderingRepositoryContractSpec.scala`: the
//! same scenarios against the in-memory and the PostgreSQL repositories (Postgres search == `OrderSearch`).

use std::collections::BTreeMap;
use std::path::PathBuf;
use std::sync::Arc;

use pretty_assertions::assert_eq;
use rust_decimal::Decimal;
use serde::de::DeserializeOwned;

use mp_shared::time::Instant;
use mp_shared::*;

use crate::core::cart::Cart;
use crate::core::order::Order;
use crate::core::repos::{CartRepository, DeliveryCatalogRepository, OrderRepository};
use crate::core::search;
use crate::*;
use crate::{db, memory};

struct Repos {
    carts: Arc<dyn CartRepository>,
    orders: Arc<dyn OrderRepository>,
    delivery: Arc<dyn DeliveryCatalogRepository>,
}

fn in_memory() -> Repos {
    Repos {
        carts: Arc::new(memory::cart_repository()),
        orders: Arc::new(memory::order_repository(Vec::new())),
        delivery: Arc::new(memory::delivery_catalog(
            Vec::new(),
            BTreeMap::new(),
            BTreeMap::new(),
        )),
    }
}

async fn postgres() -> Repos {
    let database = mp_platform_db::testing::fresh_database([db::migrations()]).await;
    let r = db::repositories(database);
    Repos {
        carts: Arc::new(r.carts),
        orders: Arc::new(r.orders),
        delivery: Arc::new(r.delivery),
    }
}

fn demo<T: DeserializeOwned>(file: &str) -> T {
    let path = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
        .join("../demo-data/data")
        .join(file);
    let text = std::fs::read_to_string(&path).unwrap_or_else(|e| panic!("{}: {e}", path.display()));
    serde_json::from_str(&text).unwrap_or_else(|e| panic!("{}: {e}", path.display()))
}

/// `SampleSeedOrders.initialOrders`.
fn orders() -> Vec<Order> {
    demo("orders.json")
}

fn pickups() -> Vec<ShopPickupLocation> {
    demo("pickup-locations.json")
}

fn couriers() -> BTreeMap<Currency, Vec<CourierServiceOption>> {
    demo("couriers-by-currency.json")
}

fn bank_accounts() -> BTreeMap<Currency, BankAccountConfig> {
    demo("bank-accounts.json")
}

fn nes(s: &str) -> NonEmptyString {
    NonEmptyString::unchecked(s)
}

/// A cart line built from a seeded order line, priced in `currency`.
fn cart_line(id: &str, currency: Currency) -> CartLine {
    let l = orders()[0].lines.first().clone();
    CartLine::new(
        OrderLineId::unchecked(id),
        l.product,
        l.run_quantity,
        l.version_count,
        l.speed,
        LinePriceSnapshot {
            currency,
            ..l.price
        },
    )
}

fn staff() -> OrderActor {
    OrderActor::employee(EmployeeId::unchecked("emp-1"), Some(nes("Admin")))
}

fn at(s: &str) -> Instant {
    s.parse().unwrap()
}

macro_rules! contract {
    ($name:ident) => {
        mod $name {
            #[tokio::test]
            async fn in_memory() {
                super::$name(super::in_memory()).await
            }

            #[tokio::test]
            async fn postgres() {
                super::$name(super::postgres().await).await
            }
        }
    };
}

contract!(carts_one_per_shopper_save_find_overwrite_delete);
async fn carts_one_per_shopper_save_find_overwrite_delete(r: Repos) {
    let customer = Shopper::customer(CustomerId::unchecked("same-ref"));
    let guest = Shopper::guest(GuestId::unchecked("same-ref"));
    let cart = Cart::start(customer.clone(), cart_line("c1", Currency::CZK));
    let repo = &r.carts;
    repo.save(&cart).await;
    repo.save(&Cart::start(guest.clone(), cart_line("g1", Currency::EUR)))
        .await;
    let back = repo.find(&customer).await;
    let other = repo.find(&guest).await;
    let more = cart.add_line(cart_line("c2", Currency::CZK)).unwrap();
    repo.save(&more).await;
    let updated = repo.find(&customer).await;
    repo.delete(&customer).await;
    let gone = repo.find(&customer).await;

    assert_eq!(back, Some(cart));
    assert_eq!(other.map(|c| c.currency()), Some(Currency::EUR));
    assert_eq!(updated, Some(more));
    assert!(gone.is_none());
}

contract!(carts_lines_with_artworks_promo_edits_and_removals_round_trip);
async fn carts_lines_with_artworks_promo_edits_and_removals_round_trip(r: Repos) {
    let src = orders()[0].lines.first().clone();
    let promo = AppliedPromoSnapshot {
        code_id: DiscountCodeId::unchecked("promo-1"),
        code: nes("SPRING10"),
        discount_net: Money::lit("125.50"),
        free_delivery: true,
    };
    let line1 = CartLine {
        artwork_ids: BTreeMap::from([(ComponentKey::main(), ArtworkId::unchecked("art-1"))]),
        copies: Quantity::unchecked(3),
        weight_grams: Some("12.5".parse::<Decimal>().unwrap()),
        production_note: Some("Logo side first".into()),
        ..CartLine::new(
            OrderLineId::unchecked("cl-1"),
            src.product,
            src.run_quantity,
            src.version_count,
            src.speed,
            src.price,
        )
    };
    let line2 = CartLine {
        line_id: OrderLineId::unchecked("cl-2"),
        artwork_ids: BTreeMap::new(),
        weight_grams: None,
        production_note: None,
        ..line1.clone()
    };
    let owner = Shopper::guest(GuestId::unchecked("guest-2"));
    let cart = Cart {
        owner: owner.clone(),
        lines: NonEmptyVec::with_tail(line1.clone(), [line2]),
        applied_promo: Some(promo),
    };
    r.carts.save(&cart).await;
    let back = r.carts.find(&owner).await;
    let edited = cart
        .remove_line(&line1.line_id)
        .unwrap()
        .unwrap()
        .without_promo();
    r.carts.save(&edited).await;
    let back2 = r.carts.find(&owner).await;

    assert_eq!(back, Some(cart));
    assert_eq!(back2, Some(edited));
}

contract!(zero_amounts_keep_their_scale);
/// Not in the Scala spec: `NUMERIC` round trips keep the scale of zero (`mp_platform_db::Numeric`), so carts, orders
/// and courier options read back from PostgreSQL serialize exactly like the in-memory adapter's (`"0.00"`, not `"0"`).
async fn zero_amounts_keep_their_scale(r: Repos) {
    let zero = || Money::lit("0.00");
    let promo = AppliedPromoSnapshot {
        code_id: DiscountCodeId::unchecked("promo-zero"),
        code: nes("FREESHIP"),
        discount_net: zero(),
        free_delivery: true,
    };
    let zero_tax = |p: LinePriceSnapshot| LinePriceSnapshot {
        tax_rate: TaxRate::new("0.00".parse().unwrap()).unwrap(),
        tax_amount: Money::lit("0.000"),
        ..p
    };
    let base = orders().remove(0);
    let order = Order {
        applied_promo: Some(promo.clone()),
        lines: base.lines.clone().map(|l| OrderLine {
            weight_grams: Some("0.0".parse().unwrap()),
            price: zero_tax(l.price.clone()),
            ..l
        }),
        totals: OrderTotals {
            shipping_net: zero(),
            promo_discount_net: zero(),
            ..base.totals.clone()
        },
        ..base
    };
    let line = cart_line("z1", Currency::CZK);
    let owner = Shopper::guest(GuestId::unchecked("guest-zero"));
    let cart = Cart {
        owner: owner.clone(),
        lines: NonEmptyVec::of(CartLine {
            weight_grams: Some("0.00".parse().unwrap()),
            price: zero_tax(line.price.clone()),
            ..line
        }),
        applied_promo: Some(promo),
    };
    let courier = CourierServiceOption {
        fee_net: zero(),
        tax_rate: TaxRate::new("0.0".parse().unwrap()).unwrap(),
        free_shipping_threshold_net: Some(zero()),
        max_weight_grams: Some("0.000".parse().unwrap()),
        ..couriers()[&Currency::CZK][0].clone()
    };
    r.orders.save(&order).await;
    r.carts.save(&cart).await;
    r.delivery.save_courier_option(&courier).await;
    let back_order = r.orders.find_by_id(&order.id).await.expect("saved order");
    let back_cart = r.carts.find(&owner).await.expect("saved cart");
    let back_courier = r
        .delivery
        .courier_options(Currency::CZK)
        .await
        .into_iter()
        .find(|c| c.id == courier.id)
        .expect("saved courier option");

    assert_eq!(json(&back_order), json(&order));
    assert_eq!(
        json(&(&back_cart.lines, &back_cart.applied_promo)),
        json(&(&cart.lines, &cart.applied_promo))
    );
    assert_eq!(json(&back_courier), json(&courier));
    assert!(json(&back_order).contains(r#""discountNet":"0.00""#));
}

/// The wire JSON of a test value (decimal scales included).
fn json<T: serde::Serialize>(value: &T) -> String {
    serde_json::to_string(value).unwrap()
}

contract!(orders_promo_staff_notes_line_edits_and_cancellation_round_trip);
async fn orders_promo_staff_notes_line_edits_and_cancellation_round_trip(r: Repos) {
    let base = orders()
        .into_iter()
        .find(|o| !o.status.is_terminal() && !o.status.is_on_hold())
        .unwrap();
    let promo = AppliedPromoSnapshot {
        code_id: DiscountCodeId::unchecked("promo-2"),
        code: nes("VIP"),
        discount_net: Money::lit("10"),
        free_delivery: false,
    };
    let t0 = at("2026-03-02T10:00:00Z");
    let order = Order {
        applied_promo: Some(promo),
        lines: base.lines.clone().map(|l| OrderLine {
            spec_note: Some("Use matte stock".into()),
            ..l
        }),
        ..base
    }
    .add_note(
        EmployeeId::unchecked("emp-2"),
        None,
        nes("Customer called"),
        t0,
    )
    .add_note(
        EmployeeId::unchecked("emp-1"),
        Some(nes("Admin")),
        nes("Rush it"),
        t0 + chrono::Duration::seconds(60),
    );
    r.orders.save(&order).await;
    let back = r.orders.find_by_id(&order.id).await;
    let cancelled = order
        .put_on_hold(
            nes("Check stock"),
            staff(),
            t0 + chrono::Duration::seconds(90),
        )
        .and_then(|o| {
            o.transition_to(
                OrderStatus::cancelled(nes("Duplicate")),
                staff(),
                None,
                t0 + chrono::Duration::seconds(120),
            )
        })
        .unwrap_or_else(|e| panic!("{}", e.message()));
    r.orders.save(&cancelled).await;
    let back2 = r.orders.find_by_id(&order.id).await;

    assert_eq!(back, Some(order));
    assert_eq!(back2, Some(cancelled));
}

contract!(sample_orders_round_trip_with_full_status_history_newest_first);
async fn sample_orders_round_trip_with_full_status_history_newest_first(r: Repos) {
    let orders = orders();
    for o in &orders {
        r.orders.save(o).await;
    }
    let all = r.orders.search(&OrderFilter::default()).await;
    let one = r.orders.find_by_id(&orders.last().unwrap().id).await;
    let mut expected = orders.clone();
    expected.sort_by_key(|o| o.placed_at);
    expected.reverse();
    assert_eq!(all, expected);
    assert_eq!(one.as_ref(), orders.last());
}

contract!(search_agrees_with_the_reference_order_filter_semantics);
async fn search_agrees_with_the_reference_order_filter_semantics(r: Repos) {
    let orders = orders();
    let o = orders
        .iter()
        .find(|o| o.customer.company_name.is_some())
        .unwrap_or(&orders[0])
        .clone();
    let c = &o.customer;
    let f = OrderFilter::default;
    let q = |s: Option<String>| OrderFilter { query: s, ..f() };
    let number = o.order_number.value();
    let filters = vec![
        f(),
        OrderFilter {
            statuses: [o.status.kind()].into(),
            ..f()
        },
        OrderFilter {
            statuses: [
                OrderStatusKind::Completed,
                OrderStatusKind::Cancelled,
                OrderStatusKind::Placed,
            ]
            .into(),
            ..f()
        },
        OrderFilter {
            payment_status: Some(o.payment.status),
            ..f()
        },
        OrderFilter {
            customer_id: orders.iter().find_map(|o| o.customer.customer_id.clone()),
            ..f()
        },
        OrderFilter {
            customer_id: Some(CustomerId::unchecked("nobody")),
            ..f()
        },
        q(Some(number[number.len() - 3..].to_string())),
        q(Some(format!("  {}  ", c.full_name.value().to_uppercase()))),
        q(Some(
            c.email.value().split('@').next_back().unwrap().to_string(),
        )),
        q(c.company_name
            .as_ref()
            .map(|n| n.value().chars().skip(2).collect::<String>().to_uppercase())),
        q(c.company_reg_no.as_ref().map(|n| n.value().to_string())),
        q(Some("%".into())),
        q(Some("   ".into())),
        OrderFilter {
            statuses: [o.status.kind()].into(),
            payment_status: Some(o.payment.status),
            query: Some(c.full_name.value().chars().take(4).collect()),
            ..f()
        },
    ];
    for order in &orders {
        r.orders.save(order).await;
    }
    let mut results = Vec::new();
    for filter in &filters {
        results.push(r.orders.search(filter).await);
    }
    let ids = |v: &[Order]| v.iter().map(|o| o.id.clone()).collect::<Vec<_>>();
    let got: Vec<_> = results.iter().map(|r| ids(r)).collect();
    let expected: Vec<_> = filters
        .iter()
        .map(|f| ids(&search::search(f, &orders)))
        .collect();
    assert_eq!(got, expected);
    assert!(results[7].iter().any(|x| x.id == o.id));
    assert!(results[13].iter().any(|x| x.id == o.id));
    assert!(results[5].is_empty() && results[11].is_empty());
}

contract!(status_transitions_append_to_the_immutable_audit_trail);
async fn status_transitions_append_to_the_immutable_audit_trail(r: Repos) {
    let orders = orders();
    let placed = orders
        .iter()
        .find(|o| {
            matches!(
                o.status,
                OrderStatus::Placed {}
                    | OrderStatus::AwaitingPayment {}
                    | OrderStatus::Confirmed {}
            )
        })
        .unwrap_or(&orders[0])
        .clone();
    let t0 = at("2026-03-01T09:00:00Z");
    r.orders.save(&placed).await;
    let held = placed
        .put_on_hold(nes("Waiting for customer"), staff(), t0)
        .unwrap_or_else(|e| panic!("{}", e.message()));
    r.orders.save(&held).await;
    let back = r.orders.find_by_id(&placed.id).await.unwrap();
    assert_eq!(back, held);
    assert_eq!(back.status_history.len(), placed.status_history.len() + 1);
    assert_eq!(back.status_history.last().unwrap().occurred_at, t0);
}

contract!(orders_by_customer);
async fn orders_by_customer(r: Repos) {
    let orders = orders();
    let cid = orders
        .iter()
        .find_map(|o| o.customer.customer_id.clone())
        .unwrap();
    for o in &orders {
        r.orders.save(o).await;
    }
    let mine = r
        .orders
        .search(&OrderFilter {
            customer_id: Some(cid.clone()),
            ..OrderFilter::default()
        })
        .await;
    let mut got: Vec<_> = mine.iter().map(|o| o.id.clone()).collect();
    let mut expected: Vec<_> = orders
        .iter()
        .filter(|o| o.customer.customer_id.as_ref() == Some(&cid))
        .map(|o| o.id.clone())
        .collect();
    got.sort();
    expected.sort();
    assert_eq!(got, expected);
    assert!(!mine.is_empty());
}

contract!(guest_orders_are_found_by_their_link_key_and_only_by_it);
async fn guest_orders_are_found_by_their_link_key_and_only_by_it(r: Repos) {
    let orders = orders();
    let guest = orders.iter().find(|o| o.access_key.is_some()).unwrap();
    for o in &orders {
        r.orders.save(o).await;
    }
    let found = r
        .orders
        .find_by_access_key(guest.access_key.as_ref().unwrap())
        .await;
    let unknown = r
        .orders
        .find_by_access_key(&OrderAccessKey::unchecked("no-such-order-link-key"))
        .await;
    assert_eq!(found.as_ref(), Some(guest));
    assert!(unknown.is_none());
    assert!(
        orders
            .iter()
            .filter(|o| o.customer.customer_id.is_some())
            .all(|o| o.access_key.is_none())
    );
}

contract!(delivery_settings_pickup_locations_couriers_per_currency_bank_accounts);
async fn delivery_settings_pickup_locations_couriers_per_currency_bank_accounts(r: Repos) {
    let pickups = pickups();
    let couriers = couriers();
    let banks = bank_accounts();
    let repo = &r.delivery;
    for p in &pickups {
        repo.save_pickup_location(p).await;
    }
    for c in couriers.values().flatten() {
        repo.save_courier_option(c).await;
    }
    for (c, a) in &banks {
        repo.save_bank_account(*c, a).await;
    }
    let locs = repo.pickup_locations().await;
    let czk = repo.courier_options(Currency::CZK).await;
    let all_banks = repo.all_bank_accounts().await;
    repo.delete_pickup_location(&pickups[0].id).await;
    repo.delete_courier_option(&czk[0].id, Currency::CZK).await;
    let locs2 = repo.pickup_locations().await;
    let czk2 = repo.courier_options(Currency::CZK).await;
    let usd = repo.courier_options(Currency::USD).await;

    assert_eq!(locs, pickups);
    assert_eq!(&czk, &couriers[&Currency::CZK]);
    assert_eq!(all_banks, banks);
    assert_eq!(locs2.len(), locs.len() - 1);
    assert_eq!(czk2.len(), czk.len() - 1);
    assert_eq!(usd.len(), couriers.get(&Currency::USD).map_or(0, Vec::len));
}

/// Not in the Scala spec: the full Postgres service graph (`db::services`) places and advances an order, and
/// `seed_if_empty` seeds once.
#[tokio::test]
async fn postgres_services_and_seeding() {
    let database = mp_platform_db::testing::fresh_database([db::migrations()]).await;
    let orders = orders();
    let couriers: Vec<CourierServiceOption> = couriers().into_values().flatten().collect();
    assert!(db::seed_if_empty(&database, &pickups(), &couriers, &bank_accounts(), &orders).await);
    assert!(!db::seed_if_empty(&database, &pickups(), &couriers, &bank_accounts(), &orders).await);
    let s = db::services(database, EventBus::new());
    let from_db = s.orders.list_orders(&OrderFilter::default()).await;
    assert_eq!(from_db.len(), 4);
    // Byte-level wire equality (decimal scales, instants) after a PostgreSQL round trip.
    let mem = memory::services(
        EventBus::new(),
        orders.clone(),
        Vec::new(),
        BTreeMap::new(),
        BTreeMap::new(),
    );
    let from_mem = mem.orders.list_orders(&OrderFilter::default()).await;
    assert_eq!(
        serde_json::to_string(&from_db).unwrap(),
        serde_json::to_string(&from_mem).unwrap()
    );
    let id = orders[0].id.clone();
    let accepted = s
        .orders
        .accept_order(&id, &EmployeeId::unchecked("emp-1"), None, None)
        .await
        .unwrap();
    assert_eq!(s.orders.get_order(&id).await.unwrap(), accepted);
    assert_eq!(
        s.checkout_options.list_all_courier_options().await.len(),
        couriers.len()
    );
}
