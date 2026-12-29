// Command mp-server is the backend of the storefront and the backoffice.
package main

import (
	"context"
	"errors"
	"flag"
	"fmt"
	"io"
	"log/slog"
	"os"
	"os/signal"
	"runtime/debug"
	"strconv"
	"strings"
	"syscall"
	"time"

	"mpbuilder/apikernel"
	"mpbuilder/platform/config"
	"mpbuilder/server"
)

const usage = `Usage: mp-server <command> [options]

Commands:
  prod           Production server: PostgreSQL (DATABASE_URL is required) and the configured file store. Seeds only
                 the catalog and the pricing.
  dev-memory     Demo server that keeps everything in memory.
  dev-postgres   Demo server on a local PostgreSQL. The defaults match docker-compose.yml.

The configuration comes from environment variables (see README.md). Options override it:
`

// gcPercent lets the heap grow to five times the live data between two collections. The live data are a few MB, so
// Go's default of 100 would collect hundreds of times a second under load. The GOGC variable overrides it.
const gcPercent = 400

func main() {
	if os.Getenv("GOGC") == "" {
		debug.SetGCPercent(gcPercent)
	}
	slog.SetDefault(slog.New(slog.NewTextHandler(os.Stderr, &slog.HandlerOptions{Level: logLevel()})))
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt, syscall.SIGTERM)
	defer stop()

	o, err := parse(os.Args[1:], os.Stderr)
	switch {
	case errors.Is(err, flag.ErrHelp):
		return
	case err != nil:
		fmt.Fprintln(os.Stderr, err)
		os.Exit(2)
	}
	if err := run(ctx, o); err != nil {
		slog.Error("server failed", "error", err)
		os.Exit(1)
	}
}

func logLevel() slog.Level {
	var level slog.Level
	if err := level.UnmarshalText([]byte(os.Getenv("LOG_LEVEL"))); err != nil {
		return slog.LevelInfo
	}
	return level
}

func run(ctx context.Context, o options) error {
	c, err := o.configure(config.FromProcess())
	if err != nil {
		return err
	}
	if o.host != "" {
		c.Http.Host = o.host
	}
	if o.port >= 0 {
		c.Http.Port = o.port
	}
	slog.Info("starting", "command", o.command, "config", c.String())
	return server.Run(ctx, c, o.throttles(), func(url string) {
		fmt.Println("Listening on", url) // scripts and tests wait for this line
	})
}

type options struct {
	command    string
	configure  func(*config.Reader) (server.Config, error)
	host       string
	port       int // -1 leaves the configured one
	noThrottle bool
	uploads    limit
	sessions   limit
}

func parse(args []string, output io.Writer) (options, error) {
	o := options{uploads: limit(apikernel.UploadsLimit), sessions: limit(apikernel.GuestSessionsLimit)}
	flags := flag.NewFlagSet("mp-server", flag.ContinueOnError)
	flags.SetOutput(output)
	flags.Usage = func() {
		fmt.Fprint(output, usage)
		flags.PrintDefaults()
	}
	flags.StringVar(&o.host, "host", "", "listen `address` (HOST, default 0.0.0.0)")
	flags.IntVar(&o.port, "port", -1, "listen `port`, 0 for any free one (PORT, default 8080)")
	flags.BoolVar(&o.noThrottle, "no-throttle", false, "disable the rate limits")
	flags.Var(&o.uploads, "upload-limit", "upload budget as `client,total,seconds[,trustProxyHeaders]`")
	flags.Var(&o.sessions, "session-limit", "guest session budget as `client,total,seconds[,trustProxyHeaders]`")

	if len(args) > 0 && !strings.HasPrefix(args[0], "-") {
		o.command, args = args[0], args[1:]
	}
	if err := flags.Parse(args); err != nil {
		return o, err
	}
	if flags.NArg() > 0 {
		return o, fmt.Errorf("unexpected argument '%s'", flags.Arg(0))
	}
	if o.port > 65535 {
		return o, fmt.Errorf("invalid port %d", o.port)
	}
	switch o.command {
	case "prod":
		o.configure = server.ProdConfig
	case "dev-memory":
		o.configure = server.MemoryConfig
	case "dev-postgres":
		o.configure = server.DevPostgresConfig
	case "":
		return o, errors.New("missing command\n\n" + usage)
	default:
		return o, fmt.Errorf("unknown command '%s'", o.command)
	}
	return o, nil
}

func (o options) throttles() server.Throttles {
	if o.noThrottle {
		return server.Throttles{}
	}
	return server.Throttles{
		Uploads:       apikernel.NewRateLimiter(apikernel.RateLimit(o.uploads)),
		GuestSessions: apikernel.NewRateLimiter(apikernel.RateLimit(o.sessions)),
	}
}

// limit is a rate limit as a command-line flag.
type limit apikernel.RateLimit

func (l *limit) String() string {
	return fmt.Sprintf("%d,%d,%d,%t", l.PerClient, l.Global, int(l.Window/time.Second), l.TrustProxyHeaders)
}

func (l *limit) Set(raw string) error {
	parts := strings.Split(raw, ",")
	if len(parts) == 3 {
		parts = append(parts, "false")
	}
	if len(parts) != 4 {
		return errors.New("expected 3 or 4 values")
	}
	var numbers [3]int
	for i := range numbers {
		n, err := strconv.Atoi(strings.TrimSpace(parts[i]))
		if err != nil || n < 1 {
			return fmt.Errorf("'%s' is not a positive number", parts[i])
		}
		numbers[i] = n
	}
	trust, err := strconv.ParseBool(strings.TrimSpace(parts[3]))
	if err != nil {
		return fmt.Errorf("'%s' is not true or false", parts[3])
	}
	*l = limit{
		PerClient: numbers[0], Global: numbers[1], Window: time.Duration(numbers[2]) * time.Second, TrustProxyHeaders: trust,
	}
	return nil
}
