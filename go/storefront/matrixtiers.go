package storefront

import (
	"math"
	"slices"

	"mpbuilder/shared"
)

// The print runs a price matrix can offer.
var tierLadder = []shared.Quantity{1, 2, 5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000, 10000}

// matrixTiers picks five quantities around the typical run of a product. Common runs get fixed tiers, so that the matrix
// does not shift while the customer changes the quantity.
func matrixTiers(anchor shared.Quantity) []shared.Quantity {
	switch {
	case anchor >= 100 && anchor <= 1000:
		return []shared.Quantity{100, 250, 500, 1000, 2500}
	case anchor <= 5:
		return []shared.Quantity{1, 2, 5, 10, 25}
	}
	distance := func(q shared.Quantity) float64 { return math.Abs(math.Log(float64(q)) - math.Log(float64(anchor))) }
	tiers := []shared.Quantity{anchor}
	for _, q := range tierLadder {
		if q != anchor {
			tiers = append(tiers, q)
		}
	}
	slices.SortStableFunc(tiers, func(a, b shared.Quantity) int {
		switch da, db := distance(a), distance(b); {
		case da < db:
			return -1
		case da > db:
			return 1
		}
		return 0
	})
	tiers = tiers[:5]
	slices.Sort(tiers)
	return tiers
}
