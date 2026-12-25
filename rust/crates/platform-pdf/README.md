# mp-platform-pdf

Rust port of the **model types only** of `platform/pdf` (`PdfPlatformModels.scala`):

- `PdfRendererConfig` (+ `Default` with the Scala defaults: `Auto`, 60 s timeout, …) — read from the `PDF_*`
  environment variables by the server's config readers (port of `ConfigReaders.pdf`),
- `PdfEngineMode` (`Auto | Chromium | JvmOnly | Stub`),
- `PdfError` / `PdfStage`.

## Intentionally left out (stub)

The production PDF pipeline is out of scope for the Rust rewrite for now: headless Chromium HTML→PDF
(`ChromiumProcessPrinter`), Ghostscript CMYK/ICC conversion (`GhostscriptProcessConverter`), the Apache PDFBox
primitives (`PdfBoxPrimitives`), the `HtmlToPdfRenderer` / `CmykPdfConverter` ports and the external process runner.
The design context uses its stub renderer (Scala `StubPdfRenderer`) whatever `PdfEngineMode` is configured; the config
is still parsed so the same environment works for both servers.
