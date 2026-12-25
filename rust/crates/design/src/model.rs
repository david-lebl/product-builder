//! Scala `DesignModel.scala` (+ the `ClipartKind` enum of `Clipart.scala` and the key list of `FontCatalog.scala`):
//! the Visual Editor design document, a serializable, print-oriented scene graph.
//!
//! Conventions (shared by the browser editor, previews and the PDF renderer):
//! - Geometry is in **millimetres** (`f64`), origin = top-left corner of the **trim box**. The bleed area therefore
//!   spans `-bleed .. trim + bleed` on each axis.
//! - Font sizes are in typographic **points** (1 pt = 1/72 in = 0.352778 mm).
//! - Rotation is in **degrees clockwise** around the element centre.
//! - Z-order is the element order inside its page (first = bottom).
//! - The document never carries image bytes — only [`ImageAsset`] metadata referenced by [`AssetId`].

use std::collections::BTreeSet;

use mp_shared::{CategoryId, ComponentKey, Language, named_enum, string_id};
use serde::{Deserialize, Serialize};

use crate::geometry;

// ── Helpers ─────────────────────────────────────────────────────────────────

/// Java `String.trim`: strips leading/trailing chars `<= ' '`.
pub(crate) fn java_trim(raw: &str) -> &str {
    raw.trim_matches(|c: char| c <= ' ')
}

/// Scala `DesignIdValidation.token`.
pub(crate) fn token(name: &str, raw: &str) -> Result<String, String> {
    let trimmed = java_trim(raw);
    if trimmed.is_empty() {
        Err(format!("{name} must not be empty"))
    } else if trimmed.encode_utf16().count() > 64 {
        Err(format!("{name} must be at most 64 characters"))
    } else if !trimmed
        .chars()
        .all(|c| c.is_alphanumeric() || c == '-' || c == '_' || c == '.')
    {
        Err(format!(
            "{name} may only contain letters, digits, '-', '_' and '.'"
        ))
    } else {
        Ok(trimmed.to_string())
    }
}

// ── Identifiers ─────────────────────────────────────────────────────────────

string_id! {
    /// Element id, unique inside a document (letters, digits, `-`, `_`, `.`; at most 64 characters).
    pub ElementId, validate = |raw: &str| token("ElementId", raw)
}

string_id! {
    /// Page id, unique inside a document.
    pub PageId, validate = |raw: &str| token("PageId", raw)
}

string_id! {
    /// Identifies an image used by a design. Content-addressed (`img-<sha256.take(24)>`) when known, so the same
    /// photo uploaded twice is stored once — locally and on the server.
    pub AssetId, validate = |raw: &str| token("AssetId", raw)
}

// ── Colour & paint ──────────────────────────────────────────────────────────

const HEX_DIGITS: &str = "0123456789abcdef";

fn parse_color(raw: &str) -> Result<String, String> {
    let v = java_trim(raw).to_lowercase();
    let expanded = if v.chars().count() == 4 && v.starts_with('#') {
        let mut s = String::from("#");
        for c in v.chars().skip(1) {
            s.push(c);
            s.push(c);
        }
        s
    } else {
        v
    };
    if expanded.len() == 7
        && expanded.starts_with('#')
        && expanded[1..].chars().all(|c| HEX_DIGITS.contains(c))
    {
        Ok(expanded)
    } else {
        Err(format!("Invalid colour '{raw}' (expected #rrggbb)"))
    }
}

string_id! {
    /// An sRGB colour stored as lowercase `#rrggbb` (`#abc` expands to `#aabbcc`). Print conversion to CMYK happens
    /// in the PDF pipeline, never in the editor. `new` = Scala `DesignColor.parse`; `unchecked` = Scala `unsafe`
    /// (normalizes when it can, keeps the raw value otherwise).
    pub DesignColor,
    validate = parse_color,
    unchecked = |raw: String| parse_color(&raw).unwrap_or(raw)
}

impl DesignColor {
    pub fn black() -> DesignColor {
        DesignColor::unchecked("#000000")
    }
    pub fn white() -> DesignColor {
        DesignColor::unchecked("#ffffff")
    }
    pub fn ink() -> DesignColor {
        DesignColor::unchecked("#1f2937")
    }

    pub fn from_rgb(r: i32, g: i32, b: i32) -> DesignColor {
        let hh = |v: i32| {
            let c = v.clamp(0, 255) as usize;
            let d = HEX_DIGITS.as_bytes();
            format!("{}{}", d[c / 16] as char, d[c % 16] as char)
        };
        DesignColor::unchecked(format!("#{}{}{}", hh(r), hh(g), hh(b)))
    }

    pub fn hex(&self) -> &str {
        self.value()
    }

    fn channel(&self, from: usize) -> i32 {
        i32::from_str_radix(&self.value()[from..from + 2], 16).unwrap_or(0)
    }
    pub fn red(&self) -> i32 {
        self.channel(1)
    }
    pub fn green(&self) -> i32 {
        self.channel(3)
    }
    pub fn blue(&self) -> i32 {
        self.channel(5)
    }

    /// Relative luminance (0 = black, 1 = white).
    pub fn luminance(&self) -> f64 {
        let ch = |v: i32| {
            let s = v as f64 / 255.0;
            if s <= 0.03928 {
                s / 12.92
            } else {
                ((s + 0.055) / 1.055).powf(2.4)
            }
        };
        0.2126 * ch(self.red()) + 0.7152 * ch(self.green()) + 0.0722 * ch(self.blue())
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum Fill {
    NoFill {},
    Solid {
        color: DesignColor,
    },
    /// Two-stop linear gradient; `angle_deg` 0 = left→right, 90 = top→bottom.
    Gradient {
        from: DesignColor,
        to: DesignColor,
        angle_deg: f64,
    },
}

named_enum! {
    pub enum StrokeDash { Solid, Dashed, Dotted }
}

fn stroke_dash_solid() -> StrokeDash {
    StrokeDash::Solid
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Stroke {
    pub color: DesignColor,
    pub width_mm: f64,
    #[serde(default = "stroke_dash_solid")]
    pub dash: StrokeDash,
}

// ── Geometry ────────────────────────────────────────────────────────────────

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Point {
    pub x: f64,
    pub y: f64,
}

impl Point {
    pub fn new(x: f64, y: f64) -> Point {
        Point { x, y }
    }
}

impl std::ops::Add for Point {
    type Output = Point;
    fn add(self, o: Point) -> Point {
        Point::new(self.x + o.x, self.y + o.y)
    }
}

impl std::ops::Sub for Point {
    type Output = Point;
    fn sub(self, o: Point) -> Point {
        Point::new(self.x - o.x, self.y - o.y)
    }
}

/// Axis-aligned rectangle (mm). Not a wire type.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Rect {
    pub x: f64,
    pub y: f64,
    pub width: f64,
    pub height: f64,
}

impl Rect {
    pub fn new(x: f64, y: f64, width: f64, height: f64) -> Rect {
        Rect {
            x,
            y,
            width,
            height,
        }
    }
    pub fn right(&self) -> f64 {
        self.x + self.width
    }
    pub fn bottom(&self) -> f64 {
        self.y + self.height
    }
    pub fn center_x(&self) -> f64 {
        self.x + self.width / 2.0
    }
    pub fn center_y(&self) -> f64 {
        self.y + self.height / 2.0
    }
    pub fn contains(&self, p: Point) -> bool {
        p.x >= self.x && p.x <= self.right() && p.y >= self.y && p.y <= self.bottom()
    }
    pub fn intersects(&self, o: &Rect) -> bool {
        self.x < o.right() && self.right() > o.x && self.y < o.bottom() && self.bottom() > o.y
    }
    pub fn inset(&self, d: f64) -> Rect {
        Rect::new(
            self.x + d,
            self.y + d,
            (self.width - 2.0 * d).max(0.0),
            (self.height - 2.0 * d).max(0.0),
        )
    }
    pub fn union(&self, o: &Rect) -> Rect {
        let nx = self.x.min(o.x);
        let ny = self.y.min(o.y);
        Rect::new(
            nx,
            ny,
            self.right().max(o.right()) - nx,
            self.bottom().max(o.bottom()) - ny,
        )
    }
}

/// Element placement: an un-rotated box plus a clockwise rotation around its centre.
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
pub struct Placement {
    pub x: f64,
    pub y: f64,
    pub width: f64,
    pub height: f64,
    #[serde(default)]
    pub rotation: f64,
}

impl Placement {
    pub fn new(x: f64, y: f64, width: f64, height: f64) -> Placement {
        Placement {
            x,
            y,
            width,
            height,
            rotation: 0.0,
        }
    }
    pub fn rotated(self, rotation: f64) -> Placement {
        Placement { rotation, ..self }
    }
    pub fn center_x(&self) -> f64 {
        self.x + self.width / 2.0
    }
    pub fn center_y(&self) -> f64 {
        self.y + self.height / 2.0
    }
    pub fn center(&self) -> Point {
        Point::new(self.center_x(), self.center_y())
    }
    pub fn rect(&self) -> Rect {
        Rect::new(self.x, self.y, self.width, self.height)
    }

    /// Corners (TL, TR, BR, BL) in page coordinates, rotation applied.
    pub fn corners(&self) -> Vec<Point> {
        let c = self.center();
        [
            Point::new(self.x, self.y),
            Point::new(self.x + self.width, self.y),
            Point::new(self.x + self.width, self.y + self.height),
            Point::new(self.x, self.y + self.height),
        ]
        .into_iter()
        .map(|p| geometry::rotate_around(p, c, self.rotation))
        .collect()
    }

    /// Axis-aligned bounding box of the rotated frame.
    pub fn bounds(&self) -> Rect {
        if self.rotation == 0.0 {
            self.rect()
        } else {
            let cs = self.corners();
            let min_x = cs.iter().map(|p| p.x).fold(f64::INFINITY, f64::min);
            let min_y = cs.iter().map(|p| p.y).fold(f64::INFINITY, f64::min);
            let max_x = cs.iter().map(|p| p.x).fold(f64::NEG_INFINITY, f64::max);
            let max_y = cs.iter().map(|p| p.y).fold(f64::NEG_INFINITY, f64::max);
            Rect::new(min_x, min_y, max_x - min_x, max_y - min_y)
        }
    }

    /// Hit test honouring rotation.
    pub fn contains(&self, p: Point) -> bool {
        let local = geometry::rotate_around(p, self.center(), -self.rotation);
        self.rect().contains(local)
    }
}

// ── Typography ──────────────────────────────────────────────────────────────

named_enum! {
    pub enum TextHAlign { Left, Center, Right, Justify }
}

named_enum! {
    pub enum TextVAlign { Top, Middle, Bottom }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct TextStyle {
    pub font_key: String,
    pub size_pt: f64,
    pub weight: i32,
    pub italic: bool,
    pub color: DesignColor,
    pub align: TextHAlign,
    pub vertical_align: TextVAlign,
    pub line_height: f64,
    pub letter_spacing_em: f64,
    pub uppercase: bool,
    pub underline: bool,
}

impl Default for TextStyle {
    fn default() -> Self {
        TextStyle {
            font_key: FontCatalog::DEFAULT_KEY.to_string(),
            size_pt: 12.0,
            weight: 400,
            italic: false,
            color: DesignColor::ink(),
            align: TextHAlign::Left,
            vertical_align: TextVAlign::Top,
            line_height: 1.25,
            letter_spacing_em: 0.0,
            uppercase: false,
            underline: false,
        }
    }
}

impl TextStyle {
    pub fn bold(&self) -> bool {
        self.weight >= 600
    }
}

// ── Element content ─────────────────────────────────────────────────────────

named_enum! {
    pub enum ImageFit {
        /// Fill the frame, cropping the overflow (default for photo slots).
        Cover,
        /// Show the whole image inside the frame (letter-boxed).
        Contain
    }
}

named_enum! {
    pub enum ImageFilter { Original, Grayscale, Sepia }
}

/// How the image is placed inside its frame: `zoom` ≥ 1 enlarges beyond the base fit, the focus point (0..1 on each
/// axis) selects which part of the image stays visible when cropping.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct ImageCrop {
    pub fit: ImageFit,
    pub zoom: f64,
    pub focus_x: f64,
    pub focus_y: f64,
}

impl Default for ImageCrop {
    fn default() -> Self {
        ImageCrop {
            fit: ImageFit::Cover,
            zoom: 1.0,
            focus_x: 0.5,
            focus_y: 0.5,
        }
    }
}

named_enum! {
    pub enum ShapeKind { Rectangle, Ellipse, Line, Triangle }
}

named_enum! {
    pub enum WeekStart { Monday, Sunday }
}

named_enum! {
    pub enum HolidaySet { NoHolidays, Czech }
}

named_enum! {
    /// Built-in vector decorations (Scala `Clipart.scala`; the SVG path data is a UI concern and not ported).
    pub enum ClipartKind {
        Heart, Star, Sparkle, Circle, Arrow, Check, Leaf, Sun, Snowflake, SpeechBubble, Crown, Flower, Badge, Wave
    }
}

fn default_font_key() -> String {
    FontCatalog::DEFAULT_KEY.to_string()
}
fn default_true() -> bool {
    true
}
fn default_language() -> Language {
    Language::En
}
fn default_week_start() -> WeekStart {
    WeekStart::Monday
}
fn default_holidays() -> HolidaySet {
    HolidaySet::NoHolidays
}
fn color_ink() -> DesignColor {
    DesignColor::ink()
}
fn color_weekend() -> DesignColor {
    DesignColor::unchecked("#dc2626")
}
fn color_muted() -> DesignColor {
    DesignColor::unchecked("#9ca3af")
}

/// A live month grid, rendered from its parameters (never stored as text).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CalendarSpec {
    pub year: i32,
    pub month: i32,
    #[serde(default = "default_language")]
    pub language: Language,
    #[serde(default = "default_week_start")]
    pub week_start: WeekStart,
    #[serde(default = "default_holidays")]
    pub holidays: HolidaySet,
    #[serde(default = "default_true")]
    pub show_header: bool,
    #[serde(default = "default_true")]
    pub show_weekdays: bool,
    #[serde(default)]
    pub show_week_numbers: bool,
    #[serde(default)]
    pub show_grid: bool,
    #[serde(default = "default_font_key")]
    pub font_key: String,
    #[serde(default = "color_ink")]
    pub text_color: DesignColor,
    #[serde(default = "color_weekend")]
    pub weekend_color: DesignColor,
    #[serde(default = "color_ink")]
    pub header_color: DesignColor,
    #[serde(default = "color_muted")]
    pub muted_color: DesignColor,
}

impl CalendarSpec {
    /// Scala `CalendarSpec(year, month)` with every other field defaulted.
    pub fn new(year: i32, month: i32) -> CalendarSpec {
        CalendarSpec {
            year,
            month,
            language: Language::En,
            week_start: WeekStart::Monday,
            holidays: HolidaySet::NoHolidays,
            show_header: true,
            show_weekdays: true,
            show_week_numbers: false,
            show_grid: false,
            font_key: default_font_key(),
            text_color: DesignColor::ink(),
            weekend_color: color_weekend(),
            header_color: DesignColor::ink(),
            muted_color: color_muted(),
        }
    }
}

fn image_filter_original() -> ImageFilter {
    ImageFilter::Original
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ElementContent {
    Text {
        text: String,
        style: TextStyle,
    },
    /// A photo slot; `asset = None` is an empty placeholder the customer fills in.
    Image {
        asset: Option<AssetId>,
        #[serde(default)]
        crop: ImageCrop,
        #[serde(default)]
        corner_radius_mm: f64,
        stroke: Option<Stroke>,
        #[serde(default = "image_filter_original")]
        filter: ImageFilter,
    },
    Shape {
        kind: ShapeKind,
        fill: Fill,
        stroke: Option<Stroke>,
        #[serde(default)]
        corner_radius_mm: f64,
    },
    Clipart {
        art: ClipartKind,
        color: DesignColor,
    },
    Calendar {
        spec: CalendarSpec,
    },
}

impl ElementContent {
    /// Scala `ElementContent.Image(asset)` with every other field defaulted.
    pub fn image(asset: Option<AssetId>) -> ElementContent {
        ElementContent::Image {
            asset,
            crop: ImageCrop::default(),
            corner_radius_mm: 0.0,
            stroke: None,
            filter: ImageFilter::Original,
        }
    }

    pub fn kind_name(&self) -> &'static str {
        match self {
            ElementContent::Text { .. } => "text",
            ElementContent::Image { .. } => "image",
            ElementContent::Shape { .. } => "shape",
            ElementContent::Clipart { .. } => "clipart",
            ElementContent::Calendar { .. } => "calendar",
        }
    }
}

fn default_opacity() -> f64 {
    1.0
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesignElement {
    pub id: ElementId,
    pub frame: Placement,
    pub content: ElementContent,
    #[serde(default = "default_opacity")]
    pub opacity: f64,
    #[serde(default)]
    pub locked: bool,
    pub name: Option<String>,
}

impl DesignElement {
    /// Scala `DesignElement(id, frame, content)` with defaults (opacity 1, unlocked, unnamed).
    pub fn new(id: ElementId, frame: Placement, content: ElementContent) -> DesignElement {
        DesignElement {
            id,
            frame,
            content,
            opacity: 1.0,
            locked: false,
            name: None,
        }
    }
    pub fn is_text(&self) -> bool {
        matches!(self.content, ElementContent::Text { .. })
    }
    pub fn is_image(&self) -> bool {
        matches!(self.content, ElementContent::Image { .. })
    }
}

// ── Pages, format & document ────────────────────────────────────────────────

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum PageRole {
    Single {},
    Front {},
    Back {},
    Cover {},
    BackCover {},
    Month { month: i32 },
    Inner {},
}

fn white_fill() -> Fill {
    Fill::Solid {
        color: DesignColor::white(),
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesignPage {
    pub id: PageId,
    pub role: PageRole,
    #[serde(default = "white_fill")]
    pub background: Fill,
    #[serde(default)]
    pub elements: Vec<DesignElement>,
}

impl DesignPage {
    /// Scala `DesignPage(id, role)`: white background, no elements.
    pub fn new(id: PageId, role: PageRole) -> DesignPage {
        DesignPage {
            id,
            role,
            background: white_fill(),
            elements: Vec::new(),
        }
    }
    pub fn element(&self, id: &ElementId) -> Option<&DesignElement> {
        self.elements.iter().find(|e| &e.id == id)
    }
}

named_enum! {
    pub enum BindingEdge { Top, Left, Right, Bottom }
}

/// A no-content strip reserved for wire-o / spiral binding holes.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct BindingGuide {
    pub edge: BindingEdge,
    pub depth_mm: f64,
}

// ── Die-cut / kiss-cut geometry ─────────────────────────────────────────────

/// One segment of a closed vector contour in mm (trim-box coordinates).
#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum PathSegment {
    LineTo { to: Point },
    CubicTo { c1: Point, c2: Point, to: Point },
}

impl PathSegment {
    pub fn end(&self) -> Point {
        match self {
            PathSegment::LineTo { to } | PathSegment::CubicTo { to, .. } => *to,
        }
    }
}

/// A single closed vector loop starting at `start` and closing back to `start`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VectorContour {
    pub start: Point,
    #[serde(default)]
    pub segments: Vec<PathSegment>,
}

impl VectorContour {
    pub fn is_empty(&self) -> bool {
        self.segments.is_empty()
    }
    pub fn non_empty(&self) -> bool {
        !self.segments.is_empty()
    }
}

/// One or more closed vector contours in mm (trim-box coordinates).
#[derive(Debug, Clone, PartialEq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct VectorPath {
    #[serde(default)]
    pub contours: Vec<VectorContour>,
}

impl VectorPath {
    pub fn new(contours: Vec<VectorContour>) -> VectorPath {
        VectorPath { contours }
    }
    pub fn is_empty(&self) -> bool {
        self.contours.is_empty() || self.contours.iter().all(|c| c.is_empty())
    }
    pub fn non_empty(&self) -> bool {
        !self.is_empty()
    }
    pub fn segment_count(&self) -> usize {
        self.contours.iter().map(|c| c.segments.len()).sum()
    }
}

named_enum! {
    pub enum CutKind {
        /// Die-cut: cuts through both sticker face stock and backing liner into the custom shape.
        ThruCut,
        /// Kiss-cut: cuts only the sticker face film, leaving a rectangular backing liner intact.
        KissCut
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum ContourSource {
    /// Trace the union of all visible elements on the page.
    WholePage {},
    /// Trace a single image or graphic element on the page.
    Element { element_id: ElementId },
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum BorderFill {
    /// Bare substrate shows inside the cut border.
    Material {},
    /// Solid colour fills the area inside the cut contour behind artwork.
    Solid { color: DesignColor },
    /// Artwork runs full-bleed past the cut line into the bleed zone.
    FullBleed {},
}

fn six() -> i32 {
    6
}
fn five() -> i32 {
    5
}
fn half() -> f64 {
    0.5
}
fn twelve() -> i32 {
    12
}
fn whole_page() -> ContourSource {
    ContourSource::WholePage {}
}
fn offset_default() -> f64 {
    2.5
}
fn smoothing_default() -> f64 {
    0.25
}
fn bridge_default() -> f64 {
    2.0
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum CutShape {
    Rectangle {
        #[serde(default)]
        corner_radius_mm: f64,
    },
    Ellipse {},
    Pill {},
    Polygon {
        #[serde(default = "six")]
        sides: i32,
        #[serde(default)]
        corner_radius_mm: f64,
    },
    Star {
        #[serde(default = "five")]
        points: i32,
        #[serde(default = "half")]
        inner_ratio: f64,
    },
    Heart {},
    Arch {},
    ScallopedBadge {
        #[serde(default = "twelve")]
        scallops: i32,
    },
    /// Auto-traced contour around transparent artwork; `cached_path` stores the computed Bézier path in mm so every
    /// renderer reproduces the approved cut line without re-tracing pixels.
    AutoContour {
        #[serde(default = "whole_page")]
        source: ContourSource,
        #[serde(default = "offset_default")]
        offset_mm: f64,
        #[serde(default = "smoothing_default")]
        smoothing_mm: f64,
        #[serde(default = "bridge_default")]
        bridge_gaps_mm: f64,
        #[serde(default)]
        include_holes: bool,
        #[serde(default)]
        cached_path: VectorPath,
    },
}

impl CutShape {
    /// Scala `CutShape.AutoContour()` with every field defaulted except the cached path.
    pub fn auto_contour(cached_path: VectorPath) -> CutShape {
        CutShape::AutoContour {
            source: whole_page(),
            offset_mm: 2.5,
            smoothing_mm: 0.25,
            bridge_gaps_mm: 2.0,
            include_holes: false,
            cached_path,
        }
    }
}

/// Die-cut / kiss-cut specification for shaped products (stickers, labels, tags).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct CutSpec {
    pub kind: CutKind,
    pub shape: CutShape,
    pub border_fill: BorderFill,
    pub backing_padding_mm: f64,
}

impl Default for CutSpec {
    fn default() -> Self {
        CutSpec {
            kind: CutKind::ThruCut,
            shape: CutShape::Rectangle {
                corner_radius_mm: 0.0,
            },
            border_fill: BorderFill::Material {},
            backing_padding_mm: 4.0,
        }
    }
}

fn bleed_default() -> f64 {
    3.0
}
fn safe_default() -> f64 {
    4.0
}

/// Physical page geometry of the product being designed.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesignFormat {
    pub trim_width_mm: f64,
    pub trim_height_mm: f64,
    #[serde(default = "bleed_default")]
    pub bleed_mm: f64,
    #[serde(default = "safe_default")]
    pub safe_margin_mm: f64,
    pub binding: Option<BindingGuide>,
    pub cut: Option<CutSpec>,
}

impl DesignFormat {
    /// Scala `DesignFormat(w, h)` (bleed 3 mm, safe margin 4 mm).
    pub fn new(trim_width_mm: f64, trim_height_mm: f64) -> DesignFormat {
        DesignFormat {
            trim_width_mm,
            trim_height_mm,
            bleed_mm: 3.0,
            safe_margin_mm: 4.0,
            binding: None,
            cut: None,
        }
    }

    pub fn trim_box(&self) -> Rect {
        Rect::new(0.0, 0.0, self.trim_width_mm, self.trim_height_mm)
    }

    pub fn bleed_box(&self) -> Rect {
        Rect::new(
            -self.bleed_mm,
            -self.bleed_mm,
            self.trim_width_mm + 2.0 * self.bleed_mm,
            self.trim_height_mm + 2.0 * self.bleed_mm,
        )
    }

    pub fn safe_box(&self) -> Rect {
        let base = self.trim_box().inset(self.safe_margin_mm);
        match &self.binding {
            None => base,
            Some(BindingGuide { edge, depth_mm }) => {
                let extra = (depth_mm - self.safe_margin_mm).max(0.0);
                match edge {
                    BindingEdge::Top => Rect {
                        y: base.y + extra,
                        height: (base.height - extra).max(0.0),
                        ..base
                    },
                    BindingEdge::Bottom => Rect {
                        height: (base.height - extra).max(0.0),
                        ..base
                    },
                    BindingEdge::Left => Rect {
                        x: base.x + extra,
                        width: (base.width - extra).max(0.0),
                        ..base
                    },
                    BindingEdge::Right => Rect {
                        width: (base.width - extra).max(0.0),
                        ..base
                    },
                }
            }
        }
    }

    pub fn binding_zone(&self) -> Option<Rect> {
        let (w, h, b) = (self.trim_width_mm, self.trim_height_mm, self.bleed_mm);
        self.binding.as_ref().map(|g| {
            let depth = g.depth_mm;
            match g.edge {
                BindingEdge::Top => Rect::new(-b, -b, w + 2.0 * b, depth + b),
                BindingEdge::Bottom => Rect::new(-b, h - depth, w + 2.0 * b, depth + b),
                BindingEdge::Left => Rect::new(-b, -b, depth + b, h + 2.0 * b),
                BindingEdge::Right => Rect::new(w - depth, -b, depth + b, h + 2.0 * b),
            }
        })
    }

    pub fn is_landscape(&self) -> bool {
        self.trim_width_mm > self.trim_height_mm
    }
}

fn one() -> i32 {
    1
}

/// Allowed page count of the product (`step` = 2 for sheets of front+back, 4 for saddle stitch).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PagePolicy {
    pub min_pages: i32,
    pub max_pages: i32,
    #[serde(default = "one")]
    pub step: i32,
}

impl PagePolicy {
    pub fn new(min_pages: i32, max_pages: i32) -> PagePolicy {
        PagePolicy {
            min_pages,
            max_pages,
            step: 1,
        }
    }
    pub fn is_fixed(&self) -> bool {
        self.min_pages == self.max_pages
    }
    pub fn allows(&self, count: i32) -> bool {
        count >= self.min_pages
            && count <= self.max_pages
            && (count - self.min_pages) % self.step.max(1) == 0
    }
    pub fn can_add(&self, count: i32) -> bool {
        self.allows(count + self.step.max(1))
    }
    pub fn can_remove(&self, count: i32) -> bool {
        self.allows(count - self.step.max(1))
    }
}

named_enum! {
    pub enum DesignProductKind {
        BusinessCard, Flyer, Poster, Postcard, WallCalendar, DeskCalendar, PhotoBook, Sticker, Custom
    }
}

/// What the design is for — links the document back to the storefront configuration it was opened from.
#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ProductBinding {
    pub kind: DesignProductKind,
    pub category_id: Option<CategoryId>,
    pub component_key: Option<ComponentKey>,
    pub label: Option<String>,
}

impl ProductBinding {
    pub fn new(kind: DesignProductKind) -> ProductBinding {
        ProductBinding {
            kind,
            category_id: None,
            component_key: None,
            label: None,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all_fields = "camelCase")]
pub enum AssetStorage {
    /// Bytes exist only in this browser (IndexedDB). Must be uploaded before ordering / cross-device sync.
    DeviceOnly {},
    /// Uploaded to the server blob store (`BlobStorage` key).
    Uploaded { storage_key: String },
    /// Shipped with the application (stock photo / sample); never uploaded.
    Builtin { url: String },
}

fn device_only() -> AssetStorage {
    AssetStorage::DeviceOnly {}
}

#[serde_with::skip_serializing_none]
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ImageAsset {
    pub id: AssetId,
    pub file_name: String,
    pub mime_type: String,
    pub pixel_width: i32,
    pub pixel_height: i32,
    pub size_bytes: i64,
    pub sha256: Option<String>,
    #[serde(default = "device_only")]
    pub storage: AssetStorage,
}

impl ImageAsset {
    pub fn aspect(&self) -> f64 {
        if self.pixel_height <= 0 {
            1.0
        } else {
            self.pixel_width as f64 / self.pixel_height as f64
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DesignDocument {
    pub format_version: i32,
    pub product: ProductBinding,
    pub format: DesignFormat,
    pub page_policy: PagePolicy,
    #[serde(default)]
    pub pages: Vec<DesignPage>,
    #[serde(default)]
    pub assets: Vec<ImageAsset>,
}

impl DesignDocument {
    /// Bump on breaking model changes and add a JSON-level migration in [`crate::codecs::decode_document`].
    pub const CURRENT_FORMAT_VERSION: i32 = 1;

    pub fn page(&self, id: &PageId) -> Option<&DesignPage> {
        self.pages.iter().find(|p| &p.id == id)
    }
    /// Index of the page, `-1` when missing (Scala `indexWhere`).
    pub fn page_index(&self, id: &PageId) -> i32 {
        self.pages
            .iter()
            .position(|p| &p.id == id)
            .map_or(-1, |i| i as i32)
    }
    pub fn asset(&self, id: &AssetId) -> Option<&ImageAsset> {
        self.assets.iter().find(|a| &a.id == id)
    }
    pub fn all_elements(&self) -> impl Iterator<Item = &DesignElement> {
        self.pages.iter().flat_map(|p| p.elements.iter())
    }
    /// Ids of the images placed in photo slots.
    pub fn used_asset_ids(&self) -> BTreeSet<AssetId> {
        self.all_elements()
            .filter_map(|e| match &e.content {
                ElementContent::Image { asset: Some(a), .. } => Some(a.clone()),
                _ => None,
            })
            .collect()
    }
    /// Used images still stored only on the customer's device.
    pub fn pending_uploads(&self) -> Vec<ImageAsset> {
        let used = self.used_asset_ids();
        self.assets
            .iter()
            .filter(|a| used.contains(&a.id) && a.storage == AssetStorage::DeviceOnly {})
            .cloned()
            .collect()
    }
    /// Drops images no element uses (Scala `DesignOps.pruneAssets`).
    pub fn prune_assets(&self) -> DesignDocument {
        let used = self.used_asset_ids();
        DesignDocument {
            assets: self
                .assets
                .iter()
                .filter(|a| used.contains(&a.id))
                .cloned()
                .collect(),
            ..self.clone()
        }
    }
}

/// Millimetre / point conversions used across renderers.
pub struct Units;

impl Units {
    pub const MM_PER_PT: f64 = 25.4 / 72.0;
    pub const MM_PER_INCH: f64 = 25.4;
    pub fn pt_to_mm(pt: f64) -> f64 {
        pt * Self::MM_PER_PT
    }
    pub fn mm_to_pt(mm: f64) -> f64 {
        mm / Self::MM_PER_PT
    }
}

/// The curated, print-licensed font keys (Scala `FontCatalog`; only what the server checks — the font metadata
/// used by the editor & PDF renderer is not ported).
pub struct FontCatalog;

impl FontCatalog {
    pub const DEFAULT_KEY: &'static str = "inter";
    pub const KEYS: [&'static str; 11] = [
        "inter",
        "montserrat",
        "roboto-condensed",
        "playfair",
        "lora",
        "merriweather",
        "oswald",
        "bebas",
        "dancing",
        "caveat",
        "jetbrains-mono",
    ];
    pub fn contains(key: &str) -> bool {
        Self::KEYS.contains(&key)
    }
}
