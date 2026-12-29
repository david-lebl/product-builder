package apikernel

import (
	"bytes"
	"encoding"
	"encoding/json/jsontext"
	"encoding/json/v2"
	"errors"
	"fmt"
	"io"
	"reflect"
	"strings"

	"mpbuilder/wire"
)

// Malformed is the 400 for a request that cannot be decoded. It is not the [ApiError] envelope: the Scala server leaves
// it to zio-http and jsoniter, whose texts are reproduced here.
type Malformed struct {
	Name    string `json:"name"`
	Message string `json:"message"`
}

func (e *Malformed) Error() string { return e.Message }

func malformedPath(message string) error { return &Malformed{"MalformedPath", message} }

func malformedBodyText(detail string) error {
	return &Malformed{"MalformedBody", "Malformed request body failed to decode: " + detail}
}

func malformedContentType(contentType string) error {
	mediaType, _, _ := strings.Cut(contentType, ";")
	main, sub, _ := strings.Cut(strings.ToLower(strings.TrimSpace(mediaType)), "/")
	properties := "false,false,List()"
	if main == "text" && sub == "plain" {
		properties = "true,false,List(txt, text, conf, def, list, log, in, ini)"
	}
	return malformedBodyText(fmt.Sprintf("MediaType: Some(MediaType(%s,%s,%s,Map(),Map()))", main, sub, properties))
}

func malformedBody(err error, body []byte) error {
	reason, offset := explain(err, body)
	return malformedBodyText(fmt.Sprintf("%s, offset: 0x%08x, buf:\n%s", reason, offset, hexDump(body, offset)))
}

// explain turns a decoding error into the text and the offset of the byte jsoniter would report.
func explain(err error, body []byte) (reason string, offset int) {
	if errors.Is(err, io.ErrUnexpectedEOF) || errors.Is(err, io.EOF) {
		return "unexpected end of input", len(body)
	}
	if missing, ok := errors.AsType[wire.MissingField](err); ok {
		return missing.Error(), closingBrace(body, missing.LastRead)
	}
	if syntax, ok := errors.AsType[*jsontext.SyntacticError](err); ok {
		return syntaxReason(syntax.Err.Error()), min(int(syntax.ByteOffset), len(body))
	}
	semantic, ok := errors.AsType[*json.SemanticError](err)
	if !ok {
		return err.Error(), 0
	}
	at := find(body, semantic.JSONPointer)
	cause := ""
	if semantic.Err != nil {
		cause = semantic.Err.Error()
	}
	switch {
	case cause == "expected '{'": // a wire.Sum given something else than an object
		return `expected '"' or '{'`, at.start
	case strings.HasPrefix(cause, "illegal discriminator"):
		return "illegal discriminator", at.colon
	case strings.HasPrefix(cause, "Invalid ") && strings.Contains(cause, ": unknown value '"):
		return "illegal discriminator", at.end
	case semantic.Err == nil, cause == "JSON value must be string type":
		return expected(semantic.GoType), at.start
	case strings.HasPrefix(cause, "invalid syntax"), strings.HasPrefix(cause, "value out of range"):
		return "illegal number", at.end
	}
	return cause, at.end
}

func syntaxReason(cause string) string {
	switch {
	case strings.Contains(cause, "after top-level value"):
		return "expected end of input"
	case strings.Contains(cause, "expecting ',' or '}'"):
		return "expected '}' or ','"
	case strings.Contains(cause, "expecting ',' or ']'"):
		return "expected ']' or ','"
	case strings.Contains(cause, "expecting ':'"):
		return "expected ':'"
	}
	return cause
}

var textUnmarshaler = reflect.TypeFor[encoding.TextUnmarshaler]()

func expected(t reflect.Type) string {
	if reflect.PointerTo(t).Implements(textUnmarshaler) {
		return `expected '"'`
	}
	switch t.Kind() {
	case reflect.String:
		return `expected '"'`
	case reflect.Bool:
		return "illegal boolean"
	case reflect.Slice, reflect.Array:
		return "expected '[' or null"
	case reflect.Map:
		return "expected '{' or null"
	case reflect.Struct:
		return "expected '{'"
	}
	return "illegal number"
}

// location of a value in a document: its first and last byte and, for an object member, the colon before it.
type location struct{ start, end, colon int }

func find(body []byte, pointer jsontext.Pointer) (at location) {
	dec := jsontext.NewDecoder(bytes.NewReader(body))
	for {
		at.start = int(dec.InputOffset())
		if _, err := dec.ReadToken(); err != nil {
			return at
		}
		if dec.StackPointer() != pointer {
			continue
		}
		at.end = int(dec.InputOffset()) - 1
		if kind, length := dec.StackIndex(dec.StackDepth()); kind == '{' && length%2 == 1 { // the member's name
			at.colon = at.end + 1 + max(0, bytes.IndexByte(body[at.end+1:], ':'))
			continue
		}
		at.start += len(body[at.start:]) - len(bytes.TrimLeft(body[at.start:], " \t\r\n:,"))
		if body[at.start] == '{' || body[at.start] == '[' {
			for depth := dec.StackDepth(); dec.StackDepth() >= depth; {
				if _, err := dec.ReadToken(); err != nil {
					return at
				}
			}
			at.end = int(dec.InputOffset()) - 1
		}
		return at
	}
}

// closingBrace is the end of the object whose last member is at pointer (or which is at pointer and empty).
func closingBrace(body []byte, pointer jsontext.Pointer) int {
	dec := jsontext.NewDecoder(bytes.NewReader(body))
	for {
		before := dec.StackPointer()
		token, err := dec.ReadToken()
		if err != nil {
			return len(body)
		}
		if token.Kind() == '}' && before == pointer {
			return int(dec.InputOffset()) - 1
		}
	}
}

const hexDumpBorder = "+----------+-------------------------------------------------+------------------+"

// hexDump shows the rows of 16 bytes around offset: two before and two after its own.
func hexDump(b []byte, offset int) string {
	var out strings.Builder
	out.WriteString(hexDumpBorder + "\n|          |  0  1  2  3  4  5  6  7  8  9  a  b  c  d  e  f | 0123456789abcdef |\n" + hexDumpBorder)
	row := offset &^ 15
	for start := max(0, row-32); start < min(row+48, len(b)); start += 16 {
		line := b[start:min(start+16, len(b))]
		text := bytes.Clone(line)
		for i, c := range text {
			if c < ' ' || c > '~' {
				text[i] = '.'
			}
		}
		fmt.Fprintf(&out, "\n| %08x | %-48s| %-16s |", start, fmt.Sprintf("% x ", line), text)
	}
	out.WriteString("\n" + hexDumpBorder)
	return out.String()
}
