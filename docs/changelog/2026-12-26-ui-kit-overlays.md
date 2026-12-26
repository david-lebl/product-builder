# UI kit wave 3: overlays and feedback

**Date:** 2026-12-26
**Area:** `ui/kit`, all apps
**Plan:** [ui-component-catalog.md](../architecture/ui-component-catalog.md), section 6

## What changed

- New kit components: `Dialog`, `Drawer`, `Popover`, `Toasts`, `Alert`, `Progress`, `Spinner`. `ConfirmDialog` and `ActionMenu` are built on them.
- Every dialog keeps Tab inside, closes on Escape and gives the focus back. This holds for sign-in, cart, payment instructions, price matrix, artwork preview, the calculator's e-mail request and the studio's review.
- Menus work with arrow keys.
- Several toasts can show at once. Failed actions in the storefront now show an error toast instead of one with a green tick, and it stays longer.
- Keyboard shortcuts of the Design Studio wait while a dialog is open. Before, Delete could remove an element behind the review.
- Notes and warnings that were coloured boxes by hand are `Alert`s and have an icon.
- Toasts move to the left (on phones to the top) while a dialog or drawer is open, so they do not cover its buttons.
- The page header no longer stays clickable above an open dialog in the backoffice.
- Catalog pages for all of them at `/kit/`, and browser checks of focus and keys.

## Breaking changes in the kit

- `Badges.alertBanner` → `Alert`; `ToastState` and `Controls.toast` → `Toasts`.
- `LoadingIndicators` → `Skeleton` (`priceBlock` is now `price`) and `NetworkBar`.
- `ActionMenu.ItemTone` → `Tone`.
- Removed classes: `mp-modal*`, `mp-backdrop`, `mp-drawer-header/-body/-footer/-cta`, `mp-action-menu-backdrop`, `mp-ms-menu`, `mp-upload-track`, `mp-upload-fill*`, `mp-cust-banner*`.
- `StorefrontState.toast`, `BackofficeState.toast` and `EditorController.toast` are now `toasts`; `dismissToast` is gone.
