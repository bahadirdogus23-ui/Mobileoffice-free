# Local patches to DeckCraft's PDF writer

Upstream: `storytold/deckcraft`, crate `crates/pdf`, commit `55e5ee56b4b2c64973b78fda4182a78f9766fa62`
(the commit `rust/Cargo.toml` pins; MIT OR Apache-2.0, license files alongside). `rust/Cargo.toml`
puts this copy in place of the git crate with `[patch]`. Only `src/` and the licenses are copied;
`Cargo.toml` names upstream's workspace dependencies and lints explicitly. Every other DeckCraft
crate is still the pinned git one, but for the renderer (`vendor/deckcraft-render`). Rebase this copy
with every DeckCraft bump.

The copy is not a member of the app's workspace (`exclude`): its tests read files of the upstream
repository. They run in the upstream workspace instead: copy the pinned checkout, put this `src/`
over `crates/pdf/src` (and the renderer's over `crates/render/src`), add `jpeg-encoder = "0.7"` to the
crate's dependencies, then `cargo test -p deckcraft-pdf`. Done for these patches: all 24 pass, the 17 of
upstream unchanged.

## 1. Photos are written as JPEG (`src/photos.rs`, new; `src/lib.rs`; new dependency `jpeg-encoder`)

**Problem.** A slide goes into the PDF as two pictures of its pixels, the backdrop and what stands on
it, both without loss, and the text once more, unseen. Without loss a photo takes about ten times
the room of a JPEG: 66 slides with a photo each made a PDF of 151 MB, which no mail takes.

**This patch.** `photos::take` finds the photos on a raster, by the grain of their pixels, and writes
each as a JPEG that goes over the raster; under it the raster is left flat or empty. Letters, lines and
gradients beside a photo are as they were, without loss; those on a photo are part of the JPEG,
unless the photo is in the background: then they are on a raster of their own. A photo's colour
detail is halved, as in the photos themselves, but not where thin coloured lines would lose theirs (a
fine pattern can pass for a photo). On real photos the difference from the slide is 41 to 43 dB, not to
be seen; the rest of the slide does not change. The limits were chosen by measuring blocks of
photos, scans and letters of 8 to 54 points; they are explained where they stand. The PDF of the 66
slides is 24 MB.

The JPEGs have one scan (no Huffman tables of their own): `zune-jpeg`, which PdfCraft reads PDFs back
with, decodes colours in scans of their own as green stripes.

A JPEG covers whole blocks and nothing shows through it. Two things looked wrong before that and are
tested: photos under holes in the raster (viewers mix the empty pixels of the holes into the edges:
a dark line around each block), and a raster that ends exactly where the photo does (the same line
along the photo: `clear_edges`).

## 2. A few slides are drawn at a time (`src/lib.rs`: `drawn_ahead`)

**Problem.** Slides were drawn one after the other. Most of the time goes into decoding the photo and
into the JPEG, which use one core.

**This patch.** Up to three slides (half the cores) are drawn at once, each by a thread that waits with
its slide until the page before it is written, so memory stays bounded. With the budget for decoded
pictures lowered while a PDF is made (`mo-deck/src/pictures.rs`: `Few`), the 66 slides take 12 s
instead of 22 (four cores; two at a time), and 440 MB at most instead of 1000, the 160 MB of the
presentation itself included.
