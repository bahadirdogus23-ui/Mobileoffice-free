# Local patch to GridCraft's PDF writer

Upstream: `storytold/gridcraft`, crate `crates/pdf`, commit `c0ee120ac2d9b59630f5abf1151dd9b471fe2926`
(MIT OR Apache-2.0; license files alongside). `rust/Cargo.toml` puts this copy in place of the git
crate with `[patch]`.

Rebased from `11bb673` onto `c0ee120` with the GridCraft bump (the engine there calls the new
`Point`/`Rect`/`Font::Symbol` API, see `README.md`). The upstream files were copied as they are and
the changes below applied again; the upstream tests run unchanged apart from the expected
font encoding. Upstream's new `Font::Symbol` keeps its own encoding and is never replaced by an
embedded face (`set_text_fonts` still takes the 12 text slots).

## 1. Turkish letters in the standard fonts

**Change:** Turkish letters in PDFs exported from spreadsheets.

- **Upstream behaviour:** Standard-font text is written in WinAnsiEncoding (CP1252), which lacks Ğ ğ İ ı Ş ş. These letters go to a non-embedded Chinese CID font (STSong-Light). Phones and most PDF viewers do not have that font, so the letters vanish.
- **This patch:** The fonts get a `/Differences` encoding that puts those six glyphs at the codes Windows-1254 uses (0xD0, 0xDD, 0xDE, 0xF0, 0xFD, 0xFE). Every standard Latin font has these glyphs. The Latin-1 letters normally at those codes (Ð Ý Þ ð ý þ) move to the CID path.
- **Status:** The patch is to be offered upstream. When upstream has an equivalent fix, delete this folder and the `[patch]` entry.

## 2. Embedded TrueType faces (`src/fonts.rs`)

- **Problem:** Some viewers do not have Turkish İ (`/Idotaccent`) in the fonts they use for the non-embedded standard fonts. Android's PdfRenderer is one of them, so İ still vanished after patch 1.
- **Change:** `set_text_fonts` takes TrueType faces for the 12 standard slots. Every PDF written after that call embeds them as simple TrueType fonts:
  - The encoding is the same as in patch 1.
  - Widths come from the face, both in the PDF and in `text_width`.
  - The font file is compressed with zlib.
- **In this app:** `mo-grid` registers WordCraft's bundled OFL fonts (Source Sans 3, Source Serif 4 and JetBrains Mono). These fonts are already in the app, so the APK does not grow.
- **Verified:** A rendered page shows İ Ğ Ş ı ğ ş correctly.

## 3. `code_char` is public

- **Change:** `code_char` (the character a code stands for in the Turkish text encoding) is `pub`.
- **Why:** `mo-pdf` embeds the same font and encoding into PDF forms it fills, and needs the
  same code-to-character table to compute the font's widths.

## 4. The app as the producer

- **Change:** The document information names `BadoOffice` as the producer (and as the creator when
  none is given) instead of `GridCraft PDF` and `GridCraft`.
- **Why:** AGENTS.md invariant 5: no engine names in the app, and PDF viewers show the producer.
- **Status:** Local only; keep it when rebasing.

## 5. Compact documents (`src/compact.rs`, new dependency `jpeg-encoder`)

- **Problem:** Upstream writes streams as they are: the drawing of a page as plain text, and a
  picture as runs of equal bytes, of which a photo has none. A sheet of 5,000 rows made a PDF of
  8 MB, one of 60 photos 33 MB. The app's PDFs are made to be sent.
- **Change:** `set_compact(true)` compresses the documents made after it: page contents of 4 KB and
  more with Flate; pictures and their soft masks with Flate or as runs, whichever is shorter; a photo
  as a JPEG (quality 90). A photo is told by what the JPEG saves: it takes less than a third of the
  room, where one of letters or a chart takes more than half, or more than without loss (measured on
  photos in colour and grey, letters of 9 to 24 pixels as drawn and scaled, gradients and charts). A
  picture with a soft mask is never a JPEG: its edges would show. Pictures are packed when they are
  drawn, so a document of many holds little.
- **Off until it is called:** until then documents are as upstream writes them, and upstream's tests
  run unchanged. `mo-grid` calls it with the fonts of patch 2.
- `finish` hands pictures to `image_objs` (moved out of it, Clippy's complexity limit).
- **Status:** To be offered upstream.
