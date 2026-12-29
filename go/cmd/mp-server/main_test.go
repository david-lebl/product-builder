package main

import (
	"errors"
	"flag"
	"io"
	"strings"
	"testing"
	"time"

	"mpbuilder/apikernel"
)

func TestOptions(t *testing.T) {
	o, err := parse(strings.Fields("dev-postgres --host 127.0.0.1 --port 0 --upload-limit 1,2,600,true --session-limit 2,100,60"), io.Discard)
	if err != nil {
		t.Fatal(err)
	}
	if o.command != "dev-postgres" || o.host != "127.0.0.1" || o.port != 0 ||
		o.uploads != (limit{PerClient: 1, Global: 2, Window: 10 * time.Minute, TrustProxyHeaders: true}) ||
		o.sessions != (limit{PerClient: 2, Global: 100, Window: time.Minute}) {
		t.Errorf("got %+v", o)
	}

	o, err = parse([]string{"prod"}, io.Discard)
	if err != nil || o.port != -1 || o.uploads != limit(apikernel.UploadsLimit) || o.sessions != limit(apikernel.GuestSessionsLimit) {
		t.Errorf("got %+v, %v", o, err)
	}
	o, err = parse([]string{"prod", "--no-throttle"}, io.Discard)
	if throttles := o.throttles(); err != nil || throttles.Uploads != nil || throttles.GuestSessions != nil {
		t.Errorf("got %+v, %v", o, err)
	}
}

func TestRefusedOptions(t *testing.T) {
	for args, want := range map[string]string{
		"":                              "missing command",
		"serve":                         "unknown command 'serve'",
		"prod extra":                    "unexpected argument 'extra'",
		"prod --port 70000":             "invalid port 70000",
		"prod --port x":                 "invalid value",
		"prod --upload-limit 1,2":       "expected 3 or 4 values",
		"prod --upload-limit 1,0,3":     "'0' is not a positive number",
		"prod --upload-limit 1,2,3,yes": "'yes' is not true or false",
	} {
		if _, err := parse(strings.Fields(args), io.Discard); err == nil || !strings.Contains(err.Error(), want) {
			t.Errorf("%q: got %v, want %s", args, err, want)
		}
	}
	if _, err := parse([]string{"--help"}, io.Discard); !errors.Is(err, flag.ErrHelp) {
		t.Errorf("got %v", err)
	}
}
