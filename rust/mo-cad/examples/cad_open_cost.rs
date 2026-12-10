//! Developer tool (not shipped): what opening a large DWG costs, stage by stage.
//!
//! Generates a drawing of many lines, polylines, texts, hatches and block inserts, converts it to
//! DWG with the engine's own writer, then opens it through the bridge and prints, per stage, the
//! time, the heap peak (counted here) and the process peak (VmHWM).
//!
//! `cargo run --release -p mo-cad --example cad_open_cost -- [scale] [file.dwg|file.dxf]`: `scale`
//! (default 1) multiplies the number of objects; with a file, that drawing is opened instead.
//! `CAD_OPEN_COST_SAVE=<dir>` keeps the generated drawing there as DWG, ASCII DXF and binary DXF;
//! `CAD_OPEN_COST_RICH=1` adds arcs, circles, dashed lines, solid hatches and nested blocks;
//! `CAD_OPEN_COST_STAGES=1` times converting a DWG and reading its DXF on their own first;
//! `CAD_OPEN_COST_TIME_ONLY=1` stops counting the heap (counting from many threads costs time).

use std::alloc::{GlobalAlloc, Layout, System};
use std::fmt::Write as _;
use std::sync::atomic::{AtomicIsize, Ordering};
use std::time::Instant;

struct Counting;
static CURRENT: AtomicIsize = AtomicIsize::new(0);
/// Peak since the stage began.
static PEAK: AtomicIsize = AtomicIsize::new(0);
/// Peak since the program began.
static MAX: AtomicIsize = AtomicIsize::new(0);

// SAFETY: every call goes to the system allocator unchanged; only counters change.
unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, l: Layout) -> *mut u8 {
        add(l.size() as isize);
        // SAFETY: the caller's contract is passed on.
        unsafe { System.alloc(l) }
    }
    unsafe fn dealloc(&self, p: *mut u8, l: Layout) {
        if COUNT.load(Ordering::Relaxed) {
            CURRENT.fetch_sub(l.size() as isize, Ordering::Relaxed);
        }
        // SAFETY: the caller's contract is passed on.
        unsafe { System.dealloc(p, l) }
    }
    unsafe fn realloc(&self, p: *mut u8, l: Layout, n: usize) -> *mut u8 {
        add(n as isize - l.size() as isize);
        // SAFETY: the caller's contract is passed on.
        unsafe { System.realloc(p, l, n) }
    }
}

/// Off with `CAD_OPEN_COST_TIME_ONLY=1`: counting from many threads costs time of its own.
static COUNT: std::sync::atomic::AtomicBool = std::sync::atomic::AtomicBool::new(true);

fn add(n: isize) {
    if !COUNT.load(Ordering::Relaxed) {
        return;
    }
    let now = CURRENT.fetch_add(n, Ordering::Relaxed) + n;
    PEAK.fetch_max(now, Ordering::Relaxed);
    MAX.fetch_max(now, Ordering::Relaxed);
}

#[global_allocator]
static ALLOC: Counting = Counting;

fn mb(n: isize) -> f64 {
    n as f64 / 1048576.0
}

fn vm_hwm() -> f64 {
    let s = std::fs::read_to_string("/proc/self/status").unwrap_or_default();
    s.lines()
        .find(|l| l.starts_with("VmHWM:"))
        .and_then(|l| l.split_whitespace().nth(1))
        .and_then(|k| k.parse::<f64>().ok())
        .map_or(0.0, |k| k / 1024.0)
}

/// Runs `f`, printing its time, its heap peak (and how far above what was in use before it
/// began), what was in use after it, and the process peak so far.
fn stage<T>(name: &str, f: impl FnOnce() -> T) -> T {
    let before = CURRENT.load(Ordering::Relaxed);
    PEAK.store(before, Ordering::Relaxed);
    let t = Instant::now();
    let r = f();
    let ms = t.elapsed().as_secs_f64() * 1000.0;
    let peak = PEAK.load(Ordering::Relaxed);
    let after = CURRENT.load(Ordering::Relaxed);
    println!(
        "{name:<26} {ms:>8.0} ms   heap peak {:>7.1} MB (+{:>7.1})   in use after {:>7.1} MB   VmHWM {:>7.1} MB",
        mb(peak),
        mb(peak - before),
        mb(after),
        vm_hwm()
    );
    r
}

/// A DXF with `n` each of lines, polylines, texts and block inserts (and `n / 10` hatches) on a
/// 10 km site, the inserts of ten blocks of about forty objects each. `rich` adds, for each `i`,
/// an arc, a circle and a dashed line, and every tenth time a solid hatch and a block of four
/// block references.
fn drawing(n: usize, rich: bool) -> String {
    let mut s = String::new();
    let mut handle = 0x100u32;
    let mut h = || {
        handle += 1;
        format!("{handle:X}")
    };
    s.push_str("  0\nSECTION\n  2\nHEADER\n  9\n$ACADVER\n  1\nAC1027\n  9\n$INSUNITS\n 70\n6\n  0\nENDSEC\n");
    s.push_str("  0\nSECTION\n  2\nTABLES\n");
    if rich {
        s.push_str("  0\nTABLE\n  2\nLTYPE\n 70\n1\n");
        let _ = write!(
            s,
            "  0\nLTYPE\n  5\n{}\n  2\nDASHED\n 70\n0\n  3\n__ __\n 72\n65\n 73\n2\n 40\n0.75\n 49\n0.5\n 74\n0\n 49\n-0.25\n 74\n0\n",
            h()
        );
        s.push_str("  0\nENDTAB\n");
    }
    s.push_str("  0\nTABLE\n  2\nLAYER\n 70\n20\n");
    for i in 0..20 {
        let _ = write!(s, "  0\nLAYER\n  5\n{}\n  2\nL{i}\n 70\n0\n 62\n{}\n  6\nCONTINUOUS\n", h(), 1 + i % 7);
    }
    s.push_str("  0\nENDTAB\n  0\nENDSEC\n");
    s.push_str("  0\nSECTION\n  2\nBLOCKS\n");
    for b in 0..10 {
        let _ = write!(s, "  0\nBLOCK\n  5\n{}\n  8\n0\n  2\nB{b}\n 70\n0\n 10\n0\n 20\n0\n 30\n0\n  3\nB{b}\n", h());
        for k in 0..40 {
            let a = k as f64 * 0.157;
            let (c, d) = ((a + 1.0).cos() * 0.5, (a + 1.0).sin() * 0.5);
            let _ =
                write!(s, "  0\nLINE\n  5\n{}\n  8\n0\n 10\n{:.4}\n 20\n{:.4}\n 30\n0\n 11\n{c:.4}\n 21\n{d:.4}\n 31\n0\n", h(), a.cos(), a.sin());
        }
        let _ = write!(s, "  0\nCIRCLE\n  5\n{}\n  8\n0\n 10\n0\n 20\n0\n 30\n0\n 40\n0.8\n", h());
        let _ = write!(s, "  0\nTEXT\n  5\n{}\n  8\n0\n 10\n0\n 20\n-1\n 30\n0\n 40\n0.2\n  1\nBlok {b}\n", h());
        s.push_str("  0\nENDBLK\n  8\n0\n");
    }
    if rich {
        let _ = write!(s, "  0\nBLOCK\n  5\n{}\n  8\n0\n  2\nN\n 70\n0\n 10\n0\n 20\n0\n 30\n0\n  3\nN\n", h());
        for k in 0..4 {
            let _ = write!(s, "  0\nINSERT\n  5\n{}\n  8\n0\n  2\nB{k}\n 10\n{}\n 20\n0\n 30\n0\n", h(), k * 3);
        }
        s.push_str("  0\nENDBLK\n  8\n0\n");
    }
    s.push_str("  0\nENDSEC\n  0\nSECTION\n  2\nENTITIES\n");
    let mut seed = 12345u64;
    let mut rnd = move || {
        seed ^= seed << 13;
        seed ^= seed >> 7;
        seed ^= seed << 17;
        (seed >> 11) as f64 / (1u64 << 53) as f64
    };
    for i in 0..n {
        let layer = i % 20;
        let (x, y) = (rnd() * 10000.0, rnd() * 10000.0);
        let (x2, y2) = (x + rnd() * 20.0, y + rnd() * 20.0);
        let _ = write!(s, "  0\nLINE\n  5\n{}\n  8\nL{layer}\n 10\n{x:.3}\n 20\n{y:.3}\n 30\n0\n 11\n{x2:.3}\n 21\n{y2:.3}\n 31\n0\n", h());
        let (x, y) = (rnd() * 10000.0, rnd() * 10000.0);
        let _ = write!(s, "  0\nLWPOLYLINE\n  5\n{}\n  8\nL{layer}\n 90\n8\n 70\n{}\n", h(), i % 2);
        for k in 0..8 {
            let _ = write!(s, " 10\n{:.3}\n 20\n{:.3}\n", x + rnd() * 30.0 + k as f64, y + rnd() * 30.0);
            if k % 3 == 0 {
                s.push_str(" 42\n0.3\n");
            }
        }
        let (x, y) = (rnd() * 10000.0, rnd() * 10000.0);
        let _ =
            write!(s, "  0\nTEXT\n  5\n{}\n  8\nL{layer}\n 10\n{x:.3}\n 20\n{y:.3}\n 30\n0\n 40\n1.5\n  1\nKot {:.2} Şişli İç\n", h(), rnd() * 100.0);
        let (x, y) = (rnd() * 10000.0, rnd() * 10000.0);
        let _ = write!(
            s,
            "  0\nINSERT\n  5\n{}\n  8\nL{layer}\n  2\nB{}\n 10\n{x:.3}\n 20\n{y:.3}\n 30\n0\n 41\n2\n 42\n2\n 50\n{:.1}\n",
            h(),
            i % 10,
            rnd() * 360.0
        );
        if rich {
            let (x, y) = (rnd() * 10000.0, rnd() * 10000.0);
            let _ = write!(
                s,
                "  0\nARC\n  5\n{}\n  8\nL{layer}\n 10\n{x:.3}\n 20\n{y:.3}\n 30\n0\n 40\n{:.3}\n 50\n10\n 51\n250\n",
                h(),
                1.0 + rnd() * 10.0
            );
            let (x, y) = (rnd() * 10000.0, rnd() * 10000.0);
            let _ = write!(s, "  0\nCIRCLE\n  5\n{}\n  8\nL{layer}\n 10\n{x:.3}\n 20\n{y:.3}\n 30\n0\n 40\n{:.3}\n", h(), 0.5 + rnd() * 5.0);
            let (x, y) = (rnd() * 10000.0, rnd() * 10000.0);
            let (x2, y2) = (x + rnd() * 60.0, y + rnd() * 60.0);
            let _ = write!(
                s,
                "  0\nLINE\n  5\n{}\n  8\nL{layer}\n  6\nDASHED\n 10\n{x:.3}\n 20\n{y:.3}\n 30\n0\n 11\n{x2:.3}\n 21\n{y2:.3}\n 31\n0\n",
                h()
            );
            if i % 10 == 5 {
                let (x, y) = (rnd() * 10000.0, rnd() * 10000.0);
                let _ = write!(s, "  0\nINSERT\n  5\n{}\n  8\nL{layer}\n  2\nN\n 10\n{x:.3}\n 20\n{y:.3}\n 30\n0\n", h());
                let (x2, y2) = (x + 8.0, y + 5.0);
                let _ = write!(
                    s,
                    "  0\nHATCH\n  5\n{}\n  8\nL{layer}\n 10\n0\n 20\n0\n 30\n0\n210\n0\n220\n0\n230\n1\n  2\nSOLID\n 70\n1\n 71\n0\n 91\n1\n 92\n2\n 72\n0\n 73\n1\n 93\n4\n \
                     10\n{x:.3}\n 20\n{y:.3}\n 10\n{x2:.3}\n 20\n{y:.3}\n 10\n{x2:.3}\n 20\n{y2:.3}\n 10\n{x:.3}\n 20\n{y2:.3}\n 97\n0\n 75\n0\n 76\n1\n 98\n0\n",
                    h()
                );
            }
        }
        if i % 10 == 0 {
            let (x, y) = (rnd() * 10000.0, rnd() * 10000.0);
            let (x2, y2) = (x + 40.0, y + 25.0);
            let _ = write!(
                s,
                "  0\nHATCH\n  5\n{}\n  8\nL{layer}\n 10\n0\n 20\n0\n 30\n0\n210\n0\n220\n0\n230\n1\n  2\nANSI31\n 70\n0\n 71\n0\n 91\n1\n 92\n2\n 72\n0\n 73\n1\n 93\n4\n \
                 10\n{x:.3}\n 20\n{y:.3}\n 10\n{x2:.3}\n 20\n{y:.3}\n 10\n{x2:.3}\n 20\n{y2:.3}\n 10\n{x:.3}\n 20\n{y2:.3}\n 97\n0\n 75\n0\n 76\n1\n 52\n45\n 41\n1\n \
                 77\n0\n 78\n1\n 53\n45\n 43\n0\n 44\n0\n 45\n-0.7071\n 46\n0.7071\n 79\n0\n 98\n0\n",
                h()
            );
        }
    }
    s.push_str("  0\nENDSEC\n  0\nEOF\n");
    s
}

fn main() {
    if std::env::var_os("CAD_OPEN_COST_TIME_ONLY").is_some() {
        COUNT.store(false, Ordering::Relaxed);
    }
    let args: Vec<String> = std::env::args().collect();
    let scale: f64 = args.get(1).and_then(|a| a.parse().ok()).unwrap_or(1.0);
    let (name, bytes) = match args.get(2) {
        Some(p) => (p.clone(), std::fs::read(p).expect("read the file")),
        None => {
            let n = (60_000.0 * scale) as usize;
            let dxf = drawing(n, std::env::var_os("CAD_OPEN_COST_RICH").is_some());
            let d = cadcraft_io::read_dxf(dxf.as_bytes()).expect("generated DXF reads");
            drop(dxf);
            let full = cadcraft_io::write_dxf(&d);
            drop(d);
            let dwg = cadcraft_dwg::dxf_to_dwg(full.as_bytes()).expect("DWG written");
            if let Ok(dir) = std::env::var("CAD_OPEN_COST_SAVE") {
                // The same drawing as DWG, ASCII DXF and binary DXF, all written by the engine.
                let _ = std::fs::write(format!("{dir}/generated-{n}.dwg"), &dwg);
                let _ = std::fs::write(format!("{dir}/generated-{n}.dxf"), full.as_bytes());
                let d = cadcraft_io::read_dxf(full.as_bytes()).expect("written DXF reads");
                let opts = cadcraft_io::SaveOptions { binary: true, ..Default::default() };
                let _ = std::fs::write(format!("{dir}/generated-{n}-binary.dxf"), cadcraft_io::write_with(&d, "b.dxf", &opts).expect("binary DXF"));
            }
            (format!("generated-{n}.dwg"), dwg)
        }
    };
    println!("{name}: {:.1} MB; VmHWM after generating it {:.1} MB", mb(bytes.len() as isize), vm_hwm());
    // The app hands the bytes over (the copy is in use before the open begins, as on a phone).
    let input = bytes.clone();
    if std::env::var_os("CAD_OPEN_COST_STAGES").is_some() && cadcraft_dwg::is_dwg(&bytes) {
        // What the open below does, stage by stage (without the bridge's text fixes).
        let (dxf, _) = stage("  DWG → DXF", || cadcraft_dwg::dwg_to_dxf_noted(&bytes, cadcraft_dwg::Limits::DEFAULT).expect("converts"));
        println!("  DXF {:.1} MB", mb(dxf.len() as isize));
        let d = stage("  DXF → drawing", || cadcraft_io::read_dxf_owned(dxf).expect("reads"));
        println!("  {} model-space objects, {} blocks", d.model.len(), d.blocks.len());
    }
    let base = CURRENT.load(Ordering::Relaxed);
    MAX.store(base, Ordering::Relaxed);
    let t = Instant::now();
    let mut doc = stage("open", || mo_cad::CadDoc::open_owned(&name, input).expect("opens"));
    let e = stage("overview list (extents)", || doc.extents(0).expect("extents"));
    let (cx, cy) = ((e.min_x + e.max_x) / 2.0, (e.min_y + e.max_y) / 2.0);
    let fit = (1440.0 / (e.max_x - e.min_x)).min(3000.0 / (e.max_y - e.min_y));
    stage("first render 1440×3000", || doc.render(0, cx, cy, fit, 1440, 3000, true).map(|r| r.pixels.len()).expect("renders"));
    stage("second render", || doc.render(0, cx, cy, fit, 1440, 3000, true).map(|r| r.pixels.len()).expect("renders"));
    stage("snap index", || doc.prepare_snaps(0).expect("index"));
    stage("render zoomed ×20", || doc.render(0, cx, cy, fit * 20.0, 1440, 3000, true).map(|r| r.pixels.len()).expect("renders"));
    let peak = MAX.load(Ordering::Relaxed) - base;
    println!(
        "total {:.0} ms; heap peak above the file {:.1} MB = {:.1}× the file; VmHWM {:.1} MB",
        t.elapsed().as_secs_f64() * 1000.0,
        mb(peak),
        peak as f64 / bytes.len() as f64,
        vm_hwm()
    );
    drop(doc);
}
