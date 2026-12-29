package shared

import (
	"bytes"
	"fmt"
	"regexp"
	"strings"

	"mpbuilder/wire"
)

// FileFormat is a format recognised from content, never from the client's claim. JSON: its id ("pdf").
type FileFormat string

const (
	FormatPdf  FileFormat = "pdf"
	FormatTiff FileFormat = "tiff"
	FormatPng  FileFormat = "png"
	FormatJpeg FileFormat = "jpeg"
	FormatWebp FileFormat = "webp"
	// FormatSvg can carry script: it is checked on ingest and never served inline.
	FormatSvg FileFormat = "svg"
	FormatEps FileFormat = "eps"
	FormatPsd FileFormat = "psd"
)

var FileFormats = []FileFormat{FormatPdf, FormatTiff, FormatPng, FormatJpeg, FormatWebp, FormatSvg, FormatEps, FormatPsd}

// SniffBytes is how much of a file SniffFormat needs to recognise every format.
const SniffBytes = 4096

var formatMedia = map[FileFormat]MediaType{
	FormatPdf: MediaPdf, FormatTiff: MediaTiff, FormatPng: MediaPng, FormatJpeg: MediaJpeg,
	FormatWebp: MediaWebp, FormatSvg: MediaSvg, FormatEps: MediaPostScript, FormatPsd: MediaPhotoshop,
}

func (f FileFormat) MediaType() MediaType { return formatMedia[f] }

func (f FileFormat) Extension() string {
	switch f {
	case FormatTiff:
		return "tif"
	case FormatJpeg:
		return "jpg"
	}
	return string(f)
}

func (f FileFormat) InlineSafe() bool {
	return f == FormatPdf || f == FormatPng || f == FormatJpeg || f == FormatWebp
}

func ParseFileFormat(raw string) (FileFormat, error) {
	id := FileFormat(strings.ToLower(wire.Trim(raw)))
	switch id {
	case "jpg":
		return FormatJpeg, nil
	case "tif":
		return FormatTiff, nil
	case "ps":
		return FormatEps, nil
	}
	if _, ok := formatMedia[id]; !ok {
		return "", fmt.Errorf("Unknown file format '%s'", raw)
	}
	return id, nil
}

func (f *FileFormat) UnmarshalText(b []byte) error {
	v, err := ParseFileFormat(string(b))
	if err != nil {
		return fmt.Errorf("Invalid FileFormat: %w", err)
	}
	*f = v
	return nil
}

func FormatOfMediaType(m MediaType) (FileFormat, bool) {
	for _, f := range FileFormats {
		if formatMedia[f] == m {
			return f, true
		}
	}
	return "", false
}

// SniffFormat detects the format from magic bytes.
func SniffFormat(b []byte) (FileFormat, bool) {
	at := func(offset int, sig string) bool {
		return len(b) >= offset && bytes.HasPrefix(b[offset:], []byte(sig))
	}
	switch {
	case at(0, "\x89PNG\r\n\x1a\n"):
		return FormatPng, true
	case at(0, "\xff\xd8\xff"):
		return FormatJpeg, true
	case at(0, "II*\x00"), at(0, "MM\x00*"):
		return FormatTiff, true
	case at(0, "RIFF") && at(8, "WEBP"):
		return FormatWebp, true
	case at(0, "8BPS"):
		return FormatPsd, true
	case at(0, "%!PS-Adobe"), at(0, "\xc5\xd0\xd3\xc6"):
		return FormatEps, true
	case bytes.Contains(b[:min(len(b), 1024)], []byte("%PDF-")): // readers accept the header anywhere in 1 KiB
		return FormatPdf, true
	case looksLikeSvg(b):
		return FormatSvg, true
	}
	return "", false
}

func looksLikeSvg(b []byte) bool {
	head := strings.TrimPrefix(strings.ToValidUTF8(string(b[:min(len(b), SniffBytes)]), "\ufffd"), "\ufeff")
	head = strings.ToLower(strings.TrimFunc(head, func(r rune) bool { return r <= ' ' }))
	for _, prefix := range []string{"<svg", "<?xml", "<!--", "<!doctype svg"} {
		if strings.HasPrefix(head, prefix) {
			return strings.Contains(head, "<svg")
		}
	}
	return false
}

// Attribute checks only look inside tags, so escaped user text never matches.
var svgScriptPatterns = []struct {
	pattern *regexp.Regexp
	why     string
}{
	{regexp.MustCompile(`<script`), "contains a <script> element"},
	{regexp.MustCompile(`<!entity`), "declares XML entities"},
	{regexp.MustCompile(`<(iframe|embed|object)[\s>/]`), "embeds external documents"},
	{regexp.MustCompile(`<[a-z][^>]*javascript:`), "contains a javascript: URL"},
	{regexp.MustCompile(`<[a-z][^>]*[\s/"']on[a-z]+\s*=`), "contains an inline event handler"},
	{regexp.MustCompile(`<[a-z][^>]*=\s*["']?\s*data:text/`), "references a text/html data URL"},
}

// UnsafeSvg returns why an SVG document could run script when opened directly, or "".
func UnsafeSvg(b []byte) string {
	text := strings.ToLower(string(b))
	for _, p := range svgScriptPatterns {
		if p.pattern.MatchString(text) {
			return p.why
		}
	}
	return ""
}
