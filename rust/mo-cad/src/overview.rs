//! Model space's overview display list, built and kept at less than half the memory of the
//! engine's own list.
//!
//! The engine builds model space on all cores: the entities in chunks, the chunks' lists held
//! until the last is done, then joined into one more list (`cadcraft_render::build`). On a large
//! drawing that held the whole list about three times over while it was built (16 bytes a
//! point, 32 a primitive), and the list kept, 310 MB for 250 000 objects with 60 000 block
//! references, was the largest thing in memory after the drawing itself.
//!
//! Here the same chunks are built with the engine's `build_entities`, a few at a time on as many
//! cores, and each is packed into the overview as soon as it is done and then let go:
//! - points as `f32` from the middle of the space (the overview serves views up to
//!   [`crate::OVERVIEW_PIXELS`] across the space, where `f32` keeps them within a thousandth of
//!   a pixel; closer views draw from detail lists in full precision, and measuring and object
//!   snaps never use display lists);
//! - a primitive as its style (colour, lineweight, transparency, kind: a drawing has few) and
//!   where its points are: 12 bytes;
//! - the base and direction of infinite lines in full precision.
//!
//! The engine's block-expansion budget (`MAX_BLOCK_EXPANSION` block contents drawn per list, its
//! guard against nested-block bombs) is kept in drawing order, as the engine's one-core build
//! keeps it: once it is spent, block references draw only their attributes, a dimension drawn from
//! its block draws nothing, and a multileader keeps its leaders and text but not its block. (The engine's
//! all-core build spends the budget in whatever order its threads take; the picture is the same
//! whenever the budget is not reached.)

use std::collections::HashMap;

use cadcraft_doc::{Drawing, Entity, EntityKind, Handle, Space};
use cadcraft_geom::{Bounds2, Vec2};
use cadcraft_render::{DPrim, DisplayList, Kind, MAX_BLOCK_EXPANSION, Options};

/// What a frame is drawn from: a display list as the engine builds it, or a [`Compact`] one.
pub(crate) trait Prims {
    fn bounds(&self) -> Bounds2;
    /// Calls `f` with each primitive and its points, in drawing order. The primitive's `start`
    /// and `len` are not meaningful.
    fn each(&self, f: impl FnMut(&DPrim, &[Vec2]));
}

impl Prims for DisplayList {
    fn bounds(&self) -> Bounds2 {
        self.bounds
    }

    fn each(&self, mut f: impl FnMut(&DPrim, &[Vec2])) {
        for p in &self.prims {
            f(p, self.points(p));
        }
    }
}

/// A primitive of a [`Compact`] list: its style and where its points are.
#[derive(Clone, Copy, Debug)]
pub(crate) struct CPrim {
    style: u32,
    start: u32,
    len: u32,
}

/// What primitives share: everything but the object they came from and their points.
type StyleKey = (Rgb3, bool, u32, u8, u8);
type Rgb3 = (u8, u8, u8);

/// A display list packed for keeping (see the module documentation).
#[derive(Debug, Default)]
pub(crate) struct Compact {
    origin: Vec2,
    bounds: Bounds2,
    pub(crate) prims: Vec<CPrim>,
    /// Primitive templates (`handle`, `start` and `len` zero).
    styles: Vec<DPrim>,
    style_of: HashMap<StyleKey, u32>,
    /// Polyline and point vertices, from `origin`.
    verts: Vec<[f32; 2]>,
    /// Triangle (and wipeout) vertices, from `origin`.
    tris: Vec<[f32; 2]>,
    /// Infinite lines' base and direction, as they are.
    exact: Vec<Vec2>,
}

/// Where a kind's points are kept.
#[derive(Clone, Copy, PartialEq)]
enum Store {
    Verts,
    Tris,
    Exact,
}

fn store(kind: Kind) -> Store {
    match kind {
        Kind::Tris | Kind::Mask => Store::Tris,
        Kind::Infinite { .. } => Store::Exact,
        Kind::Polyline | Kind::Point => Store::Verts,
    }
}

fn kind_code(kind: Kind) -> u8 {
    match kind {
        Kind::Polyline => 0,
        Kind::Tris => 1,
        Kind::Mask => 2,
        Kind::Point => 3,
        Kind::Infinite { ray: false } => 4,
        Kind::Infinite { ray: true } => 5,
    }
}

/// The largest coordinate kept: beyond `f32` an offset would become infinite (a point that far
/// is off every view either way).
const FAR: f64 = 3.0e38;

impl Compact {
    pub(crate) fn new(origin: Vec2) -> Compact {
        Compact { origin: if origin.is_finite() { origin } else { Vec2::ZERO }, bounds: Bounds2::EMPTY, ..Compact::default() }
    }

    #[cfg(test)]
    pub(crate) fn len(&self) -> usize {
        self.prims.len()
    }

    /// Appends `list`'s primitives, in their order.
    pub(crate) fn append(&mut self, list: &DisplayList) {
        self.bounds = self.bounds.union(&list.bounds);
        let o = self.origin;
        let pack = |q: Vec2| [((q.x - o.x).clamp(-FAR, FAR)) as f32, ((q.y - o.y).clamp(-FAR, FAR)) as f32];
        for p in &list.prims {
            let pts = list.points(p);
            let cadcraft_color::Rgb(r, g, b) = p.color;
            let key = ((r, g, b), p.aci7, p.lw.to_bits(), p.transparency, kind_code(p.kind));
            let style = *self.style_of.entry(key).or_insert_with(|| {
                self.styles.push(DPrim { handle: Handle(0), start: 0, len: 0, ..*p });
                (self.styles.len() - 1) as u32
            });
            let start = match store(p.kind) {
                Store::Verts => {
                    let s = self.verts.len();
                    self.verts.extend(pts.iter().map(|&q| pack(q)));
                    s
                }
                Store::Tris => {
                    let s = self.tris.len();
                    self.tris.extend(pts.iter().map(|&q| pack(q)));
                    s
                }
                Store::Exact => {
                    let s = self.exact.len();
                    self.exact.extend_from_slice(pts);
                    s
                }
            };
            self.prims.push(CPrim { style, start: start as u32, len: pts.len() as u32 });
        }
    }

    /// Lets go of the room left for growing.
    pub(crate) fn shrink(&mut self) {
        self.prims.shrink_to_fit();
        self.verts.shrink_to_fit();
        self.tris.shrink_to_fit();
        self.exact.shrink_to_fit();
    }

    /// The list as the engine's display list (for tests).
    #[cfg(test)]
    pub(crate) fn to_list(&self) -> DisplayList {
        let mut out = DisplayList { bounds: self.bounds, ..DisplayList::default() };
        self.each(|p, pts| crate::push(&mut out, p, pts));
        out
    }
}

impl Prims for Compact {
    fn bounds(&self) -> Bounds2 {
        self.bounds
    }

    fn each(&self, mut f: impl FnMut(&DPrim, &[Vec2])) {
        let o = self.origin;
        let mut pts: Vec<Vec2> = Vec::new();
        for c in &self.prims {
            let Some(p) = self.styles.get(c.style as usize) else { continue };
            let range = c.start as usize..c.start as usize + c.len as usize;
            let unpack = |q: &[f32; 2]| Vec2::new(o.x + f64::from(q[0]), o.y + f64::from(q[1]));
            match store(p.kind) {
                Store::Verts => {
                    pts.clear();
                    pts.extend(self.verts.get(range).unwrap_or(&[]).iter().map(unpack));
                    f(p, &pts);
                }
                Store::Tris => {
                    pts.clear();
                    pts.extend(self.tris.get(range).unwrap_or(&[]).iter().map(unpack));
                    f(p, &pts);
                }
                Store::Exact => f(p, self.exact.get(range).unwrap_or(&[])),
            }
        }
    }
}

/// Model-space objects per chunk built at once (the engine's own builds use 256: larger chunks
/// start fewer threads, smaller ones hold less while they are packed).
const CHUNK: usize = 1024;

/// Model space's overview: what `cadcraft_render::build(d, &Space::Model, opts)` draws (for
/// `opts` without a plot style table), packed, `origin` the middle of the space.
pub(crate) fn model_overview(d: &Drawing, opts: &Options, origin: Vec2) -> Compact {
    let mut opts = opts.clone();
    // `build` sizes relative point figures by the space's extents; `build_entities` would work
    // them out again for every chunk that holds a point.
    if !(opts.view_height.is_finite() && opts.view_height > 0.0) && relative_points(d) {
        let ext = d.extents(&Space::Model);
        opts.view_height = if ext.is_empty() { 0.0 } else { ext.height().max(ext.width() * 1e-3) };
    }
    let ents: Vec<&Entity> = d.model.iter().map(|e| &**e).collect();
    let threads = std::thread::available_parallelism().map_or(1, |n| n.get()).clamp(1, 8);
    let mut out = Compact::new(origin);
    // Block contents drawn so far, against the engine's budget.
    let mut spent = 0usize;
    for wave in ents.chunks(CHUNK * threads) {
        if spent >= MAX_BLOCK_EXPANSION {
            for chunk in wave.chunks(CHUNK) {
                out.append(&after_budget(d, chunk, &opts));
            }
            continue;
        }
        for (chunk, part) in wave.chunks(CHUNK).zip(build_chunks(d, wave, &opts)) {
            if spent >= MAX_BLOCK_EXPANSION {
                out.append(&after_budget(d, chunk, &opts));
            } else if spent.saturating_add(part.expanded) <= MAX_BLOCK_EXPANSION {
                spent += part.expanded;
                out.append(&part);
            } else {
                // The budget runs out in this chunk: object by object up to the one that spends
                // it (drawn whole), the rest without their blocks.
                drop(part);
                let mut i = 0;
                while let Some(&e) = chunk.get(i).filter(|_| spent < MAX_BLOCK_EXPANSION) {
                    let one = cadcraft_render::build_entities(d, [e], &opts);
                    spent = spent.saturating_add(one.expanded);
                    out.append(&one);
                    i += 1;
                }
                out.append(&after_budget(d, chunk.get(i..).unwrap_or(&[]), &opts));
            }
        }
    }
    out.shrink();
    out
}

/// The display lists of `wave`'s chunks, built side by side.
fn build_chunks(d: &Drawing, wave: &[&Entity], opts: &Options) -> Vec<DisplayList> {
    let build = |chunk: &[&Entity]| cadcraft_render::build_entities(d, chunk.iter().copied(), opts);
    if wave.len() <= CHUNK {
        return vec![build(wave)];
    }
    std::thread::scope(|s| {
        let handles: Vec<_> = wave.chunks(CHUNK).map(|chunk| s.spawn(move || build(chunk))).collect();
        handles.into_iter().map(|h| h.join().unwrap_or_else(|p| std::panic::resume_unwind(p))).collect()
    })
}

/// A block name no drawing has (DXF and DWG names cannot hold a NUL).
const NO_BLOCK: &str = "\0";

/// `chunk` drawn once the block-expansion budget is spent, as the engine draws it then: a block
/// reference draws only its attributes, a dimension drawn from its block draws nothing, and a
/// multileader draws without its block.
fn after_budget(d: &Drawing, chunk: &[&Entity], opts: &Options) -> DisplayList {
    let mut owned: Vec<Entity> = Vec::new();
    let mut kept: Vec<Option<&Entity>> = Vec::with_capacity(chunk.len());
    for &e in chunk {
        match &e.kind {
            EntityKind::Insert(ins) if ins.attribs.is_empty() => {}
            EntityKind::Insert(_) if d.block(NO_BLOCK).is_none() => {
                // The engine draws a reference's attributes after its copies of the block (with
                // the properties their definitions in the block give them; here only their own).
                let mut e = e.clone();
                if let EntityKind::Insert(ins) = &mut e.kind {
                    ins.block = NO_BLOCK.to_string();
                }
                owned.push(e);
                kept.push(None);
            }
            EntityKind::Insert(_) => {}
            EntityKind::Dimension(dm) if dm.block.as_ref().is_some_and(|n| d.block(n).is_some()) => {}
            EntityKind::MLeader(m) if m.block.is_some() => {
                let mut e = e.clone();
                if let EntityKind::MLeader(m) = &mut e.kind {
                    m.block = None;
                }
                owned.push(e);
                kept.push(None);
            }
            _ => kept.push(Some(e)),
        }
    }
    let mut owned = owned.iter();
    let ents: Vec<&Entity> = kept.into_iter().filter_map(|k| k.or_else(|| owned.next())).collect();
    cadcraft_render::build_entities(d, ents, opts)
}

/// Whether points draw as figures sized relative to the view (the engine's test).
fn relative_points(d: &Drawing) -> bool {
    let mode = d.header.i64("PDMODE", 0);
    d.header.f64("PDSIZE", 0.0) <= 0.0 && (matches!(mode & 31, 2..=4) || mode & 96 != 0)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A drawing of `n` lines, circles, texts and block references (and a dashed line and a
    /// solid hatch every tenth time) in a 1000-unit square.
    fn many(n: usize) -> Drawing {
        let mut s = String::from(
            "0\nSECTION\n2\nTABLES\n0\nTABLE\n2\nLTYPE\n0\nLTYPE\n2\nDASHED\n70\n0\n3\n__ __\n72\n65\n73\n2\n40\n0.75\n49\n0.5\n74\n0\n49\n-0.25\n74\n0\n0\nENDTAB\n0\nENDSEC\n",
        );
        s += "0\nSECTION\n2\nBLOCKS\n0\nBLOCK\n2\nB\n70\n0\n10\n0\n20\n0\n0\nLINE\n8\n0\n10\n0\n20\n0\n11\n1\n21\n1\n0\nCIRCLE\n8\n0\n10\n0\n20\n0\n40\n0.5\n0\nENDBLK\n0\nENDSEC\n";
        s += "0\nSECTION\n2\nENTITIES\n";
        for i in 0..n {
            let (x, y) = ((i * 37 % 1000) as f64, (i * 91 % 1000) as f64 + 0.25);
            s += &format!("0\nLINE\n8\nL{}\n62\n{}\n10\n{x}\n20\n{y}\n11\n{}\n21\n{}\n", i % 5, 1 + i % 7, x + 3.0, y + 1.5);
            s += &format!("0\nCIRCLE\n8\nL1\n10\n{x}\n20\n{y}\n40\n{}\n", 0.5 + (i % 9) as f64);
            s += &format!("0\nTEXT\n8\nL2\n10\n{x}\n20\n{y}\n40\n0.8\n1\nKot {i}\n");
            s += &format!("0\nINSERT\n8\nL3\n2\nB\n10\n{x}\n20\n{y}\n50\n{}\n", i % 360);
            if i % 10 == 0 {
                s += &format!("0\nLINE\n8\nL4\n6\nDASHED\n10\n{x}\n20\n{y}\n11\n{}\n21\n{y}\n", x + 40.0);
                s += &format!(
                    "0\nHATCH\n8\nL4\n2\nSOLID\n70\n1\n91\n1\n92\n2\n72\n0\n73\n1\n93\n3\n10\n{x}\n20\n{y}\n10\n{}\n20\n{y}\n10\n{x}\n20\n{}\n97\n0\n75\n0\n76\n1\n98\n0\n",
                    x + 2.0,
                    y + 2.0
                );
            }
        }
        s += "0\nENDSEC\n0\nEOF\n";
        cadcraft_io::read_dxf(s.as_bytes()).unwrap()
    }

    fn opts(d: &Drawing) -> (Options, Vec2) {
        let e = d.extents(&Space::Model);
        let max_scale = crate::OVERVIEW_PIXELS / e.width().max(e.height());
        (Options { tolerance: 1.0 / max_scale, min_dash: 2.0 / max_scale, transparency: true, ..Default::default() }, e.center())
    }

    /// The packed overview, built chunk by chunk on several threads, draws what the engine's own
    /// list of the whole space draws: the same primitives in the same order, with the same
    /// styles, and points within a millionth of the drawing's size.
    #[test]
    fn the_packed_overview_is_the_engines_list() {
        let d = many(3000);
        let (opts, origin) = opts(&d);
        let engine = cadcraft_render::build(&d, &Space::Model, &opts);
        let packed = model_overview(&d, &opts, origin);
        assert!(engine.expanded > 0 && engine.expanded < MAX_BLOCK_EXPANSION);
        assert!(d.model.len() > 4 * CHUNK, "several chunks: {}", d.model.len());
        assert_eq!(packed.len(), engine.prims.len());
        let ours = packed.to_list();
        assert_eq!(ours.bounds, engine.bounds);
        for (a, b) in ours.prims.iter().zip(&engine.prims) {
            assert_eq!((a.color, a.aci7, a.lw, a.transparency, a.kind, a.len), (b.color, b.aci7, b.lw, b.transparency, b.kind, b.len));
            for (p, q) in ours.points(a).iter().zip(engine.points(b)) {
                assert!((*p - *q).len() < 1e-3, "{p:?} {q:?}");
            }
        }
        // And it takes less than half the memory.
        let engine_bytes = engine.prims.len() * size_of::<DPrim>() + (engine.verts.len() + engine.tris.len()) * size_of::<Vec2>();
        let packed_bytes = packed.prims.len() * size_of::<CPrim>() + (packed.verts.len() + packed.tris.len()) * 8 + packed.exact.len() * 16;
        assert!(packed_bytes * 2 < engine_bytes, "{packed_bytes} of {engine_bytes}");
    }

    /// Once the block-expansion budget is spent, objects are drawn as the engine draws them then:
    /// block references (without attributes) not at all, everything else as before.
    #[test]
    fn after_the_budget_block_references_are_left_out() {
        let d = many(50);
        let (opts, _) = opts(&d);
        let ents: Vec<&Entity> = d.model.iter().map(|e| &**e).collect();
        let after = after_budget(&d, &ents, &opts);
        let no_inserts: Vec<&Entity> = ents.iter().copied().filter(|e| !matches!(e.kind, EntityKind::Insert(_))).collect();
        let plain = cadcraft_render::build_entities(&d, no_inserts, &opts);
        assert_eq!(after.expanded, 0);
        assert_eq!(after.prims, plain.prims);
        assert!(cadcraft_render::build_entities(&d, ents, &opts).prims.len() > after.prims.len());
    }

    /// A point too far for `f32` is kept finite (off every view), and the others as they were.
    #[test]
    fn far_points_stay_finite() {
        let mut c = Compact::new(Vec2::ZERO);
        let p = DPrim {
            handle: Handle(1),
            color: cadcraft_color::Rgb(1, 2, 3),
            aci7: false,
            lw: 0.0,
            transparency: 0,
            kind: Kind::Polyline,
            start: 0,
            len: 2,
        };
        let list = DisplayList { prims: vec![p], verts: vec![Vec2::new(1e300, -1e300), Vec2::new(0.5, 0.25)], ..DisplayList::default() };
        c.append(&list);
        let out = c.to_list();
        assert!(out.verts.iter().all(|p| p.is_finite()));
        assert_eq!(out.verts[1], Vec2::new(0.5, 0.25));
    }
}
