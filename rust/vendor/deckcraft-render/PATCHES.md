# Local patches to DeckCraft's renderer

Upstream: `storytold/deckcraft`, crate `crates/render`, commit `55e5ee56b4b2c64973b78fda4182a78f9766fa62`
(the commit `rust/Cargo.toml` pins; MIT OR Apache-2.0, license files alongside). `rust/Cargo.toml`
puts this copy in place of the git crate with `[patch]`. Only `src/` and the licenses are copied;
`Cargo.toml` names upstream's workspace dependencies and lints explicitly. Every other DeckCraft
crate is still the pinned git one. Rebase this copy with every DeckCraft bump.

The copy is not a member of the app's workspace (`exclude`): its tests read files of the upstream
repository. They run in the upstream workspace instead: copy the pinned checkout, put this `src/`
over `crates/render/src`, then `cargo test -p deckcraft-render`. Done for these patches: all 187 pass.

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
triangle filter weighs every pixel of the photo several times.

**This patch.** `resized` first halves the picture, each pixel the mean of four, as long as it stays
at least as large as asked for (`halved`), and filters what is left. The mean difference from
filtering the whole photo is 0.2 of 255.

**Measured**, all three together (`libmo_ffi.so` with the app's release settings, x86-64, a 160 MB
presentation of 63 photos of 12 megapixels):

| | Before | After |
|---|---:|---:|
| A photo slide drawn the first time | 415–435 ms | 335–370 ms |
| Its thumbnail afterwards | 297–323 ms | 7–11 ms |
| Memory of the process after 9 slides, a PDF export and closing | 1009 MB | 302 MB |
| Library size | 54.82 MB | 54.83 MB |

**Status.** To be offered upstream; each part taken there lets its share of this folder go.
