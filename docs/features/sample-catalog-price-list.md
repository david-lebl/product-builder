# Sample Product Catalog & CZK Price List

The seed data of the platform: what a new database and the in-memory demo start with. Generated from
`apps/runtime/seed/src/data/catalog.json` and the `pl-czk-sheet` pricelist (2.0.0-czk-sheet) in `pricelists-sheet-czk.json`. Prices are CZK
without VAT (21 %). How they combine: [pricing.md](pricing.md).

The seed also has a USD pricelist and an alternative CZK one priced per piece (`pricelists-unit-czk.json`).

## Categories

| Category | Id | Components | Printing methods |
|---|---|---|---|
| Business Cards | `cat-business-cards` | main | Digital Press (CMYK), Offset Lithography, Artisan Letterpress |
| Flyers | `cat-flyers` | main | Digital Press (CMYK), Offset Lithography |
| Folded Brochures | `cat-brochures` | main | Digital Press (CMYK), Offset Lithography |
| Postcards & Invitations | `cat-postcards` | main | Digital Press (CMYK), Offset Lithography, Artisan Letterpress |
| Banners & Wide Format | `cat-banners` | main | Eco-Solvent Large Format, UV Curable Inkjet, Epson 8-Color Photo Latex |
| Roll-Up Banners | `cat-roll-ups` | main, stand (optional) | Eco-Solvent Large Format, UV Curable Inkjet, Epson 8-Color Photo Latex |
| Stickers & Labels | `cat-stickers` | main | Digital Press (CMYK), UV Curable Inkjet, Eco-Solvent Large Format, Epson 8-Color Photo Latex |
| Booklets & Catalogs | `cat-booklets` | cover, body | Digital Press (CMYK), Offset Lithography |
| Wall & Desk Calendars | `cat-calendars` | cover, body | Digital Press (CMYK), Offset Lithography |
| Custom Packaging | `cat-packaging` | main | Offset Lithography, Digital Press (CMYK), UV Curable Inkjet |
| Custom T-Shirts | `cat-tshirts` | main | Screen Printing, Direct-to-Garment (DTG), Dye Sublimation |
| Eco Tote Bags | `cat-eco-bags` | main | Screen Printing, Direct-to-Garment (DTG), Dye Sublimation |
| Pin Badges & Buttons | `cat-pin-badges` | main | Digital Press (CMYK), UV Curable Inkjet |
| Custom Cups & Mugs | `cat-cups` | main | Dye Sublimation, UV Curable Inkjet, Screen Printing |
| Custom Print (Free Configuration) | `cat-free` | main | all |

### Allowed materials and finishes

| Category | Materials | Finishes |
|---|---|---|
| Business Cards | Coated Art Paper Glossy (250/300/350 g), Coated Art Paper Matte (250/300/350 g), Coated Silk 250gsm, Cotton Paper 300gsm, Kraft Paper 250gsm, Synthetic Paper (Yupo) 200gsm | Blind Embossing, Custom Die Cut, Debossing, Gloss Lamination, Hot Foil Stamping, Matte Lamination, Rounded Corners, Soft-Touch Lamination, Spot Varnish, UV Coating |
| Flyers | Coated Art Paper Glossy (90/115/130/150/170/200/250/300/350 g), Coated Art Paper Matte (90/115/130/150/170/200/250/300/350 g), Coated Silk 250gsm, Kraft Paper 250gsm, Uncoated Bond 120gsm | Aqueous Dispersion Coating, Gloss Lamination, Matte Lamination, Perforation, Rounded Corners, Scoring / Creasing, Spot Varnish, UV Coating |
| Folded Brochures | Coated Art Paper Glossy (90/115/130/150/170/200/250/300/350 g), Coated Art Paper Matte (90/115/130/150/170/200/250/300/350 g), Coated Silk 250gsm, Kraft Paper 250gsm, Uncoated Bond 120gsm | Aqueous Dispersion Coating, Gloss Lamination, Matte Lamination, Perforation, Scoring / Creasing, Spot Varnish, UV Coating |
| Postcards & Invitations | Coated Art Paper Glossy (250/300/350 g), Coated Art Paper Matte (250/300/350 g), Coated Silk 250gsm, Cotton Paper 300gsm, Kraft Paper 250gsm, Synthetic Paper (Yupo) 200gsm, Uncoated Bond 120gsm | Blind Embossing, Gloss Lamination, Hot Foil Stamping, Matte Lamination, Rounded Corners, Soft-Touch Lamination, UV Coating |
| Banners & Wide Format | PVC Frontlit Banner 510g, Self-Adhesive Vinyl | Elastic Bungee Rope, Metal Grommets / Eyelets, Protective UV Overlamination |
| Roll-Up Banners — main | Roll-Up PVC Banner Film 510g | Protective UV Overlamination |
| Roll-Up Banners — stand | Economy Aluminum Roll-Up Stand, Premium Weighted Aluminum Roll-Up Stand | — |
| Stickers & Labels | Adhesive Paper Stock 100gsm, Clear Vinyl, Self-Adhesive Vinyl | Custom Die Cut, Gloss Lamination, Kiss-Cut Contour, Matte Lamination, Protective UV Overlamination |
| Booklets & Catalogs — cover | Coated Art Paper Glossy (170/200/250/300/350 g), Coated Art Paper Matte (170/200/250/300/350 g), Coated Silk 250gsm, Kraft Paper 250gsm | Blind Embossing, Gloss Lamination, Hot Foil Stamping, Matte Lamination, Soft-Touch Lamination, Spot Varnish, UV Coating |
| Booklets & Catalogs — body | Coated Art Paper Glossy (90/115/130/150/170 g), Coated Art Paper Matte (90/115/130/150/170 g), Uncoated Bond 120gsm | Aqueous Dispersion Coating |
| Wall & Desk Calendars — cover | Coated Art Paper Glossy (170/200/250/300/350 g), Coated Art Paper Matte (170/200/250/300/350 g), Coated Silk 250gsm, Kraft Paper 250gsm | Gloss Lamination, Matte Lamination, UV Coating |
| Wall & Desk Calendars — body | Coated Art Paper Glossy (90/115/130/150/170 g), Coated Art Paper Matte (90/115/130/150/170 g), Uncoated Bond 120gsm | — |
| Custom Packaging | Coated Art Paper Glossy (300/350 g), Coated Art Paper Matte (350 g), Corrugated Cardboard E-Flute, Kraft Paper 250gsm | Blind Embossing, Custom Die Cut, Gloss Lamination, Hot Foil Stamping, Matte Lamination, Scoring / Creasing, UV Coating |
| Custom T-Shirts | Cotton T-Shirt 150gsm, Cotton-Poly Blend T-Shirt 165gsm, Heavy Cotton T-Shirt 180gsm, Organic Cotton T-Shirt 180gsm, Performance Polyester T-Shirt | Custom Embroidery, Custom Neck Label Print, Heat-Press Curing, Individual Polybag Folding |
| Eco Tote Bags | Cotton Canvas Tote Bag 280gsm, Natural Jute Tote Bag, Non-Woven Polypropylene Bag, Organic Cotton Tote Bag 220gsm, Recycled rPET Tote Bag | Cross-Stitched Reinforced Handles, Custom Embroidery, Heat-Press Curing, Individual Polybag Folding |
| Pin Badges & Buttons | Clear Acrylic Badge, Natural Wood Badge, Tinplate Metal Badge | Bottle Opener Back, Magnetic Back, Protective Mylar Film, Safety Pin Back |
| Custom Cups & Mugs | Color-Changing Magic Mug 330ml, Colored Rim Ceramic Mug 330ml, Enamel Camp Mug 350ml, Frosted Glass Mug 330ml, Stainless Steel Travel Mug 450ml, White Ceramic Mug 330ml | Dishwasher-Safe Polymer Coat, High-Gloss Glaze Finish, Individual Gift Box |
| Custom Print (Free Configuration) | Adhesive Paper Stock 100gsm, Clear Acrylic Badge, Clear Vinyl, Coated Art Paper Glossy (90/115/130/150/170/200/250/300/350 g), Coated Art Paper Matte (90/115/130/150/170/200/250/300/350 g), Coated Silk 250gsm, Color-Changing Magic Mug 330ml, Colored Rim Ceramic Mug 330ml, Corrugated Cardboard E-Flute, Cotton Canvas Tote Bag 280gsm, Cotton Paper 300gsm, Cotton T-Shirt 150gsm, Cotton-Poly Blend T-Shirt 165gsm, Enamel Camp Mug 350ml, Frosted Glass Mug 330ml, Heavy Cotton T-Shirt 180gsm, Kraft Paper 250gsm, Natural Jute Tote Bag, Natural Wood Badge, Non-Woven Polypropylene Bag, Organic Cotton T-Shirt 180gsm, Organic Cotton Tote Bag 220gsm, PVC Frontlit Banner 510g, Performance Polyester T-Shirt, Recycled rPET Tote Bag, Roll-Up PVC Banner Film 510g, Self-Adhesive Vinyl, Stainless Steel Travel Mug 450ml, Synthetic Paper (Yupo) 200gsm, Tinplate Metal Badge, Uncoated Bond 120gsm, White Ceramic Mug 330ml | all |

## Materials

| Material | Family | Surface | Weight | Price |
|---|---|---|---|---|
| Adhesive Paper Stock 100gsm | Adhesive | CoatedGloss | 100 g/m² | 12 / sheet |
| Corrugated Cardboard E-Flute | Cardboard | Uncoated | 1.5 mm | 2 / piece |
| Color-Changing Magic Mug 330ml | Ceramic | Glazed | 340 g / piece | 82 / piece |
| Colored Rim Ceramic Mug 330ml | Ceramic | Glazed | 330 g / piece | 52 / piece |
| Frosted Glass Mug 330ml | Ceramic | TransparentFilm | 350 g / piece | 58 / piece |
| White Ceramic Mug 330ml | Ceramic | Glazed | 320 g / piece | 45 / piece |
| Cotton Canvas Tote Bag 280gsm | Fabric | NaturalTextured | 140 g / piece | 52 / piece |
| Cotton T-Shirt 150gsm | Fabric | Uncoated | 155 g / piece | 75 / piece |
| Cotton-Poly Blend T-Shirt 165gsm | Fabric | Uncoated | 170 g / piece | 70 / piece |
| Heavy Cotton T-Shirt 180gsm | Fabric | Uncoated | 190 g / piece | 85 / piece |
| Natural Jute Tote Bag | Fabric | NaturalTextured | 210 g / piece | 58 / piece |
| Organic Cotton T-Shirt 180gsm | Fabric | Uncoated | 190 g / piece | 105 / piece |
| Organic Cotton Tote Bag 220gsm | Fabric | NaturalTextured | 115 g / piece | 65 / piece |
| Performance Polyester T-Shirt | Fabric | Uncoated | 140 g / piece | 65 / piece |
| Economy Aluminum Roll-Up Stand | Hardware | Metallic | 2000 g / piece | 590 / piece |
| Premium Weighted Aluminum Roll-Up Stand | Hardware | Metallic | 3800 g / piece | 1290 / piece |
| Enamel Camp Mug 350ml | Metal | Glazed | 170 g / piece | 70 / piece |
| Stainless Steel Travel Mug 450ml | Metal | Metallic | 290 g / piece | 130 / piece |
| Tinplate Metal Badge | Metal | Metallic | 12 g / piece | 8 / piece |
| Coated Art Paper Glossy 115gsm | Paper | CoatedGloss | 115 g/m² | 6 / sheet |
| Coated Art Paper Glossy 130gsm | Paper | CoatedGloss | 130 g/m² | 6 / sheet |
| Coated Art Paper Glossy 150gsm | Paper | CoatedGloss | 150 g/m² | 7 / sheet |
| Coated Art Paper Glossy 170gsm | Paper | CoatedGloss | 170 g/m² | 8 / sheet |
| Coated Art Paper Glossy 200gsm | Paper | CoatedGloss | 200 g/m² | 10 / sheet |
| Coated Art Paper Glossy 250gsm | Paper | CoatedGloss | 250 g/m² | 12 / sheet |
| Coated Art Paper Glossy 300gsm | Paper | CoatedGloss | 300 g/m² | 14 / sheet |
| Coated Art Paper Glossy 350gsm | Paper | CoatedGloss | 350 g/m² | 16 / sheet |
| Coated Art Paper Glossy 90gsm | Paper | CoatedGloss | 90 g/m² | 5 / sheet |
| Coated Art Paper Matte 115gsm | Paper | CoatedMatte | 115 g/m² | 6 / sheet |
| Coated Art Paper Matte 130gsm | Paper | CoatedMatte | 130 g/m² | 6 / sheet |
| Coated Art Paper Matte 150gsm | Paper | CoatedMatte | 150 g/m² | 7 / sheet |
| Coated Art Paper Matte 170gsm | Paper | CoatedMatte | 170 g/m² | 8 / sheet |
| Coated Art Paper Matte 200gsm | Paper | CoatedMatte | 200 g/m² | 10 / sheet |
| Coated Art Paper Matte 250gsm | Paper | CoatedMatte | 250 g/m² | 12 / sheet |
| Coated Art Paper Matte 300gsm | Paper | CoatedMatte | 300 g/m² | 14 / sheet |
| Coated Art Paper Matte 350gsm | Paper | CoatedMatte | 350 g/m² | 16 / sheet |
| Coated Art Paper Matte 90gsm | Paper | CoatedMatte | 90 g/m² | 5 / sheet |
| Coated Silk 250gsm | Paper | CoatedSilk | 250 g/m² | 12 / sheet |
| Cotton Paper 300gsm | Paper | NaturalTextured | 300 g/m² | 16 / sheet |
| Kraft Paper 250gsm | Paper | NaturalTextured | 250 g/m² | 12 / sheet |
| Uncoated Bond 120gsm | Paper | Uncoated | 120 g/m² | 4 / sheet |
| Clear Acrylic Badge | Synthetic | TransparentFilm | 9 g / piece | 11 / piece |
| Non-Woven Polypropylene Bag | Synthetic | Uncoated | 65 g / piece | 14 / piece |
| Recycled rPET Tote Bag | Synthetic | CoatedMatte | 95 g / piece | 42 / piece |
| Synthetic Paper (Yupo) 200gsm | Synthetic | CoatedMatte | 200 g/m² | 16 / sheet |
| Clear Vinyl | Vinyl | TransparentFilm | 140 g/m² | 475 / m² |
| PVC Frontlit Banner 510g | Vinyl | CoatedMatte | 510 g/m² | 555 / m² from 0 m², 455 / m² from 2 m², 405 / m² from 5 m², 355 / m² from 10 m² |
| Roll-Up PVC Banner Film 510g | Vinyl | CoatedMatte | 510 g/m² | 235 / m² |
| Self-Adhesive Vinyl | Vinyl | CoatedGloss | 140 g/m² | 375 / m² |
| Natural Wood Badge | Wood | NaturalTextured | 10 g / piece | 13 / piece |

Sheet prices are per SRA3 press sheet (320 × 450 mm). Guillotine cutting: 0.10 per cut and sheet.

## Finishes

| Finish | Type | Price | Setup fee |
|---|---|---|---|
| Aqueous Dispersion Coating | AqueousCoating | 0.50 / piece and side | — |
| Blind Embossing | Embossing | 2 / piece | 350 |
| Bottle Opener Back | HardwareAttachment | 6 / piece | — |
| Cross-Stitched Reinforced Handles | HardwareAttachment | 3 / piece | — |
| Custom Die Cut | DieCut | 3 / piece | 600 |
| Custom Embroidery | Embroidery | 20 / piece | 500 |
| Custom Neck Label Print | HeatTransfer | 4 / piece | — |
| Debossing | Debossing | 2 / piece | 350 |
| Dishwasher-Safe Polymer Coat | UVCoating | 5 / piece | — |
| Elastic Bungee Rope | RopeAccessory | 18 / m | — |
| Gloss Lamination | Lamination | 6 / sheet and side | 300 |
| Heat-Press Curing | HeatTransfer | 10 / piece | 200 |
| High-Gloss Glaze Finish | Varnish | 4 / piece | — |
| Hot Foil Stamping | FoilStamping | 3.50 / piece | 450 |
| Individual Gift Box | ProtectivePackaging | 35 / piece | — |
| Individual Polybag Folding | ProtectivePackaging | 3 / piece | — |
| Kiss-Cut Contour | KissCut | 2 / piece | 200 |
| Magnetic Back | HardwareAttachment | 3 / piece | — |
| Matte Lamination | Lamination | 6 / sheet and side | 300 |
| Metal Grommets / Eyelets | Grommets | 250: 75, 300: 60, 500: 40, 1000: 25 (per m², by spacing in mm) | — |
| Perforation | Perforation | 0.50 / piece | 60 |
| Protective Mylar Film | Overlamination | 1.50 / piece | — |
| Protective UV Overlamination | Overlamination | 60 / m² | — |
| Rounded Corners | RoundCorners | 0.50 / piece | 40 |
| Safety Pin Back | HardwareAttachment | 1 / piece | — |
| Scoring / Creasing | Scoring | 1: 0.60, 2: 1.00, 3: 1.30, 4: 1.50, 5: 1.70, 6: 1.90, 7: 2.10, 8: 2.30 (per piece, by crease count) | 60 |
| Soft-Touch Lamination | SoftTouchCoating | 9 / sheet and side | 300 |
| Spot Varnish | Varnish | 1.50 / piece and side | 300 |
| UV Coating | UVCoating | 1 / piece and side | 300 |

## Printing methods and ink

| Method | Max colours per side | Sides | Special inks | Process charge | Setup fee |
|---|---|---|---|---|---|
| Artisan Letterpress | 2 | 2 | MetallicGold, MetallicSilver | 5 / piece | 600 |
| Digital Press (CMYK) | 5 | 2 | White, ClearSpotVarnish | — | 200 |
| Direct-to-Garment (DTG) | 5 | 2 | White | — | 200 |
| Dye Sublimation | 4 | 1 | — | — | 200 |
| Eco-Solvent Large Format | 4 | 1 | — | — | 400 |
| Epson 8-Color Photo Latex | 8 | 1 | White | — | 400 |
| Offset Lithography | 6 | 2 | MetallicGold, MetallicSilver | — | 350 |
| Screen Printing | 8 | 2 | White, MetallicGold, MetallicSilver | 4 / piece | 400 |
| UV Curable Inkjet | 6 | 1 | White, ClearSpotVarnish | — | 200 |

Ink price by configuration (front/back). A combination without a price adds no ink charge.

| Method | 4/4 | 4/0 | 4/1 | 1/0 | 1/1 | 4+W/0 | 2/0 |
|---|---|---|---|---|---|---|---|
| Artisan Letterpress | 4 / sheet | 2 / sheet | 2.50 / sheet | 0.60 / sheet | 1 / sheet | — | 2 / sheet |
| Digital Press (CMYK) | 4 / sheet | 2 / sheet | 2.50 / sheet | 0.60 / sheet | 1 / sheet | 4 / sheet | — |
| Direct-to-Garment (DTG) | 6 / piece | 3 / piece | 4 / piece | 1 / piece | 1.80 / piece | 5 / piece | — |
| Dye Sublimation | 5 / piece | 2.50 / piece | 3.50 / piece | 0.80 / piece | 1.50 / piece | — | — |
| Eco-Solvent Large Format | 600 / m² | 300 / m² | 400 / m² | 80 / m² | 140 / m² | — | — |
| Epson 8-Color Photo Latex | 840 / m² | 420 / m² | 560 / m² | 110 / m² | 190 / m² | 540 / m² | — |
| Offset Lithography | 4 / sheet | 2 / sheet | 2.50 / sheet | 0.60 / sheet | 1 / sheet | — | — |
| Screen Printing | 4 / piece | 2 / piece | 3 / piece | 0.60 / piece | 1 / piece | 3.50 / piece | — |
| UV Curable Inkjet | 720 / m² | 360 / m² | 480 / m² | 100 / m² | 160 / m² | 480 / m² | — |
| UV Curable Inkjet (Custom Cups & Mugs) | 35 / piece | 20 / piece | 27 / piece | 6 / piece | 10 / piece | 28 / piece | — |

## Folds, bindings, categories

| Fold | Price | Setup fee |
|---|---|---|
| Half | 1.00 / piece | 80 |
| Tri | 1.50 / piece | 100 |
| Gate | 1.50 / piece | 120 |
| Accordion | 1.50 / piece | 120 |
| ZFold | 1.50 / piece | 100 |
| RollFold | 1.50 / piece | 120 |
| FrenchFold | 1.50 / piece | 120 |
| CrossFold | 2.00 / piece | 150 |

| Binding | Price | Setup fee |
|---|---|---|
| SaddleStitch | 1 / piece | 50 |
| PerfectBinding | 5 / piece | 150 |
| SpiralBinding | 15 / piece | 100 |
| WireOBinding | 18 / piece | 100 |
| CaseBinding | 25 / piece | 400 |

| Category | Extra charge |
|---|---|
| Custom T-Shirts | 15 / piece |
| Eco Tote Bags | 8 / piece |
| Custom Cups & Mugs | 12 / piece |

Each additional artwork version: 150 setup.

## Volume discounts, speeds, minimum order

- **Press sheets of the job**: 1–49 × 1.00, 50–249 × 0.90, 250–999 × 0.80, 1000+ × 0.70
- **Finished pieces (jobs not printed on sheets)**: 1–249 × 1.00, 250–999 × 0.90, 1000–4999 × 0.80, 5000+ × 0.70
- **Production speed**: Express × 1.35, Standard × 1.00, Economy × 0.85; see [manufacturing-speed-pipeline.md](manufacturing-speed-pipeline.md)
- **Minimum order**: 200

## Presets

| Category | Preset | Components | Format | Quantity |
|---|---|---|---|---|
| Business Cards | Basic Business Cards | Coated Art Paper Glossy 300gsm, Digital Press (CMYK) 4/0 | 85 × 55 mm | 100 |
| Business Cards | Premium Laminated Cards | Coated Art Paper Matte 350gsm, Digital Press (CMYK) 4/4, Matte Lamination, Rounded Corners | 85 × 55 mm | 250 |
| Business Cards | Artisan Cotton Letterpress | Cotton Paper 300gsm, Artisan Letterpress 2 spot/0 | 90 × 50 mm | 100 |
| Flyers | Standard A5 Flyers | Coated Art Paper Glossy 130gsm, Digital Press (CMYK) 4/0 | 148 × 210 mm | 500 |
| Flyers | Premium A4 Flyers | Coated Art Paper Matte 250gsm, Offset Lithography 4/4, Matte Lamination | 210 × 297 mm | 500 |
| Flyers | Mass Distribution 90gsm | Coated Art Paper Glossy 90gsm, Offset Lithography 4/4 | 148 × 210 mm | 1000 |
| Folded Brochures | Tri-Fold DL Brochure (A4 flat) | Coated Art Paper Glossy 150gsm, Digital Press (CMYK) 4/4 | 99 × 210 mm, Tri fold | 250 |
| Folded Brochures | Half-Fold A5 Heavy Scored | Coated Art Paper Matte 200gsm, Digital Press (CMYK) 4/4, Matte Lamination, Scoring / Creasing | 148 × 210 mm, Half fold | 250 |
| Postcards & Invitations | Standard A6 Postcards | Coated Art Paper Glossy 300gsm, Digital Press (CMYK) 4/1, Gloss Lamination | 105 × 148 mm | 250 |
| Banners & Wide Format | Outdoor PVC Banner 2×1m with Grommets | PVC Frontlit Banner 510g, Eco-Solvent Large Format 4/0, Metal Grommets / Eyelets, Elastic Bungee Rope | 2000 × 1000 mm | 1 |
| Roll-Up Banners | Economy Roll-Up 85×200 cm | main: Roll-Up PVC Banner Film 510g, Eco-Solvent Large Format 4/0; stand: Economy Aluminum Roll-Up Stand | 850 × 2000 mm | 1 |
| Roll-Up Banners | Premium Roll-Up 100×200 cm | main: Roll-Up PVC Banner Film 510g, Epson 8-Color Photo Latex 4/0, Protective UV Overlamination; stand: Premium Weighted Aluminum Roll-Up Stand | 1000 × 2000 mm | 2 |
| Stickers & Labels | Paper Kiss-Cut Stickers 70mm | Adhesive Paper Stock 100gsm, Digital Press (CMYK) 4/0, Kiss-Cut Contour | ⌀ 70 mm | 250 |
| Stickers & Labels | Clear Vinyl with White Underbase 100×100mm | Clear Vinyl, UV Curable Inkjet 4+White/0, Kiss-Cut Contour, Protective UV Overlamination | 100 × 100 mm | 100 |
| Booklets & Catalogs | A4 Saddle-Stitched Catalog 16pp | cover: Coated Art Paper Glossy 300gsm, Digital Press (CMYK) 4/4, Matte Lamination; body: Coated Art Paper Glossy 130gsm, Digital Press (CMYK) 4/4 | 210 × 297 mm, SaddleStitch 16 pages | 100 |
| Booklets & Catalogs | A5 Perfect-Bound Catalog 64pp | cover: Coated Art Paper Matte 300gsm, Offset Lithography 4/0, Matte Lamination; body: Coated Art Paper Matte 115gsm, Offset Lithography 4/4 | 148 × 210 mm, PerfectBinding 64 pages | 250 |
| Wall & Desk Calendars | A3 Wall Calendar (14pp Spiral) | cover: Coated Art Paper Glossy 250gsm, Digital Press (CMYK) 4/0; body: Coated Art Paper Glossy 150gsm, Digital Press (CMYK) 4/0 | 297 × 420 mm, WireOBinding 28 pages | 50 |
| Custom Packaging | Die-Cut Kraft Box 120×80×60mm | Kraft Paper 250gsm, Digital Press (CMYK) 4/0, Custom Die Cut | 120 × 80 × 60 mm | 100 |
| Custom T-Shirts | Heavy Cotton DTG T-Shirt | Heavy Cotton T-Shirt 180gsm, Direct-to-Garment (DTG) 4+White/0, Heat-Press Curing, Individual Polybag Folding | print area 280 × 350 mm | 25 |
| Eco Tote Bags | Cotton Canvas Screen-Printed Bag | Cotton Canvas Tote Bag 280gsm, Screen Printing 4/0, Cross-Stitched Reinforced Handles | print area 260 × 280 mm | 50 |
| Pin Badges & Buttons | Classic 58mm Safety-Pin Badge | Tinplate Metal Badge, Digital Press (CMYK) 4/0, Protective Mylar Film, Safety Pin Back | ⌀ 58 mm | 100 |
| Custom Cups & Mugs | White Ceramic Mug 330ml Sublimation | White Ceramic Mug 330ml, Dye Sublimation 4/0, Dishwasher-Safe Polymer Coat, Individual Gift Box | print area 200 × 85 mm | 24 |
| Custom Cups & Mugs | Stainless Travel Mug UV Print | Stainless Steel Travel Mug 450ml, UV Curable Inkjet 4+White/0, Individual Gift Box | print area 180 × 100 mm | 20 |
| Custom Print (Free Configuration) | Custom A4 Sheet Print | Coated Art Paper Matte 200gsm, Digital Press (CMYK) 4/4 | 210 × 297 mm | 100 |
