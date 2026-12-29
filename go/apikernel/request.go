package apikernel

import (
	"errors"
	"io"
	"net/http"
	"strings"
	"unicode/utf8"

	"mpbuilder/wire"
)

// Path decodes a path parameter with a domain type's constructor (or [Enum]). A refused value is a 400 that quotes the
// whole path.
func Path[A any](name string, parse func(string) (A, error)) Arg[A] {
	return func(r *http.Request) (A, error) {
		v, err := parse(pathValue(r, name))
		if err != nil {
			_, template, _ := strings.Cut(r.Pattern, " ")
			err = malformedPath("Malformed path " + validUTF8(r.URL.Path) + " failed to decode using " + template + ": " + err.Error())
		}
		return v, err
	}
}

func pathValue(r *http.Request, name string) string { return validUTF8(r.PathValue(name)) }

// validUTF8 replaces every invalid byte with U+FFFD. Neither JSON nor PostgreSQL takes invalid UTF-8.
func validUTF8(s string) string {
	if utf8.ValidString(s) {
		return s
	}
	return string([]rune(s))
}

// PathSegment is [Path] for the file download routes, whose 400 quotes only the segment.
func PathSegment[A any](name string, parse func(string) (A, error)) Arg[A] {
	return func(r *http.Request) (A, error) {
		raw := pathValue(r, name)
		v, err := parse(raw)
		if err != nil {
			err = malformedPath("Malformed path segment '" + raw + "': " + err.Error())
		}
		return v, err
	}
}

// Enum is the constructor [Path] needs for an enum.
func Enum[T ~string](all []T) func(string) (T, error) {
	return func(raw string) (T, error) {
		v, ok := wire.ParseEnum(raw, all)
		if !ok {
			return v, errors.New("unknown value '" + raw + "'")
		}
		return v, nil
	}
}

// Bearer is the token of an "Authorization: Bearer …" header, or "".
func Bearer(r *http.Request) string {
	const scheme = "Bearer "
	header := strings.TrimSpace(r.Header.Get("Authorization"))
	if len(header) < len(scheme) || !strings.EqualFold(header[:len(scheme)], scheme) {
		return ""
	}
	return strings.TrimSpace(header[len(scheme):])
}

// Stream is the raw request body.
func Stream(r *http.Request) (io.Reader, error) { return requestBody{r.Body}, nil }

// requestBody blames the client for a body that cannot be read: it is cut short or its framing is broken.
type requestBody struct{ io.Reader }

func (b requestBody) Read(p []byte) (int, error) {
	n, err := b.Reader.Read(p)
	if _, tooLarge := errors.AsType[*http.MaxBytesError](err); err != nil && err != io.EOF && !tooLarge {
		err = malformedBodyText(err.Error())
	}
	return n, err
}

// Body decodes a JSON request body strictly (see [wire.Decode]). A request without a Content-Type is taken for JSON.
func Body[T any](r *http.Request) (T, error) {
	var none T
	if contentType := r.Header["Content-Type"]; len(contentType) > 0 && !isJSON(contentType[0]) {
		return none, malformedContentType(contentType[0])
	}
	buf := getBuffer()
	defer putBuffer(buf)
	if _, err := buf.ReadFrom(requestBody{r.Body}); err != nil {
		return none, err
	}
	v, err := wire.Decode[T](buf.Bytes())
	if err != nil {
		return none, malformedBody(err, buf.Bytes())
	}
	return v, nil
}

func isJSON(contentType string) bool {
	if contentType == "application/json" {
		return true
	}
	mediaType, _, _ := strings.Cut(contentType, ";")
	return strings.EqualFold(strings.TrimSpace(mediaType), "application/json")
}
