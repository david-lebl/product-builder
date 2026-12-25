//! Port of `modules/catalog/01-c-core/src/test/scala/mpbuilder/catalog/CatalogDomainSpec.scala`.

use std::sync::Arc;

use async_trait::async_trait;
use indexmap::{IndexMap, IndexSet};
use mp_shared::*;
use pretty_assertions::assert_eq;
use rust_decimal::Decimal;
use rust_decimal_macros::dec;

use crate::core::{CatalogRepository, CatalogServiceLive, configuration_engine};
use crate::*;

// ── Shared catalog fixtures ──────────────────────────────────────────────────

fn sra3_stock() -> MediaFormat {
    MediaFormat::SheetStock {
        format_id: StockFormatId::unchecked("sra3"),
        sheet_size: Dimension2D::sra3(),
        default_bleed: NonNegativeMm::unchecked_int(3),
        default_gutter: NonNegativeMm::unchecked_int(2),
    }
}

fn vinyl_roll_stock() -> MediaFormat {
    MediaFormat::RollStock {
        format_id: StockFormatId::unchecked("roll-1370"),
        roll_width: PositiveMm::unchecked_int(1370),
        printable_width: PositiveMm::unchecked_int(1350),
        max_length: None,
    }
}

fn paper(id: &str, name: LocalizedString, gsm: i32) -> Material {
    Material::new(
        MaterialId::unchecked(id),
        name,
        MaterialFamily::Paper,
        SurfaceCoating::CoatedSilk,
        MaterialWeight::Grammage {
            weight: PaperWeight::unchecked(gsm),
        },
        nonempty![sra3_stock()],
    )
}

fn art300() -> Material {
    paper(
        "art-300",
        LocalizedString::new("Coated Art Paper 300g", "Křídový papír 300g"),
        300,
    )
}
fn art115() -> Material {
    paper("art-115", LocalizedString::en("Coated Art Paper 115g"), 115)
}
fn clear_vinyl() -> Material {
    Material {
        properties: IndexSet::from([
            MaterialProperty::Transparent,
            MaterialProperty::SelfAdhesive,
        ]),
        ..Material::new(
            MaterialId::unchecked("clear-vinyl"),
            LocalizedString::en("Transparent Vinyl Film"),
            MaterialFamily::Adhesive,
            SurfaceCoating::TransparentFilm,
            MaterialWeight::Grammage {
                weight: PaperWeight::unchecked(140),
            },
            nonempty![vinyl_roll_stock()],
        )
    }
}
fn rollup_film() -> Material {
    Material::new(
        MaterialId::unchecked("rollup-film"),
        LocalizedString::en("Roll-Up PP Film 220g"),
        MaterialFamily::Synthetic,
        SurfaceCoating::CoatedMatte,
        MaterialWeight::Grammage {
            weight: PaperWeight::unchecked(220),
        },
        nonempty![vinyl_roll_stock()],
    )
}
fn alu_stand() -> Material {
    Material::new(
        MaterialId::unchecked("alu-stand-85"),
        LocalizedString::en("Aluminum Roll-Up Stand 85cm"),
        MaterialFamily::Hardware,
        SurfaceCoating::Metallic,
        MaterialWeight::UnitWeight {
            grams: Grams::unchecked(Decimal::from(2000)),
        },
        nonempty![MediaFormat::DiscreteBlank { blank_size: None }],
    )
}

fn digital_method() -> PrintingMethod {
    PrintingMethod {
        id: PrintingMethodId::unchecked("digital"),
        name: LocalizedString::en("Digital Press"),
        process_type: PrintingProcessType::Digital,
        max_colors_per_side: Some(4),
        supports_double_sided: true,
        supported_special_inks: IndexSet::new(),
        description: None,
        enabled: true,
    }
}
fn uv_inkjet_method() -> PrintingMethod {
    PrintingMethod {
        id: PrintingMethodId::unchecked("uv-inkjet"),
        name: LocalizedString::en("UV Flatbed/Roll Inkjet"),
        process_type: PrintingProcessType::UVCurableInkjet,
        max_colors_per_side: Some(5),
        supports_double_sided: false,
        supported_special_inks: IndexSet::from([SpecialInk::White, SpecialInk::ClearSpotVarnish]),
        description: None,
        enabled: true,
    }
}

fn lam(id: &str, name: &str) -> Finish {
    Finish::new(
        FinishId::unchecked(id),
        LocalizedString::en(name),
        FinishType::Lamination,
        FinishSidePolicy::Selectable {
            allowed: IndexSet::from([FinishSide::Front, FinishSide::Both]),
            default: FinishSide::Front,
        },
    )
}
fn matte_lam() -> Finish {
    lam("matte-lam", "Matte Lamination")
}
fn gloss_lam() -> Finish {
    lam("gloss-lam", "Gloss Lamination")
}
fn scoring() -> Finish {
    Finish {
        param_schema: FinishParamSchema::CreaseCountSchema {
            min_creases: 1,
            max_creases: 6,
        },
        ..Finish::new(
            FinishId::unchecked("scoring"),
            LocalizedString::en("Scoring / Creasing"),
            FinishType::Scoring,
            FinishSidePolicy::NotApplicable {},
        )
    }
}
fn round_corners() -> Finish {
    Finish {
        param_schema: FinishParamSchema::RoundCornersSchema {
            allowed_corner_counts: IndexSet::from([2, 4]),
            min_radius_mm: 3,
            max_radius_mm: 10,
        },
        ..Finish::new(
            FinishId::unchecked("round-corners"),
            LocalizedString::en("Round Corners"),
            FinishType::RoundCorners,
            FinishSidePolicy::NotApplicable {},
        )
    }
}

fn booklet_cat_id() -> CategoryId {
    CategoryId::unchecked("booklets")
}
fn brochure_cat_id() -> CategoryId {
    CategoryId::unchecked("brochures")
}
fn sticker_cat_id() -> CategoryId {
    CategoryId::unchecked("stickers")
}
fn rollup_cat_id() -> CategoryId {
    CategoryId::unchecked("rollups")
}

fn template(
    key: ComponentKey,
    label: &str,
    materials: &[Material],
    finishes: &[Finish],
) -> ComponentTemplate {
    ComponentTemplate {
        allowed_finish_ids: finishes.iter().map(|f| f.id.clone()).collect(),
        ..ComponentTemplate::new(
            key,
            LocalizedString::en(label),
            materials.iter().map(|m| m.id.clone()).collect(),
        )
    }
}

fn catalog() -> ProductCatalog {
    let booklets = ProductCategory {
        spec_requirements: SpecRequirements {
            requires_binding: true,
            ..Default::default()
        },
        allowed_printing_method_ids: IndexSet::from([digital_method().id]),
        ..ProductCategory::new(
            booklet_cat_id(),
            LocalizedString::en("Booklets"),
            nonempty![
                template(
                    ComponentKey::cover(),
                    "Cover",
                    &[art300(), art115()],
                    &[matte_lam(), gloss_lam()]
                ),
                template(ComponentKey::body(), "Body", &[art115(), art300()], &[])
            ],
        )
    };
    let brochures = ProductCategory {
        spec_requirements: SpecRequirements {
            requires_folded_dimensions: true,
            ..Default::default()
        },
        allowed_printing_method_ids: IndexSet::from([digital_method().id]),
        ..ProductCategory::new(
            brochure_cat_id(),
            LocalizedString::en("Folded Brochures"),
            nonempty![template(
                ComponentKey::main(),
                "Sheet",
                &[art300(), art115()],
                &[matte_lam(), gloss_lam(), scoring(), round_corners()]
            )],
        )
    };
    let stickers = ProductCategory {
        allowed_printing_method_ids: IndexSet::from([digital_method().id, uv_inkjet_method().id]),
        ..ProductCategory::new(
            sticker_cat_id(),
            LocalizedString::en("Stickers"),
            nonempty![template(
                ComponentKey::main(),
                "Sticker Film",
                &[clear_vinyl()],
                &[matte_lam()]
            )],
        )
    };
    let rollups = ProductCategory {
        allowed_printing_method_ids: IndexSet::from([uv_inkjet_method().id]),
        ..ProductCategory::new(
            rollup_cat_id(),
            LocalizedString::en("Roll-Up Banner"),
            nonempty![
                ComponentTemplate {
                    allowed_printing_method_ids: Some(IndexSet::from([uv_inkjet_method().id])),
                    ..template(
                        ComponentKey::main(),
                        "Printed Banner",
                        &[rollup_film()],
                        &[matte_lam()]
                    )
                },
                ComponentTemplate {
                    printable: false,
                    ..template(ComponentKey::stand(), "Aluminum Stand", &[alu_stand()], &[])
                }
            ],
        )
    };
    ProductCatalog {
        version: Version::unchecked("2026.1"),
        categories: IndexMap::from([
            (booklet_cat_id(), booklets),
            (brochure_cat_id(), brochures),
            (sticker_cat_id(), stickers),
            (rollup_cat_id(), rollups),
        ]),
        materials: [
            art300(),
            art115(),
            clear_vinyl(),
            rollup_film(),
            alu_stand(),
        ]
        .into_iter()
        .map(|m| (m.id.clone(), m))
        .collect(),
        finishes: [matte_lam(), gloss_lam(), scoring(), round_corners()]
            .into_iter()
            .map(|f| (f.id.clone(), f))
            .collect(),
        printing_methods: [digital_method(), uv_inkjet_method()]
            .into_iter()
            .map(|m| (m.id.clone(), m))
            .collect(),
        showcases: IndexMap::new(),
    }
}

fn rule(
    id: &str,
    scope: RuleScope,
    severity: RuleSeverity,
    when: ConfigPredicate,
    must_hold: ConfigPredicate,
    reason: &str,
) -> CompatibilityRule {
    CompatibilityRule {
        id: RuleId::unchecked(id),
        scope,
        severity,
        when,
        must_hold,
        reason: LocalizedString::en(reason),
        enabled: true,
    }
}

fn saddle_stitch() -> ConfigPredicate {
    ConfigPredicate::BindingCheck {
        predicate: BindingPredicate::MethodIn {
            methods: IndexSet::from([BindingMethod::SaddleStitch]),
        },
    }
}

fn ruleset() -> CompatibilityRuleset {
    CompatibilityRuleset {
        version: Version::unchecked("2026.1"),
        rules: vec![
            // Component-scoped: saddle stitch Body pages must be <= 170g (must NOT falsely trigger on 300g Cover!)
            rule(
                "saddle-body-max-gsm",
                RuleScope::Category {
                    category_id: booklet_cat_id(),
                },
                RuleSeverity::Error,
                saddle_stitch(),
                ConfigPredicate::ForComponent {
                    key: ComponentKey::body(),
                    predicate: ComponentPredicate::MaxGrammage { max_gsm: 170 },
                },
                "Saddle-stitched booklet body paper must be at most 170 gsm",
            ),
            rule(
                "saddle-pages",
                RuleScope::Category {
                    category_id: booklet_cat_id(),
                },
                RuleSeverity::Error,
                saddle_stitch(),
                ConfigPredicate::BindingCheck {
                    predicate: BindingPredicate::PagesDivisibleBy { divisor: 4 },
                } & ConfigPredicate::BindingCheck {
                    predicate: BindingPredicate::MaxPages { max: 64 },
                },
                "Saddle stitch requires page count divisible by 4, up to 64 pages",
            ),
            // Advisory warning (non-blocking!): folding paper >= 170g without scoring
            rule(
                "heavy-fold-recommend-scoring",
                RuleScope::Category {
                    category_id: brochure_cat_id(),
                },
                RuleSeverity::Warning,
                ConfigPredicate::ForComponent {
                    key: ComponentKey::main(),
                    predicate: ComponentPredicate::MinGrammage { min_gsm: 170 },
                },
                ConfigPredicate::ForComponent {
                    key: ComponentKey::main(),
                    predicate: ComponentPredicate::HasFinishType {
                        finish_type: FinishType::Scoring,
                    },
                },
                "Heavy paper (>=170g) should be scored before folding to prevent cracking",
            ),
            // Mutual exclusion: at most 1 Surface finish
            rule(
                "max-one-surface-finish",
                RuleScope::Global {},
                RuleSeverity::Error,
                ConfigPredicate::Always {},
                ConfigPredicate::ForAllComponents {
                    predicate: ComponentPredicate::FinishCategoryCountAtMost {
                        category: FinishCategory::Surface,
                        max_count: 1,
                    },
                },
                "At most one surface finish (lamination/varnish) can be applied per component",
            ),
        ],
    }
}

/// A read-only repository over fixed documents (the Scala spec's anonymous `CatalogRepository`).
struct FixedRepo(Arc<ProductCatalog>, Arc<CompatibilityRuleset>);

#[async_trait]
impl CatalogRepository for FixedRepo {
    async fn load_catalog(&self) -> Arc<ProductCatalog> {
        self.0.clone()
    }
    async fn load_ruleset(&self) -> Arc<CompatibilityRuleset> {
        self.1.clone()
    }
}

fn service_over(catalog: ProductCatalog, ruleset: CompatibilityRuleset) -> Arc<dyn CatalogService> {
    CatalogServiceLive::make(Arc::new(FixedRepo(Arc::new(catalog), Arc::new(ruleset))))
}

fn service() -> Arc<dyn CatalogService> {
    service_over(catalog(), ruleset())
}

fn cmd(
    id: &str,
    category_id: CategoryId,
    components: NonEmptyVec<ComponentSelection>,
    specs: ProductSpecs,
) -> ConfigureProductCmd {
    ConfigureProductCmd {
        configuration_id: ConfigurationId::unchecked(id),
        category_id,
        components,
        specs,
    }
}

fn sel(
    key: ComponentKey,
    material: &Material,
    method: &PrintingMethod,
    ink: InkConfiguration,
    finishes: Vec<FinishSelection>,
) -> ComponentSelection {
    ComponentSelection {
        finishes,
        ..ComponentSelection::printed(key, material.id.clone(), method.id.clone(), ink)
    }
}

fn tri_fold(qty: i32) -> ProductSpecs {
    ProductSpecs::new(
        ProductDimensions::Folded2D {
            finished_size: Dimension2D::dl(),
            fold_type: FoldType::Tri,
        },
        Quantity::unchecked(qty),
    )
}

fn with_params(finish: &Finish, params: FinishParams) -> FinishSelection {
    FinishSelection {
        params: Some(params),
        ..FinishSelection::new(finish.id.clone())
    }
}

#[test]
fn ink_configuration_distinguishes_4w_0_from_4_1_and_validates_special_inks_and_duplex() {
    assert_eq!(InkConfiguration::cmyk4w_0().notation(), "4+W/0");
    assert!(InkConfiguration::cmyk4w_0().is_single_sided());
    assert_eq!(
        InkConfiguration::cmyk4w_0().all_special_inks(),
        IndexSet::from([SpecialInk::White])
    );
    assert_eq!(InkConfiguration::cmyk4_1().notation(), "4/1");
    assert!(InkConfiguration::cmyk4_1().is_double_sided());
    assert!(InkConfiguration::cmyk4_1().all_special_inks().is_empty());

    let specs = ProductSpecs::new(
        ProductDimensions::Flat2D {
            size: Dimension2D::unchecked_mm(100, 100),
        },
        Quantity::unchecked(50),
    );
    let one = |id: &str, method: PrintingMethod, ink: InkConfiguration| {
        cmd(
            id,
            sticker_cat_id(),
            nonempty![sel(
                ComponentKey::main(),
                &clear_vinyl(),
                &method,
                ink,
                vec![]
            )],
            specs.clone(),
        )
    };
    let uv = one(
        "cfg-uv-white",
        uv_inkjet_method(),
        InkConfiguration::cmyk4w_0(),
    );
    let digital_white = one(
        "cfg-dig-white",
        digital_method(),
        InkConfiguration::cmyk4w_0(),
    );
    let uv_duplex = one(
        "cfg-uv-duplex",
        uv_inkjet_method(),
        InkConfiguration::cmyk4_4(),
    );
    let (cat, rs) = (catalog(), ruleset());
    assert!(configuration_engine::configure(&uv, &cat, &rs).is_ok());
    assert!(configuration_engine::configure(&digital_white, &cat, &rs).is_err());
    assert!(configuration_engine::configure(&uv_duplex, &cat, &rs).is_err());
}

#[tokio::test]
async fn multi_component_booklet_does_not_falsely_reject_cover_weight() {
    let booklet = cmd(
        "cfg-booklet",
        booklet_cat_id(),
        nonempty![
            sel(
                ComponentKey::cover(),
                &art300(),
                &digital_method(),
                InkConfiguration::cmyk4_4(),
                vec![FinishSelection {
                    requested_side: Some(FinishSide::Front),
                    ..FinishSelection::new(matte_lam().id)
                }]
            ),
            sel(
                ComponentKey::body(),
                &art115(),
                &digital_method(),
                InkConfiguration::cmyk4_4(),
                vec![]
            )
        ],
        ProductSpecs {
            binding: Some(BindingSpec {
                method: BindingMethod::SaddleStitch,
                total_pages: 64,
                self_cover: false,
            }),
            ..ProductSpecs::new(
                ProductDimensions::Flat2D {
                    size: Dimension2D::a5(),
                },
                Quantity::unchecked(100),
            )
        },
    );
    let res = service().configure(&booklet).await.unwrap();
    let find = |k: ComponentKey| {
        res.product
            .components
            .iter()
            .find(|c| c.key == k)
            .unwrap()
            .clone()
    };
    let cover = find(ComponentKey::cover());
    let body = find(ComponentKey::body());
    assert!(res.warnings.is_empty());
    // A5 saddle-stitch spread unfolds to 296x210 mm
    assert_eq!(
        cover.geometry.flat_size,
        Dimension2D::unchecked_mm(296, 210)
    );
    // Separate cover = 1 spread per booklet, body = (64 - 4)/4 = 15 spreads per booklet
    assert_eq!(cover.geometry.units_per_product, 1);
    assert_eq!(body.geometry.units_per_product, 15);
    assert!(
        res.product
            .weight
            .as_ref()
            .unwrap()
            .weight_per_product
            .value()
            > Decimal::ZERO
    );
}

#[tokio::test]
async fn tri_fold_dl_brochure_unfolds_to_297x210_and_warns_if_300g_is_unscored() {
    let main = |finishes| {
        nonempty![sel(
            ComponentKey::main(),
            &art300(),
            &digital_method(),
            InkConfiguration::cmyk4_4(),
            finishes
        )]
    };
    let unscored = cmd(
        "cfg-trifold-warn",
        brochure_cat_id(),
        main(vec![]),
        tri_fold(200),
    );
    let scored = cmd(
        "cfg-trifold-ok",
        brochure_cat_id(),
        main(vec![with_params(
            &scoring(),
            FinishParams::Scoring { crease_count: 2 },
        )]),
        tri_fold(200),
    );
    let svc = service();
    let unscored_res = svc.configure(&unscored).await.unwrap();
    let scored_res = svc.configure(&scored).await.unwrap();
    let geom = &unscored_res.product.components.first().geometry;
    assert_eq!(geom.flat_size, Dimension2D::unchecked_mm(297, 210));
    assert!(matches!(
        geom.imposition,
        ImpositionResult::SheetImposition { .. }
    ));
    assert_eq!(
        unscored_res
            .warnings
            .iter()
            .map(|w| w.rule_id.clone())
            .collect::<Vec<_>>(),
        vec![RuleId::unchecked("heavy-fold-recommend-scoring")]
    );
    assert!(scored_res.warnings.is_empty());
}

#[tokio::test]
async fn rollup_combines_roll_stock_main_and_discrete_blank_stand_with_accurate_weight() {
    let main = sel(
        ComponentKey::main(),
        &rollup_film(),
        &uv_inkjet_method(),
        InkConfiguration::cmyk4_0(),
        vec![],
    );
    let specs = ProductSpecs::new(
        ProductDimensions::Flat2D {
            size: Dimension2D::unchecked_mm(850, 2000),
        },
        Quantity::unchecked(2),
    );
    let valid = cmd(
        "cfg-rollup",
        rollup_cat_id(),
        nonempty![
            main.clone(),
            ComponentSelection::unprinted(ComponentKey::stand(), alu_stand().id)
        ],
        specs.clone(),
    );
    let print_on_stand = ConfigureProductCmd {
        components: nonempty![
            main,
            sel(
                ComponentKey::stand(),
                &alu_stand(),
                &uv_inkjet_method(),
                InkConfiguration::cmyk4_0(),
                vec![]
            )
        ],
        ..valid.clone()
    };
    let svc = service();
    let ok = svc.configure(&valid).await.unwrap();
    let fail = svc.configure(&print_on_stand).await;
    let find = |k: ComponentKey| ok.product.components.iter().find(|c| c.key == k).unwrap();
    let main_comp = find(ComponentKey::main());
    let stand_comp = find(ComponentKey::stand());
    // Banner: 0.85 * 2.0 * 220 = 374g; Stand: 2000g -> total per product = 2374g
    let per_unit = ok
        .product
        .weight
        .as_ref()
        .unwrap()
        .weight_per_product
        .value();
    assert!(main_comp.print.is_some());
    assert!(stand_comp.print.is_none());
    assert!(matches!(
        main_comp.geometry.imposition,
        ImpositionResult::RollImposition { .. }
    ));
    assert_eq!(
        stand_comp.geometry.imposition,
        ImpositionResult::DiscreteUnit { total_units: 2 }
    );
    assert_eq!(per_unit, dec!(2374.00));
    assert_eq!(per_unit.to_string(), "2374.00");
    assert_eq!(
        fail,
        Err(CatalogError::UnexpectedPrintSpec {
            key: ComponentKey::stand()
        })
    );
}

#[tokio::test]
async fn canonical_rule_engine_guarantees_parity_between_compatible_finishes_and_configure() {
    let svc = service();
    let digital = digital_method().id;
    let with_none = svc
        .compatible_finishes(
            &brochure_cat_id(),
            &ComponentKey::main(),
            &art300().id,
            Some(&digital),
            &IndexSet::new(),
        )
        .await
        .unwrap();
    let with_matte = svc
        .compatible_finishes(
            &brochure_cat_id(),
            &ComponentKey::main(),
            &art300().id,
            Some(&digital),
            &IndexSet::from([matte_lam().id]),
        )
        .await
        .unwrap();
    let both_lam = svc
        .configure(&cmd(
            "cfg-double-lam",
            brochure_cat_id(),
            nonempty![sel(
                ComponentKey::main(),
                &art300(),
                &digital_method(),
                InkConfiguration::cmyk4_4(),
                vec![
                    FinishSelection::new(matte_lam().id),
                    FinishSelection::new(gloss_lam().id)
                ]
            )],
            tri_fold(100),
        ))
        .await;
    let ids = |fs: &[Finish]| fs.iter().map(|f| f.id.clone()).collect::<IndexSet<_>>();
    assert!(ids(&with_none).contains(&gloss_lam().id));
    assert!(!ids(&with_matte).contains(&gloss_lam().id));
    assert!(ids(&with_matte).contains(&scoring().id));
    assert!(both_lam.is_err());
    // Order follows the template's allowedFinishIds.
    assert_eq!(
        with_none.iter().map(|f| f.id.value()).collect::<Vec<_>>(),
        vec!["matte-lam", "gloss-lam", "scoring", "round-corners"]
    );
}

#[tokio::test]
async fn validates_finish_side_policy_and_param_schema_with_error_accumulation() {
    let bad = cmd(
        "cfg-bad-params",
        brochure_cat_id(),
        nonempty![sel(
            ComponentKey::main(),
            &art300(),
            &digital_method(),
            InkConfiguration::cmyk4_4(),
            vec![
                FinishSelection {
                    requested_side: Some(FinishSide::Back),
                    ..FinishSelection::new(matte_lam().id)
                },
                with_params(
                    &round_corners(),
                    FinishParams::RoundCorners {
                        corner_count: 3,
                        radius_mm: 20
                    }
                )
            ]
        )],
        tri_fold(100),
    );
    let res = service().configure(&bad).await;
    let Err(CatalogError::ConfigurationValidationFailed { errors }) = res else {
        panic!("expected ConfigurationValidationFailed, got {res:?}");
    };
    assert!(errors.len() >= 3);
    // Exact Scala details (toString of sets / values).
    assert_eq!(
        errors.iter().map(CatalogError::message).collect::<Vec<_>>(),
        vec![
            "Invalid finish side for 'matte-lam': Side Back not in allowed set Set(Front, Both)",
            "Invalid finish parameters for 'round-corners': cornerCount 3 not in Set(2, 4)",
            "Invalid finish parameters for 'round-corners': radiusMm 20 not in [3, 10]",
        ]
    );
}

#[tokio::test]
async fn enforces_enabled_disabled_availability() {
    let base = cmd(
        "cfg-avail",
        brochure_cat_id(),
        nonempty![sel(
            ComponentKey::main(),
            &art300(),
            &digital_method(),
            InkConfiguration::cmyk4_0(),
            vec![FinishSelection::new(matte_lam().id)]
        )],
        tri_fold(100),
    );
    let both_lam = ConfigureProductCmd {
        components: nonempty![sel(
            ComponentKey::main(),
            &art300(),
            &digital_method(),
            InkConfiguration::cmyk4_0(),
            vec![
                FinishSelection::new(matte_lam().id),
                FinishSelection::new(gloss_lam().id)
            ]
        )],
        ..base.clone()
    };

    let mut disabled_cat = catalog();
    disabled_cat
        .categories
        .get_mut(&brochure_cat_id())
        .unwrap()
        .enabled = false;
    let mut disabled_mat = catalog();
    disabled_mat
        .materials
        .get_mut(&art300().id)
        .unwrap()
        .enabled = false;
    let mut disabled_fin = catalog();
    disabled_fin
        .finishes
        .get_mut(&matte_lam().id)
        .unwrap()
        .enabled = false;
    let mut disabled_pm = catalog();
    disabled_pm
        .printing_methods
        .get_mut(&digital_method().id)
        .unwrap()
        .enabled = false;
    let mut disabled_rules = ruleset();
    for r in &mut disabled_rules.rules {
        r.enabled = false;
    }

    let rs = ruleset();
    let run = |c: &ProductCatalog, r: &CompatibilityRuleset, cmd: &ConfigureProductCmd| {
        configuration_engine::configure(cmd, c, r).map(|_| ())
    };
    assert_eq!(
        run(&disabled_cat, &rs, &base),
        Err(vec![CatalogError::CategoryDisabled {
            category_id: brochure_cat_id()
        }])
    );
    assert_eq!(
        run(&disabled_mat, &rs, &base),
        Err(vec![CatalogError::MaterialDisabled {
            material_id: art300().id
        }])
    );
    assert_eq!(
        run(&disabled_fin, &rs, &base),
        Err(vec![CatalogError::FinishDisabled {
            finish_id: matte_lam().id
        }])
    );
    assert_eq!(
        run(&disabled_pm, &rs, &base),
        Err(vec![CatalogError::PrintingMethodDisabled {
            method_id: digital_method().id
        }])
    );
    assert!(run(&catalog(), &disabled_rules, &both_lam).is_ok());

    let fin_disabled_svc = service_over(disabled_fin, ruleset());
    let compat = fin_disabled_svc
        .compatible_finishes(
            &brochure_cat_id(),
            &ComponentKey::main(),
            &art300().id,
            Some(&digital_method().id),
            &IndexSet::new(),
        )
        .await
        .unwrap();
    assert!(!compat.iter().any(|f| f.id == matte_lam().id));
    assert!(compat.iter().any(|f| f.id == gloss_lam().id));
}

// ── Admin operations (not covered by a Scala spec; behaviour of CatalogServiceLive) ──

#[tokio::test]
async fn admin_edits_bump_versions_and_guard_references() {
    let svc = crate::memory::service(catalog(), ruleset());
    let next = svc
        .upsert_finish(Finish::new(
            FinishId::unchecked("varnish"),
            LocalizedString::en("Varnish"),
            FinishType::Varnish,
            FinishSidePolicy::NotApplicable {},
        ))
        .await
        .unwrap();
    assert_eq!(next.version.value(), "2026.2");
    assert_eq!(svc.get_catalog().await.finishes.len(), 5);

    let in_use = svc.delete_material(&art300().id).await.unwrap_err();
    assert_eq!(
        in_use.message(),
        "Cannot delete Material 'art-300': still referenced by booklets, brochures"
    );
    assert_eq!(
        svc.delete_finish(&FinishId::unchecked("nope")).await,
        Err(CatalogError::FinishNotFound {
            finish_id: FinishId::unchecked("nope")
        })
    );
    // Faithful to Scala: a referenced printing method is never reported as in use.
    let after = svc
        .delete_printing_method(&uv_inkjet_method().id)
        .await
        .unwrap();
    assert!(!after.printing_methods.contains_key(&uv_inkjet_method().id));
    assert_eq!(after.version.value(), "2026.3");

    let listing = ShowcaseListing {
        category_id: CategoryId::unchecked("missing"),
        group: CatalogGroup::Sheet,
        tagline: LocalizedString::en("t"),
        detailed_description: LocalizedString::en("d"),
        sort_order: 0,
        image_url: None,
        enabled: true,
    };
    assert!(matches!(
        svc.upsert_showcase_listing(listing.clone()).await,
        Err(CatalogError::CategoryNotFound { .. })
    ));
    let with_listing = svc
        .upsert_showcase_listing(ShowcaseListing {
            category_id: brochure_cat_id(),
            ..listing
        })
        .await
        .unwrap();
    assert_eq!(with_listing.showcases.len(), 1);
    let deleted = svc.delete_category(&brochure_cat_id()).await.unwrap();
    assert!(deleted.showcases.is_empty());
    assert!(!deleted.categories.contains_key(&brochure_cat_id()));

    let rs = svc
        .delete_rule(&RuleId::unchecked("saddle-pages"))
        .await
        .unwrap();
    assert_eq!(rs.rules.len(), 3);
    assert_eq!(rs.version.value(), "2026.2");
    assert_eq!(
        svc.delete_rule(&RuleId::unchecked("saddle-pages")).await,
        Err(CatalogError::RuleNotFound {
            rule_id: RuleId::unchecked("saddle-pages")
        })
    );
    let mut changed = ruleset().rules[0].clone();
    changed.enabled = false;
    let rs = svc.upsert_rule(changed.clone()).await.unwrap();
    assert_eq!(rs.rules[0], changed);
    assert_eq!(rs.rules.len(), 3);
}

#[test]
fn bump_version_follows_scala() {
    use crate::core::service_live::bump_version;
    let b = |v: &str| bump_version(&Version::unchecked(v)).value().to_string();
    assert_eq!(b("2026.1"), "2026.2");
    assert_eq!(b("7"), "8");
    assert_eq!(b("v-next"), "v-next.1");
    assert_eq!(b("1.x"), "1.x.1");
}
