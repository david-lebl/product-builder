//! Port of `apps/runtime/showcase/src/test/scala/mpbuilder/sample/SampleCatalogValidationSpec.scala`, over the
//! seed documents exported from Scala (`rust/crates/seed/data/{catalog,ruleset}.json`).
//!
//! `CartLineConfigurationRoundTripSpec` is not ported here: it exercises `StorefrontTranslators` (storefront BFF).

use std::sync::Arc;

use mp_shared::*;
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;

use super::{sample_catalog, sample_ruleset};
use crate::*;

fn svc() -> Arc<dyn CatalogService> {
    crate::memory::service(sample_catalog(), sample_ruleset())
}

fn mat(id: &str) -> MaterialId {
    MaterialId::unchecked(id)
}
fn pm(id: &str) -> PrintingMethodId {
    PrintingMethodId::unchecked(id)
}
fn fin(id: &str) -> FinishId {
    FinishId::unchecked(id)
}
fn cat(id: &str) -> CategoryId {
    CategoryId::unchecked(id)
}

/// Test-only `DomainBridges.presetToConfigureCmd`.
fn preset_to_configure_cmd(
    id: ConfigurationId,
    category_id: CategoryId,
    preset: &CategoryPreset,
) -> ConfigureProductCmd {
    ConfigureProductCmd {
        configuration_id: id,
        category_id,
        components: preset.components.clone().map(|cp| ComponentSelection {
            key: cp.key,
            material_id: cp.material_id,
            printing_method_id: cp.printing_method_id,
            ink_configuration: cp.ink_configuration,
            finishes: cp.finishes,
        }),
        specs: preset.default_specs.clone(),
    }
}

async fn cfg(
    svc: &Arc<dyn CatalogService>,
    category_id: &str,
    comps: NonEmptyVec<ComponentSelection>,
    specs: &ProductSpecs,
) -> Result<ConfigurationResult, CatalogError> {
    svc.configure(&ConfigureProductCmd {
        configuration_id: ConfigurationId::unchecked("cfg-test"),
        category_id: cat(category_id),
        components: comps,
        specs: specs.clone(),
    })
    .await
}

fn single(
    material: &str,
    method: &str,
    ink: InkConfiguration,
    finishes: Vec<FinishSelection>,
) -> NonEmptyVec<ComponentSelection> {
    nonempty![ComponentSelection {
        finishes,
        ..ComponentSelection::printed(ComponentKey::main(), mat(material), pm(method), ink)
    }]
}

fn single4_0(
    material: &str,
    method: &str,
    finishes: Vec<FinishSelection>,
) -> NonEmptyVec<ComponentSelection> {
    single(material, method, InkConfiguration::cmyk4_0(), finishes)
}

fn fs(id: &str) -> FinishSelection {
    FinishSelection::new(fin(id))
}

fn fs_with(id: &str, params: FinishParams) -> FinishSelection {
    FinishSelection {
        params: Some(params),
        ..fs(id)
    }
}

fn has_rule_violation(err: &CatalogError, rule_id: &str) -> bool {
    match err {
        CatalogError::RuleViolation { rule_id: id, .. } => id.value() == rule_id,
        CatalogError::ConfigurationValidationFailed { errors } => {
            errors.iter().any(|e| has_rule_violation(e, rule_id))
        }
        _ => false,
    }
}

fn violates<A: std::fmt::Debug>(res: &Result<A, CatalogError>, rule_id: &str) -> bool {
    match res {
        Err(e) => has_rule_violation(e, rule_id),
        Ok(_) => false,
    }
}

fn flat(w: i32, h: i32, qty: i32) -> ProductSpecs {
    ProductSpecs::new(
        ProductDimensions::Flat2D {
            size: Dimension2D::unchecked_mm(w, h),
        },
        Quantity::unchecked(qty),
    )
}

#[tokio::test]
async fn all_presets_across_all_15_categories_configure_cleanly_with_imposition_and_weight() {
    let svc = svc();
    let catalog = svc.get_catalog().await;
    let mut cats: Vec<&ProductCategory> = catalog.categories.values().collect();
    cats.sort_by(|a, b| a.id.value().cmp(b.id.value()));
    let mut results = Vec::new();
    for c in cats {
        for preset in &c.presets {
            let cmd = preset_to_configure_cmd(
                ConfigurationId::unchecked(format!("cfg-{}", preset.id)),
                c.id.clone(),
                preset,
            );
            let res = svc
                .configure(&cmd)
                .await
                .unwrap_or_else(|e| panic!("preset {} failed: {}", preset.id, e.message()));
            results.push((c.id.clone(), preset.id.clone(), res));
        }
    }
    assert_eq!(catalog.materials.len(), 50);
    assert_eq!(catalog.printing_methods.len(), 9);
    assert_eq!(catalog.finishes.len(), 29);
    assert_eq!(catalog.categories.len(), 15);
    assert_eq!(catalog.showcases.len(), 15);
    assert!(results.len() >= 20);
    assert!(results.iter().all(|(_, _, r)| {
        r.product
            .weight
            .as_ref()
            .is_some_and(|w| w.total_weight.value() > Decimal::ZERO)
    }));
}

#[tokio::test]
async fn material_and_finish_compatibility_rules_block_invalid_combinations() {
    let svc = svc();
    let bc = flat(85, 55, 100);
    let flyer = ProductSpecs {
        orientation: Some(Orientation::Portrait),
        ..ProductSpecs::new(
            ProductDimensions::Flat2D {
                size: Dimension2D::a5(),
            },
            Quantity::unchecked(250),
        )
    };
    let textured_uv = cfg(
        &svc,
        "cat-business-cards",
        single4_0("mat-kraft", "pm-digital", vec![fs("fin-uv-coating")]),
        &bc,
    )
    .await;
    let light_lam = cfg(
        &svc,
        "cat-flyers",
        single4_0(
            "mat-coated-glossy-130gsm",
            "pm-digital",
            vec![fs("fin-matte-lamination")],
        ),
        &flyer,
    )
    .await;
    let heavy_lam = cfg(
        &svc,
        "cat-flyers",
        single4_0(
            "mat-coated-matte-250gsm",
            "pm-digital",
            vec![fs("fin-matte-lamination")],
        ),
        &flyer,
    )
    .await
    .unwrap();
    let matte_gloss = cfg(
        &svc,
        "cat-business-cards",
        single4_0(
            "mat-coated-300gsm",
            "pm-digital",
            vec![fs("fin-matte-lamination"), fs("fin-gloss-lamination")],
        ),
        &bc,
    )
    .await;
    let varnish_no_lam = cfg(
        &svc,
        "cat-business-cards",
        single4_0("mat-coated-300gsm", "pm-digital", vec![fs("fin-varnish")]),
        &bc,
    )
    .await;
    let varnish_with_lam = cfg(
        &svc,
        "cat-business-cards",
        single4_0(
            "mat-coated-300gsm",
            "pm-digital",
            vec![fs("fin-matte-lamination"), fs("fin-varnish")],
        ),
        &bc,
    )
    .await
    .unwrap();
    let aq_digital = cfg(
        &svc,
        "cat-flyers",
        single4_0(
            "mat-coated-glossy-130gsm",
            "pm-digital",
            vec![fs("fin-aqueous-coating")],
        ),
        &flyer,
    )
    .await;
    let aq_offset = cfg(
        &svc,
        "cat-flyers",
        single4_0(
            "mat-coated-glossy-130gsm",
            "pm-offset",
            vec![fs("fin-aqueous-coating")],
        ),
        &flyer,
    )
    .await
    .unwrap();
    let foil_kraft = cfg(
        &svc,
        "cat-business-cards",
        single4_0(
            "mat-kraft",
            "pm-digital",
            vec![fs_with(
                "fin-foil-stamping",
                FinishParams::FoilStamping {
                    color: FoilColor::Gold,
                },
            )],
        ),
        &bc,
    )
    .await;

    assert!(violates(&textured_uv, "rule-textured-no-uv"));
    assert!(violates(&light_lam, "rule-lamination-min-weight"));
    assert_eq!(heavy_lam.product.components.first().finishes.len(), 1);
    assert!(violates(&matte_gloss, "rule-matte-gloss-lam-exclusive"));
    assert!(violates(
        &varnish_no_lam,
        "rule-spot-varnish-requires-lamination"
    ));
    assert_eq!(
        varnish_with_lam.product.components.first().finishes.len(),
        2
    );
    assert!(violates(&aq_digital, "rule-aqueous-requires-offset"));
    assert_eq!(aq_offset.product.components.first().finishes.len(), 1);
    assert!(violates(&foil_kraft, "rule-foil-requires-smooth"));
}

#[tokio::test]
async fn brochure_unfolds_to_a4_nests_2_up_on_sra3_and_warns_for_heavy_stock() {
    let svc = svc();
    let specs = ProductSpecs::new(
        ProductDimensions::Folded2D {
            finished_size: Dimension2D::dl(),
            fold_type: FoldType::Tri,
        },
        Quantity::unchecked(200),
    );
    let m = "mat-coated-matte-200gsm";
    let res_no_score = cfg(
        &svc,
        "cat-brochures",
        single(m, "pm-digital", InkConfiguration::cmyk4_4(), vec![]),
        &specs,
    )
    .await
    .unwrap();
    let res_scored = cfg(
        &svc,
        "cat-brochures",
        single(
            m,
            "pm-digital",
            InkConfiguration::cmyk4_4(),
            vec![fs_with(
                "fin-scoring",
                FinishParams::Scoring { crease_count: 2 },
            )],
        ),
        &specs,
    )
    .await
    .unwrap();
    let too_many = cfg(
        &svc,
        "cat-brochures",
        single(
            m,
            "pm-digital",
            InkConfiguration::cmyk4_4(),
            vec![fs_with(
                "fin-scoring",
                FinishParams::Scoring { crease_count: 6 },
            )],
        ),
        &specs,
    )
    .await;
    let geom = &res_no_score.product.components.first().geometry;
    let ImpositionResult::SheetImposition {
        pieces_per_sheet,
        sheets_needed,
        ..
    } = geom.imposition
    else {
        panic!("expected sheet imposition, got {:?}", geom.imposition)
    };
    assert_eq!(geom.flat_size, Dimension2D::unchecked_mm(297, 210));
    assert_eq!(pieces_per_sheet, 2);
    assert_eq!(sheets_needed, 100);
    assert!(
        res_no_score
            .warnings
            .iter()
            .any(|w| w.rule_id.value() == "rule-brochures-heavy-stock-scoring-advisory")
    );
    assert!(res_scored.warnings.is_empty());
    assert!(violates(&too_many, "rule-brochures-max-creases"));

    // finishParameterLimits exposes the same cap the rule enforces.
    let limits = svc
        .finish_parameter_limits(
            &cat("cat-brochures"),
            &ComponentKey::main(),
            &mat(m),
            Some(&pm("pm-digital")),
        )
        .await
        .unwrap();
    assert!(
        limits
            .get(&FinishType::Scoring)
            .is_some_and(|cap| *cap < Decimal::from(6))
    );
}

#[tokio::test]
async fn booklet_saddle_stitch_weight_rule_is_scoped_to_the_body_component() {
    let svc = svc();
    let specs80 = ProductSpecs {
        binding: Some(BindingSpec {
            method: BindingMethod::SaddleStitch,
            total_pages: 80,
            self_cover: false,
        }),
        ..ProductSpecs::new(
            ProductDimensions::Flat2D {
                size: Dimension2D::a4(),
            },
            Quantity::unchecked(100),
        )
    };
    let comps = |body: &str| {
        nonempty![
            ComponentSelection::printed(
                ComponentKey::cover(),
                mat("mat-coated-300gsm"),
                pm("pm-digital"),
                InkConfiguration::cmyk4_4()
            ),
            ComponentSelection::printed(
                ComponentKey::body(),
                mat(body),
                pm("pm-digital"),
                InkConfiguration::cmyk4_4()
            )
        ]
    };
    let ok = cfg(
        &svc,
        "cat-booklets",
        comps("mat-coated-glossy-130gsm"),
        &specs80,
    )
    .await
    .unwrap();
    let fail = cfg(
        &svc,
        "cat-booklets",
        comps("mat-coated-glossy-170gsm"),
        &specs80,
    )
    .await;
    let body = &ok
        .product
        .components
        .iter()
        .find(|c| c.key == ComponentKey::body())
        .unwrap()
        .geometry;
    // 80pp total - 4pp cover = 76 body pages / 4 per spread = 19 spreads per booklet
    assert_eq!(body.units_per_product, 19);
    assert_eq!(body.total_flat_units, 1900);
    assert!(violates(&fail, "rule-booklets-saddle-heavy-body-170"));
}

#[tokio::test]
async fn large_format_banners_rollups_and_stickers_enforce_constraints() {
    let svc = svc();
    let banner = flat(2000, 1000, 2);
    let rollup = flat(850, 2000, 1);
    let bad_rollup = flat(900, 2000, 1);
    let sticker = flat(100, 100, 100);

    let rope_no_grommet = cfg(
        &svc,
        "cat-banners",
        single4_0(
            "mat-pvc-510g",
            "pm-solvent-inkjet",
            vec![fs_with(
                "fin-gum-rope",
                FinishParams::LinearLength {
                    length_meters: Decimal::from(4),
                },
            )],
        ),
        &banner,
    )
    .await;
    let banner_duplex = cfg(
        &svc,
        "cat-banners",
        single(
            "mat-pvc-510g",
            "pm-solvent-inkjet",
            InkConfiguration::cmyk4_4(),
            vec![],
        ),
        &banner,
    )
    .await;
    let rollup_no_stand = cfg(
        &svc,
        "cat-roll-ups",
        single4_0("mat-rollup-banner-film", "pm-solvent-inkjet", vec![]),
        &rollup,
    )
    .await
    .unwrap();
    let rollup_stand_with_print = cfg(
        &svc,
        "cat-roll-ups",
        nonempty![
            ComponentSelection::printed(
                ComponentKey::main(),
                mat("mat-rollup-banner-film"),
                pm("pm-solvent-inkjet"),
                InkConfiguration::cmyk4_0()
            ),
            ComponentSelection::printed(
                ComponentKey::stand(),
                mat("mat-rollup-stand-economy"),
                pm("pm-solvent-inkjet"),
                InkConfiguration::cmyk4_0()
            )
        ],
        &rollup,
    )
    .await;
    let rollup_bad_size = cfg(
        &svc,
        "cat-roll-ups",
        single4_0("mat-rollup-banner-film", "pm-solvent-inkjet", vec![]),
        &bad_rollup,
    )
    .await;
    let vinyl_digital = cfg(
        &svc,
        "cat-stickers",
        single4_0("mat-vinyl", "pm-digital", vec![]),
        &sticker,
    )
    .await;
    let clear_white_uv = cfg(
        &svc,
        "cat-stickers",
        single(
            "mat-clear-vinyl",
            "pm-uv-inkjet",
            InkConfiguration::cmyk4w_0(),
            vec![fs("fin-kiss-cut")],
        ),
        &sticker,
    )
    .await
    .unwrap();
    let kiss_and_die = cfg(
        &svc,
        "cat-stickers",
        single4_0(
            "mat-adhesive-stock",
            "pm-digital",
            vec![fs("fin-kiss-cut"), fs("fin-die-cut")],
        ),
        &sticker,
    )
    .await;

    assert!(violates(
        &rope_no_grommet,
        "rule-gum-rope-requires-grommets"
    ));
    assert!(banner_duplex.is_err());
    assert_eq!(rollup_no_stand.product.components.len(), 1);
    assert!(rollup_stand_with_print.is_err());
    assert!(violates(&rollup_bad_size, "rule-rollups-exact-sizes"));
    assert!(violates(
        &vinyl_digital,
        "rule-stickers-vinyl-requires-large-format"
    ));
    assert!(
        clear_white_uv
            .product
            .components
            .first()
            .print
            .as_ref()
            .is_some_and(|p| p.ink.notation() == "4+W/0")
    );
    assert!(violates(&kiss_and_die, "rule-kisscut-diecut-exclusive"));
}

#[tokio::test]
async fn promotional_categories_enforce_fabric_badge_backs_and_min_quantities() {
    let svc = svc();
    let print_area = |w, h, qty| {
        ProductSpecs::new(
            ProductDimensions::PrintArea {
                area: Dimension2D::unchecked_mm(w, h),
                variant_label: None,
            },
            Quantity::unchecked(qty),
        )
    };
    let shirt = print_area(280, 350, 10);
    let badge = ProductSpecs::new(
        ProductDimensions::Circular {
            diameter: PositiveMm::unchecked_int(58),
        },
        Quantity::unchecked(50),
    );
    let cup_low = print_area(200, 85, 3);
    let cup_ok = print_area(200, 85, 12);

    let sub_on_cotton = cfg(
        &svc,
        "cat-tshirts",
        single4_0("mat-cotton-tshirt-180", "pm-sublimation", vec![]),
        &shirt,
    )
    .await;
    let sub_on_poly = cfg(
        &svc,
        "cat-tshirts",
        single4_0("mat-polyester-tshirt", "pm-sublimation", vec![]),
        &shirt,
    )
    .await
    .unwrap();
    let screen_low_qty = cfg(
        &svc,
        "cat-tshirts",
        single4_0("mat-cotton-tshirt-180", "pm-screen-print", vec![]),
        &shirt,
    )
    .await;
    let double_back = cfg(
        &svc,
        "cat-pin-badges",
        single4_0(
            "mat-tinplate-badge",
            "pm-digital",
            vec![fs("fin-safety-pin"), fs("fin-magnet-back")],
        ),
        &badge,
    )
    .await;
    let cups_too_few = cfg(
        &svc,
        "cat-cups",
        single4_0("mat-ceramic-mug-white", "pm-sublimation", vec![]),
        &cup_low,
    )
    .await;
    let sub_stainless = cfg(
        &svc,
        "cat-cups",
        single4_0("mat-stainless-travel-mug", "pm-sublimation", vec![]),
        &cup_ok,
    )
    .await;
    let uv_stainless = cfg(
        &svc,
        "cat-cups",
        single(
            "mat-stainless-travel-mug",
            "pm-uv-inkjet",
            InkConfiguration::cmyk4w_0(),
            vec![],
        ),
        &cup_ok,
    )
    .await
    .unwrap();

    assert!(violates(
        &sub_on_cotton,
        "rule-tshirts-sublimation-polyester-only"
    ));
    assert_eq!(sub_on_poly.product.category_id, cat("cat-tshirts"));
    assert!(violates(
        &screen_low_qty,
        "rule-tshirts-min-qty-screenprint"
    ));
    assert!(violates(
        &double_back,
        "rule-pinbadges-single-back-mechanism"
    ));
    assert!(violates(&cups_too_few, "rule-cups-min-qty"));
    assert!(violates(
        &sub_stainless,
        "rule-cups-sublimation-glazed-only"
    ));
    assert_eq!(uv_stainless.product.category_id, cat("cat-cups"));
}

#[tokio::test]
async fn compatible_finishes_uses_the_same_rule_engine_as_full_validation() {
    let svc = svc();
    let ids = |fs: Vec<Finish>| fs.into_iter().map(|f| f.id).collect::<IndexSet<_>>();
    let compat = |category: &'static str, material: &'static str, already: IndexSet<FinishId>| {
        let svc = svc.clone();
        async move {
            ids(svc
                .compatible_finishes(
                    &cat(category),
                    &ComponentKey::main(),
                    &mat(material),
                    Some(&pm("pm-digital")),
                    &already,
                )
                .await
                .unwrap())
        }
    };
    let kraft = compat("cat-business-cards", "mat-kraft", IndexSet::new()).await;
    let light = compat("cat-flyers", "mat-coated-glossy-130gsm", IndexSet::new()).await;
    let before_lam = compat("cat-business-cards", "mat-coated-300gsm", IndexSet::new()).await;
    let after_lam = compat(
        "cat-business-cards",
        "mat-coated-300gsm",
        IndexSet::from([fin("fin-matte-lamination")]),
    )
    .await;
    assert!(!kraft.contains(&fin("fin-uv-coating")));
    assert!(!kraft.contains(&fin("fin-foil-stamping")));
    assert!(!light.contains(&fin("fin-matte-lamination")));
    assert!(!light.contains(&fin("fin-aqueous-coating")));
    assert!(!before_lam.contains(&fin("fin-varnish")));
    assert!(after_lam.contains(&fin("fin-varnish")));
    assert!(!after_lam.contains(&fin("fin-gloss-lamination")));
}

#[tokio::test]
async fn deleting_a_referenced_material_reports_scala_category_order() {
    // Same value as `rust/fixtures/catalog/CatalogError.messages.json` (Scala HashMap iteration order).
    let err = svc()
        .delete_material(&mat("mat-coated-matte-200gsm"))
        .await
        .unwrap_err();
    assert_eq!(
        err.message(),
        "Cannot delete Material 'mat-coated-matte-200gsm': still referenced by cat-brochures, cat-free, cat-calendars, cat-booklets, cat-flyers"
    );
}
