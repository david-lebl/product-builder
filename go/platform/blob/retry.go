package blob

import (
	"context"
	"fmt"
	"math/rand/v2"
	"net/http"
	"time"
)

const (
	maxAttempts = 6
	firstDelay  = 250 * time.Millisecond
	longDelay   = 8 * time.Second
)

// retries repeats requests that failed for a reason that may pass.
type retries struct {
	sleep func(context.Context, time.Duration) error // returns early with ctx's error
}

// do calls attempt until it succeeds, fails for good (again is false) or has failed maxAttempts times.
func (r *retries) do(ctx context.Context, attempt func() (again bool, err error)) error {
	for failures := 1; ; failures++ {
		again, err := attempt()
		if err == nil || !again {
			return err
		}
		if err := r.pause(ctx, failures, err); err != nil {
			return err
		}
	}
}

// pause waits before the next attempt. It returns cause when there must not be one.
func (r *retries) pause(ctx context.Context, failures int, cause error) error {
	if failures >= maxAttempts {
		return cause
	}
	delay := min(firstDelay<<(failures-1), longDelay)
	delay = delay/2 + rand.N(delay/2+1)
	if err := r.sleep(ctx, delay); err != nil {
		return fmt.Errorf("%w while retrying: %w", err, cause)
	}
	return nil
}

func sleep(ctx context.Context, d time.Duration) error {
	timer := time.NewTimer(d)
	defer timer.Stop()
	select {
	case <-timer.C:
		return nil
	case <-ctx.Done():
		return ctx.Err()
	}
}

func transient(status int) bool {
	return status == http.StatusRequestTimeout || status == http.StatusTooManyRequests || status >= 500
}
