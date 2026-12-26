# Storefront header fits its column for signed-in customers

**Date:** 2026-12-26
**Area:** `ui/storefront`, `ui/kit`

## Problem

Above 1200 px the header shows the labels of its navigation. With a signed-in customer the row also held the name and the tier badge, and was up to 173 px wider than its column. At 1280 px the cart button was off the screen and the page scrolled sideways. On wider screens the row stuck out of the column.

## What changed

- The account button in the header shows only the initials. Name and tier are in its tooltip and in what screen readers say. The mobile menu still shows both.
- Kit: new `IconButton.avatar(name, label)`.
- Kit, breaking: `Button.leading` and `Button.trailing` are gone. The header was their only user.
