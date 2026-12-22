import { BlobKey, MediaType } from '@mpb/shared'

/** The demo artworks' files: a minimal one-page PDF (ASCII) and an SVG print proof each, so the sizes and digests of
 * the demo submissions are those of real, verifiable bytes.
 */
export const artworkFiles: readonly { key: BlobKey; contentType: MediaType; text: string }[] = [
  {
    key: BlobKey.unsafe('artwork/art-seed-0901/r1-original.pdf'),
    contentType: MediaType.Pdf,
    text: `%PDF-1.4
1 0 obj
<< /Type /Catalog /Pages 2 0 R >>
endobj
2 0 obj
<< /Type /Pages /Kids [3 0 R] /Count 1 >>
endobj
3 0 obj
<< /Type /Page /Parent 2 0 R /MediaBox [0 0 255 142] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>
endobj
4 0 obj
<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>
endobj
5 0 obj
<< /Length 178 >>
stream
BT /F1 10 Tf 20 112 Td (Dvo??k Business Cards) Tj ET
BT /F1 10 Tf 20 92 Td (dvorak-business-cards-v1.pdf) Tj ET
BT /F1 10 Tf 20 72 Td (90 x 50 mm, 240 DPI, RGB, bleed 3 mm) Tj ET
endstream
endobj
xref
0 6
0000000000 65535 f 
0000000009 00000 n 
0000000058 00000 n 
0000000115 00000 n 
0000000241 00000 n 
0000000311 00000 n 
trailer
<< /Size 6 /Root 1 0 R >>
startxref
540
%%EOF
`,
  },
  {
    key: BlobKey.unsafe('artwork/art-seed-0901/r1-preview.svg'),
    contentType: MediaType.Svg,
    text: `<svg xmlns="http://www.w3.org/2000/svg" width="640" height="420" viewBox="0 0 640 420">
  <rect width="640" height="420" fill="#F1F5F9"/>
  <rect x="44" y="34" width="552" height="352" fill="#FFFFFF" stroke="#CBD5E1" stroke-width="1.5" stroke-dasharray="6 4"/>
  <rect x="64" y="54" width="512" height="312" fill="#FFFFFF" stroke="#0F172A" stroke-width="1.5"/>
  <line x1="64" y1="24" x2="64" y2="46" stroke="#0F172A" stroke-width="1"/>
  <line x1="34" y1="54" x2="56" y2="54" stroke="#0F172A" stroke-width="1"/>
  <line x1="576" y1="24" x2="576" y2="46" stroke="#0F172A" stroke-width="1"/>
  <line x1="584" y1="54" x2="606" y2="54" stroke="#0F172A" stroke-width="1"/>
  <line x1="64" y1="374" x2="64" y2="396" stroke="#0F172A" stroke-width="1"/>
  <line x1="34" y1="366" x2="56" y2="366" stroke="#0F172A" stroke-width="1"/>
  <line x1="576" y1="374" x2="576" y2="396" stroke="#0F172A" stroke-width="1"/>
  <line x1="584" y1="366" x2="606" y2="366" stroke="#0F172A" stroke-width="1"/>
  <rect x="64" y="54" width="512" height="72" fill="#4F46E5"/>
  <text x="92" y="96" font-family="system-ui,-apple-system,sans-serif" font-size="22" font-weight="700" fill="#FFFFFF">Dvořák Business Cards</text>
  <text x="92" y="158" font-family="system-ui,-apple-system,sans-serif" font-size="15" font-weight="600" fill="#1E293B">dvorak-business-cards-v1.pdf · 2 pages</text>
  <rect x="92" y="184" width="456" height="84" rx="8" fill="#F8FAFC" stroke="#E2E8F0"/>
  <text x="112" y="214" font-family="monospace" font-size="13" fill="#334155">TRIM: 90 × 50 mm   |   BLEED: 3 mm</text>
  <text x="112" y="242" font-family="monospace" font-size="13" fill="#334155">RESOLUTION: 240 DPI   |   COLOR: RGB</text>
  <rect x="92" y="294" width="44" height="16" rx="3" fill="#00AEEF"/>
  <rect x="142" y="294" width="44" height="16" rx="3" fill="#EC008C"/>
  <rect x="192" y="294" width="44" height="16" rx="3" fill="#FFF200" stroke="#CBD5E1"/>
  <rect x="242" y="294" width="44" height="16" rx="3" fill="#111827"/>
  <text x="92" y="338" font-family="system-ui,-apple-system,sans-serif" font-size="11" fill="#64748B">PRINTCRAFT DEMO PROOF · TRIM BOX (SOLID) / BLEED (DASHED)</text>
</svg>`,
  },
  {
    key: BlobKey.unsafe('artwork/art-seed-0902/r1-original.pdf'),
    contentType: MediaType.Pdf,
    text: `%PDF-1.4
1 0 obj
<< /Type /Catalog /Pages 2 0 R >>
endobj
2 0 obj
<< /Type /Pages /Kids [3 0 R] /Count 1 >>
endobj
3 0 obj
<< /Type /Page /Parent 2 0 R /MediaBox [0 0 420 595] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>
endobj
4 0 obj
<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>
endobj
5 0 obj
<< /Length 188 >>
stream
BT /F1 17 Tf 34 544 Td (Spring Promo Flyers A5) Tj ET
BT /F1 17 Tf 34 510 Td (printshoppro-a5-flyers-spring.pdf) Tj ET
BT /F1 17 Tf 34 476 Td (148 x 210 mm, 180 DPI, RGB, bleed 1 mm) Tj ET
endstream
endobj
xref
0 6
0000000000 65535 f 
0000000009 00000 n 
0000000058 00000 n 
0000000115 00000 n 
0000000241 00000 n 
0000000311 00000 n 
trailer
<< /Size 6 /Root 1 0 R >>
startxref
550
%%EOF
`,
  },
  {
    key: BlobKey.unsafe('artwork/art-seed-0902/r1-preview.svg'),
    contentType: MediaType.Svg,
    text: `<svg xmlns="http://www.w3.org/2000/svg" width="640" height="420" viewBox="0 0 640 420">
  <rect width="640" height="420" fill="#F1F5F9"/>
  <rect x="44" y="34" width="552" height="352" fill="#FFFFFF" stroke="#CBD5E1" stroke-width="1.5" stroke-dasharray="6 4"/>
  <rect x="64" y="54" width="512" height="312" fill="#FFFFFF" stroke="#0F172A" stroke-width="1.5"/>
  <line x1="64" y1="24" x2="64" y2="46" stroke="#0F172A" stroke-width="1"/>
  <line x1="34" y1="54" x2="56" y2="54" stroke="#0F172A" stroke-width="1"/>
  <line x1="576" y1="24" x2="576" y2="46" stroke="#0F172A" stroke-width="1"/>
  <line x1="584" y1="54" x2="606" y2="54" stroke="#0F172A" stroke-width="1"/>
  <line x1="64" y1="374" x2="64" y2="396" stroke="#0F172A" stroke-width="1"/>
  <line x1="34" y1="366" x2="56" y2="366" stroke="#0F172A" stroke-width="1"/>
  <line x1="576" y1="374" x2="576" y2="396" stroke="#0F172A" stroke-width="1"/>
  <line x1="584" y1="366" x2="606" y2="366" stroke="#0F172A" stroke-width="1"/>
  <rect x="64" y="54" width="512" height="72" fill="#D97706"/>
  <text x="92" y="96" font-family="system-ui,-apple-system,sans-serif" font-size="22" font-weight="700" fill="#FFFFFF">Spring Promo Flyers A5</text>
  <text x="92" y="158" font-family="system-ui,-apple-system,sans-serif" font-size="15" font-weight="600" fill="#1E293B">printshoppro-a5-flyers-spring.pdf · Low DPI &amp; Bleed</text>
  <rect x="92" y="184" width="456" height="84" rx="8" fill="#F8FAFC" stroke="#E2E8F0"/>
  <text x="112" y="214" font-family="monospace" font-size="13" fill="#334155">TRIM: 148 × 210 mm   |   BLEED: 1 mm</text>
  <text x="112" y="242" font-family="monospace" font-size="13" fill="#334155">RESOLUTION: 180 DPI   |   COLOR: RGB</text>
  <rect x="92" y="294" width="44" height="16" rx="3" fill="#00AEEF"/>
  <rect x="142" y="294" width="44" height="16" rx="3" fill="#EC008C"/>
  <rect x="192" y="294" width="44" height="16" rx="3" fill="#FFF200" stroke="#CBD5E1"/>
  <rect x="242" y="294" width="44" height="16" rx="3" fill="#111827"/>
  <text x="92" y="338" font-family="system-ui,-apple-system,sans-serif" font-size="11" fill="#64748B">PRINTCRAFT DEMO PROOF · TRIM BOX (SOLID) / BLEED (DASHED)</text>
</svg>`,
  },
  {
    key: BlobKey.unsafe('artwork/art-seed-0903/r1-original.pdf'),
    contentType: MediaType.Pdf,
    text: `%PDF-1.4
1 0 obj
<< /Type /Catalog /Pages 2 0 R >>
endobj
2 0 obj
<< /Type /Pages /Kids [3 0 R] /Count 1 >>
endobj
3 0 obj
<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>
endobj
4 0 obj
<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>
endobj
5 0 obj
<< /Length 191 >>
stream
BT /F1 24 Tf 48 770 Td (MegaCorp Product Brochure) Tj ET
BT /F1 24 Tf 48 722 Td (megacorp-brochure-final-cmyk.pdf) Tj ET
BT /F1 24 Tf 48 674 Td (210 x 297 mm, 300 DPI, CMYK, bleed 3 mm) Tj ET
endstream
endobj
xref
0 6
0000000000 65535 f 
0000000009 00000 n 
0000000058 00000 n 
0000000115 00000 n 
0000000241 00000 n 
0000000311 00000 n 
trailer
<< /Size 6 /Root 1 0 R >>
startxref
553
%%EOF
`,
  },
  {
    key: BlobKey.unsafe('artwork/art-seed-0903/r1-preview.svg'),
    contentType: MediaType.Svg,
    text: `<svg xmlns="http://www.w3.org/2000/svg" width="640" height="420" viewBox="0 0 640 420">
  <rect width="640" height="420" fill="#F1F5F9"/>
  <rect x="44" y="34" width="552" height="352" fill="#FFFFFF" stroke="#CBD5E1" stroke-width="1.5" stroke-dasharray="6 4"/>
  <rect x="64" y="54" width="512" height="312" fill="#FFFFFF" stroke="#0F172A" stroke-width="1.5"/>
  <line x1="64" y1="24" x2="64" y2="46" stroke="#0F172A" stroke-width="1"/>
  <line x1="34" y1="54" x2="56" y2="54" stroke="#0F172A" stroke-width="1"/>
  <line x1="576" y1="24" x2="576" y2="46" stroke="#0F172A" stroke-width="1"/>
  <line x1="584" y1="54" x2="606" y2="54" stroke="#0F172A" stroke-width="1"/>
  <line x1="64" y1="374" x2="64" y2="396" stroke="#0F172A" stroke-width="1"/>
  <line x1="34" y1="366" x2="56" y2="366" stroke="#0F172A" stroke-width="1"/>
  <line x1="576" y1="374" x2="576" y2="396" stroke="#0F172A" stroke-width="1"/>
  <line x1="584" y1="366" x2="606" y2="366" stroke="#0F172A" stroke-width="1"/>
  <rect x="64" y="54" width="512" height="72" fill="#059669"/>
  <text x="92" y="96" font-family="system-ui,-apple-system,sans-serif" font-size="22" font-weight="700" fill="#FFFFFF">MegaCorp Product Brochure</text>
  <text x="92" y="158" font-family="system-ui,-apple-system,sans-serif" font-size="15" font-weight="600" fill="#1E293B">megacorp-brochure-final-cmyk.pdf · Approved Press-Ready</text>
  <rect x="92" y="184" width="456" height="84" rx="8" fill="#F8FAFC" stroke="#E2E8F0"/>
  <text x="112" y="214" font-family="monospace" font-size="13" fill="#334155">TRIM: 210 × 297 mm   |   BLEED: 3 mm</text>
  <text x="112" y="242" font-family="monospace" font-size="13" fill="#334155">RESOLUTION: 300 DPI   |   COLOR: CMYK</text>
  <rect x="92" y="294" width="44" height="16" rx="3" fill="#00AEEF"/>
  <rect x="142" y="294" width="44" height="16" rx="3" fill="#EC008C"/>
  <rect x="192" y="294" width="44" height="16" rx="3" fill="#FFF200" stroke="#CBD5E1"/>
  <rect x="242" y="294" width="44" height="16" rx="3" fill="#111827"/>
  <text x="92" y="338" font-family="system-ui,-apple-system,sans-serif" font-size="11" fill="#64748B">PRINTCRAFT DEMO PROOF · TRIM BOX (SOLID) / BLEED (DASHED)</text>
</svg>`,
  },
  {
    key: BlobKey.unsafe('artwork/art-seed-0904/r1-original.pdf'),
    contentType: MediaType.Pdf,
    text: `%PDF-1.4
1 0 obj
<< /Type /Catalog /Pages 2 0 R >>
endobj
2 0 obj
<< /Type /Pages /Kids [3 0 R] /Count 1 >>
endobj
3 0 obj
<< /Type /Page /Parent 2 0 R /MediaBox [0 0 2409 5669] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>
endobj
4 0 obj
<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>
endobj
5 0 obj
<< /Length 202 >>
stream
BT /F1 100 Tf 200 5369 Td (GraphicDesign Roll-up Banner) Tj ET
BT /F1 100 Tf 200 5169 Td (graphicdesign-rollups-cmyk.pdf) Tj ET
BT /F1 100 Tf 200 4969 Td (850 x 2000 mm, 300 DPI, CMYK, bleed 5 mm) Tj ET
endstream
endobj
xref
0 6
0000000000 65535 f 
0000000009 00000 n 
0000000058 00000 n 
0000000115 00000 n 
0000000243 00000 n 
0000000313 00000 n 
trailer
<< /Size 6 /Root 1 0 R >>
startxref
566
%%EOF
`,
  },
  {
    key: BlobKey.unsafe('artwork/art-seed-0904/r1-preview.svg'),
    contentType: MediaType.Svg,
    text: `<svg xmlns="http://www.w3.org/2000/svg" width="640" height="420" viewBox="0 0 640 420">
  <rect width="640" height="420" fill="#F1F5F9"/>
  <rect x="44" y="34" width="552" height="352" fill="#FFFFFF" stroke="#CBD5E1" stroke-width="1.5" stroke-dasharray="6 4"/>
  <rect x="64" y="54" width="512" height="312" fill="#FFFFFF" stroke="#0F172A" stroke-width="1.5"/>
  <line x1="64" y1="24" x2="64" y2="46" stroke="#0F172A" stroke-width="1"/>
  <line x1="34" y1="54" x2="56" y2="54" stroke="#0F172A" stroke-width="1"/>
  <line x1="576" y1="24" x2="576" y2="46" stroke="#0F172A" stroke-width="1"/>
  <line x1="584" y1="54" x2="606" y2="54" stroke="#0F172A" stroke-width="1"/>
  <line x1="64" y1="374" x2="64" y2="396" stroke="#0F172A" stroke-width="1"/>
  <line x1="34" y1="366" x2="56" y2="366" stroke="#0F172A" stroke-width="1"/>
  <line x1="576" y1="374" x2="576" y2="396" stroke="#0F172A" stroke-width="1"/>
  <line x1="584" y1="366" x2="606" y2="366" stroke="#0F172A" stroke-width="1"/>
  <rect x="64" y="54" width="512" height="72" fill="#0284C7"/>
  <text x="92" y="96" font-family="system-ui,-apple-system,sans-serif" font-size="22" font-weight="700" fill="#FFFFFF">GraphicDesign Roll-up Banner</text>
  <text x="92" y="158" font-family="system-ui,-apple-system,sans-serif" font-size="15" font-weight="600" fill="#1E293B">graphicdesign-rollups-cmyk.pdf · Approved Large Format</text>
  <rect x="92" y="184" width="456" height="84" rx="8" fill="#F8FAFC" stroke="#E2E8F0"/>
  <text x="112" y="214" font-family="monospace" font-size="13" fill="#334155">TRIM: 850 × 2000 mm   |   BLEED: 5 mm</text>
  <text x="112" y="242" font-family="monospace" font-size="13" fill="#334155">RESOLUTION: 300 DPI   |   COLOR: CMYK</text>
  <rect x="92" y="294" width="44" height="16" rx="3" fill="#00AEEF"/>
  <rect x="142" y="294" width="44" height="16" rx="3" fill="#EC008C"/>
  <rect x="192" y="294" width="44" height="16" rx="3" fill="#FFF200" stroke="#CBD5E1"/>
  <rect x="242" y="294" width="44" height="16" rx="3" fill="#111827"/>
  <text x="92" y="338" font-family="system-ui,-apple-system,sans-serif" font-size="11" fill="#64748B">PRINTCRAFT DEMO PROOF · TRIM BOX (SOLID) / BLEED (DASHED)</text>
</svg>`,
  },
]
