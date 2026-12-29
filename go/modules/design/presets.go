package design

import (
	"fmt"
	"strings"
)

// PresetFormat is the page a product kind has unless a configured product dictates another.
func PresetFormat(kind ProductKind) Format {
	switch kind {
	case BusinessCard:
		return Format{TrimWidthMm: 85, TrimHeightMm: 55, BleedMm: 3, SafeMarginMm: 4}
	case Flyer:
		return Format{TrimWidthMm: 148, TrimHeightMm: 210, BleedMm: 3, SafeMarginMm: 6}
	case Poster:
		return Format{TrimWidthMm: 297, TrimHeightMm: 420, BleedMm: 3, SafeMarginMm: 10}
	case Postcard:
		return Format{TrimWidthMm: 148, TrimHeightMm: 105, BleedMm: 3, SafeMarginMm: 5}
	case WallCalendar:
		return Format{TrimWidthMm: 210, TrimHeightMm: 297, BleedMm: 3, SafeMarginMm: 8, Binding: &BindingGuide{BindingTop, 10}}
	case DeskCalendar:
		return Format{TrimWidthMm: 210, TrimHeightMm: 148, BleedMm: 3, SafeMarginMm: 6, Binding: &BindingGuide{BindingTop, 9}}
	case PhotoBook:
		return Format{TrimWidthMm: 210, TrimHeightMm: 210, BleedMm: 3, SafeMarginMm: 8}
	case Sticker:
		cut := NewCutSpec(EllipseCut{})
		return Format{TrimWidthMm: 80, TrimHeightMm: 80, BleedMm: 2, SafeMarginMm: 3, Cut: &cut}
	default:
		return Format{TrimWidthMm: 210, TrimHeightMm: 297, BleedMm: 3, SafeMarginMm: 5}
	}
}

func PresetPagePolicy(kind ProductKind) PagePolicy {
	switch kind {
	case BusinessCard, Flyer:
		return PagePolicy{1, 2, 1}
	case Poster, Sticker:
		return PagePolicy{1, 1, 1}
	case Postcard:
		return PagePolicy{2, 2, 1}
	case WallCalendar, DeskCalendar:
		return PagePolicy{13, 13, 1}
	case PhotoBook:
		return PagePolicy{12, 60, 2}
	default:
		return PagePolicy{1, 100, 1}
	}
}

// The first match wins.
var categoryKeywords = []struct {
	keyword string
	kind    ProductKind
}{
	{"business-card", BusinessCard}, {"calendar", WallCalendar}, {"postcard", Postcard}, {"flyer", Flyer},
	{"poster", Poster}, {"banner", Poster}, {"roll-up", Poster}, {"booklet", PhotoBook}, {"photobook", PhotoBook},
	{"photo-book", PhotoBook}, {"sticker", Sticker}, {"label", Sticker},
}

// KindForCategory guesses the product kind from keywords in a category id. An unknown category with more than two
// pages is a photo book; pageCount 0 means unknown.
func KindForCategory(categoryId string, pageCount int) ProductKind {
	id := strings.ToLower(categoryId)
	for _, c := range categoryKeywords {
		if strings.Contains(id, c.keyword) {
			return c.kind
		}
	}
	if pageCount > 2 {
		return PhotoBook
	}
	return CustomProduct
}

// Blank is an empty document with white pages. pageCount is moved into the range of the kind; 0 means its minimum.
func Blank(kind ProductKind, pageCount int) Document {
	policy := PresetPagePolicy(kind)
	count := max(policy.MinPages, min(policy.MaxPages, pageCount))
	if !policy.Allows(count) {
		policy = PagePolicy{count, count, 1}
	}
	pages := make([]Page, count)
	for i := range pages {
		pages[i] = NewPage(PageId(fmt.Sprintf("page-%d", i+1)), blankRole(i, count))
	}
	return Document{
		FormatVersion: CurrentFormatVersion, Product: ProductBinding{Kind: kind}, Format: PresetFormat(kind),
		PagePolicy: policy, Pages: pages,
	}
}

func blankRole(i, count int) PageRoleCase {
	switch {
	case count == 1:
		return SinglePage{}
	case count == 2 && i == 0:
		return FrontPage{}
	case count == 2:
		return BackPage{}
	case i == 0:
		return CoverPage{}
	default:
		return InnerPage{}
	}
}
