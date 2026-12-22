//! What the bridge remembers between reads of a sheet that has not changed (WP5): its used
//! area, and the statistics of its conditional formats (colour scales, data bars, top 10…),
//! which take a scan of each rule's whole range. Each is kept with the version of the sheet
//! (its `Arc`) it was worked out for, and holds only while the sheet is that very version.

use std::sync::Arc;

use gridcraft_engine::cf::CfCache;
use gridcraft_engine::core::RangeRef;
use gridcraft_engine::model::Sheet;

#[derive(Default)]
pub(crate) struct Caches {
    pub(crate) used: Option<(Arc<Sheet>, Option<RangeRef>)>,
    pub(crate) cf: Option<(Arc<Sheet>, CfCache)>,
}

impl Caches {
    /// The used area of `sh`: remembered, worked out from the last version's by the cells that
    /// changed since, or counted afresh.
    pub(crate) fn used_range(&mut self, sh: &Arc<Sheet>) -> Option<RangeRef> {
        let range = match &self.used {
            Some((s, r)) if Arc::ptr_eq(s, sh) => return *r,
            Some((s, r)) if s.uid == sh.uid => used_after(s, *r, sh),
            _ => sh.used_range(),
        };
        self.used = Some((sh.clone(), range));
        range
    }

    /// The conditional formats' statistics for `sh` (None when it has no conditional format).
    pub(crate) fn cf(&mut self, sh: &Arc<Sheet>) -> Option<&mut CfCache> {
        if sh.cond_formats.is_empty() {
            return None;
        }
        match self.cf.take() {
            Some((s, c)) if Arc::ptr_eq(&s, sh) => self.cf = Some((s, c)),
            // The statistics are of the cells in the rules' ranges: they hold while none of those changed.
            Some((s, c)) if s.uid == sh.uid && cf_stats_hold(&s, sh) => self.cf = Some((sh.clone(), c)),
            _ => self.cf = Some((sh.clone(), CfCache::new())),
        }
        self.cf.as_mut().map(|(_, c)| c)
    }
}

/// Whether the conditional-format statistics worked out for `a` hold for its later version `b`:
/// the same rules, and no cell in their ranges changed.
fn cf_stats_hold(a: &Sheet, b: &Sheet) -> bool {
    a.cond_formats == b.cond_formats
        && a.spill == b.spill
        && a.cells.diff(&b.cells).iter().all(|c| !b.cond_formats.iter().any(|cf| cf.ranges.iter().any(|r| r.contains(*c))))
}

/// The used area of `b`, from that of its earlier version `a` (`used_a`): cells written widen
/// it; a cell removed from its edge makes it counted again.
pub(crate) fn used_after(a: &Sheet, used_a: Option<RangeRef>, b: &Sheet) -> Option<RangeRef> {
    if a.spill_ranges != b.spill_ranges {
        return b.used_range();
    }
    let mut range = used_a;
    for c in a.cells.diff(&b.cells) {
        if b.cells.get(c).is_some() {
            let one = RangeRef::new(c, c);
            range = Some(range.map_or(one, |r| r.union(&one)));
        } else if let Some(r) = range
            && (c.row == r.start.row || c.row == r.end.row || c.col == r.start.col || c.col == r.end.col)
        {
            return b.used_range();
        }
    }
    range
}
