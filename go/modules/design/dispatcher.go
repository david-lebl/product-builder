package design

import (
	"context"
	"fmt"
	"log/slog"
	"time"

	"mpbuilder/shared"
)

// Dispatcher renders queued manufacturing PDFs in the background, outside the checkout request.
type Dispatcher struct {
	Service ProductionService
	// Interval is the pause between two looks at the queue; 0 means 2 seconds.
	Interval time.Duration
	// StaleAfter is how long a job may be running at startup before it counts as lost in a crash; 0 means 10 minutes.
	StaleAfter time.Duration
}

// Run requeues the jobs a crash left behind and then works until ctx is cancelled. It returns once the job at hand is
// abandoned (and back in the queue). Failures are logged and never end the loop.
func (d Dispatcher) Run(ctx context.Context) {
	interval, staleAfter := d.Interval, d.StaleAfter
	if interval <= 0 {
		interval = 2 * time.Second
	}
	if staleAfter <= 0 {
		staleAfter = 10 * time.Minute
	}
	attempt(ctx, "production PDF worker: stale job recovery failed", func() error {
		n, err := d.Service.RecoverStaleGenerating(ctx, shared.Now(ctx).Plus(-staleAfter))
		if n > 0 {
			slog.WarnContext(ctx, "production PDF worker: requeued stale jobs after startup", "jobs", n)
		}
		return err
	})
	pause := time.NewTimer(0)
	defer pause.Stop()
	for {
		select {
		case <-ctx.Done():
			return
		case <-pause.C:
		}
		attempt(ctx, "production PDF worker: cycle failed", func() error {
			r, err := d.Service.ProcessQueued(ctx, DefaultProcessLimit)
			if r.Failed > 0 {
				slog.WarnContext(ctx, "production PDF worker: some PDFs failed",
					"processed", r.Processed, "ready", r.Ready, "failed", r.Failed)
			} else if r.Ready > 0 {
				slog.InfoContext(ctx, "production PDF worker: generated manufacturing PDFs", "ready", r.Ready)
			}
			return err
		})
		pause.Reset(interval)
	}
}

// attempt logs the failure or panic of f, except for the errors caused by the shutdown itself.
func attempt(ctx context.Context, failure string, f func() error) {
	defer func() {
		if p := recover(); p != nil {
			slog.ErrorContext(ctx, failure, "error", fmt.Errorf("panic: %v", p))
		}
	}()
	if err := f(); err != nil && ctx.Err() == nil {
		slog.ErrorContext(ctx, failure, "error", err)
	}
}
