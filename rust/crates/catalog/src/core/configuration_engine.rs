//! Pure error-accumulating product configurator (Scala `ConfigurationEngine.scala`).
//!
//! Resolves catalog references, validates structural membership, finish side policies, finish parameter schemas,
//! per-component printing capabilities, stock imposition, and compatibility rules — returning ALL errors together
//! (in the Scala `Validation` order).

use indexmap::IndexSet;
use mp_shared::{ComponentKey, NonEmptyVec, validate_all};

use crate::core::{Validated, geometry_resolver, rule_engine};
use crate::scala_fmt::ScalaShow;
use crate::{
    CatalogError, CompatibilityRuleset, ComponentSelection, ComponentTemplate, ConfigurationResult,
    ConfigureProductCmd, ConfiguredComponent, ConfiguredProduct, Finish, FinishParamSchema,
    FinishParams, FinishSelection, FinishSide, FinishSidePolicy, Material, PrintSpec,
    ProductCatalog, ProductCategory, ProductSpecs, SelectedFinish,
};

/// Collects the errors of several independent validations (Scala `zipPar` / `validateWith`).
#[derive(Default)]
struct Errors(Vec<CatalogError>);

impl Errors {
    fn take<A>(&mut self, v: Validated<A>) -> Option<A> {
        match v {
            Ok(a) => Some(a),
            Err(es) => {
                self.0.extend(es);
                None
            }
        }
    }
    fn push(&mut self, e: CatalogError) {
        self.0.push(e);
    }
    fn into_result(self) -> Validated<()> {
        if self.0.is_empty() {
            Ok(())
        } else {
            Err(self.0)
        }
    }
}

fn fail<A>(e: CatalogError) -> Validated<A> {
    Err(vec![e])
}

pub(crate) fn configure(
    cmd: &ConfigureProductCmd,
    catalog: &ProductCatalog,
    ruleset: &CompatibilityRuleset,
) -> Validated<ConfigurationResult> {
    let category = match catalog.categories.get(&cmd.category_id) {
        Some(c) if c.enabled => c,
        Some(_) => {
            return fail(CatalogError::CategoryDisabled {
                category_id: cmd.category_id.clone(),
            });
        }
        None => {
            return fail(CatalogError::CategoryNotFound {
                category_id: cmd.category_id.clone(),
            });
        }
    };

    let configured_components = validate_all!(
        _dup = check_no_duplicates(&cmd.components),
        _roles = check_component_roles(category, &cmd.components),
        _specs = check_spec_requirements(category, &cmd.specs),
        comps = resolve_components(category, &cmd.components, &cmd.specs, catalog)
        => comps
    )?;

    let outcome =
        rule_engine::evaluate_all(ruleset, &category.id, &configured_components, &cmd.specs);
    let warnings = outcome.into_validated()?;
    let weight = geometry_resolver::compute_weight(&configured_components, cmd.specs.quantity);
    Ok(ConfigurationResult {
        product: ConfiguredProduct {
            id: cmd.configuration_id.clone(),
            catalog_version: catalog.version.clone(),
            ruleset_version: ruleset.version.clone(),
            category_id: category.id.clone(),
            category_name: category.name.clone(),
            components: configured_components,
            specs: cmd.specs.clone(),
            weight,
        },
        warnings,
    })
}

/// Keys selected more than once, in first-occurrence order (Scala: the order of a `groupBy` hash map).
fn check_no_duplicates(selections: &NonEmptyVec<ComponentSelection>) -> Validated<()> {
    let mut errors = Errors::default();
    let mut seen: IndexSet<&ComponentKey> = IndexSet::new();
    let mut reported: IndexSet<&ComponentKey> = IndexSet::new();
    for sel in selections.iter() {
        if !seen.insert(&sel.key) && reported.insert(&sel.key) {
            errors.push(CatalogError::DuplicateComponent {
                key: sel.key.clone(),
            });
        }
    }
    errors.into_result()
}

fn check_component_roles(
    category: &ProductCategory,
    selections: &NonEmptyVec<ComponentSelection>,
) -> Validated<()> {
    let expected: IndexSet<&ComponentKey> = category.components.iter().map(|t| &t.key).collect();
    let required: IndexSet<&ComponentKey> = category
        .components
        .iter()
        .filter(|t| t.required)
        .map(|t| &t.key)
        .collect();
    let actual: IndexSet<&ComponentKey> = selections.iter().map(|s| &s.key).collect();

    let mut errors = Errors::default();
    for k in required.iter().filter(|k| !actual.contains(**k)) {
        errors.push(CatalogError::MissingRequiredComponent {
            category_id: category.id.clone(),
            key: (*k).clone(),
        });
    }
    for k in actual.iter().filter(|k| !expected.contains(**k)) {
        errors.push(CatalogError::UnexpectedComponent {
            category_id: category.id.clone(),
            key: (*k).clone(),
        });
    }
    errors.into_result()
}

fn check_spec_requirements(category: &ProductCategory, specs: &ProductSpecs) -> Validated<()> {
    let reqs = &category.spec_requirements;
    let mut errors = Errors::default();
    let mut missing = |cond: bool, name: &str| {
        if cond {
            errors.push(CatalogError::MissingRequiredSpecification {
                category_id: category.id.clone(),
                spec_name: name.to_string(),
            });
        }
    };
    missing(
        reqs.requires_folded_dimensions && specs.dimensions.fold_type_opt().is_none(),
        "Folded2D dimensions",
    );
    missing(
        reqs.requires_binding && specs.binding.is_none(),
        "BindingSpec",
    );
    missing(
        reqs.requires_orientation && specs.orientation.is_none(),
        "Orientation",
    );
    errors.into_result()
}

fn resolve_components(
    category: &ProductCategory,
    selections: &NonEmptyVec<ComponentSelection>,
    specs: &ProductSpecs,
    catalog: &ProductCatalog,
) -> Validated<NonEmptyVec<ConfiguredComponent>> {
    let mut errors = Errors::default();
    let mut resolved = Vec::with_capacity(selections.len());
    for sel in selections.iter() {
        if let Some(c) = errors.take(resolve_single_component(category, sel, specs, catalog)) {
            resolved.push(c);
        }
    }
    errors.into_result()?;
    NonEmptyVec::from_vec(resolved).ok_or_else(|| {
        vec![CatalogError::MissingRequiredComponent {
            category_id: category.id.clone(),
            key: ComponentKey::main(),
        }]
    })
}

fn resolve_single_component(
    category: &ProductCategory,
    sel: &ComponentSelection,
    specs: &ProductSpecs,
    catalog: &ProductCatalog,
) -> Validated<ConfiguredComponent> {
    let Some(template) = category.template_for(&sel.key) else {
        return fail(CatalogError::UnexpectedComponent {
            category_id: category.id.clone(),
            key: sel.key.clone(),
        });
    };

    let material_v: Validated<&Material> = match catalog.materials.get(&sel.material_id) {
        None => fail(CatalogError::MaterialNotFound {
            material_id: sel.material_id.clone(),
        }),
        Some(mat) if !mat.enabled => fail(CatalogError::MaterialDisabled {
            material_id: mat.id.clone(),
        }),
        Some(mat) if template.allowed_material_ids.contains(&mat.id) => Ok(mat),
        Some(mat) => fail(CatalogError::MaterialNotAllowed {
            category_id: category.id.clone(),
            key: sel.key.clone(),
            material_id: mat.id.clone(),
        }),
    };

    let (material, print, finishes) = validate_all!(
        mat = material_v,
        print = resolve_print_spec(category, template, sel, catalog),
        fins = resolve_finishes(category, template, &sel.finishes, catalog)
        => (mat, print, fins)
    )?;

    let geometry = geometry_resolver::resolve_component_geometry(
        &sel.key,
        material,
        template.printable,
        specs,
    )?;
    Ok(ConfiguredComponent {
        key: sel.key.clone(),
        material: material.clone(),
        print,
        finishes,
        geometry,
    })
}

fn resolve_print_spec(
    category: &ProductCategory,
    template: &ComponentTemplate,
    sel: &ComponentSelection,
    catalog: &ProductCatalog,
) -> Validated<Option<PrintSpec>> {
    if !template.printable {
        return if sel.printing_method_id.is_some() || sel.ink_configuration.is_some() {
            fail(CatalogError::UnexpectedPrintSpec {
                key: sel.key.clone(),
            })
        } else {
            Ok(None)
        };
    }
    let (Some(pm_id), Some(ink)) = (&sel.printing_method_id, &sel.ink_configuration) else {
        return fail(CatalogError::MissingPrintSpec {
            key: sel.key.clone(),
        });
    };
    let pm = match catalog.printing_methods.get(pm_id) {
        None => {
            return fail(CatalogError::PrintingMethodNotFound {
                method_id: pm_id.clone(),
            });
        }
        Some(pm) if !pm.enabled => {
            return fail(CatalogError::PrintingMethodDisabled {
                method_id: pm.id.clone(),
            });
        }
        Some(pm) => pm,
    };

    let mut errors = Errors::default();
    let allowed_methods = template
        .allowed_printing_method_ids
        .as_ref()
        .unwrap_or(&category.allowed_printing_method_ids);
    if !allowed_methods.is_empty() && !allowed_methods.contains(&pm.id) {
        errors.push(CatalogError::PrintingMethodNotAllowed {
            category_id: category.id.clone(),
            key: sel.key.clone(),
            method_id: pm.id.clone(),
        });
    }
    if let Some(max) = pm.max_colors_per_side
        && ink.max_channels_per_side() > max
    {
        errors.push(CatalogError::InkExceedsMethodColorLimit {
            method_id: pm.id.clone(),
            key: sel.key.clone(),
            actual: ink.max_channels_per_side(),
            max_allowed: max,
        });
    }
    if ink.is_double_sided() && !pm.supports_double_sided {
        errors.push(CatalogError::DoubleSidedNotSupported {
            method_id: pm.id.clone(),
            key: sel.key.clone(),
        });
    }
    for unsupported in ink
        .all_special_inks()
        .into_iter()
        .filter(|i| !pm.supported_special_inks.contains(i))
    {
        errors.push(CatalogError::UnsupportedSpecialInk {
            method_id: pm.id.clone(),
            key: sel.key.clone(),
            ink: unsupported,
        });
    }
    errors.into_result()?;
    Ok(Some(PrintSpec {
        printing_method: pm.clone(),
        ink: ink.clone(),
    }))
}

fn resolve_finishes(
    category: &ProductCategory,
    template: &ComponentTemplate,
    selections: &[FinishSelection],
    catalog: &ProductCatalog,
) -> Validated<Vec<SelectedFinish>> {
    let mut errors = Errors::default();
    let mut resolved = Vec::with_capacity(selections.len());
    for fs in selections {
        let fin_v: Validated<SelectedFinish> = match catalog.finishes.get(&fs.finish_id) {
            None => fail(CatalogError::FinishNotFound {
                finish_id: fs.finish_id.clone(),
            }),
            Some(finish) if !finish.enabled => fail(CatalogError::FinishDisabled {
                finish_id: finish.id.clone(),
            }),
            Some(finish) => {
                let allowed_v: Validated<()> = if template.allowed_finish_ids.contains(&finish.id) {
                    Ok(())
                } else {
                    fail(CatalogError::FinishNotAllowed {
                        category_id: category.id.clone(),
                        key: template.key.clone(),
                        finish_id: finish.id.clone(),
                    })
                };
                validate_all!(
                    _allowed = allowed_v,
                    side = resolve_finish_side(finish, fs.requested_side),
                    params = validate_finish_params(finish, fs.params.as_ref())
                    => SelectedFinish { finish: finish.clone(), applied_side: side, params }
                )
            }
        };
        if let Some(f) = errors.take(fin_v) {
            resolved.push(f);
        }
    }
    errors.into_result()?;
    Ok(resolved)
}

fn invalid_side(finish: &Finish, detail: String) -> CatalogError {
    CatalogError::InvalidFinishSide {
        finish_id: finish.id.clone(),
        detail,
    }
}

fn invalid_params(finish: &Finish, detail: String) -> CatalogError {
    CatalogError::InvalidFinishParameters {
        finish_id: finish.id.clone(),
        detail,
    }
}

fn resolve_finish_side(
    finish: &Finish,
    requested: Option<FinishSide>,
) -> Validated<Option<FinishSide>> {
    match &finish.side_policy {
        FinishSidePolicy::NotApplicable {} => match requested {
            None => Ok(None),
            Some(s) => fail(invalid_side(
                finish,
                format!("Finish does not accept a side ({s})"),
            )),
        },
        FinishSidePolicy::Fixed { side: fixed } => match requested {
            None => Ok(Some(*fixed)),
            Some(s) if s == *fixed => Ok(Some(*fixed)),
            Some(s) => fail(invalid_side(
                finish,
                format!("Side is fixed to {fixed}, got {s}"),
            )),
        },
        FinishSidePolicy::Selectable { allowed, default } => {
            let chosen = requested.unwrap_or(*default);
            if allowed.contains(&chosen) {
                Ok(Some(chosen))
            } else {
                fail(invalid_side(
                    finish,
                    format!("Side {chosen} not in allowed set {}", allowed.show()),
                ))
            }
        }
    }
}

fn validate_finish_params(
    finish: &Finish,
    params: Option<&FinishParams>,
) -> Validated<Option<FinishParams>> {
    use FinishParamSchema as S;
    use FinishParams as P;
    let schema = &finish.param_schema;
    let Some(p) = params else {
        return match schema {
            S::NoParams {} => Ok(None),
            _ => fail(invalid_params(
                finish,
                format!("Missing required parameters for schema {}", schema.show()),
            )),
        };
    };
    let ok = || Ok(Some(p.clone()));
    match (schema, p) {
        (S::NoParams {}, _) => fail(invalid_params(
            finish,
            format!("Finish accepts no parameters, got {}", p.show()),
        )),
        (
            S::RoundCornersSchema {
                allowed_corner_counts,
                min_radius_mm,
                max_radius_mm,
            },
            P::RoundCorners {
                corner_count,
                radius_mm,
            },
        ) => {
            let mut errors = Errors::default();
            if !allowed_corner_counts.contains(corner_count) {
                errors.push(invalid_params(
                    finish,
                    format!(
                        "cornerCount {corner_count} not in {}",
                        allowed_corner_counts.show()
                    ),
                ));
            }
            if !(radius_mm >= min_radius_mm && radius_mm <= max_radius_mm) {
                errors.push(invalid_params(
                    finish,
                    format!("radiusMm {radius_mm} not in [{min_radius_mm}, {max_radius_mm}]"),
                ));
            }
            errors.into_result()?;
            ok()
        }
        (S::FoilColorSchema { allowed_colors }, P::FoilStamping { color }) => {
            if allowed_colors.contains(color) {
                ok()
            } else {
                fail(invalid_params(
                    finish,
                    format!("Foil color {color} not in {}", allowed_colors.show()),
                ))
            }
        }
        (
            S::GrommetSpacingSchema {
                allowed_spacings_mm,
            },
            P::Grommets { spacing_mm },
        ) => {
            if allowed_spacings_mm.contains(spacing_mm) {
                ok()
            } else {
                fail(invalid_params(
                    finish,
                    format!(
                        "Grommet spacing {spacing_mm}mm not in {}",
                        allowed_spacings_mm.show()
                    ),
                ))
            }
        }
        (
            S::PerforationSchema {
                min_pitch_mm,
                max_pitch_mm,
            },
            P::Perforation { pitch_mm },
        ) => {
            if pitch_mm >= min_pitch_mm && pitch_mm <= max_pitch_mm {
                ok()
            } else {
                fail(invalid_params(
                    finish,
                    format!(
                        "Perforation pitch {pitch_mm}mm not in [{min_pitch_mm}, {max_pitch_mm}]"
                    ),
                ))
            }
        }
        (
            S::LinearLengthSchema {
                min_meters,
                max_meters,
            },
            P::LinearLength { length_meters },
        ) => {
            if length_meters >= min_meters && length_meters <= max_meters {
                ok()
            } else {
                fail(invalid_params(
                    finish,
                    format!(
                        "Length {}m not in [{}, {}]",
                        length_meters.show(),
                        min_meters.show(),
                        max_meters.show()
                    ),
                ))
            }
        }
        (
            S::CreaseCountSchema {
                min_creases,
                max_creases,
            },
            P::Scoring { crease_count },
        ) => {
            if crease_count >= min_creases && crease_count <= max_creases {
                ok()
            } else {
                fail(invalid_params(
                    finish,
                    format!("Crease count {crease_count} not in [{min_creases}, {max_creases}]"),
                ))
            }
        }
        (schema, wrong) => fail(invalid_params(
            finish,
            format!(
                "Parameter {} does not match schema {}",
                wrong.show(),
                schema.show()
            ),
        )),
    }
}
