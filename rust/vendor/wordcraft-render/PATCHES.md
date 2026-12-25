# Local patches to WordCraft's renderer

Upstream: `storytold/wordcraft`, crate `crates/render`, commit `c4fafc215490a0186ee750454b1ce73a9823daed`
(the commit `rust/Cargo.toml` pins; MIT OR Apache-2.0, license files alongside). `rust/Cargo.toml`
puts this copy in place of the git crate with `[patch]`. Only `src/` and the licenses are copied;
`Cargo.toml` names upstream's workspace dependencies and lints explicitly. Every other WordCraft
crate is still the pinned git one. Rebase this copy with every WordCraft bump.

The copy is not a member of the app's workspace (`exclude`): its tests read files of the upstream
repository. They run in the upstream workspace instead: copy the pinned checkout, put this `src/`
over `crates/render/src`, add `jpeg-decoder` to that crate's dependencies, then
`cargo test -p wordcraft-render`. Done for this patch: all 65 pass.

## Pictures are decoded and kept at the size a page shows them (`src/media.rs`, `draw_image` in `src/lib.rs`)

**Problem.** Every picture was decoded and kept whole: 48 MB for a phone photo of 12 megapixels. The
cache holds 128 MB and starts over when it is full, so with three photos on a page none was ever
found in it: each was decoded again whenever the page was drawn, for every line scrolled and every
letter typed. A photo of more than 67 megapixels was not decoded at all: a grey box in its place.
And a photo drawn at a tenth of its size showed every tenth of its pixels: jagged lines.

**This patch.** `pixmap_for` is told how long the picture is on the screen (`draw_image`,
`draw_page_picture`) and decodes and keeps it at about that size, to the next power of two, so
zooming doesn't decode it on every frame; a smaller one is made from a larger one already kept, and
one kept whole is kept once. `decode_sized` makes each pixel the mean of those it stands for, straight from the
photo's RGB. `reduced_jpeg` decodes a JPEG of 24 megapixels or more at a half, a quarter or an eighth
of its size (new dependency `jpeg-decoder`, image-rs, MIT OR Apache-2.0), so one of 200 megapixels is
drawn and never held whole. `decode_pixmap` and the cache itself are as they were.

**Measured** (the app's release settings, x86-64, pages 1440 pixels wide):

| | Before | After |
|---|---:|---:|
| A page with six photos of 12 megapixels, first drawn | 1080–1260 ms | 600–670 ms |
| The same page drawn again (scrolling, typing) | 1070–1590 ms | 6–10 ms |
| Memory of the process at most, after six such pages | 500 MB | 229 MB |
| A photo of 50 megapixels, first drawn; memory at most | 1807 ms; 560 MB | 240 ms; 164 MB |
| 108 and 200 megapixels | not drawn | 387 and 659 ms; 180 MB |

`mo-word/tests/large_photo.rs` tests it in the app's workspace.

**Status.** To be offered upstream.
