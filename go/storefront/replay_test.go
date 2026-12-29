package storefront_test

import (
	"testing"
	"time"

	"mpbuilder/apikernel"
	"mpbuilder/testkit/httpreplay"
)

// The recording ran both scenarios against one server, a second per exchange. These are the runs of consecutive
// exchanges in the order they were made; the backoffice ones build up the state of the orders.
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
	{333, "storefront", 173, 199},
}

// The last exchanges went to a new server with a budget of one request per client.
const (
	firstThrottled = 200
	throttledAt    = 387 * time.Second
)

// Which exchange handed out the token that the exchanges from..to sent. The first match wins.
type tokenUse struct{ from, to, signIn int }

var storefrontTokens = []tokenUse{
	{16, 16, 15}, {20, 22, 19}, {26, 28, 25}, {31, 34, 30}, {37, 58, 36}, {29, 85, 28}, {99, 101, 88}, {107, 107, 88},
	{89, 111, 87}, {113, 113, 112}, {137, 138, 112}, {115, 136, 114}, {140, 140, 139}, {141, 142, 140}, {144, 151, 143},
	{152, 168, 151}, {171, 172, 170}, {174, 174, 173}, {175, 176, 174}, {177, 177, 175}, {187, 199, 170}, {202, 203, 200},
}

var backofficeTokens = []tokenUse{
	{17, 23, 16}, {70, 73, 69}, {83, 99, 82}, {101, 117, 100}, {119, 138, 118}, {141, 142, 140}, {143, 161, 139},
	{1, 161, 1},
}

// These sent a token that nobody was given.
var unknownToken = map[int]bool{17: true, 35: true, 86: true, 183: true, 15 + backofficeOffset: true}

// The exchanges of both folders share one replayer, so the backoffice ones are renumbered.
const backofficeOffset = 1000

func tokenOf(p *httpreplay.Replayer, number int) string {
	if number == 12+backofficeOffset { // a customer tried the backoffice
		return p.TokenFrom(28)
	}
	uses, offset := storefrontTokens, 0
	if number > backofficeOffset {
		uses, offset = backofficeTokens, backofficeOffset
	}
	if !unknownToken[number] {
		for _, u := range uses {
			if u.from+offset <= number && number <= u.to+offset {
				return p.TokenFrom(u.signIn + offset)
			}
		}
	}
	return "non-existent-token"
}

func TestRecordedExchanges(t *testing.T) {
	storefront, backoffice := httpreplay.Load(t, "http/storefront"), httpreplay.Load(t, "http/backoffice")
	a := recordedApp(t)
	p := &httpreplay.Replayer{Context: a.ctx, Handler: a.handler(nil, nil)}
	p.Token = func(e httpreplay.Exchange) string { return tokenOf(p, e.Number) }
	replayed := 0
	for _, run := range recordedRuns {
		for i := range run.to - run.from + 1 {
			a.clock.Set(recordingStart.Plus(time.Duration(run.at+i) * time.Second))
			if run.folder == "storefront" {
				p.Replay(t, storefront[run.from-1+i])
				replayed++
				continue
			}
			e := backoffice[run.from-1+i]
			e.Number += backofficeOffset
			if got := p.Send(t, e); got.Status != e.Status {
				t.Fatalf("backoffice/%s: status %d, want %d: %s", e.File, got.Status, e.Status, got.Body)
			}
		}
	}

	budget := apikernel.RateLimit{PerClient: 1, Global: 10, Window: 10 * time.Minute, TrustProxyHeaders: true}
	throttled := recordedApp(t)
	throttled.clock.Set(recordingStart.Plus(throttledAt))
	p = &httpreplay.Replayer{
		Context: throttled.ctx, Handler: throttled.handler(apikernel.NewRateLimiter(budget), apikernel.NewRateLimiter(budget)),
	}
	p.Token = func(e httpreplay.Exchange) string { return tokenOf(p, e.Number) }
	for _, e := range storefront[firstThrottled-1:] {
		p.Replay(t, e)
		replayed++
	}
	if replayed != len(storefront) {
		t.Errorf("replayed %d of %d exchanges", replayed, len(storefront))
	}
}
