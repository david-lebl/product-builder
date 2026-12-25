//! Port of `SharedPrimitivesSpec.scala` (+ ids, languages, validated strings).

use std::collections::BTreeMap;
use std::sync::{Arc, Mutex};

use mp_shared::*;
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;
use rust_decimal_macros::dec;

#[derive(Debug, Clone, PartialEq)]
struct TestEvent {
    name: String,
    occurred_at: Instant,
}
impl DomainEvent for TestEvent {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

#[derive(Debug, Clone, PartialEq)]
struct OtherEvent {
    code: i32,
    occurred_at: Instant,
}
impl DomainEvent for OtherEvent {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

#[derive(Debug, Clone, PartialEq)]
struct UnhandledEvent {
    occurred_at: Instant,
}
impl DomainEvent for UnhandledEvent {
    fn occurred_at(&self) -> Instant {
        self.occurred_at
    }
}

fn t0() -> Instant {
    "2026-01-15T10:00:00Z".parse().unwrap()
}

fn test_event(name: &str) -> TestEvent {
    TestEvent {
        name: name.to_string(),
        occurred_at: t0(),
    }
}

// ── Money & Price ────────────────────────────────────────────────────────────

#[test]
fn money_rounds_half_up_to_2_decimal_places_without_floating_point_drift() {
    let a = Money::lit("10.005");
    let b = Money::lit("10.004");
    let c = Money::lit("0.1") + Money::lit("0.2");
    assert_eq!(a.rounded(), Money::lit("10.01"));
    assert_eq!(b.rounded(), Money::lit("10.00"));
    assert_eq!(c, Money::lit("0.3"));
    assert!(Money::non_negative(dec!(-0.01)).is_err());
    assert!(Money::non_negative(dec!(0)).is_ok());
    // setScale(2) pads, so the wire shows two decimals
    assert_eq!(Money::from(10).rounded().value().to_string(), "10.00");
    assert_eq!(Money::lit("-10.005").rounded(), Money::lit("-10.01"));
}

#[test]
fn money_operations() {
    let m = Money::lit("10.00");
    assert_eq!((m / 4).value().to_string(), "2.50");
    assert_eq!((Money::from(100) / 3).rounded(), Money::lit("33.33"));
    assert_eq!(m * 3, Money::lit("30"));
    assert_eq!(-m, Money::lit("-10"));
    assert_eq!(m.at_least(Money::lit("12")), Money::lit("12"));
    assert_eq!(m.at_most(Money::lit("12")), m);
    assert!(Money::ZERO.is_zero() && m.is_positive() && (-m).is_negative());
    assert_eq!([m, m].iter().sum::<Money>(), Money::lit("20"));
}

#[test]
fn price_enforces_currency_consistency_on_addition() {
    let czk1 = Price::new(Money::from(100), Currency::CZK);
    let czk2 = Price::new(Money::from(50), Currency::CZK);
    let eur1 = Price::new(Money::from(10), Currency::EUR);
    assert_eq!(
        czk1.add(&czk2),
        Ok(Price::new(Money::from(150), Currency::CZK))
    );
    assert_eq!(
        czk1.add(&eur1),
        Err("Cannot add prices in different currencies: CZK vs EUR".to_string())
    );
    assert_eq!((czk1 * dec!(0.333)).amount, Money::lit("33.30"));
}

#[test]
fn percentage_and_tax_rate_compute_discounts_and_vat_with_half_up_rounding() {
    let pct15 = Percentage::unchecked(dec!(15));
    let net = Money::lit("199.99");
    assert!(Percentage::new(dec!(-1)).is_err());
    assert!(Percentage::new(dec!(101)).is_err());
    assert_eq!(pct15.apply_discount(Money::from(200)), Money::lit("170.00"));
    assert_eq!(
        TaxRate::CZ_STANDARD.tax_on_net(Money::from(1000)),
        Money::lit("210.00")
    );
    assert_eq!(
        TaxRate::CZ_STANDARD.net_to_gross(Money::from(1000)),
        Money::lit("1210.00")
    );
    assert_eq!(TaxRate::CZ_STANDARD.tax_on_net(net), Money::lit("42.00"));
    assert_eq!(
        Percentage::unchecked(dec!(20)).of(Money::from(100)),
        Money::lit("20")
    );
    assert_eq!(pct15.discount_multiplier(), dec!(0.85));
    assert_eq!(
        Percentage::new(dec!(101)).unwrap_err(),
        "Percentage must be between 0 and 100, got 101"
    );
}

// ── Measurements & Quantities ────────────────────────────────────────────────

#[test]
fn dimension2d_computes_exact_area_perimeter_rotation_and_containment() {
    let a4 = Dimension2D::a4();
    let sra3 = Dimension2D::sra3();
    assert_eq!(a4.area_sq_m().value(), dec!(0.06237));
    assert_eq!(a4.area_sq_m().value().to_string(), "0.06237");
    assert_eq!(a4.perimeter_meters(), dec!(1.014));
    assert!(a4.fits_inside(&sra3));
    assert!(a4.rotated().fits_inside(&sra3));
    assert!(!sra3.fits_inside(&a4));
    assert!(Dimension2D::mm(0, 100).is_err());
    assert!(Dimension2D::mm(100, -5).is_err());
    assert_eq!(Dimension2D::mm(0, -5).unwrap_err().len(), 2);
    assert_eq!(Dimension2D::mm(210, 297), Ok(a4));
}

#[test]
fn dimension3d_approximates_flat_blank_footprint() {
    let b = Dimension3D {
        length: PositiveMm::unchecked_int(100),
        width: PositiveMm::unchecked_int(50),
        height: PositiveMm::unchecked_int(200),
    };
    let blank = b.approximate_blank_2d();
    assert_eq!(blank.width.value(), dec!(330));
    assert_eq!(blank.height.value(), dec!(330));
}

#[test]
fn quantity_and_version_count_enforce_positive_values_and_extra_versions() {
    assert!(Quantity::new(0).is_err());
    assert!(Quantity::new(-10).is_err());
    assert_eq!(Quantity::new(100).map(|q| q.value()), Ok(100));
    assert!(VersionCount::new(0).is_err());
    assert_eq!(VersionCount::SINGLE.extra_versions(), 0);
    assert_eq!(VersionCount::unchecked(5).extra_versions(), 4);
    assert_eq!(
        PaperWeight::new(2001).unwrap_err(),
        "PaperWeight must be between 1 and 2000 gsm, got 2001"
    );
    assert_eq!(Grams::unchecked(dec!(1500)).to_kilograms(), dec!(1.5));
}

#[test]
fn component_key_supports_custom_extensible_keys_alongside_standard_keys() {
    let custom = ComponentKey::new("presentation-pocket");
    assert_eq!(ComponentKey::cover().value(), "cover");
    assert_eq!(ComponentKey::stand().value(), "stand");
    assert_eq!(
        custom.map(|k| k.value().to_string()),
        Ok("presentation-pocket".to_string())
    );
    assert_eq!(
        ComponentKey::new("   "),
        Err("ComponentKey must not be empty".to_string())
    );
}

#[test]
fn ids_trim_validate_and_order() {
    assert_eq!(OrderId::new("  ord-1 ").unwrap().value(), "ord-1");
    assert_eq!(
        CustomerId::new("").unwrap_err(),
        "CustomerId must not be empty"
    );
    assert_eq!(CategoryId::unchecked(" raw ").value(), " raw ");
    assert_eq!(format!("{}", MaterialId::unchecked("m-1")), "m-1");
    assert_eq!(
        format!("{:?}", MaterialId::unchecked("m-1")),
        "MaterialId(\"m-1\")"
    );
    let map = BTreeMap::from([
        (CategoryId::unchecked("b"), 2),
        (CategoryId::unchecked("a"), 1),
    ]);
    assert_eq!(map.get("a"), Some(&1)); // Borrow<str>
    assert_eq!("x".parse::<JobId>(), Ok(JobId::unchecked("x")));
}

mp_shared::string_id! {
    /// A context-local id declared with the exported macro.
    pub RuleId
}

#[test]
fn string_id_macro_is_usable_from_other_crates() {
    assert_eq!(RuleId::new(" r ").unwrap().value(), "r");
    assert_eq!(
        serde_json::to_string(&RuleId::unchecked("r")).unwrap(),
        "\"r\""
    );
    let err = serde_json::from_str::<RuleId>("\" \"")
        .unwrap_err()
        .to_string();
    assert!(
        err.starts_with("Invalid RuleId: RuleId must not be empty"),
        "{err}"
    );
}

// ── CommonTypes ──────────────────────────────────────────────────────────────

#[test]
fn localized_string_falls_back_cleanly_to_english() {
    let ls = LocalizedString::new("Matte Lamination", "Matná laminace");
    let en_only = LocalizedString::en("UV Varnish");
    assert_eq!(ls.get(Language::Cs), "Matná laminace");
    assert_eq!(ls.get(Language::En), "Matte Lamination");
    assert_eq!(en_only.get(Language::Cs), "UV Varnish");
    let cs_only =
        LocalizedString::unchecked(BTreeMap::from([(Language::Cs, "Jen česky".to_string())]));
    assert_eq!(cs_only.get(Language::En), "Jen česky");
    assert!(LocalizedString::from_map(BTreeMap::from([(Language::En, "  ".to_string())])).is_err());
}

#[test]
fn language_codes() {
    assert_eq!(Language::Cs.code(), "cs");
    assert_eq!(Language::from_code(" EN "), Ok(Language::En));
    assert_eq!(
        Language::from_code("De"),
        Err("Unsupported language code: 'de'".to_string())
    );
}

#[test]
fn validated_strings() {
    assert_eq!(
        EmailAddress::new("  John@Example.COM ").unwrap().value(),
        "john@example.com"
    );
    assert_eq!(
        EmailAddress::new("nope").unwrap_err(),
        "Invalid email address: 'nope'"
    );
    assert!(EmailAddress::new("a b@c.d").is_err());
    assert_eq!(EmailAddress::unchecked(" X@Y.Z ").value(), "x@y.z");
    assert_eq!(NonEmptyString::new(" a ").unwrap().value(), "a");
    assert_eq!(
        NonEmptyString::new(" ").unwrap_err(),
        "String must not be empty"
    );
    assert_eq!(Version::new("").unwrap_err(), "Version must not be empty");
    assert!(CustomerSegment::Agency.is_b2b() && CustomerSegment::Business.is_b2b());
    assert!(!CustomerSegment::Individual.is_b2b());
}

#[test]
fn shopper_accessors() {
    let g = Shopper::guest(GuestId::unchecked("g-1"));
    let c = Shopper::customer(CustomerId::unchecked("c-1"));
    assert_eq!(
        (g.kind(), g.reference(), g.customer_id()),
        ("Guest", "g-1", None)
    );
    assert_eq!((c.kind(), c.reference()), ("Customer", "c-1"));
    assert_eq!(c.customer_id(), Some(&CustomerId::unchecked("c-1")));
}

#[test]
fn validate_all_accumulates_errors() {
    let r: Result<(Quantity, PaperWeight), Vec<String>> =
        validate_all!(q = Quantity::new(0), w = PaperWeight::new(0) => (q, w));
    assert_eq!(
        r.unwrap_err(),
        vec![
            "Quantity must be positive, got 0".to_string(),
            "PaperWeight must be between 1 and 2000 gsm, got 0".to_string()
        ]
    );
    let ok: Result<i32, Vec<String>> = validate_all!(q = Quantity::new(2), d = Dimension2D::mm(1, 1) => q.value() + d.width.value().mantissa() as i32);
    assert_eq!(ok, Ok(3));
    assert_eq!(validation::fail_when(true, || "x"), Err("x"));
    assert_eq!(validation::fail_unless(true, || "x"), Ok(()));
}

#[test]
fn non_empty_vec() {
    let v = nonempty![1, 2, 3];
    assert_eq!(*v.first(), 1);
    assert_eq!(v.len(), 3);
    assert_eq!(NonEmptyVec::<i32>::from_vec(vec![]), None);
    assert_eq!(nonempty!["a"].into_vec(), vec!["a"]);
}

// ── EventBus ─────────────────────────────────────────────────────────────────

#[tokio::test]
async fn event_bus_publishes_events_to_subscribers_in_process() {
    let bus = EventBus::new();
    let sub = bus.subscribe();
    bus.publish(test_event("order.confirmed")).await;
    let events = sub.drain();
    assert_eq!(events.len(), 1);
    assert_eq!(
        events[0].downcast_ref::<TestEvent>(),
        Some(&test_event("order.confirmed"))
    );
    assert_eq!(events[0].event_name(), "TestEvent");
    assert!(sub.drain().is_empty());
    bus.publish(test_event("again")).await;
    assert_eq!(sub.drain_of::<TestEvent>(), vec![test_event("again")]);
    drop(sub);
    assert_eq!(format!("{bus:?}"), "EventBus { handlers: [] }");
}

fn recorder() -> (
    Arc<Mutex<Vec<String>>>,
    impl Fn(String) + Clone + Send + Sync + 'static,
) {
    let seen = Arc::new(Mutex::new(Vec::new()));
    let s = seen.clone();
    (seen, move |entry: String| s.lock().unwrap().push(entry))
}

#[tokio::test]
async fn event_bus_runs_registered_handlers_in_order_and_isolates_a_failing_one() {
    let bus = EventBus::new();
    let (seen, record) = recorder();
    let r1 = record.clone();
    bus.register(EventHandler::for_type("first", move |e: TestEvent| {
        let r = r1.clone();
        async move { r(format!("first:{}", e.name)) }
    }))
    .unwrap();
    bus.register(EventHandler::for_type(
        "broken",
        |e: TestEvent| async move {
            if !e.name.is_empty() {
                panic!("boom")
            }
        },
    ))
    .unwrap();
    bus.register(EventHandler::for_type("failing", |_: TestEvent| async {
        Err::<(), _>("typed failure")
    }))
    .unwrap();
    let r2 = record.clone();
    bus.register(EventHandler::for_type("last", move |e: TestEvent| {
        let r = r2.clone();
        async move { r(format!("last:{}", e.name)) }
    }))
    .unwrap();
    bus.publish(test_event("a")).await;
    bus.publish(test_event("b")).await;
    assert_eq!(
        *seen.lock().unwrap(),
        vec!["first:a", "last:a", "first:b", "last:b"]
    );
}

#[tokio::test]
async fn event_bus_runs_only_the_handlers_that_declared_the_events_type() {
    let bus = EventBus::new();
    let (seen, record) = recorder();
    let r = record.clone();
    bus.register(EventHandler::for_type("tests", move |e: TestEvent| {
        let r = r.clone();
        async move { r(format!("tests:{}", e.name)) }
    }))
    .unwrap();
    let r = record.clone();
    bus.register(EventHandler::for_type("others", move |e: OtherEvent| {
        let r = r.clone();
        async move { r(format!("others:{}", e.code)) }
    }))
    .unwrap();
    let r = record.clone();
    bus.register(EventHandler::for_types(
        "both",
        [event_type::<TestEvent>(), event_type::<OtherEvent>()],
        move |e| {
            let r = r.clone();
            async move {
                if let Some(t) = e.downcast_ref::<TestEvent>() {
                    r(format!("both:{}", t.name));
                } else if let Some(o) = e.downcast_ref::<OtherEvent>() {
                    r(format!("both:{}", o.code));
                }
            }
        },
    ))
    .unwrap();
    bus.publish(test_event("a")).await;
    bus.publish(OtherEvent {
        code: 7,
        occurred_at: t0(),
    })
    .await;
    bus.publish(UnhandledEvent { occurred_at: t0() }).await;
    assert_eq!(
        *seen.lock().unwrap(),
        vec!["tests:a", "both:a", "others:7", "both:7"]
    );
}

#[tokio::test]
async fn event_bus_refuses_a_second_handler_under_a_taken_name_and_keeps_the_first() {
    let bus = EventBus::new();
    let (seen, record) = recorder();
    let r = record.clone();
    let first = bus.register(EventHandler::for_type("audit", move |e: TestEvent| {
        let r = r.clone();
        async move { r(format!("first:{}", e.name)) }
    }));
    let r = record.clone();
    let second = bus.register(EventHandler::for_type("audit", move |e: OtherEvent| {
        let r = r.clone();
        async move { r(format!("second:{}", e.code)) }
    }));
    bus.publish(test_event("a")).await;
    bus.publish(OtherEvent {
        code: 7,
        occurred_at: t0(),
    })
    .await;
    assert!(first.is_ok());
    assert_eq!(
        second,
        Err(HandlerAlreadyRegistered {
            name: "audit".to_string()
        })
    );
    assert_eq!(*seen.lock().unwrap(), vec!["first:a"]);
}

#[tokio::test]
async fn id_sequence_in_memory_is_monotonic() {
    let seq = InMemoryIdSequence::new(41);
    assert_eq!(seq.next().await, 42);
    assert_eq!(seq.next().await, 43);
    let shared: Arc<dyn IdSequence> = Arc::new(InMemoryIdSequence::default());
    assert_eq!(shared.next().await, 1);
}

#[allow(dead_code)]
fn decimal_is_reexported_for_macros(_: Decimal) {}
