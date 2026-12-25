//! Port of `CartLineConfigurationRoundTripSpec`: a frozen cart-line product must translate back into a
//! configuration that reproduces it exactly, otherwise "Edit" / "Copy as alternative" in the cart would silently
//! change what the customer ordered.

use mp_catalog::{ConfigurationId, InkConfiguration, ProcessInk, SideInk, SpecialInk};
use mp_storefront::translators::{
    from_ink_snapshot, preset_to_configure_cmd, to_configure_cmd, to_ink_snapshot,
    to_product_snapshot,
};
use pretty_assertions::assert_eq;

#[tokio::test]
async fn every_sample_preset_survives_snapshot_configuration_snapshot_unchanged() {
    let catalog_service = mp_catalog::memory::service(mp_seed::catalog(), mp_seed::ruleset());
    let catalog = catalog_service.get_catalog().await;
    let mut categories: Vec<_> = catalog.categories.values().collect();
    categories.sort_by(|a, b| a.id.value().cmp(b.id.value()));
    let mut flat = Vec::new();
    for cat in categories {
        for preset in &cat.presets {
            let cmd = preset_to_configure_cmd(
                ConfigurationId::unchecked("cfg-a"),
                cat.id.clone(),
                preset,
                None,
            );
            let first = catalog_service.configure(&cmd).await.unwrap();
            let snapshot = to_product_snapshot(&first.product, None);
            let back = to_configure_cmd(
                ConfigurationId::unchecked("cfg-b"),
                &snapshot,
                first.product.specs.quantity,
                first.product.specs.version_count,
            );
            let second = catalog_service.configure(&back).await.unwrap();
            flat.push((
                preset.id.clone(),
                snapshot,
                to_product_snapshot(&second.product, None),
            ));
        }
    }
    assert!(flat.len() >= 20);
    for (preset_id, original, reopened) in flat {
        assert_eq!(
            original,
            reopened,
            "preset {} changed when re-opened",
            preset_id.value()
        );
    }
}

#[test]
fn ink_keeps_cmyk_and_spot_colours_apart_even_though_both_notate_as_4() {
    let pms4 = InkConfiguration::new(SideInk::pms(4), SideInk::blank());
    let cmyk = InkConfiguration::cmyk4_0();
    let snap_pms = to_ink_snapshot(&pms4);
    let snap_cmyk = to_ink_snapshot(&cmyk);
    assert!(snap_pms.notation() == "4/0" && snap_cmyk.notation() == "4/0");
    assert_eq!(from_ink_snapshot(&snap_pms), pms4);
    assert_eq!(from_ink_snapshot(&snap_cmyk), cmyk);
    let special = InkConfiguration::new(
        SideInk::cmyk_white(),
        SideInk {
            special_inks: mp_catalog::IndexSet::from([SpecialInk::MetallicGold]),
            ..SideInk::new(ProcessInk::CMYK {})
        },
    );
    assert_eq!(to_ink_snapshot(&special).notation(), special.notation());
    assert_eq!(from_ink_snapshot(&to_ink_snapshot(&special)), special);
}
