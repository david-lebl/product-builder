package design_test

import (
	"context"
	"errors"
	"slices"
	"testing"
	"testing/synctest"
	"time"

	"mpbuilder/modules/design"
	"mpbuilder/modules/design/stubpdf"
	"mpbuilder/shared"
)

func TestDispatcherWorksUntilCancelled(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		e := newEnv(t, stubpdf.Renderer{})
		e.ctx = t.Context() // the clock of the bubble
		e.snapshot("s", design.Sticker)
		e.enqueue("before", false)
		ctx, cancel := context.WithCancel(e.ctx)
		done := make(chan struct{})
		go func() {
			defer close(done)
			design.Dispatcher{Service: e.Production, Interval: time.Second}.Run(ctx)
		}()
		status := func(id design.ProductionOutputId) design.ProductionOutputStatusCase { return e.output(id).Status.V }

		synctest.Wait()
		if s := status("before"); s != (design.Ready{}) {
			t.Errorf("the queue of the last run is %T", s)
		}
		e.enqueue("later", false)
		time.Sleep(time.Second)
		synctest.Wait()
		if s := status("later"); s != (design.Ready{}) {
			t.Errorf("after an interval the job is %T", s)
		}
		cancel()
		synctest.Wait()
		select {
		case <-done:
		default:
			t.Error("Run did not return")
		}
		e.enqueue("after", false)
		time.Sleep(time.Minute)
		if s := status("after"); s != (design.Queued{}) {
			t.Errorf("a stopped dispatcher made it %T", s)
		}
	})
}

// scripted answers each call of the dispatcher with the next step.
type scripted struct {
	design.ProductionService
	calls     []string
	olderThan shared.Instant
	process   []func() error
}

func (s *scripted) RecoverStaleGenerating(_ context.Context, olderThan shared.Instant) (int, error) {
	s.calls = append(s.calls, "recover")
	s.olderThan = olderThan
	return 0, errors.New("database is down")
}

func (s *scripted) ProcessQueued(context.Context, int) (design.DispatchReport, error) {
	s.calls = append(s.calls, "process")
	step := s.process[0]
	s.process = s.process[1:]
	return design.DispatchReport{}, step()
}

func TestDispatcherSurvivesFailures(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		ctx, cancel := context.WithCancel(t.Context())
		s := &scripted{process: []func() error{
			func() error { return errors.New("database is down") },
			func() error { panic("bug") },
			func() error { cancel(); return ctx.Err() },
		}}
		started := time.Now()
		design.Dispatcher{Service: s}.Run(ctx)
		if want := []string{"recover", "process", "process", "process"}; !slices.Equal(s.calls, want) {
			t.Errorf("calls %q", s.calls)
		}
		if d := time.Since(started); d != 4*time.Second {
			t.Errorf("two pauses took %s", d)
		}
		if want := shared.InstantOf(started.Add(-10 * time.Minute)); s.olderThan != want {
			t.Errorf("recovered jobs older than %s, want %s", s.olderThan, want)
		}
	})
}
