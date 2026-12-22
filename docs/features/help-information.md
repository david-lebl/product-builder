# Help Information for Configuration Options

Contextual explanations that help customers understand what they are selecting.

## Current state

Categories, presets, materials, finishes and printing methods have an optional `description` (`LocalizedString`, EN + CS) in the
catalog model (`modules/catalog/01-c-core/src`). The configurator shows the description of the selected category and preset
(`product-card.tsx`) and of each finish (`finish-card.tsx`) as text under its name. Material and printing-method descriptions
are not shown.

The seed catalog defines no descriptions, so nothing appears until staff or the seed adds them.

## Planned: help buttons

Not implemented:

- **`?` button** next to a field label: a fixed explanation of what the field means, for category, material, printing method, ink
  configuration, fold type, binding method and finishes.
- **`i` button** next to a selector: the description of the selected option, only when it has one.

The popup opens on hover with a mouse and on tap on touch devices; a click outside or on the button closes it. The component
belongs in `ui/kit`, the fixed texts in the configurator's Fluent bundles.

## Example descriptions

- **Roll-up stand, economy** — Budget-friendly retractable stand. Lightweight aluminium (~2 kg), snap-rail top bar. For indoor use
  and short events; typically lasts 10–20 setups.
- **Roll-up stand, premium** — Wide base with adjustable feet and a tensioned top rail. For trade shows and permanent displays;
  lasts 100+ setups with interchangeable cassettes.
- **Matte lamination** — Protective matte film: smooth, non-reflective, reduces glare and fingerprints.
- **Gloss lamination** — Shiny protective film that makes colours more vivid and adds durability and water resistance.
