//! Port of `FileFormatSpec.scala`.

use mp_shared::FileFormat;

fn t(text: &str) -> Vec<u8> {
    text.as_bytes().to_vec()
}

#[test]
fn file_formats_are_sniffed_from_content_never_from_the_declared_type() {
    assert_eq!(FileFormat::sniff(b"%PDF-1.7 tiny"), Some(FileFormat::Pdf));
    assert_eq!(
        FileFormat::sniff(&t("garbage\n%PDF-1.4")),
        Some(FileFormat::Pdf)
    );
    assert_eq!(
        FileFormat::sniff(&[0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0]),
        Some(FileFormat::Png)
    );
    assert_eq!(
        FileFormat::sniff(&[0xff, 0xd8, 0xff, 0xe0]),
        Some(FileFormat::Jpeg)
    );
    assert_eq!(
        FileFormat::sniff(&t("II*\u{0}rest")),
        Some(FileFormat::Tiff)
    );
    assert_eq!(
        FileFormat::sniff(&t("RIFF\u{0}\u{0}\u{0}\u{0}WEBPVP8 ")),
        Some(FileFormat::Webp)
    );
    assert_eq!(FileFormat::sniff(&t("8BPS..")), Some(FileFormat::Psd));
    assert_eq!(
        FileFormat::sniff(&t("%!PS-Adobe-3.0 EPSF-3.0")),
        Some(FileFormat::Eps)
    );
    assert_eq!(
        FileFormat::sniff(&t(
            "\u{FEFF}<?xml version=\"1.0\"?>\n<svg xmlns=\"http://www.w3.org/2000/svg\"/>"
        )),
        Some(FileFormat::Svg)
    );
    assert_eq!(
        FileFormat::sniff(&t("<!doctype html><html><script>alert(1)</script>")),
        None
    );
    assert_eq!(FileFormat::sniff(&[0x50, 0x4b, 0x03, 0x04]), None); // ZIP archives are never a known format
    assert_eq!(FileFormat::from_id("JPG"), Some(FileFormat::Jpeg));
    assert_eq!(FileFormat::from_id(" tif "), Some(FileFormat::Tiff));
    assert_eq!(FileFormat::from_id("ps"), Some(FileFormat::Eps));
    assert_eq!(FileFormat::from_id("zip"), None);
}

#[test]
fn svg_safety_check_rejects_scriptable_documents_but_allows_escaped_text_and_data_images() {
    assert!(
        FileFormat::check_svg_safety(&t(
            r#"<svg><text>&lt;script&gt; one=1 javascript: tips</text><image href="data:image/png;base64,AA"/></svg>"#
        ))
        .is_ok()
    );
    assert!(
        FileFormat::check_svg_safety(&t(
            r#"<svg><foreignObject><div xmlns="http://www.w3.org/1999/xhtml" style="font-size:12pt">Hi</div></foreignObject></svg>"#
        ))
        .is_ok()
    );
    assert_eq!(
        FileFormat::check_svg_safety(&t("<svg><script>alert(1)</script></svg>")),
        Err("contains a <script> element".to_string())
    );
    assert_eq!(
        FileFormat::check_svg_safety(&t(r#"<svg onload="alert(1)"/>"#)),
        Err("contains an inline event handler".to_string())
    );
    assert!(FileFormat::check_svg_safety(&t("<svg><rect\n\tonclick='x()'/></svg>")).is_err());
    assert!(
        FileFormat::check_svg_safety(&t(r#"<svg><a href="JavaScript:alert(1)">x</a></svg>"#))
            .is_err()
    );
    assert!(FileFormat::check_svg_safety(&t(r#"<!DOCTYPE svg [<!ENTITY x "y">]><svg/>"#)).is_err());
    assert!(FileFormat::check_svg_safety(&t(r#"<svg><iframe src="x"/></svg>"#)).is_err());
    assert!(
        FileFormat::check_svg_safety(&t(r#"<svg><image href="data:text/html;base64,AA"/></svg>"#))
            .is_err()
    );
}

#[test]
fn format_attributes() {
    assert_eq!(FileFormat::Jpeg.extension(), "jpg");
    assert_eq!(FileFormat::Psd.mime_type(), "image/vnd.adobe.photoshop");
    assert!(
        FileFormat::Pdf.inline_safe()
            && !FileFormat::Svg.inline_safe()
            && !FileFormat::Tiff.inline_safe()
    );
    assert_eq!(
        FileFormat::from_media_type(&mp_shared::MediaType::png()),
        Some(FileFormat::Png)
    );
}
