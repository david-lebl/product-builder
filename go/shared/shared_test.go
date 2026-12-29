package shared_test

import (
	"bytes"
	"context"
	"errors"
	"io"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"testing/iotest"
	"time"

	. "mpbuilder/shared"
	"mpbuilder/testkit"
	"mpbuilder/wire"
)

func TestDecimalScales(t *testing.T) {
	for _, c := range []struct{ got, want string }{
		{MustDec("10.00").Div(Dec(4)).String(), "2.50"},
		{MustDec("62370").Div(Dec(1_000_000)).String(), "0.06237"},
		{Dec(100).Div(Dec(10)).String(), "10"},
		{Dec(1).Div(Dec(3)).String(), "0.3333333333333333333333333333333333"},
		{Zero.Div(MustDec("2.5")).String(), "0"},
		{MustDec("0.00").Div(Dec(4)).String(), "0.00"},
		{MustDec("1.10").Add(MustDec("2.2")).String(), "3.30"},
		{MustDec("1.10").Mul(MustDec("2.20")).String(), "2.4200"},
		{MustDec("10.005").Round(2).String(), "10.01"},
		{MustDec("-10.005").Round(2).String(), "-10.01"},
		{Dec(10).Round(2).String(), "10.00"},
		{MustDec("0.0010").String(), "0.0010"},
		{MustDec("1E+3").String(), "1000"},
		{MustDec("0.00000001").String(), "0.00000001"},
		{MustDec("2.1").Ceil().String(), "3"},
		{MustDec("-2.1").Floor().String(), "-3"},
		{Decimal{}.String(), "0"},
		{Dec(20).Div(Hundred).String(), "0.2"},
		{MustDec("20.00").Div(Hundred).String(), "0.20"},
		{MustDec("0.00").Div(Hundred).String(), "0.00"},
		{Dec(3000).Div(Hundred).String(), "30"},
		{MustDec("-0").String(), "0"},
		{MustDec("0.00").Mul(Dec(-1)).String(), "0.00"},
		{MustDec("-0.001").Round(2).String(), "0.00"},
		{MustDec("-0.5").Ceil().String(), "0"},
	} {
		if c.got != c.want {
			t.Errorf("got %s, want %s", c.got, c.want)
		}
	}
	if !MustDec("1.0").Equal(MustDec("1.00")) || MustDec("-2.9").Int() != -2 {
		t.Error("comparison ignores the scale; Int truncates")
	}
	for _, bad := range []string{"", "abc", "NaN", "Infinity", "1,5", "1e300", "1e-300", strings.Repeat("9", 210)} {
		if _, err := ParseDecimal(bad); err == nil {
			t.Errorf("%q parsed", bad)
		}
	}
}

// Results of one operation must not alias the operands' storage, also beyond the inline coefficient size.
func TestDecimalIsImmutable(t *testing.T) {
	big := MustDec("1234567890123456789012345678901.23")
	copied := big
	_ = copied.Add(big).Mul(Dec(3)).Round(1).Neg()
	if big.String() != "1234567890123456789012345678901.23" {
		t.Errorf("operand changed to %s", big)
	}
}

func TestPercentAndTax(t *testing.T) {
	p, _ := NewPercentage(Dec(15))
	testkit.Equal(t, MoneyOf("85.00"), p.ApplyDiscount(MoneyInt(100)))
	testkit.Equal(t, MoneyOf("121.00"), TaxCzStandard.NetToGross(MoneyInt(100)))
	if _, err := NewPercentage(Dec(101)); err == nil || err.Error() != "Percentage must be between 0 and 100, got 101" {
		t.Error(err)
	}
}

func TestInstantFormat(t *testing.T) {
	for _, raw := range []string{"2025-06-15T12:00:00Z", "2025-06-15T12:00:00.120Z", "2025-06-15T12:00:00.123456Z", "2025-06-15T12:00:00.000000001Z"} {
		if got := MustInstant(raw).String(); got != raw {
			t.Errorf("got %s, want %s", got, raw)
		}
	}
}

func TestManualClock(t *testing.T) {
	ctx, clock := WithManualClock(t.Context(), MustInstant("2026-01-15T10:00:00Z"))
	clock.Advance(2 * time.Hour)
	testkit.Equal(t, MustInstant("2026-01-15T12:00:00Z"), Now(ctx))
}

type sampleRequest struct {
	Id       CategoryId              `json:"id"`
	Note     *string                 `json:"note,omitzero"`
	Tags     []string                `json:"tags"`
	Owner    Shopper                 `json:"owner"`
	Defaults bool                    `json:"defaults" wire:"default"`
	ByColour map[Currency]Percentage `json:"byColour"`
	Count    Quantity                `json:"count" wire:"default"`
}

type sampleSteps struct {
	Steps wire.NonEmpty[int] `json:"steps"`
}

func TestStrictDecodingOfOtherShapes(t *testing.T) {
	for _, body := range []string{`{}`, `{"steps":null}`, `{"steps":[]}`, `{"steps":[3000000000]}`, `null`} {
		if _, err := wire.Decode[sampleSteps]([]byte(body)); err == nil {
			t.Errorf("%s accepted", body)
		}
	}
	if _, err := wire.Decode[Shopper]([]byte(`{"Guest":null}`)); err == nil {
		t.Error("null case body accepted")
	}
}

func TestStrictDecoding(t *testing.T) {
	ok := `{"id":"c","owner":{"Guest":{"guestId":"g"}}`
	if _, err := wire.Decode[sampleRequest]([]byte(ok + `,"unknown":[{"a":1}],"note":null}`)); err != nil {
		t.Error(err)
	}
	for body, want := range map[string]string{
		`{"owner":{"Guest":{"guestId":"g"}}}`:           `missing required field "id"`,
		`{"id":null,"owner":{"Guest":{"guestId":"g"}}}`: `missing required field "id"`,
		ok + `,"defaults":null}`:                        `missing required field "defaults"`,
		`{"id":"c"}`:                                    `missing required field "owner"`,
		`{"id":"c","owner":{"Guest":{}}}`:               `missing required field "guestId"`,
		`{"id":"c","owner":{"Nobody":{}}}`:              `illegal discriminator "Nobody"`,
		`{"id":"c","owner":"Guest"}`:                    `expected '{'`,
		`{"id":" ","owner":{"Guest":{"guestId":"g"}}}`:  `Invalid CategoryId: CategoryId must not be empty`,
		ok + `,"byColour":{"XXX":"1"}}`:                 `Invalid Currency: unknown value 'XXX'`,
		ok + `,"byColour":{"CZK":"101"}}`:               `Invalid Percentage: Percentage must be between 0 and 100, got 101`,
		ok + `,"count":3000000000}`:                     `too large for int`,
		ok + `,"byColour":{"CZK":1}}`:                   ``,
	} {
		if _, err := wire.Decode[sampleRequest]([]byte(body)); err == nil || !strings.Contains(err.Error(), want) {
			t.Errorf("%s: want %q, got %v", body, want, err)
		}
	}
}

func rejection(t *testing.T, err error) error {
	t.Helper()
	r, ok := AsRejection(err)
	if !ok {
		t.Fatalf("not a rejection: %v", err)
	}
	return r.V
}

func TestIngest(t *testing.T) {
	ctx := t.Context()
	store := NewMemoryBlobs()
	put := func(body string, rules ContentRules) (VerifiedContent, error) {
		_, c, err := Ingest(strings.NewReader(body), rules, func(r io.Reader) (BlobInfo, error) {
			return store.Put(ctx, "k", MediaPdf, r)
		})
		return c, err
	}
	rules := ContentRules{AllowedFormats: []FileFormat{FormatPdf, FormatSvg}, MaxSize: 10 * KiB}
	declared := func(n ByteSize) ContentRules { r := rules; r.DeclaredSize = &n; return r }
	pdf := "%PDF-1.7 hello"

	for name, c := range map[string]struct {
		body  string
		rules ContentRules
		want  error
	}{
		"empty":        {"", rules, ContentEmpty{}},
		"too large":    {pdf + strings.Repeat("x", 20_000), rules, ContentTooLarge{10 * KiB}},
		"short":        {pdf, declared(100), ContentSizeMismatch{100, 14}},
		"long":         {pdf, declared(5), ContentSizeMismatch{5, 14}},
		"declared big": {pdf, declared(GiB), ContentTooLarge{10 * KiB}},
		"format":       {"GIF89a", rules, ContentUnsupportedFormat{Allowed: rules.AllowedFormats}},
		"svg size":     {"<svg>" + strings.Repeat(" ", 6000) + "</svg>", ContentRules{AllowedFormats: []FileFormat{FormatSvg}, MaxSize: 10 * KiB, MaxSvgSize: 5 * KiB}, ContentTooLarge{5 * KiB}},
		"script":       {"<svg><script>x</script></svg>", rules, ContentUnsafe{"contains a <script> element"}},
	} {
		_, err := put(c.body, c.rules)
		testkit.Equal(t, c.want, rejection(t, err))
		if info, _ := store.Stat(ctx, "k"); info != nil {
			t.Errorf("%s: refused bytes were stored", name)
		}
	}
	content, err := put(pdf, declared(14))
	if err != nil {
		t.Fatal(err)
	}
	testkit.Equal(t, VerifiedContent{FormatPdf, 14, Sha256Of([]byte(pdf))}, content)
	if _, err := io.ReadAll(Exactly(strings.NewReader("abc"), 4)); rejection(t, err) != (ContentSizeMismatch{4, 3}) {
		t.Error(err)
	}
}

func TestBlobKeys(t *testing.T) {
	for _, bad := range []string{"", "/a", "a//b", "a/../b", "a/.hidden", "a/", "ž"} {
		if _, err := NewBlobKey(bad); err == nil {
			t.Errorf("%q accepted", bad)
		}
	}
	if BlobKey("a/b/c.pdf").FileName() != "c.pdf" {
		t.Error("file name")
	}
}

type testEvent struct{ n int }

func (testEvent) OccurredAt() Instant { return Instant{} }

func TestEventBusIsolatesFailures(t *testing.T) {
	bus := NewEventBus()
	var got []int
	for name, h := range map[string]func(context.Context, testEvent) error{
		"fails":  func(context.Context, testEvent) error { return errors.New("no") },
		"panics": func(context.Context, testEvent) error { panic("boom") },
		"works": func(ctx context.Context, e testEvent) error {
			if ctx.Err() == nil {
				got = append(got, e.n)
			}
			return nil
		},
	} {
		if err := bus.Register(OnEvent(name, h)); err != nil {
			t.Fatal(err)
		}
	}
	if bus.Register(OnEvent("works", func(context.Context, testEvent) error { return nil })) == nil {
		t.Error("duplicate name accepted")
	}
	rec := bus.Record()
	cancelled, cancel := context.WithCancel(t.Context())
	cancel()
	bus.Publish(cancelled, testEvent{7})
	rec.Close()
	bus.Publish(t.Context(), testEvent{8})
	if len(got) != 2 || len(DrainOf[testEvent](rec)) != 1 {
		t.Errorf("got %v", got)
	}
}

func TestCached(t *testing.T) {
	var loads atomic.Int32
	entered, release := make(chan struct{}), make(chan struct{})
	c := NewCached(func(context.Context) (int32, error) {
		n := loads.Add(1)
		if n == 1 {
			close(entered)
			<-release
			return 0, errors.New("first load fails")
		}
		return n, nil
	})
	failed := make(chan error, 1)
	go func() { _, err := c.Get(context.Background()); failed <- err }()
	<-entered
	// A caller joining the running load gives up on its own without disturbing it.
	cancelled, cancel := context.WithCancel(t.Context())
	cancel()
	if _, err := c.Get(cancelled); !errors.Is(err, context.Canceled) {
		t.Error(err)
	}
	close(release)
	if err := <-failed; err == nil {
		t.Error("the waiter must see the failure")
	}
	var wg sync.WaitGroup
	for range 10 {
		wg.Go(func() {
			if n, err := c.Get(t.Context()); n != 2 || err != nil {
				t.Errorf("got %d, %v", n, err)
			}
		})
	}
	wg.Wait()
	c.Invalidate()
	if n, _ := c.Get(t.Context()); n != 3 {
		t.Errorf("got %d after invalidation", n)
	}
}

// An optional amount of zero is present; only nil is absent.
func TestOptionalZeroAmountIsWritten(t *testing.T) {
	type sample struct {
		Money *Money   `json:"money,omitzero"`
		Dec   *Decimal `json:"dec,omitzero"`
	}
	if got := string(testkit.Encode(t, sample{Money: Ptr(MoneyInt(0))})); got != `{"money":"0"}` {
		t.Error(got)
	}
}

// The caller that started a load may go away; the load still serves everybody else.
func TestCachedLoadOutlivesItsCaller(t *testing.T) {
	entered, release := make(chan struct{}), make(chan struct{})
	c := NewCached(func(ctx context.Context) (int, error) {
		close(entered)
		<-release
		return 1, ctx.Err()
	})
	first, cancel := context.WithCancel(t.Context())
	go func() { <-entered; cancel() }()
	if _, err := c.Get(first); !errors.Is(err, context.Canceled) {
		t.Error(err)
	}
	close(release)
	if n, err := c.Get(t.Context()); n != 1 || err != nil {
		t.Error(n, err)
	}
}

func TestBlankTranslationIsKept(t *testing.T) {
	s, err := wire.Decode[LocalizedString]([]byte(`{"En":"x","Cs":""}`))
	if err != nil || s.In(Cs) != "" || string(testkit.Encode(t, s)) != `{"En":"x","Cs":""}` {
		t.Error(s, err)
	}
	if LocalizedEn("x").In(Cs) != "x" {
		t.Error("falls back to English")
	}
}

func TestMemoryBlobsKeepLargeBodiesAndRefuseTruncatedOnes(t *testing.T) {
	store := NewMemoryBlobs()
	for _, size := range []int{0, 1, 4096, 4097, 3<<20 + 5} {
		body := make([]byte, size)
		for i := range body {
			body[i] = byte(i % 251)
		}
		info, err := store.Put(t.Context(), "k", MediaPdf, iotest.HalfReader(bytes.NewReader(body)))
		if err != nil || int(info.Size) != size {
			t.Fatalf("%d bytes: got %v, %v", size, info, err)
		}
		content, err := store.Open(t.Context(), "k")
		if err != nil {
			t.Fatal(err)
		}
		if got, err := io.ReadAll(content.Body); err != nil || !bytes.Equal(got, body) {
			t.Errorf("%d bytes: read %d back, %v", size, len(got), err)
		}
	}
	// This is how net/http reports a client that went away.
	truncated := io.MultiReader(strings.NewReader("half"), iotest.ErrReader(io.ErrUnexpectedEOF))
	if _, err := store.Put(t.Context(), "truncated", MediaPdf, truncated); err != io.ErrUnexpectedEOF {
		t.Errorf("got %v", err)
	}
	if info, _ := store.Stat(t.Context(), "truncated"); info != nil {
		t.Error("a truncated body was stored")
	}
}
