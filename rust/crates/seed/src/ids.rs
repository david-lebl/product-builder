//! Well-known ids of the seed data (Scala `SampleCatalog.*Id`, `SamplePricelist.*Id`, `SampleAgreements.*Id`), as
//! typed-id constructors: `ids::business_cards()` = Scala `SampleCatalog.businessCardsId`.

use mp_shared::{CategoryId, CustomerId, FinishId, MaterialId, PrintingMethodId, StockFormatId};

/// `SamplePricelist.pricelistUsdId`.
pub const PRICELIST_USD: &str = "pl-usd-standard";
/// `SamplePricelist.pricelistCzkId`.
pub const PRICELIST_CZK: &str = "pl-czk-unit";
/// `SamplePricelist.pricelistCzkSheetId`.
pub const PRICELIST_CZK_SHEET: &str = "pl-czk-sheet";

macro_rules! ids {
    ($ty:ident { $($(#[$m:meta])* $name:ident = $raw:literal),+ $(,)? }) => {
        $( $(#[$m])* pub fn $name() -> $ty { $ty::unchecked($raw) } )+
    };
}

ids!(StockFormatId {
    /// `sra3FormatId`
    sra3_format = "fmt-sra3",
    /// `b2FormatId`
    b2_format = "fmt-b2",
    /// `roll1600FormatId`
    roll1600_format = "fmt-roll-1600",
});

ids!(MaterialId {
    /// `coated300gsmId`
    coated300gsm = "mat-coated-300gsm",
    /// `uncoatedBondId`
    uncoated_bond = "mat-uncoated-bond",
    /// `kraftId`
    kraft = "mat-kraft",
    /// `vinylId`
    vinyl = "mat-vinyl",
    /// `pvc510gId`
    pvc510g = "mat-pvc-510g",
    /// `corrugatedId`
    corrugated = "mat-corrugated",
    /// `coatedSilk250gsmId`
    coated_silk250gsm = "mat-coated-silk-250gsm",
    /// `yupoId`
    yupo = "mat-yupo",
    /// `adhesiveStockId`
    adhesive_stock = "mat-adhesive-stock",
    /// `clearVinylId`
    clear_vinyl = "mat-clear-vinyl",
    /// `cottonId`
    cotton = "mat-cotton",
    /// `coatedGlossy90gsmId`
    coated_glossy90gsm = "mat-coated-glossy-90gsm",
    /// `coatedGlossy115gsmId`
    coated_glossy115gsm = "mat-coated-glossy-115gsm",
    /// `coatedGlossy130gsmId`
    coated_glossy130gsm = "mat-coated-glossy-130gsm",
    /// `coatedGlossy150gsmId`
    coated_glossy150gsm = "mat-coated-glossy-150gsm",
    /// `coatedGlossy170gsmId`
    coated_glossy170gsm = "mat-coated-glossy-170gsm",
    /// `coatedGlossy200gsmId`
    coated_glossy200gsm = "mat-coated-glossy-200gsm",
    /// `coatedGlossy250gsmId`
    coated_glossy250gsm = "mat-coated-glossy-250gsm",
    /// `coatedGlossy350gsmId`
    coated_glossy350gsm = "mat-coated-glossy-350gsm",
    /// `coatedMatte90gsmId`
    coated_matte90gsm = "mat-coated-matte-90gsm",
    /// `coatedMatte115gsmId`
    coated_matte115gsm = "mat-coated-matte-115gsm",
    /// `coatedMatte130gsmId`
    coated_matte130gsm = "mat-coated-matte-130gsm",
    /// `coatedMatte150gsmId`
    coated_matte150gsm = "mat-coated-matte-150gsm",
    /// `coatedMatte170gsmId`
    coated_matte170gsm = "mat-coated-matte-170gsm",
    /// `coatedMatte200gsmId`
    coated_matte200gsm = "mat-coated-matte-200gsm",
    /// `coatedMatte250gsmId`
    coated_matte250gsm = "mat-coated-matte-250gsm",
    /// `coatedMatte300gsmId`
    coated_matte300gsm = "mat-coated-matte-300gsm",
    /// `coatedMatte350gsmId`
    coated_matte350gsm = "mat-coated-matte-350gsm",
    /// `rollUpBannerFilmId`
    roll_up_banner_film = "mat-rollup-banner-film",
    /// `rollUpStandEconomyId`
    roll_up_stand_economy = "mat-rollup-stand-economy",
    /// `rollUpStandPremiumId`
    roll_up_stand_premium = "mat-rollup-stand-premium",
    /// `cottonTshirt150Id`
    cotton_tshirt150 = "mat-cotton-tshirt-150",
    /// `cottonTshirt180Id`
    cotton_tshirt180 = "mat-cotton-tshirt-180",
    /// `polyesterTshirtId`
    polyester_tshirt = "mat-polyester-tshirt",
    /// `cottonPolyBlendId`
    cotton_poly_blend = "mat-cotton-poly-blend",
    /// `organicCottonTshirtId`
    organic_cotton_tshirt = "mat-organic-cotton-tshirt",
    /// `cottonCanvasBagId`
    cotton_canvas_bag = "mat-cotton-canvas-bag",
    /// `organicCottonBagId`
    organic_cotton_bag = "mat-organic-cotton-bag",
    /// `recycledPetBagId`
    recycled_pet_bag = "mat-recycled-pet-bag",
    /// `juteBagId`
    jute_bag = "mat-jute-bag",
    /// `nonWovenPpBagId`
    non_woven_pp_bag = "mat-non-woven-pp-bag",
    /// `tinplateBadgeId`
    tinplate_badge = "mat-tinplate-badge",
    /// `acrylicBadgeId`
    acrylic_badge = "mat-acrylic-badge",
    /// `woodenBadgeId`
    wooden_badge = "mat-wooden-badge",
    /// `ceramicMugWhiteId`
    ceramic_mug_white = "mat-ceramic-mug-white",
    /// `ceramicMugColoredId`
    ceramic_mug_colored = "mat-ceramic-mug-colored",
    /// `magicMugId`
    magic_mug = "mat-magic-mug",
    /// `stainlessTravelMugId`
    stainless_travel_mug = "mat-stainless-travel-mug",
    /// `enamelMugId`
    enamel_mug = "mat-enamel-mug",
    /// `glassMugId`
    glass_mug = "mat-glass-mug",
});

ids!(PrintingMethodId {
    /// `offsetId`
    offset = "pm-offset",
    /// `digitalId`
    digital = "pm-digital",
    /// `uvInkjetId`
    uv_inkjet = "pm-uv-inkjet",
    /// `letterpressId`
    letterpress = "pm-letterpress",
    /// `solventInkjetId`
    solvent_inkjet = "pm-solvent-inkjet",
    /// `epson8ColorId`
    epson8_color = "pm-epson-8color",
    /// `screenPrintId`
    screen_print = "pm-screen-print",
    /// `dtgId`
    dtg = "pm-dtg",
    /// `sublimationId`
    sublimation = "pm-sublimation",
});

ids!(FinishId {
    /// `matteLaminationId`
    matte_lamination = "fin-matte-lamination",
    /// `glossLaminationId`
    gloss_lamination = "fin-gloss-lamination",
    /// `uvCoatingId`
    uv_coating = "fin-uv-coating",
    /// `embossingId`
    embossing = "fin-embossing",
    /// `foilStampingId`
    foil_stamping = "fin-foil-stamping",
    /// `dieCutId`
    die_cut = "fin-die-cut",
    /// `varnishId`
    varnish = "fin-varnish",
    /// `softTouchCoatingId`
    soft_touch_coating = "fin-soft-touch",
    /// `aqueousCoatingId`
    aqueous_coating = "fin-aqueous-coating",
    /// `debossingId`
    debossing = "fin-debossing",
    /// `scoringId`
    scoring = "fin-scoring",
    /// `perforationId`
    perforation = "fin-perforation",
    /// `roundCornersId`
    round_corners = "fin-round-corners",
    /// `grommetsId`
    grommets = "fin-grommets",
    /// `kissCutId`
    kiss_cut = "fin-kiss-cut",
    /// `overlaminationId`
    overlamination = "fin-overlamination",
    /// `gumRopeId`
    gum_rope = "fin-gum-rope",
    /// `heatPressId`
    heat_press = "fin-heat-press",
    /// `labelPrintId`
    label_print = "fin-label-print",
    /// `foldBagId`
    fold_bag = "fin-fold-bag",
    /// `mylarOverlayId`
    mylar_overlay = "fin-mylar-overlay",
    /// `safetyPinId`
    safety_pin = "fin-safety-pin",
    /// `magnetBackId`
    magnet_back = "fin-magnet-back",
    /// `bottleOpenerId`
    bottle_opener = "fin-bottle-opener",
    /// `dishwasherCoatId`
    dishwasher_coat = "fin-dishwasher-coat",
    /// `giftBoxId`
    gift_box = "fin-gift-box",
    /// `glossyGlazeId`
    glossy_glaze = "fin-glossy-glaze",
    /// `embroideryId`
    embroidery = "fin-embroidery",
    /// `reinforcedHandlesId`
    reinforced_handles = "fin-reinforced-handles",
});

ids!(CategoryId {
    /// `businessCardsId`
    business_cards = "cat-business-cards",
    /// `flyersId`
    flyers = "cat-flyers",
    /// `brochuresId`
    brochures = "cat-brochures",
    /// `bannersId`
    banners = "cat-banners",
    /// `packagingId`
    packaging = "cat-packaging",
    /// `bookletsId`
    booklets = "cat-booklets",
    /// `calendarsId`
    calendars = "cat-calendars",
    /// `postcardsId`
    postcards = "cat-postcards",
    /// `stickersId`
    stickers = "cat-stickers",
    /// `rollUpsId`
    roll_ups = "cat-roll-ups",
    /// `tshirtsId`
    tshirts = "cat-tshirts",
    /// `ecoBagsId`
    eco_bags = "cat-eco-bags",
    /// `pinBadgesId`
    pin_badges = "cat-pin-badges",
    /// `cupsId`
    cups = "cat-cups",
    /// `freeId`
    free = "cat-free",
});

ids!(CustomerId {
    /// `printShopProId`
    print_shop_pro = "cust-print-shop-pro",
    /// `graphicDesignCoId`
    graphic_design_co = "cust-graphic-design-co",
    /// `megaCorpId`
    mega_corp = "cust-mega-corp",
    /// `eventAgencyId`
    event_agency = "cust-event-agency",
    /// `adStudioId`
    ad_studio = "cust-ad-studio",
    /// `startupHubId`
    startup_hub = "cust-startup-hub",
    /// `packagingLtdId`
    packaging_ltd = "cust-packaging-ltd",
});
