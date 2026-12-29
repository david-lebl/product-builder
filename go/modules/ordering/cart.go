package ordering

import (
	"encoding/json/jsontext"
	"encoding/json/v2"
	"strings"
	"unicode/utf16"

	"mpbuilder/shared"
)

type CartLine struct {
	LineId         OrderLineId                              `json:"lineId"`
	Product        ProductSnapshot                          `json:"product"`
	RunQuantity    shared.Quantity                          `json:"runQuantity"`
	VersionCount   shared.VersionCount                      `json:"versionCount"`
	Speed          shared.ManufacturingSpeed                `json:"speed"`
	Price          LinePriceSnapshot                        `json:"price"`
	ArtworkIds     map[shared.ComponentKey]shared.ArtworkId `json:"artworkIds"`
	Copies         shared.Quantity                          `json:"copies" wire:"default"` // must be positive: set it to 1 if in doubt
	WeightGrams    *shared.Decimal                          `json:"weightGrams,omitzero"`  // of one copy
	ProductionNote *string                                  `json:"productionNote,omitzero"`
}

func (l *CartLine) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain CartLine
	v := plain{Copies: 1}
	err := json.UnmarshalDecode(dec, &v)
	*l = CartLine(v)
	return err
}

func (l *CartLine) LineNetTotal() shared.Money {
	return l.Price.NetAmount.TimesInt(int(l.Copies)).Rounded()
}

// TotalWeightGrams is the weight of all copies, nil when unknown.
func (l *CartLine) TotalWeightGrams() *shared.Decimal {
	if l.WeightGrams == nil {
		return nil
	}
	return shared.Ptr(l.WeightGrams.MulInt(int(l.Copies)))
}

func (l *CartLine) ToOrderLine() OrderLine {
	return OrderLine{
		LineId:         l.LineId,
		Product:        l.Product,
		RunQuantity:    l.RunQuantity,
		VersionCount:   l.VersionCount,
		Speed:          l.Speed,
		Price:          l.Price,
		ArtworkIds:     l.ArtworkIds,
		Copies:         l.Copies,
		WeightGrams:    l.WeightGrams,
		ProductionNote: NormalizeProductionNote(l.ProductionNote),
	}
}

// MaxProductionNoteLength is counted in UTF-16 units, like the length limit of the browser's text field.
const MaxProductionNoteLength = 1000

// NormalizeProductionNote trims the customer's instructions for a line and cuts them to the maximum length. A blank note
// becomes nil.
func NormalizeProductionNote(raw *string) *string {
	if raw == nil {
		return nil
	}
	note := strings.TrimSpace(*raw)
	if note == "" {
		return nil
	}
	units := 0
	for i, r := range note {
		if units += utf16.RuneLen(r); units > MaxProductionNoteLength {
			note = note[:i]
			break
		}
	}
	return &note
}

// CartView is a shopper's cart. Every shopper has at most one, and it exists only while it has lines.
type CartView struct {
	Owner            shared.Shopper        `json:"owner"`
	Currency         shared.Currency       `json:"currency"`
	Lines            []CartLine            `json:"lines"`
	AppliedPromo     *AppliedPromoSnapshot `json:"appliedPromo,omitzero"`
	LinesNetTotal    shared.Money          `json:"linesNetTotal"`
	PromoDiscountNet shared.Money          `json:"promoDiscountNet"`
	NetTotal         shared.Money          `json:"netTotal"`
	TaxTotal         shared.Money          `json:"taxTotal"`
	GrossTotal       shared.Money          `json:"grossTotal"`
	TotalWeightGrams *shared.Decimal       `json:"totalWeightGrams,omitzero"` // nil when a line's weight is unknown
}
