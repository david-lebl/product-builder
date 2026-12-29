package design

import (
	"encoding/json/jsontext"
	"encoding/json/v2"

	"mpbuilder/shared"
	"mpbuilder/wire"
)

type Fill = wire.Sum[FillCase]

type FillCase interface{ fill() }

type (
	NoFill    struct{}
	SolidFill struct {
		Color Color `json:"color"`
	}
	// GradientFill is linear; 0 degrees runs left to right, 90 top to bottom.
	GradientFill struct {
		From     Color   `json:"from"`
		To       Color   `json:"to"`
		AngleDeg float64 `json:"angleDeg"`
	}
)

func (NoFill) fill()       {}
func (SolidFill) fill()    {}
func (GradientFill) fill() {}

var _ = wire.Register(
	wire.Case[NoFill, FillCase]("NoFill"),
	wire.Case[SolidFill, FillCase]("Solid"),
	wire.Case[GradientFill, FillCase]("Gradient"),
)

type StrokeDash string

const (
	DashSolid  StrokeDash = "Solid"
	DashDashed StrokeDash = "Dashed"
	DashDotted StrokeDash = "Dotted"
)

var StrokeDashes = []StrokeDash{DashSolid, DashDashed, DashDotted}

func (x *StrokeDash) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "StrokeDash", b, StrokeDashes)
}

type Stroke struct {
	Color   Color      `json:"color"`
	WidthMm float64    `json:"widthMm"`
	Dash    StrokeDash `json:"dash" wire:"default"`
}

func (x *Stroke) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain Stroke
	*x = Stroke{Dash: DashSolid}
	return json.UnmarshalDecode(dec, (*plain)(x))
}

type TextHAlign string

const (
	AlignLeft    TextHAlign = "Left"
	AlignCenter  TextHAlign = "Center"
	AlignRight   TextHAlign = "Right"
	AlignJustify TextHAlign = "Justify"
)

var TextHAligns = []TextHAlign{AlignLeft, AlignCenter, AlignRight, AlignJustify}

func (x *TextHAlign) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "TextHAlign", b, TextHAligns)
}

type TextVAlign string

const (
	AlignTop    TextVAlign = "Top"
	AlignMiddle TextVAlign = "Middle"
	AlignBottom TextVAlign = "Bottom"
)

var TextVAligns = []TextVAlign{AlignTop, AlignMiddle, AlignBottom}

func (x *TextVAlign) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "TextVAlign", b, TextVAligns)
}

// DefaultFont is one of [FontKeys].
const DefaultFont = "inter"

// FontKeys lists the fonts a document may use. They are print-licensed: a PDF must embed the font the browser showed.
var FontKeys = []string{
	DefaultFont, "montserrat", "roboto-condensed", "playfair", "lora", "merriweather", "oswald", "bebas", "dancing",
	"caveat", "jetbrains-mono",
}

type TextStyle struct {
	FontKey         string     `json:"fontKey" wire:"default"`
	SizePt          float64    `json:"sizePt" wire:"default"`
	Weight          int        `json:"weight" wire:"default"`
	Italic          bool       `json:"italic" wire:"default"`
	Color           Color      `json:"color" wire:"default"`
	Align           TextHAlign `json:"align" wire:"default"`
	VerticalAlign   TextVAlign `json:"verticalAlign" wire:"default"`
	LineHeight      float64    `json:"lineHeight" wire:"default"`
	LetterSpacingEm float64    `json:"letterSpacingEm" wire:"default"`
	Uppercase       bool       `json:"uppercase" wire:"default"`
	Underline       bool       `json:"underline" wire:"default"`
}

func DefaultTextStyle() TextStyle {
	return TextStyle{
		FontKey: DefaultFont, SizePt: 12, Weight: 400, Color: Ink, Align: AlignLeft, VerticalAlign: AlignTop, LineHeight: 1.25,
	}
}

func (x *TextStyle) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain TextStyle
	*x = DefaultTextStyle()
	return json.UnmarshalDecode(dec, (*plain)(x))
}

type ImageFit string

const (
	// FitCover fills the frame and crops the overflow.
	FitCover ImageFit = "Cover"
	// FitContain shows the whole image inside the frame.
	FitContain ImageFit = "Contain"
)

var ImageFits = []ImageFit{FitCover, FitContain}

func (x *ImageFit) UnmarshalText(b []byte) error { return wire.DecodeEnum(x, "ImageFit", b, ImageFits) }

type ImageFilter string

const (
	FilterOriginal  ImageFilter = "Original"
	FilterGrayscale ImageFilter = "Grayscale"
	FilterSepia     ImageFilter = "Sepia"
)

var ImageFilters = []ImageFilter{FilterOriginal, FilterGrayscale, FilterSepia}

func (x *ImageFilter) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "ImageFilter", b, ImageFilters)
}

// ImageCrop places an image in its frame. Zoom enlarges beyond the base fit; the focus point (0 to 1 on each axis)
// selects the part that stays visible.
type ImageCrop struct {
	Fit    ImageFit `json:"fit" wire:"default"`
	Zoom   float64  `json:"zoom" wire:"default"`
	FocusX float64  `json:"focusX" wire:"default"`
	FocusY float64  `json:"focusY" wire:"default"`
}

func DefaultImageCrop() ImageCrop { return ImageCrop{FitCover, 1, 0.5, 0.5} }

func (x *ImageCrop) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain ImageCrop
	*x = DefaultImageCrop()
	return json.UnmarshalDecode(dec, (*plain)(x))
}

type ShapeKind string

const (
	ShapeRectangle ShapeKind = "Rectangle"
	ShapeEllipse   ShapeKind = "Ellipse"
	ShapeLine      ShapeKind = "Line"
	ShapeTriangle  ShapeKind = "Triangle"
)

var ShapeKinds = []ShapeKind{ShapeRectangle, ShapeEllipse, ShapeLine, ShapeTriangle}

func (x *ShapeKind) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "ShapeKind", b, ShapeKinds)
}

// ClipartKind names a built-in vector decoration; the drawings live in the editor.
type ClipartKind string

var ClipartKinds = []ClipartKind{
	"Heart", "Star", "Sparkle", "Circle", "Arrow", "Check", "Leaf", "Sun", "Snowflake", "SpeechBubble", "Crown",
	"Flower", "Badge", "Wave",
}

func (x *ClipartKind) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "ClipartKind", b, ClipartKinds)
}

type WeekStart string

const (
	WeekFromMonday WeekStart = "Monday"
	WeekFromSunday WeekStart = "Sunday"
)

var WeekStarts = []WeekStart{WeekFromMonday, WeekFromSunday}

func (x *WeekStart) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "WeekStart", b, WeekStarts)
}

type HolidaySet string

const (
	NoHolidays    HolidaySet = "NoHolidays"
	CzechHolidays HolidaySet = "Czech"
)

var HolidaySets = []HolidaySet{NoHolidays, CzechHolidays}

func (x *HolidaySet) UnmarshalText(b []byte) error {
	return wire.DecodeEnum(x, "HolidaySet", b, HolidaySets)
}

// CalendarSpec describes a month grid; renderers draw it from these parameters.
type CalendarSpec struct {
	Year            int             `json:"year"`
	Month           int             `json:"month"`
	Language        shared.Language `json:"language" wire:"default"`
	WeekStart       WeekStart       `json:"weekStart" wire:"default"`
	Holidays        HolidaySet      `json:"holidays" wire:"default"`
	ShowHeader      bool            `json:"showHeader" wire:"default"`
	ShowWeekdays    bool            `json:"showWeekdays" wire:"default"`
	ShowWeekNumbers bool            `json:"showWeekNumbers" wire:"default"`
	ShowGrid        bool            `json:"showGrid" wire:"default"`
	FontKey         string          `json:"fontKey" wire:"default"`
	TextColor       Color           `json:"textColor" wire:"default"`
	WeekendColor    Color           `json:"weekendColor" wire:"default"`
	HeaderColor     Color           `json:"headerColor" wire:"default"`
	MutedColor      Color           `json:"mutedColor" wire:"default"`
}

func NewCalendarSpec(year, month int) CalendarSpec {
	return CalendarSpec{
		Year: year, Month: month, Language: shared.En, WeekStart: WeekFromMonday, Holidays: NoHolidays,
		ShowHeader: true, ShowWeekdays: true, FontKey: DefaultFont,
		TextColor: Ink, WeekendColor: "#dc2626", HeaderColor: Ink, MutedColor: "#9ca3af",
	}
}

func (x *CalendarSpec) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain CalendarSpec
	*x = NewCalendarSpec(0, 0)
	return json.UnmarshalDecode(dec, (*plain)(x))
}

type ElementContent = wire.Sum[ElementContentCase]

type ElementContentCase interface{ elementContent() }

type (
	Text struct {
		Text  string    `json:"text"`
		Style TextStyle `json:"style"`
	}
	// Image is a photo slot; without an asset it is an empty placeholder.
	Image struct {
		Asset          *AssetId    `json:"asset,omitzero"`
		Crop           ImageCrop   `json:"crop" wire:"default"`
		CornerRadiusMm float64     `json:"cornerRadiusMm" wire:"default"`
		Stroke         *Stroke     `json:"stroke,omitzero"`
		Filter         ImageFilter `json:"filter" wire:"default"`
	}
	Shape struct {
		Kind           ShapeKind `json:"kind"`
		Fill           Fill      `json:"fill"`
		Stroke         *Stroke   `json:"stroke,omitzero"`
		CornerRadiusMm float64   `json:"cornerRadiusMm" wire:"default"`
	}
	Clipart struct {
		Art   ClipartKind `json:"art"`
		Color Color       `json:"color"`
	}
	Calendar struct {
		Spec CalendarSpec `json:"spec"`
	}
)

func (Text) elementContent()     {}
func (Image) elementContent()    {}
func (Shape) elementContent()    {}
func (Clipart) elementContent()  {}
func (Calendar) elementContent() {}

var _ = wire.Register(
	wire.Case[Text, ElementContentCase]("Text"),
	wire.Case[Image, ElementContentCase]("Image"),
	wire.Case[Shape, ElementContentCase]("Shape"),
	wire.Case[Clipart, ElementContentCase]("Clipart"),
	wire.Case[Calendar, ElementContentCase]("Calendar"),
)

// NewImage is a photo slot with default cropping; asset may be nil.
func NewImage(asset *AssetId) Image {
	return Image{Asset: asset, Crop: DefaultImageCrop(), Filter: FilterOriginal}
}

func (x *Image) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain Image
	*x = NewImage(nil)
	return json.UnmarshalDecode(dec, (*plain)(x))
}

type Element struct {
	Id      ElementId      `json:"id"`
	Frame   Placement      `json:"frame"`
	Content ElementContent `json:"content"`
	Opacity float64        `json:"opacity" wire:"default"`
	Locked  bool           `json:"locked" wire:"default"`
	Name    *string        `json:"name,omitzero"`
}

// NewElement is opaque and unlocked.
func NewElement(id ElementId, frame Placement, content ElementContentCase) Element {
	return Element{Id: id, Frame: frame, Content: wire.Of(content), Opacity: 1}
}

func (x *Element) UnmarshalJSONFrom(dec *jsontext.Decoder) error {
	type plain Element
	*x = Element{Opacity: 1}
	return json.UnmarshalDecode(dec, (*plain)(x))
}
