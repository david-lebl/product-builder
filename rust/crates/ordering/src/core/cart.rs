//! The internal cart aggregate (Scala `core.Cart`).

use std::collections::BTreeSet;

use mp_shared::{ArtworkId, Currency, Money, NonEmptyVec, Shopper};

use crate::cart::{CartLine, CartView, production_note};
use crate::core::totals;
use crate::error::OrderError;
use crate::ids::OrderLineId;
use crate::snapshot::AppliedPromoSnapshot;

/// Every shopper has at most one cart, so the owner is its identity. A cart exists only while it has lines, so its
/// currency is always that of its lines. An artwork backs at most one line: checkout moves each artwork to exactly
/// one order line.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct Cart {
    pub(crate) owner: Shopper,
    pub(crate) lines: NonEmptyVec<CartLine>,
    pub(crate) applied_promo: Option<AppliedPromoSnapshot>,
}

fn normalized(mut line: CartLine) -> CartLine {
    line.production_note = production_note::normalize(line.production_note.as_deref());
    line
}

impl Cart {
    pub(crate) fn start(owner: Shopper, line: CartLine) -> Cart {
        Cart {
            owner,
            lines: NonEmptyVec::of(normalized(line)),
            applied_promo: None,
        }
    }

    pub(crate) fn currency(&self) -> Currency {
        self.lines.first().price.currency
    }

    pub(crate) fn add_line(&self, line: CartLine) -> Result<Cart, OrderError> {
        if line.price.currency != self.currency() {
            return Err(OrderError::CurrencyMismatch {
                expected: self.currency(),
                actual: line.price.currency,
            });
        }
        if let Some(artwork_id) = self.artwork_clash(&line) {
            return Err(OrderError::ArtworkAlreadyInCart { artwork_id });
        }
        let mut next = self.clone();
        next.lines.push(normalized(line));
        Ok(next)
    }

    /// Appends `other`'s lines (a guest's cart being claimed on sign-in) and returns the lines that could not join
    /// because they are in another currency.
    pub(crate) fn absorb(&self, other: Cart) -> (Cart, Vec<CartLine>) {
        let currency = self.currency();
        let (movable, dropped): (Vec<CartLine>, Vec<CartLine>) = other
            .lines
            .into_iter()
            .partition(|l| l.price.currency == currency);
        let mut next = self.clone();
        for l in movable {
            next.lines.push(l);
        }
        (next, dropped)
    }

    pub(crate) fn update_line(
        &self,
        line_id: &OrderLineId,
        f: impl Fn(CartLine) -> CartLine,
    ) -> Result<Cart, OrderError> {
        if !self.lines.iter().any(|l| &l.line_id == line_id) {
            return Err(OrderError::CartLineNotFound {
                line_id: line_id.clone(),
            });
        }
        let mut next = self.clone();
        next.lines = self.lines.clone().map(|l| {
            if &l.line_id == line_id {
                normalized(f(l))
            } else {
                l
            }
        });
        Ok(next)
    }

    /// Replaces the line with the same id in place (an edited configuration), keeping its position in the cart.
    pub(crate) fn replace_line(&self, line: CartLine) -> Result<Cart, OrderError> {
        if !self.lines.iter().any(|l| l.line_id == line.line_id) {
            return Err(OrderError::CartLineNotFound {
                line_id: line.line_id.clone(),
            });
        }
        if let Some(other) = self.lines.iter().find(|l| l.line_id != line.line_id)
            && other.price.currency != line.price.currency
        {
            return Err(OrderError::CurrencyMismatch {
                expected: other.price.currency,
                actual: line.price.currency,
            });
        }
        if let Some(artwork_id) = self.artwork_clash(&line) {
            return Err(OrderError::ArtworkAlreadyInCart { artwork_id });
        }
        let replacement = normalized(line);
        let mut next = self.clone();
        next.lines = self.lines.clone().map(|l| {
            if l.line_id == replacement.line_id {
                replacement.clone()
            } else {
                l
            }
        });
        Ok(next)
    }

    /// Removes a line; `None` when it was the last one (the cart ceases to exist).
    pub(crate) fn remove_line(&self, line_id: &OrderLineId) -> Result<Option<Cart>, OrderError> {
        if !self.lines.iter().any(|l| &l.line_id == line_id) {
            return Err(OrderError::CartLineNotFound {
                line_id: line_id.clone(),
            });
        }
        let rest: Vec<CartLine> = self
            .lines
            .iter()
            .filter(|l| &l.line_id != line_id)
            .cloned()
            .collect();
        Ok(NonEmptyVec::from_vec(rest).map(|lines| Cart {
            lines,
            ..self.clone()
        }))
    }

    pub(crate) fn with_promo(&self, promo: AppliedPromoSnapshot) -> Cart {
        Cart {
            applied_promo: Some(promo),
            ..self.clone()
        }
    }

    pub(crate) fn without_promo(&self) -> Cart {
        Cart {
            applied_promo: None,
            ..self.clone()
        }
    }

    /// An artwork of `line` that another line of this cart already uses.
    fn artwork_clash(&self, line: &CartLine) -> Option<ArtworkId> {
        let taken: BTreeSet<&ArtworkId> = self
            .lines
            .iter()
            .filter(|l| l.line_id != line.line_id)
            .flat_map(|l| l.artwork_ids.values())
            .collect();
        line.artwork_ids
            .values()
            .find(|a| taken.contains(a))
            .cloned()
    }

    pub(crate) fn to_view(&self) -> CartView {
        let nets: Vec<_> = self
            .lines
            .iter()
            .map(|l| (l.line_net_total(), l.price.tax_rate))
            .collect();
        let (raw_net, disc_net, tax_total) = totals::compute_lines_net_and_tax(
            &nets,
            self.applied_promo
                .as_ref()
                .map_or(Money::ZERO, |p| p.discount_net),
        );
        let net_total = (raw_net - disc_net).rounded();
        let gross_total = (net_total + tax_total).rounded();
        let weights: Vec<_> = self
            .lines
            .iter()
            .map(CartLine::total_weight_grams)
            .collect();
        CartView {
            owner: self.owner.clone(),
            currency: self.currency(),
            lines: self.lines.to_vec(),
            applied_promo: self.applied_promo.clone(),
            lines_net_total: raw_net,
            promo_discount_net: disc_net,
            net_total,
            tax_total,
            gross_total,
            total_weight_grams: totals::aggregate_weight(&weights),
        }
    }
}
