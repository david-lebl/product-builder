package server

import (
	"context"
	"errors"
	"fmt"
	"log/slog"
	"net"
	"net/http"
	"strconv"
	"time"

	"mpbuilder/apikernel"
	"mpbuilder/backoffice"
	"mpbuilder/modules/artwork"
	"mpbuilder/platform/db"
	"mpbuilder/shared"
	"mpbuilder/storefront"
	"mpbuilder/wiring"
)

// requestHeadroom is what a request may be larger than one upload part. JSON bodies are a few KiB.
const requestHeadroom = shared.MiB

// Throttles are the request budgets of the public write routes. A nil limiter allows everything.
type Throttles struct {
	Uploads       *apikernel.RateLimiter
	GuestSessions *apikernel.RateLimiter
}

// NewHandler serves both applications and the system routes. ready decides about /readyz.
func NewHandler(c *wiring.Contexts, corsOrigin string, policy artwork.StoragePolicy, t Throttles, ready func(context.Context) error) http.Handler {
	mux := http.NewServeMux()
	storefront.New(storefrontDeps(c)).Register(mux, t.Uploads, t.GuestSessions)
	backoffice.New(backofficeDeps(c)).Register(mux, t.Uploads)
	registerSystem(mux, c.Blobs, c.Storage(), ready)
	return apikernel.NewHandler(mux, apikernel.HandlerConfig{
		MaxRequestBytes: int64(policy.UploadPartSize + requestHeadroom),
		CorsOrigin:      corsOrigin,
		CorsHeaders:     []string{"Content-Type", "Authorization", "X-Order-Key"},
	})
}

// open builds the application a configuration describes. close releases its database.
func (c Config) open(ctx context.Context) (contexts *wiring.Contexts, close func(), err error) {
	options := wiring.Options{Registry: c.registry(), Mail: c.Mail.sender(), Branding: c.Branding}
	if c.Database == nil {
		contexts, err = wiring.Memory(ctx, options)
		return contexts, func() {}, err
	}
	if options.Blobs, err = c.Blobs.open(); err != nil {
		return nil, nil, err
	}
	database, err := db.Connect(ctx, *c.Database, wiring.Migrations...)
	if err != nil {
		return nil, nil, err
	}
	if contexts, err = wiring.Postgres(ctx, database, options); err == nil {
		err = wiring.SeedPostgres(ctx, database, contexts, c.DemoData)
	}
	if err != nil {
		database.Close()
		return nil, nil, err
	}
	return contexts, database.Close, nil
}

const (
	headerTimeout   = 30 * time.Second
	idleTimeout     = 2 * time.Minute
	shutdownTimeout = 15 * time.Second
)

// Run serves until ctx is cancelled, then finishes the requests and the background work in progress. It calls
// listening with the base URL once connections are accepted.
func Run(ctx context.Context, c Config, t Throttles, listening func(url string)) error {
	contexts, closeDatabase, err := c.open(ctx)
	if err != nil {
		return err
	}
	defer closeDatabase()

	listener, err := net.Listen("tcp", net.JoinHostPort(c.Http.Host, strconv.Itoa(c.Http.Port)))
	if err != nil {
		return err
	}
	requests, abortRequests := context.WithCancel(context.WithoutCancel(ctx))
	defer abortRequests()
	server := &http.Server{
		BaseContext:       func(net.Listener) context.Context { return requests },
		Handler:           NewHandler(contexts, c.Http.CorsOrigin, artwork.DefaultStoragePolicy(), t, contexts.Ready),
		ReadHeaderTimeout: headerTimeout,
		IdleTimeout:       idleTimeout,
		ErrorLog:          slog.NewLogLogger(slog.Default().Handler(), slog.LevelWarn),
	}

	background, stopBackground := context.WithCancel(ctx)
	backgroundDone := make(chan struct{})
	go func() {
		defer close(backgroundDone)
		contexts.RunBackground(background)
	}()
	defer func() {
		stopBackground()
		<-backgroundDone
	}()

	failed := make(chan error, 1)
	go func() { failed <- server.Serve(listener) }()
	listening("http://" + listener.Addr().String())

	select {
	case err := <-failed:
		return err
	case <-ctx.Done():
	}
	slog.Info("shutting down")
	grace, cancel := context.WithTimeout(context.WithoutCancel(ctx), shutdownTimeout)
	defer cancel()
	if err := server.Shutdown(grace); err != nil {
		abortRequests() // or closing the database would wait for them
		if errors.Is(err, context.DeadlineExceeded) {
			return fmt.Errorf("requests still running after %s", shutdownTimeout)
		}
		return err
	}
	return nil
}
