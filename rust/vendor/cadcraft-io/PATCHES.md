# Local patch to CADCraft's file-format crate

Upstream: `storytold/cadcraft`, crate `crates/io`, commit `56542407292b911ad30523cfcfa987923fe2f8e2`
(the commit `rust/Cargo.toml` pins; MIT OR Apache-2.0, license files alongside). `rust/Cargo.toml`
puts this copy in place of the git crate with `[patch]`. Only `src/` and the licenses are copied;
`Cargo.toml` names upstream's workspace dependencies and lints explicitly. Every other CADCraft
crate is still the pinned git one.

The copy is not a member of the app's workspace (`exclude`): its unit and integration tests need
`craft-pdf`'s `read` feature, which does not build against the PDF crates this workspace patches
for PdfCraft. They run in the upstream workspace instead: copy the pinned checkout, put this
`src/` over `crates/io/src`, then `cargo test -p cadcraft-io`. Done for this patch: all pass.

## 1. The DXF reader holds a file's group codes once (`src/dxf_read.rs`, `src/dxf_read/*.rs`)

**Problem.** Opening a DXF (and a DWG, which reaches the reader as the DXF it is converted to)
peaked at many times the file's size. `dxf_read::read` parsed the whole file into one `Vec<Tag>`
(40 bytes a group code plus a heap string for every text value: 333 MB for a 70 MB DXF), then:

- `cadcraft_dxf::sections(&tags)` copied every section's tags, strings included, while the
  first list stayed alive until the end of the read: the whole file's tags twice;
- `cadcraft_dxf::records(&s.tags)` copied the ENTITIES section's tags a third time, record by
  record, for `parse_entities` (and BLOCKS, TABLES and OBJECTS the same way);
- the caller's DXF bytes stayed alive for the whole read, though nothing reads them after parsing.

**This patch.**

- `Section` and `records` are local: a section is its name and a slice of the one tag list, a
  record its type and a slice of its section. The splitting rules are `cadcraft_dxf`'s, line for
  line; the functions that took `&[cadcraft_dxf::Section]` or `&[(String, Vec<Tag>)]`
  (`dxf_raw::read`, `dxf_image::resolve`, `dxf_mline::resolve`, `plot_style_names`,
  `parse_entities`, `polyline_entity`, `insert_attribs`, `index_table_handles`) take the borrowed
  forms; their bodies are unchanged.
- New `read_dxf_owned(Vec<u8>)` (`dxf_read::read_owned`): the bytes are dropped once parsed.
  `mo-cad` hands the DXF a DWG is converted to (and a DXF file's own bytes) to it.

**Measured** (`mo-cad` example `cad_open_cost`, synthetic 15.7 MB DWG → 69.6 MB DXF, 246 000
objects): reading the DXF peaked 1226 MB above what was in use before; now 715 MB with
`read_dxf`, 587 MB with `read_dxf_owned`, and the read takes 0.3–0.6 s less (fewer copies).
Upstream's own tests (355, unit and integration) pass on this copy.

**Status.** To be offered upstream: the same change in `cadcraft_dxf` itself (`sections` and
`records` returning slices) would let this folder go. Further upstream work that would cut the
peak again, not done here because it changes `cadcraft_dxf`'s public types: parse the DXF section
by section, or into a compact tag (a code and a string table index) instead of a `String` per text
value; convert a DWG straight to a `Drawing` instead of through DXF text
(docs/upstream-notlar/cadcraft-performans.md).
