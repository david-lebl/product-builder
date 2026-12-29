package wiring

import (
	"context"
	"fmt"
	"log/slog"
	"sync"
	"time"

	"mpbuilder/modules/design"
	"mpbuilder/modules/notifications"
	"mpbuilder/platform/db"
)

const (
	housekeepingInterval  = time.Hour
	notificationsInterval = 2 * time.Second
	productionPdfInterval = time.Second
)

// RunBackground cleans up, sends notifications and renders production PDFs until ctx is cancelled. It returns only when
// all of that has stopped, so the database may be closed after it.
func (c *Contexts) RunBackground(ctx context.Context) {
	var wg sync.WaitGroup
	// Every guest visit leaves a session behind.
	wg.Go(func() { housekeep(ctx, "ended sessions", c.Identity.PurgeEndedSessions) })
	wg.Go(func() { housekeep(ctx, "expired uploads", c.Artwork.PurgeExpiredUploads) })
	wg.Go(func() { notifications.RunDispatcher(ctx, c.Notifications, notificationsInterval) })
	wg.Go(func() { design.Dispatcher{Service: c.Design.Production, Interval: productionPdfInterval}.Run(ctx) })
	wg.Wait()
}

// housekeep runs purge now and then every hour. A failure is logged and left to the next run.
func housekeep(ctx context.Context, what string, purge func(context.Context) (int, error)) {
	pause := time.NewTimer(0)
	defer pause.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-pause.C:
		}
		n, err := purgeSafely(ctx, purge)
		switch {
		case ctx.Err() != nil:
			return
		case err != nil:
			slog.WarnContext(ctx, "housekeeping failed", "purging", what, "error", err)
		default:
			slog.InfoContext(ctx, "housekeeping", "purged", what, "count", n)
		}
		pause.Reset(housekeepingInterval)
	}
}

func purgeSafely(ctx context.Context, purge func(context.Context) (int, error)) (n int, err error) {
	defer func() {
		if p := recover(); p != nil {
			err = fmt.Errorf("panic: %v", p)
		}
	}()
	return purge(ctx)
}

// Storage names where the contexts keep their data: "memory" or "postgres".
func (c *Contexts) Storage() string {
	if c.database == nil {
		return "memory"
	}
	return "postgres"
}

// Ready reports whether requests can be served, that is, whether the database answers.
func (c *Contexts) Ready(ctx context.Context) error {
	if c.database == nil {
		return nil
	}
	if _, err := db.Scalar[int](ctx, c.database, "SELECT 1"); err != nil {
		return fmt.Errorf("database unavailable: %w", err)
	}
	return nil
}
