//! Timing of what the app reads after one edit of a large sheet (WP5). Ignored by default; run
//! with optimisations, e.g.
//! `CARGO_PROFILE_RELEASE_LTO=false cargo test --release -p mo-grid perf_bench -- --ignored --nocapture`.

use std::time::{Duration, Instant};

use super::*;

const ROWS: u32 = 100_000;
const COLS: u32 = 20;
/// The app's cell blocks (SheetViewModel.BLOCK_ROWS × BLOCK_COLS).
const BLOCK_ROWS: u32 = 64;
const BLOCK_COLS: u32 = 16;

/// 100 000 rows × 20 columns: numbers in A:R, `=A+B` in S, a total in T1, a bold header, wide
/// columns, 2 000 taller rows, a few hidden ones and a colour scale.
fn big_sheet() -> GridDoc {
    let mut csv = String::with_capacity(ROWS as usize * 120);
    for r in 0..ROWS {
        for c in 0..18 {
            if c > 0 {
                csv.push(',');
            }
            csv.push_str(&(r * 20 + c).to_string());
        }
        csv.push('\n');
    }
    let mut doc = GridDoc::open("big.csv", csv.as_bytes(), None).unwrap();
    doc.set_input(0, 18, "=A1+B1").unwrap();
    doc.execute("edit.fillDown", &format!(r#"{{"range": "S1:S{ROWS}"}}"#)).unwrap();
    doc.set_input(0, 19, &format!("=SUM(S1:S{ROWS})")).unwrap();
    doc.execute("home.bold", r#"{"range": "A1:T1", "on": true}"#).unwrap();
    doc.execute("home.columnWidth", r#"{"cols": "B:C", "width": 120}"#).unwrap();
    doc.execute("home.rowHeight", r#"{"rows": "1:2000", "height": 26}"#).unwrap();
    doc.execute("home.hideRows", r#"{"rows": "3000:3010"}"#).unwrap();
    doc.execute("home.conditionalFormat", r#"{"range": "R1:R1000", "rule": {"type": "colorScale"}}"#).unwrap();
    doc
}

/// What `SheetViewModel.stateFor` read after every edit before WP5: everything, the used area
/// counted afresh and sizes as dense arrays for the used area and the room past it.
fn full_state(doc: &GridDoc, sheet: u32, row: u32, col: u32) -> usize {
    let mut n = doc.sheet_infos().len();
    let sh = &doc.wb().sheets[sheet as usize];
    let used = sh.used_range().map_or((0, 0), |r| (r.end.row + 1, r.end.col + 1));
    n += dense_sizes(doc, sheet, (used.1 + 10).min(16_384), (used.0 + 50).min(200_000));
    n += doc.edit_text(sheet, row, col).unwrap().len();
    n += doc.merges(sheet).unwrap().len();
    n += doc.notes(sheet).unwrap().len();
    n += doc.charts(sheet).unwrap().len();
    n += doc.pictures(sheet).unwrap().len();
    n += doc.links(sheet).unwrap().len();
    n + details(doc, sheet, row, col)
}

/// The dense arrays the bridge handed over before WP5 (one size per line).
fn dense_sizes(doc: &GridDoc, sheet: u32, cols: u32, rows: u32) -> usize {
    let sh = &doc.wb().sheets[sheet as usize];
    let w: Vec<f32> = (0..cols).map(|c| sh.col_width(c)).collect();
    let h: Vec<f32> = (0..rows).map(|r| sh.row_height(r)).collect();
    w.len() + h.len()
}

/// The selected cell's formula-bar details (`SheetViewModel.cellDetails`), read after every edit.
fn details(doc: &GridDoc, sheet: u32, row: u32, col: u32) -> usize {
    let _ = doc.validation_at(row, col);
    doc.edit_text(sheet, row, col).unwrap().len() + doc.list_choices(row, col).len() + doc.cell_error(sheet, row, col).unwrap().map_or(0, |e| e.len())
}

/// One block's texts and looks; `fresh` forgets what the bridge keeps between reads first, as
/// every read did before WP5.
fn fetch_block(doc: &GridDoc, sheet: u32, (br, bc): (u32, u32), fresh: bool) -> usize {
    if fresh {
        doc.caches.borrow_mut().cf = None;
    }
    let (r, c) = (br * BLOCK_ROWS, bc * BLOCK_COLS);
    doc.cell_texts(sheet, r, c, BLOCK_ROWS, BLOCK_COLS).unwrap().len() + doc.cell_looks(sheet, r, c, BLOCK_ROWS, BLOCK_COLS).unwrap().len()
}

fn median(mut v: Vec<Duration>) -> Duration {
    v.sort();
    v[v.len() / 2]
}

fn ms(d: Duration) -> String {
    format!("{:8.2} ms", d.as_secs_f64() * 1000.0)
}

fn timed(into: &mut Vec<Duration>, f: impl FnOnce() -> usize) -> usize {
    let t = Instant::now();
    let n = f();
    into.push(t.elapsed());
    n
}

#[test]
#[ignore = "timing; run with --release -- --ignored --nocapture"]
fn perf_bench_edit_refresh_on_a_large_sheet() {
    let t = Instant::now();
    let mut doc = big_sheet();
    println!("built {ROWS}×{COLS} in {}", ms(t.elapsed()));
    // Blocks the grid has loaded: the 2×2 on screen at the top (with the colour scale in R and
    // the total in T1) and, after scrolling down, 40 more.
    let visible: Vec<(u32, u32)> = vec![(0, 0), (0, 1), (1, 0), (1, 1)];
    let scrolled: Vec<(u32, u32)> = (2..22).flat_map(|br| [(br, 0), (br, 1)]).collect();
    let mut sink = 0usize;
    let [mut edit, mut state, mut sizes, mut vis_old, mut all_old]: [Vec<Duration>; 5] = Default::default();
    let [mut changes, mut partial, mut sparse, mut vis_new, mut scroll_old, mut scroll_new]: [Vec<Duration>; 6] = Default::default();
    let _ = doc.changes(0);
    for i in 0..9 {
        // Before WP5: everything again, and every loaded block.
        sink += timed(&mut edit, || doc.set_input(49, 0, &format!("{}", 1000 + i)).map(|_| 1).unwrap());
        sink += timed(&mut state, || full_state(&doc, 0, 49, 0));
        sink += timed(&mut sizes, || dense_sizes(&doc, 0, 30, ROWS + 50));
        sink += timed(&mut vis_old, || visible.iter().map(|&b| fetch_block(&doc, 0, b, true)).sum());
        sink += timed(&mut all_old, || visible.iter().chain(&scrolled).map(|&b| fetch_block(&doc, 0, b, true)).sum());

        // WP5: what changed, then only that: the used area and the selected cell for a value,
        // and the loaded blocks on screen that hold a changed cell (others are dropped).
        // The app has the blocks on screen loaded (and what the bridge keeps for them).
        sink += visible.iter().map(|&b| fetch_block(&doc, 0, b, false)).sum::<usize>();
        doc.set_input(49, 0, &format!("{}", 2000 + i)).unwrap();
        let t = Instant::now();
        let c = doc.changes(0);
        changes.push(t.elapsed());
        assert!(c.cells && !c.all_cells && !c.sizes && !c.sheets, "{c:?}");
        // A50, S50 and T1: the two blocks of the first band.
        assert_eq!(c.areas, vec![[0, 0, 49, 19]], "{c:?}");
        sink += timed(&mut partial, || doc.used_size(0).unwrap().rows as usize + details(&doc, 0, 49, 0));
        sink += timed(&mut sparse, || doc.sizes(0).unwrap().rows.len());
        sink += timed(&mut vis_new, || visible[..2].iter().map(|&b| fetch_block(&doc, 0, b, false)).sum());
        // Scrolling on through the sheet: 40 new blocks.
        sink += timed(&mut scroll_old, || scrolled.iter().map(|&b| fetch_block(&doc, 0, b, true)).sum());
        sink += timed(&mut scroll_new, || scrolled.iter().map(|&b| fetch_block(&doc, 0, b, false)).sum());
    }
    println!("edit itself (set_input A50, recalculating T1 = SUM of 100 000 rows): {}", ms(median(edit)));
    println!("before WP5, per edit:");
    println!("  state re-read (stateFor)           {}", ms(median(state)));
    println!("    of which dense sizes             {}", ms(median(sizes)));
    println!("  refetch the 4 blocks on screen     {}", ms(median(vis_old)));
    println!("  refetch 44 loaded blocks           {}", ms(median(all_old)));
    println!("after WP5, per edit:");
    println!("  changes()                          {}", ms(median(changes)));
    println!("  used size + selected cell          {}", ms(median(partial)));
    println!("  sparse sizes (only when changed)   {}", ms(median(sparse)));
    println!("  refetch the 2 changed blocks       {}", ms(median(vis_new)));
    println!("scrolling 40 new blocks: before {} after {}", ms(median(scroll_old)), ms(median(scroll_new)));
    assert!(sink > 0);
}
