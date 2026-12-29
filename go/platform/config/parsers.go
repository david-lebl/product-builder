package config

import (
	"fmt"
	"math"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"time"
	"unicode"

	"mpbuilder/shared"
)

func String(raw string) (string, error) { return raw, nil }

func Int(raw string) (int, error) {
	n, err := strconv.ParseInt(raw, 10, 32)
	return int(n), err
}

func Int64(raw string) (int64, error) { return strconv.ParseInt(raw, 10, 64) }

func Bool(raw string) (bool, error) {
	switch strings.ToLower(raw) {
	case "true", "yes", "on", "1":
		return true, nil
	case "false", "no", "off", "0":
		return false, nil
	}
	return false, fmt.Errorf("expected a boolean value, but found %s", raw)
}

func Decimal(raw string) (shared.Decimal, error) { return shared.ParseDecimal(raw) }

func Url(raw string) (*url.URL, error) { return url.Parse(raw) }

var (
	isoDuration = regexp.MustCompile(
		`^([-+]?)P(?:([-+]?\d+)D)?(T(?:([-+]?\d+)H)?(?:([-+]?\d+)M)?(?:([-+]?\d+(?:\.\d{0,9})?)S)?)?$`)
	unitDuration = regexp.MustCompile(`^([-+]?(?:\d+\.?\d*|\.\d+))(\p{L}+)$`)
)

var durationUnits = namedUnits()

func namedUnits() map[string]time.Duration {
	units := map[string]time.Duration{}
	for unit, names := range map[time.Duration]string{
		24 * time.Hour:   "d day days",
		time.Hour:        "h hr hrs hour hours",
		time.Minute:      "m min mins minute minutes",
		time.Second:      "s sec secs second seconds",
		time.Millisecond: "ms milli millis millisecond milliseconds",
		time.Microsecond: "µs micro micros microsecond microseconds",
		time.Nanosecond:  "ns nano nanos nanosecond nanoseconds",
	} {
		for name := range strings.FieldsSeq(names) {
			units[name] = unit
		}
	}
	return units
}

// Duration accepts ISO-8601 ("PT1H30M", "P2D") and a number with a unit ("30s", "1.5 hours", "250 ms").
func Duration(raw string) (time.Duration, error) {
	invalid := fmt.Errorf("expected a duration value, but found %s", raw)
	if m := isoDuration.FindStringSubmatch(strings.ToUpper(raw)); m != nil {
		if m[3] == "T" || m[2]+m[3] == "" { // a designator without a component
			return 0, invalid
		}
		total := 0.0
		for i, unit := range map[int]time.Duration{2: 24 * time.Hour, 4: time.Hour, 5: time.Minute, 6: time.Second} {
			if m[i] != "" {
				n, err := strconv.ParseFloat(m[i], 64)
				if err != nil {
					return 0, invalid
				}
				total += n * float64(unit)
			}
		}
		if m[1] == "-" {
			total = -total
		}
		return nanos(total, invalid)
	}
	compact := strings.Map(func(r rune) rune {
		if unicode.IsSpace(r) {
			return -1
		}
		return r
	}, raw)
	m := unitDuration.FindStringSubmatch(compact)
	if m == nil || durationUnits[m[2]] == 0 {
		return 0, invalid
	}
	n, err := strconv.ParseFloat(m[1], 64)
	if err != nil {
		return 0, invalid
	}
	return nanos(n*float64(durationUnits[m[2]]), invalid)
}

func nanos(n float64, invalid error) (time.Duration, error) {
	if math.Abs(n) >= math.MaxInt64 {
		return 0, invalid
	}
	return time.Duration(math.Round(n)), nil
}
