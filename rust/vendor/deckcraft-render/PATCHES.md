# Local patches to DeckCraft's renderer

Upstream: `storytold/deckcraft`, crate `crates/render`, commit `55e5ee56b4b2c64973b78fda4182a78f9766fa62`
(the commit `rust/Cargo.toml` pins; MIT OR Apache-2.0, license files alongside). `rust/Cargo.toml`
puts this copy in place of the git crate with `[patch]`. Only `src/` and the licenses are copied;
`Cargo.toml` names upstream's workspace dependencies and lints explicitly. Every other DeckCraft
crate is still the pinned git one. Rebase this copy with every DeckCraft bump.

The copy is not a member of the app's workspace (`exclude`): its tests read files of the upstream
repository. They run in the upstream workspace instead: copy the pinned checkout, put this `src/`
over `crates/render/src`, then `cargo test -p deckcraft-render`. (Add
`jpeg-decoder` to that crate's dependencies.) Done for these patches: all 187 pass.

## 1. Kept pictures can be bounded and let go of (`src/images.rs`, exported in `src/lib.rs`)

**Problem.** Every picture decoded for a slide is kept, for the whole process, up to 512 MB of
pixels; each also holds the media bytes it was decoded from. Nothing lets go of them: after a
presentation of 160 MB (63 phone photos) was read and closed, they stayed until the pictures of
another one pushed them out. Android ends the apps that hold the most memory first.

**This patch.** `set_picture_budget(bytes)` changes the 512 MB, `forget_pictures()` empties the
cache and `kept_pictures()` tells what is in it. The insertion and eviction in `decode_for` moved
into `Cache::keep` and `Cache::trim`, the same steps as before; a size decoded twice at once (two
threads) is no longer counted twice. `mo-deck` calls them (`src/pictures.rs`): the budget follows
the phone's memory, and the pictures go when the last presentation closes.

## 2. A small picture is made from a larger one already decoded (`src/images.rs`)

**Problem.** Pictures are kept by size, in powers of two, and every size was decoded from the file
again: a 12 megapixel photo a second time for the slide's thumbnail, a third time for a slide drawn
at another width.

**This patch.** `decode_for` first looks for the same picture, with the same adjustments, kept in a
larger size and shrinks that one (`Cache::larger`, `shrunk`); one not much larger is drawn as it
is, by the rule upstream already has for pictures smaller than twice what is asked for. The
filter is upstream's; the mean difference from decoding the photo itself is under 1 of 255
(`mo-deck/tests/pictures.rs`).

## 3. A photo is halved before it is filtered (`src/images.rs`)

**Problem.** Shrinking a 12 megapixel photo to a slide's size took longer than decoding it: the
triangle filter weighs every pixel of the photo several times. Before that the photo was copied
from RGB to RGBA whole. And one up to twice as long as asked for was kept whole: 48 MB for a photo
drawn over 1400 pixels.

**This patch.** `resized` first halves the picture, each pixel the mean of four, as long as it stays
long enough (`halved`, `enough`: one part in 32 less than asked for looks the same, and is what a
photo of 4000 pixels halves to), and filters what is left only when it is still more than an eighth
longer. `decode_near` halves a photo straight from its RGB. A picture kept whole is kept once, not
again for every larger size (`stays_whole`).

## 4. A very large photo is decoded at a reduced size (`src/images.rs`, new dependency `jpeg-decoder`)

**Problem.** Pictures were decoded whole whatever size they are drawn at: 350 MB for a photo of 50
megapixels, 890 MB for one of 108. One of 200 megapixels, which phones take too, does not fit
`MAX_RGBA` and was not drawn at all: a grey box with a cross in its place.

**This patch.** `reduced_jpeg` decodes a JPEG of 24 megapixels or more at a half, a quarter or an
eighth of its size (a reduced inverse transform), the smallest still half as long again as asked
for, since a photo's colours are stored at half the detail of its light. One that would not fit
whole comes at half its size at most. CMYK JPEGs, and progressive ones whose coefficients alone
would pass `MAX_RGBA`, are read as before. `zune-jpeg`, which reads every other JPEG here, has
no reduced decoding in the locked version; `jpeg-decoder` (image-rs, MIT OR Apache-2.0) was also the
faster of the two at it (50 megapixels at a quarter: 206 ms against 378 ms for `zune-jpeg` 0.5.19).

**Measured**, all of them (the app's release settings, x86-64):

| | Before any | With 1–3 as first made | Now |
|---|---:|---:|---:|
| A slide with a photo of 12 megapixels, first drawn | 415–435 ms | 280–370 ms | 137–170 ms |
| Its thumbnail afterwards | 297–323 ms | 7–11 ms | 5 ms |
| 50 megapixels: first drawn; memory at most | 842 ms; 471 MB | | 228 ms; 155 MB |
| 108 megapixels | 2090 ms; 891 MB | | 591 ms; 158 MB |
| 200 megapixels | not drawn | | 738 ms; 171 MB |
| Memory after 9 slides, a PDF export and closing (160 MB, 63 photos) | 1009 MB | 302 MB | |

The mean difference from the pictures drawn before is 0.3 of 255 (12 and 50 megapixels) to 0.7
(108). `mo-deck/tests/pictures.rs` and `mo-deck/tests/large_photo.rs` test them in the app's workspace.

**Status.** To be offered upstream; each part taken there lets its share of this folder go.
