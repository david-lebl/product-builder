//! Extra checks of Scala-specific details (toString-based messages, decimal scales, validation order).

use indexmap::IndexSet;
use mp_shared::*;
use pretty_assertions::assert_eq;
use rust_decimal_macros::dec;

use crate::core::geometry_resolver;
use crate::scala_fmt::ScalaShow;
use crate::*;

#[test]
fn scala_to_string_of_sets_params_and_schemas() {
    assert_eq!(IndexSet::<i32>::new().show(), "Set()");
    assert_eq!(IndexSet::from([2, 4]).show(), "Set(2, 4)");
    assert_eq!(
        IndexSet::from([1, 2, 3, 4, 5]).show(),
        "HashSet(1, 2, 3, 4, 5)"
    );
    assert_eq!(
        FinishParamSchema::RoundCornersSchema {
            allowed_corner_counts: IndexSet::from([2, 4]),
            min_radius_mm: 3,
            max_radius_mm: 10
        }
        .show(),
        "RoundCornersSchema(Set(2, 4),3,10)"
    );
    assert_eq!(
        FinishParamSchema::LinearLengthSchema {
            min_meters: dec!(0.5),
            max_meters: dec!(50)
        }
        .show(),
        "LinearLengthSchema(0.5,50)"
    );
    assert_eq!(FinishParamSchema::NoParams {}.show(), "NoParams");
    assert_eq!(
        FinishParams::FoilStamping {
            color: FoilColor::Gold
        }
        .show(),
        "FoilStamping(Gold)"
    );
    assert_eq!(
        FinishParams::RoundCorners {
            corner_count: 3,
            radius_mm: 20
        }
        .show(),
        "RoundCorners(3,20)"
    );
}

#[test]
fn side_ink_notation_orders_special_inks_by_declaration() {
    let ink = SideInk {
        process: ProcessInk::CMYK {},
        spot_colors: 2,
        special_inks: IndexSet::from([
            SpecialInk::Fluorescent,
            SpecialInk::White,
            SpecialInk::MetallicGold,
        ]),
    };
    assert_eq!(ink.notation(), "6+W+Au+Fl");
    assert_eq!(SideInk::pms(4).notation(), "4");
    assert_eq!(InkConfiguration::cmyk4w_4w().notation(), "4+W/4+W");
    assert_eq!(ProcessInk::ExtendedGamut { channels: 7 }.channel_count(), 7);
}

fn material_with(formats: NonEmptyVec<MediaFormat>, weight: MaterialWeight) -> Material {
    Material::new(
        MaterialId::unchecked("m"),
        LocalizedString::en("m"),
        MaterialFamily::Paper,
        SurfaceCoating::Uncoated,
        weight,
        formats,
    )
}

#[test]
fn sheet_imposition_keeps_scala_scales_and_rejects_oversized_flats() {
    let sra3 = MediaFormat::SheetStock {
        format_id: StockFormatId::unchecked("sra3"),
        sheet_size: Dimension2D::sra3(),
        default_bleed: NonNegativeMm::unchecked_int(3),
        default_gutter: NonNegativeMm::unchecked_int(2),
    };
    let m = material_with(
        nonempty![sra3],
        MaterialWeight::Grammage {
            weight: PaperWeight::unchecked(300),
        },
    );
    let imp = geometry_resolver::compute_imposition(
        &ComponentKey::main(),
        &m,
        &Dimension2D::unchecked_mm(85, 55),
        500,
        None,
    )
    .unwrap();
    let ImpositionResult::SheetImposition {
        pieces_per_sheet,
        sheets_needed,
        waste_ratio,
        guillotine_cuts_per_sheet,
        ..
    } = imp
    else {
        panic!("{imp:?}")
    };
    assert_eq!(pieces_per_sheet, 21);
    assert_eq!(sheets_needed, 24);
    assert_eq!(guillotine_cuts_per_sheet, 20);
    assert_eq!(waste_ratio.to_string(), "0.3182");

    let err = geometry_resolver::compute_imposition(
        &ComponentKey::main(),
        &m,
        &Dimension2D::unchecked_mm(500, 700),
        1,
        None,
    )
    .unwrap_err();
    assert_eq!(
        err[0].message(),
        "Flat size 500×700mm on 'main' exceeds all stock formats of 'm'"
    );
}

#[test]
fn roll_imposition_rounds_linear_meters_to_three_decimals() {
    let roll = MediaFormat::RollStock {
        format_id: StockFormatId::unchecked("roll"),
        roll_width: PositiveMm::unchecked_int(1370),
        printable_width: PositiveMm::unchecked_int(1350),
        max_length: None,
    };
    let m = material_with(
        nonempty![roll],
        MaterialWeight::Grammage {
            weight: PaperWeight::unchecked(220),
        },
    );
    let imp = geometry_resolver::compute_imposition(
        &ComponentKey::main(),
        &m,
        &Dimension2D::unchecked_mm(850, 2000),
        2,
        None,
    )
    .unwrap();
    assert_eq!(
        imp,
        ImpositionResult::RollImposition {
            stock_format_id: StockFormatId::unchecked("roll"),
            roll_width: PositiveMm::unchecked_int(1370),
            pieces_across_roll: 1,
            linear_meters_used: dec!(4.000),
            total_area_sq_m: SquareMeters::unchecked(dec!(3.4)),
        }
    );
    if let ImpositionResult::RollImposition {
        linear_meters_used, ..
    } = imp
    {
        assert_eq!(linear_meters_used.to_string(), "4.000");
    }
}

#[test]
fn weight_is_none_when_a_thickness_material_has_no_density() {
    let comp = ConfiguredComponent {
        key: ComponentKey::main(),
        material: material_with(
            nonempty![MediaFormat::DiscreteBlank { blank_size: None }],
            MaterialWeight::Thickness {
                thickness_mm: PositiveMm::unchecked_int(3),
                density_gsm: None,
            },
        ),
        print: None,
        finishes: vec![],
        geometry: geometry_resolver::resolve_component_geometry(
            &ComponentKey::main(),
            &material_with(
                nonempty![MediaFormat::DiscreteBlank { blank_size: None }],
                MaterialWeight::UnitWeight {
                    grams: Grams::unchecked(dec!(1)),
                },
            ),
            true,
            &ProductSpecs::new(
                ProductDimensions::Flat2D {
                    size: Dimension2D::a4(),
                },
                Quantity::unchecked(3),
            ),
        )
        .unwrap(),
    };
    assert_eq!(
        comp.geometry.imposition,
        ImpositionResult::DiscreteUnit { total_units: 3 }
    );
    assert!(geometry_resolver::compute_weight(&nonempty![comp], Quantity::unchecked(3)).is_none());
}

#[test]
fn configuration_validation_failed_message_and_json() {
    let err = CatalogError::ConfigurationValidationFailed {
        errors: nonempty![
            CatalogError::MaterialNotFound {
                material_id: MaterialId::unchecked("mat-unknown")
            },
            CatalogError::MissingPrintSpec {
                key: ComponentKey::main()
            }
        ],
    };
    assert_eq!(
        err.to_string(),
        "Configuration failed with 2 error(s): Material 'mat-unknown' not found; Printable component 'main' requires printing method and ink configuration"
    );
    assert_eq!(err.case_name(), "ConfigurationValidationFailed");
    assert_eq!(
        serde_json::to_value(&err).unwrap(),
        serde_json::json!({"ConfigurationValidationFailed":{"errors":[
            {"MaterialNotFound":{"materialId":"mat-unknown"}},
            {"MissingPrintSpec":{"key":"main"}}
        ]}})
    );
}

#[test]
fn defaulted_fields_decode_when_missing() {
    let specs: ProductSpecs = serde_json::from_value(serde_json::json!({
        "dimensions": {"Flat2D": {"size": {"width": "90", "height": "50"}}},
        "quantity": 100
    }))
    .unwrap();
    assert_eq!(specs.version_count, VersionCount::SINGLE);
    assert_eq!(specs.delivery_format, DeliveryFormat::CutSingles {});
    let finish: Finish = serde_json::from_value(serde_json::json!({
        "id": "f", "name": {"En": "F"}, "finishType": "Varnish", "sidePolicy": {"NotApplicable": {}}
    }))
    .unwrap();
    assert!(finish.enabled);
    assert_eq!(finish.param_schema, FinishParamSchema::NoParams {});
    // A bare string where a wrapped sum is expected is refused, like the Scala codec.
    assert!(serde_json::from_value::<ProcessInk>(serde_json::json!("CMYK")).is_err());
    assert!(serde_json::from_value::<RuleId>(serde_json::json!("  ")).is_err());
}
