//! A TIFF's directories (IFDs) read by hand: every tag a page needs, bounds-checked, with the chain
//! followed only forwards through offsets not seen before. The `tiff` crate decodes the pixels of
//! most pages; this walk finds the pages (also the ones it cannot decode, CCITT Group 3 and
//! palette images), their sizes and resolutions, and where their strips are.

use std::collections::HashMap;

/// Most directories followed: a fax of thousands of pages is still far below this.
pub(crate) const MAX_DIRECTORIES: usize = 10_000;
/// Most entries one directory may have (baseline pages have about 15).
const MAX_ENTRIES: u64 = 4_096;
/// Most values one entry may hold (strip offsets of a tall page, a 16-bit colour map).
const MAX_VALUES: u64 = 1 << 22;

#[derive(Clone, Copy)]
pub(crate) struct Layout {
    pub big_endian: bool,
    pub big_tiff: bool,
}

/// One entry: its type, count and where its values are (inline or at an offset).
#[derive(Clone, Copy, Debug)]
pub(crate) struct Entry {
    pub ty: u16,
    pub count: u64,
    /// Offset in the file of the first value.
    pub at: usize,
}

/// One directory: its offset and entries by tag.
pub(crate) struct Directory {
    pub entries: HashMap<u16, Entry>,
}

fn size_of(ty: u16) -> Option<u64> {
    Some(match ty {
        1 | 2 | 6 | 7 => 1,   // BYTE, ASCII, SBYTE, UNDEFINED
        3 | 8 => 2,           // SHORT, SSHORT
        4 | 9 | 11 | 13 => 4, // LONG, SLONG, FLOAT, IFD
        5 | 10 | 12 => 8,     // RATIONAL, SRATIONAL, DOUBLE
        16..=18 => 8,         // LONG8, SLONG8, IFD8
        _ => return None,
    })
}

pub(crate) struct Reader<'a> {
    pub bytes: &'a [u8],
    pub layout: Layout,
}

impl<'a> Reader<'a> {
    /// The byte order and kind from the header, and the first directory's offset.
    pub fn new(bytes: &'a [u8]) -> Option<(Reader<'a>, u64)> {
        let big_endian = match bytes.get(..2)? {
            b"II" => false,
            b"MM" => true,
            _ => return None,
        };
        let mut r = Reader { bytes, layout: Layout { big_endian, big_tiff: false } };
        match r.u16_at(2)? {
            42 => Some((r.clone_with(false), u64::from(r.u32_at(4)?))),
            43 => {
                // BigTIFF: offset size 8, then 0, then the first offset.
                if r.u16_at(4)? != 8 {
                    return None;
                }
                r.layout.big_tiff = true;
                let first = r.u64_at(8)?;
                Some((r, first))
            }
            _ => None,
        }
    }

    fn clone_with(&self, big_tiff: bool) -> Reader<'a> {
        Reader { bytes: self.bytes, layout: Layout { big_endian: self.layout.big_endian, big_tiff } }
    }

    fn take<const N: usize>(&self, at: usize) -> Option<[u8; N]> {
        self.bytes.get(at..at.checked_add(N)?)?.try_into().ok()
    }

    pub fn u16_at(&self, at: usize) -> Option<u16> {
        let b = self.take::<2>(at)?;
        Some(if self.layout.big_endian { u16::from_be_bytes(b) } else { u16::from_le_bytes(b) })
    }

    pub fn u32_at(&self, at: usize) -> Option<u32> {
        let b = self.take::<4>(at)?;
        Some(if self.layout.big_endian { u32::from_be_bytes(b) } else { u32::from_le_bytes(b) })
    }

    pub fn u64_at(&self, at: usize) -> Option<u64> {
        let b = self.take::<8>(at)?;
        Some(if self.layout.big_endian { u64::from_be_bytes(b) } else { u64::from_le_bytes(b) })
    }

    /// The directory at `offset` and the offset of the next one (0: none).
    pub fn directory(&self, offset: u64) -> Option<(Directory, u64)> {
        let at = usize::try_from(offset).ok()?;
        let big = self.layout.big_tiff;
        let (count, first, entry_size) = if big { (self.u64_at(at)?, at + 8, 20) } else { (u64::from(self.u16_at(at)?), at + 2, 12) };
        if count == 0 || count > MAX_ENTRIES {
            return None;
        }
        let mut entries = HashMap::new();
        for i in 0..count as usize {
            let e = first.checked_add(i.checked_mul(entry_size)?)?;
            let tag = self.u16_at(e)?;
            let ty = self.u16_at(e + 2)?;
            let n = if big { self.u64_at(e + 4)? } else { u64::from(self.u32_at(e + 4)?) };
            let value_field = e + if big { 12 } else { 8 };
            let Some(unit) = size_of(ty) else { continue };
            if n == 0 || n > MAX_VALUES {
                continue;
            }
            let total = unit * n;
            let inline = if big { 8 } else { 4 };
            let data = if total <= inline {
                value_field
            } else {
                let off = if big { self.u64_at(value_field)? } else { u64::from(self.u32_at(value_field)?) };
                match usize::try_from(off) {
                    Ok(off) if off.checked_add(total as usize).is_some_and(|end| end <= self.bytes.len()) => off,
                    _ => continue,
                }
            };
            entries.entry(tag).or_insert(Entry { ty, count: n, at: data });
        }
        let after = first.checked_add((count as usize).checked_mul(entry_size)?)?;
        let next = if big { self.u64_at(after).unwrap_or(0) } else { u64::from(self.u32_at(after).unwrap_or(0)) };
        Some((Directory { entries }, next))
    }

    /// Value `i` of an integer entry (BYTE, SHORT, LONG, LONG8 and their signed kinds).
    pub fn int(&self, e: &Entry, i: u64) -> Option<u64> {
        if i >= e.count {
            return None;
        }
        let at = e.at.checked_add(usize::try_from(i * size_of(e.ty)?).ok()?)?;
        match e.ty {
            1 | 6 | 7 => self.bytes.get(at).map(|&b| u64::from(b)),
            3 | 8 => self.u16_at(at).map(u64::from),
            4 | 9 | 13 => self.u32_at(at).map(u64::from),
            16..=18 => self.u64_at(at),
            _ => None,
        }
    }

    /// Every value of an integer entry.
    pub fn ints(&self, e: &Entry) -> Option<Vec<u64>> {
        (0..e.count).map(|i| self.int(e, i)).collect()
    }

    /// The first value of a number entry as a float (RATIONAL, integers, FLOAT, DOUBLE).
    pub fn real(&self, e: &Entry) -> Option<f64> {
        match e.ty {
            5 => {
                let (n, d) = (self.u32_at(e.at)?, self.u32_at(e.at + 4)?);
                (d != 0).then(|| f64::from(n) / f64::from(d))
            }
            10 => {
                let (n, d) = (self.u32_at(e.at)? as i32, self.u32_at(e.at + 4)? as i32);
                (d != 0).then(|| f64::from(n) / f64::from(d))
            }
            11 => self.u32_at(e.at).map(|b| f64::from(f32::from_bits(b))),
            12 => self.u64_at(e.at).map(f64::from_bits),
            _ => self.int(e, 0).map(|v| v as f64),
        }
    }
}

/// Every directory in the chain, in order, stopping at a loop, a damaged directory or
/// [`MAX_DIRECTORIES`]. Also returns where each one starts.
pub(crate) fn walk(r: &Reader<'_>, first: u64) -> Vec<(u64, Directory)> {
    let mut seen = std::collections::HashSet::new();
    let mut out = Vec::new();
    let mut next = first;
    while next != 0 && out.len() < MAX_DIRECTORIES && seen.insert(next) {
        let Some((dir, after)) = r.directory(next) else { break };
        out.push((next, dir));
        next = after;
    }
    out
}
