package apikernel

import (
	"context"
	"net/http"

	"mpbuilder/shared"
)

// Endpoint answers one request. [Routes.Handle] and [Handle] write the result:
//
//   - NoContent: 204
//   - Raw: the given bytes; Download: a stored file
//   - WithStatus(…): that status with the JSON of the value
//   - anything else: 200 with its JSON
//
// and the error: a *Malformed, Status or *http.MaxBytesError as the protocol answers it, a typed error of the BFF as its
// envelope, any other error as an empty 500.
type Endpoint func(*http.Request) (any, error)

// Arg decodes one argument of a facade method from the request.
type Arg[A any] = func(*http.Request) (A, error)

// NoContent is the result of an endpoint without an answer.
type NoContent struct{}

// Raw is an answer that is already encoded, such as a cached document.
type Raw struct {
	ContentType string // empty means JSON
	Body        []byte
}

// Download streams a stored object with its stored content type and closes it.
type Download struct {
	Content *shared.BlobContent
	Headers map[string]string
}

type withStatus struct {
	status int
	value  any
}

func WithStatus(status int, value any) any { return withStatus{status, value} }

// Created makes e answer 201.
func Created(e Endpoint) Endpoint {
	return func(r *http.Request) (any, error) {
		v, err := e(r)
		return WithStatus(http.StatusCreated, v), err
	}
}

// Route is the general form, for endpoints that do not fit Route0 to Route4 and Do1 to Do4.
func Route[Out any](f func(context.Context, *http.Request) (Out, error)) Endpoint {
	return func(r *http.Request) (any, error) { return f(r.Context(), r) }
}

// refusal picks which decoding failure to answer: a malformed request before a missing session.
func refusal(errs ...error) (first error) {
	for _, err := range errs {
		if isProtocolError(err) {
			return err
		}
		if first == nil {
			first = err
		}
	}
	return first
}

func Route0[Out any](f func(context.Context) (Out, error)) Endpoint {
	return func(r *http.Request) (any, error) { return f(r.Context()) }
}

func Route1[A, Out any](a Arg[A], f func(context.Context, A) (Out, error)) Endpoint {
	return func(r *http.Request) (any, error) {
		x, err := a(r)
		if err != nil {
			return nil, err
		}
		return f(r.Context(), x)
	}
}

func Route2[A, B, Out any](a Arg[A], b Arg[B], f func(context.Context, A, B) (Out, error)) Endpoint {
	return func(r *http.Request) (any, error) {
		x, errA := a(r)
		y, errB := b(r)
		if err := refusal(errA, errB); err != nil {
			return nil, err
		}
		return f(r.Context(), x, y)
	}
}

func Route3[A, B, C, Out any](a Arg[A], b Arg[B], c Arg[C], f func(context.Context, A, B, C) (Out, error)) Endpoint {
	return func(r *http.Request) (any, error) {
		x, errA := a(r)
		y, errB := b(r)
		z, errC := c(r)
		if err := refusal(errA, errB, errC); err != nil {
			return nil, err
		}
		return f(r.Context(), x, y, z)
	}
}

func Route4[A, B, C, D, Out any](a Arg[A], b Arg[B], c Arg[C], d Arg[D], f func(context.Context, A, B, C, D) (Out, error)) Endpoint {
	return func(r *http.Request) (any, error) {
		w, errA := a(r)
		x, errB := b(r)
		y, errC := c(r)
		z, errD := d(r)
		if err := refusal(errA, errB, errC, errD); err != nil {
			return nil, err
		}
		return f(r.Context(), w, x, y, z)
	}
}

// Do1 to Do4 are the routes of methods that return only an error; they answer 204.

func Do1[A any](a Arg[A], f func(context.Context, A) error) Endpoint {
	return Route1(a, func(ctx context.Context, x A) (NoContent, error) { return NoContent{}, f(ctx, x) })
}

func Do2[A, B any](a Arg[A], b Arg[B], f func(context.Context, A, B) error) Endpoint {
	return Route2(a, b, func(ctx context.Context, x A, y B) (NoContent, error) { return NoContent{}, f(ctx, x, y) })
}

func Do3[A, B, C any](a Arg[A], b Arg[B], c Arg[C], f func(context.Context, A, B, C) error) Endpoint {
	return Route3(a, b, c, func(ctx context.Context, x A, y B, z C) (NoContent, error) { return NoContent{}, f(ctx, x, y, z) })
}

func Do4[A, B, C, D any](a Arg[A], b Arg[B], c Arg[C], d Arg[D], f func(context.Context, A, B, C, D) error) Endpoint {
	return Route4(a, b, c, d, func(ctx context.Context, w A, x B, y C, z D) (NoContent, error) {
		return NoContent{}, f(ctx, w, x, y, z)
	})
}
