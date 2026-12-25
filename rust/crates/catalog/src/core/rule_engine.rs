//! Single canonical compatibility rule evaluator (Scala `RuleEngine.scala`).
//!
//! Used BOTH for full configuration validation (separating `Error` vs `Warning` rules) AND for partial-selection
//! UI option filtering (`is_candidate_finish_compatible`), guaranteeing zero drift between option filtering and
//! final validation.

use indexmap::IndexMap;
use mp_shared::{CategoryId, ComponentKey, Dimension2D, Quantity};
use rust_decimal::Decimal;

use crate::core::Validated;
use crate::{
    BindingPredicate, BindingSpec, CatalogError, CompatibilityRule, CompatibilityRuleset,
    ComponentGeometry, ComponentPredicate, ConfigPredicate, ConfigurationWarning,
    ConfiguredComponent, DimensionPredicate, Finish, FinishSidePolicy, FinishType, FoldPredicate,
    FoldType, ImpositionResult, InkConfiguration, Material, PrintSpec, PrintingMethod, ProcessInk,
    ProductDimensions, ProductSpecs, QuantityPredicate, RuleScope, RuleSeverity, SelectedFinish,
};

pub(crate) struct EvaluationOutcome {
    /// Only `RuleViolation`s.
    pub errors: Vec<CatalogError>,
    pub warnings: Vec<ConfigurationWarning>,
}

impl EvaluationOutcome {
    pub fn into_validated(self) -> Validated<Vec<ConfigurationWarning>> {
        if self.errors.is_empty() {
            Ok(self.warnings)
        } else {
            Err(self.errors)
        }
    }
}

fn in_scope(rule: &CompatibilityRule, category_id: &CategoryId) -> bool {
    match &rule.scope {
        RuleScope::Global {} => true,
        RuleScope::Category { category_id: c } => c == category_id,
    }
}

pub(crate) fn evaluate_all(
    ruleset: &CompatibilityRuleset,
    category_id: &CategoryId,
    components: &[ConfiguredComponent],
    specs: &ProductSpecs,
) -> EvaluationOutcome {
    let mut errors = Vec::new();
    let mut warnings = Vec::new();
    for rule in ruleset
        .rules
        .iter()
        .filter(|r| r.enabled && in_scope(r, category_id))
    {
        let triggered = eval_config(&rule.when, components, Some(specs));
        if !triggered || eval_config(&rule.must_hold, components, Some(specs)) {
            continue;
        }
        match rule.severity {
            RuleSeverity::Error => errors.push(CatalogError::RuleViolation {
                rule_id: rule.id.clone(),
                reason: rule.reason.clone(),
            }),
            RuleSeverity::Warning => warnings.push(ConfigurationWarning {
                rule_id: rule.id.clone(),
                reason: rule.reason.clone(),
            }),
        }
    }
    EvaluationOutcome { errors, warnings }
}

fn dummy_geometry() -> ComponentGeometry {
    let a4 = Dimension2D::a4();
    ComponentGeometry {
        finished_size: a4,
        flat_size: a4,
        units_per_product: 1,
        total_flat_units: 1,
        area_per_unit_sq_m: a4.area_sq_m(),
        perimeter_per_unit_m: a4.perimeter_meters(),
        imposition: ImpositionResult::DiscreteUnit { total_units: 1 },
    }
}

fn applicable_error_rule(rule: &CompatibilityRule, category_id: &CategoryId) -> bool {
    rule.enabled && rule.severity == RuleSeverity::Error && in_scope(rule, category_id)
}

/// Whether adding `candidate` to a partial component selection violates any component-level `Error` rule
/// (without requiring full specs).
pub(crate) fn is_candidate_finish_compatible(
    ruleset: &CompatibilityRuleset,
    category_id: &CategoryId,
    component_key: &ComponentKey,
    material: &Material,
    printing_method: Option<&PrintingMethod>,
    existing_finishes: &[SelectedFinish],
    candidate: &Finish,
) -> bool {
    let candidate_selected = SelectedFinish {
        finish: candidate.clone(),
        applied_side: default_side(&candidate.side_policy),
        params: None,
    };
    let mut finishes = existing_finishes.to_vec();
    finishes.push(candidate_selected);
    let synthetic = [ConfiguredComponent {
        key: component_key.clone(),
        material: material.clone(),
        print: printing_method.map(|pm| PrintSpec {
            printing_method: pm.clone(),
            ink: InkConfiguration::cmyk4_0(),
        }),
        finishes,
        geometry: dummy_geometry(),
    }];

    ruleset
        .rules
        .iter()
        .filter(|rule| {
            applicable_error_rule(rule, category_id)
                && !mentions_spec(&rule.when)
                && !mentions_spec(&rule.must_hold)
                && (printing_method.is_some()
                    || (!mentions_printing(&rule.when) && !mentions_printing(&rule.must_hold)))
        })
        .all(|rule| {
            !eval_config(&rule.when, &synthetic, None)
                || eval_config(&rule.must_hold, &synthetic, None)
        })
}

/// The side a finish gets when none is requested (`Fixed` side / `Selectable` default / none).
pub(crate) fn default_side(policy: &FinishSidePolicy) -> Option<crate::FinishSide> {
    match policy {
        FinishSidePolicy::Fixed { side } => Some(*side),
        FinishSidePolicy::Selectable { default, .. } => Some(*default),
        FinishSidePolicy::NotApplicable {} => None,
    }
}

/// Effective numeric upper bounds for parameterized finishes, the tightest (minimum) cap across all triggered
/// `Error` rules.
pub(crate) fn finish_parameter_limits(
    ruleset: &CompatibilityRuleset,
    category_id: &CategoryId,
    component_key: &ComponentKey,
    material: &Material,
    printing_method: Option<&PrintingMethod>,
) -> IndexMap<FinishType, Decimal> {
    let synthetic = ConfiguredComponent {
        key: component_key.clone(),
        material: material.clone(),
        print: printing_method.map(|pm| PrintSpec {
            printing_method: pm.clone(),
            ink: InkConfiguration::cmyk4_0(),
        }),
        finishes: Vec::new(),
        geometry: dummy_geometry(),
    };
    let comps = std::slice::from_ref(&synthetic);

    let mut acc: IndexMap<FinishType, Decimal> = IndexMap::new();
    for rule in ruleset.rules.iter().filter(|rule| {
        applicable_error_rule(rule, category_id)
            && !mentions_spec(&rule.when)
            && (printing_method.is_some() || !mentions_printing(&rule.when))
    }) {
        let caps = extract_finish_param_caps(&rule.must_hold, &synthetic);
        if caps.is_empty() {
            continue;
        }
        // Trigger check: ignore finish-presence conjuncts in `when` so the cap is discovered *before* the user
        // selects the finish.
        if !eval_config(&strip_finish_presence(&rule.when), comps, None) {
            continue;
        }
        for (ft, cap) in caps {
            let next = match acc.get(&ft) {
                // Scala `existing.min(cap)`: keeps `existing` when <=.
                Some(existing) if *existing <= cap => *existing,
                _ => cap,
            };
            acc.insert(ft, next);
        }
    }
    acc
}

fn extract_finish_param_caps(
    pred: &ConfigPredicate,
    comp: &ConfiguredComponent,
) -> Vec<(FinishType, Decimal)> {
    match pred {
        ConfigPredicate::ForAllComponents { predicate }
        | ConfigPredicate::ExistsComponent { predicate } => {
            extract_finish_param_caps_comp(predicate, comp)
        }
        ConfigPredicate::ForComponent { key, predicate } => {
            if key == &comp.key {
                extract_finish_param_caps_comp(predicate, comp)
            } else {
                Vec::new()
            }
        }
        ConfigPredicate::And { left, right } => {
            let mut v = extract_finish_param_caps(left, comp);
            v.extend(extract_finish_param_caps(right, comp));
            v
        }
        _ => Vec::new(),
    }
}

fn extract_finish_param_caps_comp(
    cp: &ComponentPredicate,
    comp: &ConfiguredComponent,
) -> Vec<(FinishType, Decimal)> {
    match cp {
        ComponentPredicate::FinishParamMax {
            finish_type,
            max_value,
        } => vec![(*finish_type, *max_value)],
        ComponentPredicate::And { left, right } => {
            let mut v = extract_finish_param_caps_comp(left, comp);
            v.extend(extract_finish_param_caps_comp(right, comp));
            v
        }
        ComponentPredicate::Or { left, right } => {
            if let ComponentPredicate::Not { inner: guard } = left.as_ref() {
                if eval_component(&strip_finish_presence_comp(guard), comp) {
                    extract_finish_param_caps_comp(right, comp)
                } else {
                    Vec::new()
                }
            } else if let ComponentPredicate::Not { inner: guard } = right.as_ref() {
                if eval_component(&strip_finish_presence_comp(guard), comp) {
                    extract_finish_param_caps_comp(left, comp)
                } else {
                    Vec::new()
                }
            } else {
                Vec::new()
            }
        }
        _ => Vec::new(),
    }
}

fn strip_finish_presence(pred: &ConfigPredicate) -> ConfigPredicate {
    match pred {
        ConfigPredicate::ForAllComponents { predicate } => ConfigPredicate::ForAllComponents {
            predicate: strip_finish_presence_comp(predicate),
        },
        ConfigPredicate::ExistsComponent { predicate } => ConfigPredicate::ExistsComponent {
            predicate: strip_finish_presence_comp(predicate),
        },
        ConfigPredicate::ForComponent { key, predicate } => ConfigPredicate::ForComponent {
            key: key.clone(),
            predicate: strip_finish_presence_comp(predicate),
        },
        ConfigPredicate::And { left, right } => ConfigPredicate::And {
            left: Box::new(strip_finish_presence(left)),
            right: Box::new(strip_finish_presence(right)),
        },
        other => other.clone(),
    }
}

fn strip_finish_presence_comp(cp: &ComponentPredicate) -> ComponentPredicate {
    match cp {
        ComponentPredicate::HasFinish { .. } | ComponentPredicate::HasFinishType { .. } => {
            ComponentPredicate::AnyComponent {}
        }
        ComponentPredicate::And { left, right } => ComponentPredicate::And {
            left: Box::new(strip_finish_presence_comp(left)),
            right: Box::new(strip_finish_presence_comp(right)),
        },
        other => other.clone(),
    }
}

fn eval_config(
    pred: &ConfigPredicate,
    components: &[ConfiguredComponent],
    specs: Option<&ProductSpecs>,
) -> bool {
    match pred {
        ConfigPredicate::Always {} => true,
        ConfigPredicate::ForAllComponents { predicate } => {
            components.iter().all(|c| eval_component(predicate, c))
        }
        ConfigPredicate::ExistsComponent { predicate } => {
            components.iter().any(|c| eval_component(predicate, c))
        }
        ConfigPredicate::ForComponent { key, predicate } => components
            .iter()
            .find(|c| &c.key == key)
            .is_some_and(|c| eval_component(predicate, c)),
        ConfigPredicate::DimensionCheck { predicate } => {
            specs.is_none_or(|s| eval_dimension(predicate, &s.dimensions))
        }
        ConfigPredicate::QuantityCheck { predicate } => {
            specs.is_none_or(|s| eval_quantity(predicate, s.quantity))
        }
        ConfigPredicate::BindingCheck { predicate } => {
            specs.is_none_or(|s| eval_binding(predicate, s.binding.as_ref()))
        }
        ConfigPredicate::FoldCheck { predicate } => {
            specs.is_none_or(|s| eval_fold(predicate, s.dimensions.fold_type_opt()))
        }
        ConfigPredicate::And { left, right } => {
            eval_config(left, components, specs) && eval_config(right, components, specs)
        }
        ConfigPredicate::Or { left, right } => {
            eval_config(left, components, specs) || eval_config(right, components, specs)
        }
        ConfigPredicate::Not { inner } => !eval_config(inner, components, specs),
    }
}

fn eval_component(pred: &ComponentPredicate, comp: &ConfiguredComponent) -> bool {
    use ComponentPredicate as P;
    match pred {
        P::AnyComponent {} => true,
        P::KeyIs { key } => &comp.key == key,
        P::MaterialIs { material_id } => &comp.material.id == material_id,
        P::MaterialFamilyIs { family } => comp.material.family == *family,
        P::SurfaceCoatingIs { coating } => comp.material.surface_coating == *coating,
        P::HasMaterialProperty { property } => comp.material.properties.contains(property),
        P::MinGrammage { min_gsm } => comp
            .material
            .weight
            .grammage_gsm()
            .is_some_and(|g| g >= *min_gsm),
        P::MaxGrammage { max_gsm } => comp
            .material
            .weight
            .grammage_gsm()
            .is_some_and(|g| g <= *max_gsm),
        P::HasFinish { finish_id } => comp.finishes.iter().any(|f| f.id() == finish_id),
        P::HasFinishType { finish_type } => comp
            .finishes
            .iter()
            .any(|f| f.finish_type() == *finish_type),
        P::FinishCategoryCountAtMost {
            category,
            max_count,
        } => {
            comp.finishes
                .iter()
                .filter(|f| f.finish_type().category() == *category)
                .count() as i64
                <= *max_count as i64
        }
        P::FinishParamMax {
            finish_type,
            max_value,
        } => comp
            .finishes
            .iter()
            .filter(|f| f.finish_type() == *finish_type)
            .all(|f| {
                f.params
                    .as_ref()
                    .and_then(|p| p.numeric_metric())
                    .is_none_or(|v| v <= *max_value)
            }),
        P::HasPrintingProcess { process_type } => comp
            .print
            .as_ref()
            .is_some_and(|ps| ps.printing_method.process_type == *process_type),
        P::HasPrintingMethod { method_id } => comp
            .print
            .as_ref()
            .is_some_and(|ps| &ps.printing_method.id == method_id),
        P::AllowedProcessInks { inks } => comp.print.as_ref().is_none_or(|ps| {
            let ok = |p: ProcessInk| p == ProcessInk::None {} || inks.contains(&p);
            ok(ps.ink.front.process) && ok(ps.ink.back.process)
        }),
        P::HasSpecialInk { ink } => comp
            .print
            .as_ref()
            .is_some_and(|ps| ps.ink.all_special_inks().contains(ink)),
        P::MaxColorsPerSide { max } => comp
            .print
            .as_ref()
            .is_none_or(|ps| ps.ink.max_channels_per_side() <= *max),
        P::IsSingleSided {} => comp
            .print
            .as_ref()
            .is_none_or(|ps| ps.ink.is_single_sided()),
        P::IsPrintable {} => comp.print.is_some(),
        P::And { left, right } => eval_component(left, comp) && eval_component(right, comp),
        P::Or { left, right } => eval_component(left, comp) || eval_component(right, comp),
        P::Not { inner } => !eval_component(inner, comp),
    }
}

fn eval_dimension(pred: &DimensionPredicate, dims: &ProductDimensions) -> bool {
    let bx = dims.finished_bounding_box();
    match pred {
        DimensionPredicate::MinSize {
            min_width,
            min_height,
        } => bx.width >= *min_width && bx.height >= *min_height,
        DimensionPredicate::MaxSize {
            max_width,
            max_height,
        } => bx.width <= *max_width && bx.height <= *max_height,
        DimensionPredicate::IsSquare {} => bx.is_square(),
        DimensionPredicate::AllowedExactSizes { sizes } => {
            sizes.contains(&bx) || sizes.contains(&bx.rotated())
        }
    }
}

fn eval_quantity(pred: &QuantityPredicate, qty: Quantity) -> bool {
    match pred {
        QuantityPredicate::MinQuantity { min } => qty.value() >= *min,
        QuantityPredicate::MaxQuantity { max } => qty.value() <= *max,
    }
}

fn eval_binding(pred: &BindingPredicate, binding: Option<&BindingSpec>) -> bool {
    match pred {
        BindingPredicate::AllowedMethods { methods } => {
            binding.is_none_or(|b| methods.contains(&b.method))
        }
        BindingPredicate::MethodIn { methods } => {
            binding.is_some_and(|b| methods.contains(&b.method))
        }
        BindingPredicate::MinPages { min } => binding.is_none_or(|b| b.total_pages >= *min),
        BindingPredicate::MaxPages { max } => binding.is_none_or(|b| b.total_pages <= *max),
        BindingPredicate::PagesDivisibleBy { divisor } => {
            binding.is_none_or(|b| *divisor > 0 && b.total_pages % *divisor == 0)
        }
    }
}

fn eval_fold(pred: &FoldPredicate, fold: Option<FoldType>) -> bool {
    match pred {
        FoldPredicate::AllowedFolds { folds } => fold.is_none_or(|f| folds.contains(&f)),
        FoldPredicate::FoldIs { fold: ft } => fold == Some(*ft),
    }
}

fn mentions_spec(p: &ConfigPredicate) -> bool {
    match p {
        ConfigPredicate::DimensionCheck { .. }
        | ConfigPredicate::QuantityCheck { .. }
        | ConfigPredicate::BindingCheck { .. }
        | ConfigPredicate::FoldCheck { .. } => true,
        ConfigPredicate::And { left, right } | ConfigPredicate::Or { left, right } => {
            mentions_spec(left) || mentions_spec(right)
        }
        ConfigPredicate::Not { inner } => mentions_spec(inner),
        _ => false,
    }
}

fn mentions_printing(p: &ConfigPredicate) -> bool {
    match p {
        ConfigPredicate::ForAllComponents { predicate }
        | ConfigPredicate::ExistsComponent { predicate }
        | ConfigPredicate::ForComponent { predicate, .. } => mentions_printing_comp(predicate),
        ConfigPredicate::And { left, right } | ConfigPredicate::Or { left, right } => {
            mentions_printing(left) || mentions_printing(right)
        }
        ConfigPredicate::Not { inner } => mentions_printing(inner),
        _ => false,
    }
}

fn mentions_printing_comp(p: &ComponentPredicate) -> bool {
    use ComponentPredicate as P;
    match p {
        P::HasPrintingProcess { .. }
        | P::HasPrintingMethod { .. }
        | P::AllowedProcessInks { .. }
        | P::HasSpecialInk { .. }
        | P::MaxColorsPerSide { .. }
        | P::IsSingleSided {} => true,
        P::And { left, right } | P::Or { left, right } => {
            mentions_printing_comp(left) || mentions_printing_comp(right)
        }
        P::Not { inner } => mentions_printing_comp(inner),
        _ => false,
    }
}
