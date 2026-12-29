package shared

import (
	"context"
	"fmt"
	"strings"
	"sync"
	"time"

	"github.com/jackc/pgx/v5/pgtype"
)

// Instant is a UTC point in time. JSON and String follow Java's Instant.toString: fractional seconds in groups of
// three digits (time.Time would trim 120 ms to ".12").
type Instant struct{ t time.Time }

func InstantOf(t time.Time) Instant { return Instant{t.UTC()} }

// MustInstant parses a literal.
func MustInstant(raw string) Instant {
	t, err := time.Parse(time.RFC3339Nano, raw)
	if err != nil {
		panic(err)
	}
	return InstantOf(t)
}

func (a Instant) Time() time.Time               { return a.t }
func (a Instant) Plus(d time.Duration) Instant  { return Instant{a.t.Add(d)} }
func (a Instant) Since(b Instant) time.Duration { return a.t.Sub(b.t) }
func (a Instant) Before(b Instant) bool         { return a.t.Before(b.t) }
func (a Instant) After(b Instant) bool          { return a.t.After(b.t) }
func (a Instant) Equal(b Instant) bool          { return a.t.Equal(b.t) }
func (a Instant) Compare(b Instant) int         { return a.t.Compare(b.t) }
func (a Instant) IsZero() bool                  { return a.t.IsZero() }

func (a Instant) AppendText(b []byte) ([]byte, error) {
	switch ns := a.t.Nanosecond(); {
	case ns == 0:
		return a.t.AppendFormat(b, "2006-01-02T15:04:05Z"), nil
	case ns%1_000_000 == 0:
		return a.t.AppendFormat(b, "2006-01-02T15:04:05.000Z"), nil
	case ns%1_000 == 0:
		return a.t.AppendFormat(b, "2006-01-02T15:04:05.000000Z"), nil
	default:
		return a.t.AppendFormat(b, "2006-01-02T15:04:05.000000000Z"), nil
	}
}

func (a Instant) MarshalText() ([]byte, error) { return a.AppendText(nil) }

func (a Instant) String() string {
	b, _ := a.AppendText(nil)
	return string(b)
}

func (a *Instant) UnmarshalText(b []byte) error {
	t, err := time.Parse(time.RFC3339Nano, strings.ToUpper(string(b)))
	if err != nil {
		return fmt.Errorf("Invalid Instant: '%s'", b)
	}
	*a = InstantOf(t)
	return nil
}

func (a *Instant) ScanTimestamptz(v pgtype.Timestamptz) error {
	if !v.Valid || v.InfinityModifier != pgtype.Finite {
		return fmt.Errorf("cannot scan %v into Instant", v)
	}
	*a = InstantOf(v.Time)
	return nil
}

func (a Instant) TimestamptzValue() (pgtype.Timestamptz, error) {
	return pgtype.Timestamptz{Time: a.t, Valid: true}, nil
}

// LocalDate is a calendar date without a time zone ("2025-06-15").
type LocalDate struct{ t time.Time }

func NewLocalDate(year int, month time.Month, day int) LocalDate {
	return LocalDate{time.Date(year, month, day, 0, 0, 0, 0, time.UTC)}
}

func ParseLocalDate(raw string) (LocalDate, error) {
	t, err := time.Parse(time.DateOnly, raw)
	if err != nil {
		return LocalDate{}, fmt.Errorf("Invalid LocalDate: '%s'", raw)
	}
	return LocalDate{t}, nil
}

// DateIn is the date of a in loc.
func (a Instant) DateIn(loc *time.Location) LocalDate {
	y, m, d := a.t.In(loc).Date()
	return NewLocalDate(y, m, d)
}

func (a LocalDate) PlusDays(n int) LocalDate { return LocalDate{a.t.AddDate(0, 0, n)} }
func (a LocalDate) Weekday() time.Weekday    { return a.t.Weekday() }
func (a LocalDate) Year() int                { return a.t.Year() }
func (a LocalDate) Before(b LocalDate) bool  { return a.t.Before(b.t) }
func (a LocalDate) After(b LocalDate) bool   { return a.t.After(b.t) }
func (a LocalDate) Equal(b LocalDate) bool   { return a.t.Equal(b.t) }
func (a LocalDate) IsZero() bool             { return a.t.IsZero() }
func (a LocalDate) String() string           { return a.t.Format(time.DateOnly) }
func (a LocalDate) StartIn(loc *time.Location) Instant {
	return InstantOf(time.Date(a.t.Year(), a.t.Month(), a.t.Day(), 0, 0, 0, 0, loc))
}
func (a LocalDate) MarshalText() ([]byte, error) { return []byte(a.String()), nil }

func (a *LocalDate) UnmarshalText(b []byte) error {
	d, err := ParseLocalDate(string(b))
	if err == nil {
		*a = d
	}
	return err
}

func (a *LocalDate) ScanDate(v pgtype.Date) error {
	if !v.Valid {
		return fmt.Errorf("cannot scan NULL into LocalDate")
	}
	*a = LocalDate{v.Time}
	return nil
}

func (a LocalDate) DateValue() (pgtype.Date, error) { return pgtype.Date{Time: a.t, Valid: true}, nil }

type clockKey struct{}

// Now is the clock in ctx if a test installed one, else the system clock. It is truncated to microseconds, which is
// what PostgreSQL stores, so a value survives a database round trip.
func Now(ctx context.Context) Instant {
	if c, ok := ctx.Value(clockKey{}).(*ManualClock); ok {
		return c.Now()
	}
	return Instant{time.Now().UTC().Truncate(time.Microsecond)}
}

// ManualClock is a wall clock moved by hand.
type ManualClock struct {
	mu  sync.Mutex
	now Instant
}

// WithManualClock installs a manual clock starting at start.
func WithManualClock(ctx context.Context, start Instant) (context.Context, *ManualClock) {
	c := &ManualClock{now: start}
	return c.Install(ctx), c
}

func (c *ManualClock) Install(ctx context.Context) context.Context {
	return context.WithValue(ctx, clockKey{}, c)
}

func (c *ManualClock) Now() Instant {
	c.mu.Lock()
	defer c.mu.Unlock()
	return c.now
}

func (c *ManualClock) Set(t Instant) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.now = t
}

func (c *ManualClock) Advance(d time.Duration) {
	c.mu.Lock()
	defer c.mu.Unlock()
	c.now = c.now.Plus(d)
}
