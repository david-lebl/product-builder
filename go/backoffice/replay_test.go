package backoffice_test

import (
	"net/http"
	"testing"
	"time"

	"mpbuilder/storefront"
	"mpbuilder/testkit/httpreplay"
)

// The recording ran both scenarios against one server, a second per exchange. These are the runs of consecutive
// exchanges in the order they were made; unlisted seconds went to exchanges of http/system.
var recordedRuns = []struct {
	at       int // seconds after recordingStart
	folder   string
	from, to int
}{
	{0, "storefront", 1, 111},
	{111, "backoffice", 1, 1},
	{112, "storefront", 112, 125},
	{126, "backoffice", 2, 2},
	{127, "storefront", 126, 131},
	{133, "backoffice", 3, 3},
	{134, "storefront", 132, 167},
	{170, "backoffice", 4, 11},
	{178, "storefront", 168, 168},
	{179, "backoffice", 12, 23},
	{191, "storefront", 169, 171},
	{194, "backoffice", 24, 40},
	{211, "storefront", 172, 172},
	{212, "backoffice", 41, 161},
	{333, "storefront", 173, 177},
	{344, "backoffice", 162, 162},
	{349, "backoffice", 163, 164},
	{354, "backoffice", 165, 173},
	{367, "backoffice", 174, 174},
	{384, "backoffice", 175, 177},
}

// Which exchange handed out the token that the exchanges from..to sent. The first match wins.
type tokenUse struct{ from, to, signIn int }

var storefrontTokens = []tokenUse{
	{16, 16, 15}, {20, 22, 19}, {26, 28, 25}, {31, 34, 30}, {37, 58, 36}, {29, 85, 28}, {99, 101, 88}, {107, 107, 88},
	{89, 111, 87}, {113, 113, 112}, {137, 138, 112}, {115, 136, 114}, {140, 140, 139}, {141, 142, 140}, {144, 151, 143},
	{152, 168, 151}, {171, 172, 170}, {174, 174, 173}, {175, 176, 174}, {177, 177, 175},
}

var backofficeTokens = []tokenUse{
	{17, 23, 16}, {70, 73, 69}, {83, 99, 82}, {101, 117, 100}, {119, 138, 118}, {141, 142, 140}, {143, 161, 139},
	{1, 177, 1},
}

const (
	customerSignIn = 28 // at the storefront
	unknownToken   = "non-existent-token"
)

var (
	sentByCustomer   = map[int]bool{12: true, 164: true, 175: true} // backoffice exchanges
	sentUnknownToken = map[string]map[int]bool{"storefront": {17: true, 35: true, 86: true}, "backoffice": {15: true}}
)

// The exchanges of both folders share one replayer, so the backoffice ones are renumbered.
const backofficeOffset = 1000

func signIn(uses []tokenUse, number int) int {
	for _, u := range uses {
		if u.from <= number && number <= u.to {
			return u.signIn
		}
	}
	return 0
}

func tokenOf(p *httpreplay.Replayer, e httpreplay.Exchange) string {
	folder, number := "storefront", e.Number
	if number > backofficeOffset {
		folder, number = "backoffice", number-backofficeOffset
	}
	switch {
	case sentUnknownToken[folder][number]:
		return unknownToken
	case folder == "storefront":
		return p.TokenFrom(signIn(storefrontTokens, number))
	case sentByCustomer[number]:
		return p.TokenFrom(customerSignIn)
	default:
		return p.TokenFrom(backofficeOffset + signIn(backofficeTokens, number))
	}
}

func TestRecordedExchanges(t *testing.T) {
	a := newApp(t)
	shop := storefront.New(storefront.Deps{
		Catalog:         a.Catalog,
		Pricing:         a.Pricing,
		Customers:       a.Customers,
		Registry:        a.Registry,
		Identity:        a.Identity,
		Carts:           a.Ordering.Carts,
		CheckoutOptions: a.Ordering.CheckoutOptions,
		Orders:          a.Ordering.Orders,
		Artwork:         a.Artwork,
		Manufacturing:   a.Manufacturing,
		Designs:         a.Design.Designs,
		Production:      a.Design.Production,
		Ids:             a.Ids,
	})
	p := &httpreplay.Replayer{Context: a.ctx, Handler: handlerOf(a.routes, func(mux *http.ServeMux) { shop.Register(mux, nil, nil) })}
	p.Token = func(e httpreplay.Exchange) string { return tokenOf(p, e) }

	exchanges := map[string][]httpreplay.Exchange{
		"storefront": httpreplay.Load(t, "http/storefront"), "backoffice": httpreplay.Load(t, "http/backoffice"),
	}
	replayed := 0
	for _, run := range recordedRuns {
		for i, e := range exchanges[run.folder][run.from-1 : run.to] {
			a.clock.Set(recordingStart.Plus(time.Duration(run.at+i) * time.Second))
			if run.folder == "storefront" {
				// The storefront's own tests compare these; here they only build up the state.
				if got := p.Send(t, e); got.Status != e.Status {
					t.Fatalf("storefront/%s: status %d, want %d: %s", e.File, got.Status, e.Status, got.Body)
				}
				continue
			}
			if e.Number == 7 {
				// The recorded scenario rendered the queued production files here, not in the background.
				if _, err := a.Design.Production.ProcessQueued(a.ctx, 8); err != nil {
					t.Fatal(err)
				}
			}
			e.Number += backofficeOffset
			p.Replay(t, e)
			replayed++
		}
	}
	if all := len(exchanges["backoffice"]); replayed != all {
		t.Errorf("replayed %d of %d exchanges", replayed, all)
	}
}
