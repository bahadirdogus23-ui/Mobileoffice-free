//! CCITT fax pages (TIFF compressions 2, 3 and 4) decoded strip by strip with hayro-ccitt, which
//! reads Group 3 (1D and 2D) as well as Group 4; the `tiff` crate reads only Group 4.

use hayro_ccitt::{DecodeSettings, Decoder, DecoderContext, EncodingMode};

use crate::ifd::{Directory, Reader};
use crate::tags;

/// Packed rows (1 = white, most significant bit first), white paper until hayro-ccitt decodes
/// black pixels into them.
struct Rows<'a> {
    out: &'a mut [u8],
    stride: usize,
    width: usize,
    /// The row being written, counted from the top of the page.
    row: usize,
    /// Rows of the page (writes past the last are ignored).
    rows: usize,
    x: usize,
    /// Rows completed in this strip.
    done: usize,
}

impl Rows<'_> {
    fn put(&mut self, white: bool, n: usize) {
        if self.row >= self.rows {
            return;
        }
        let line = self.row * self.stride;
        let end = (self.x + n).min(self.width);
        if !white {
            for x in self.x..end {
                if let Some(b) = self.out.get_mut(line + x / 8) {
                    *b &= !(0x80 >> (x % 8));
                }
            }
        }
        self.x = end;
    }
}

impl Decoder for Rows<'_> {
    fn push_pixel(&mut self, white: bool) {
        self.put(white, 1);
    }

    fn push_pixel_chunk(&mut self, white: bool, chunk_count: u32) {
        self.put(white, chunk_count as usize * 8);
    }

    fn next_line(&mut self) {
        self.row += 1;
        self.done += 1;
        self.x = 0;
    }
}

/// The page's pixels packed one bit each (1 = white), each row starting on a byte. Rows a damaged
/// strip leaves out stay white; an error only when not one row could be read.
pub(crate) fn decode(r: &Reader<'_>, dir: &Directory, width: u32, height: u32, compression: u16, photometric: u16) -> Result<Vec<u8>, String> {
    if dir.entries.contains_key(&tags::TILE_OFFSETS) {
        return Err("tiled fax pages are not supported".into());
    }
    let offsets = dir.entries.get(&tags::STRIP_OFFSETS).and_then(|e| r.ints(e)).ok_or("the page has no strips")?;
    let counts = dir.entries.get(&tags::STRIP_BYTE_COUNTS).and_then(|e| r.ints(e));
    let rows_per_strip = dir.entries.get(&tags::ROWS_PER_STRIP).and_then(|e| r.int(e, 0)).filter(|&n| n > 0).unwrap_or(u64::from(height));
    let reversed = dir.entries.get(&tags::FILL_ORDER).and_then(|e| r.int(e, 0)) == Some(2);
    let encoding = match compression {
        tags::CCITT_RLE | tags::CCITT_RLE_W => EncodingMode::Group3_1D,
        tags::CCITT_G3 => {
            let options = dir.entries.get(&tags::T4_OPTIONS).and_then(|e| r.int(e, 0)).unwrap_or(0);
            if options & 1 != 0 { EncodingMode::Group3_2D { k: 4 } } else { EncodingMode::Group3_1D }
        }
        _ => EncodingMode::Group4,
    };
    let aligned = match compression {
        tags::CCITT_RLE | tags::CCITT_RLE_W => true,
        tags::CCITT_G3 => dir.entries.get(&tags::T4_OPTIONS).and_then(|e| r.int(e, 0)).unwrap_or(0) & 4 != 0,
        _ => false,
    };

    let (w, h) = (width as usize, height as usize);
    let stride = w.div_ceil(8);
    // White paper: rows a damaged or missing strip leaves out stay white.
    let mut out = crate::filled(stride.checked_mul(h).ok_or("the page is too large")?, 0xFF)?;
    let mut rows_read = 0usize;
    let mut first_error = None;
    for (i, &offset) in offsets.iter().enumerate() {
        let top = (i as u64).saturating_mul(rows_per_strip);
        if top >= u64::from(height) {
            break;
        }
        let rows = rows_per_strip.min(u64::from(height) - top) as usize;
        let Ok(start) = usize::try_from(offset) else { continue };
        if start >= r.bytes.len() {
            continue;
        }
        // Without byte counts (some old fax files) a strip runs to the next one or the end.
        let len = counts.as_ref().and_then(|c| c.get(i).copied()).filter(|&n| n > 0).or_else(|| {
            let next = offsets.iter().copied().filter(|&o| o > offset).min().unwrap_or(r.bytes.len() as u64);
            Some(next - offset)
        });
        let end = len.and_then(|n| usize::try_from(n).ok()).map_or(r.bytes.len(), |n| start.saturating_add(n).min(r.bytes.len()));
        let raw = &r.bytes[start..end];
        let data: std::borrow::Cow<'_, [u8]> = if reversed { raw.iter().map(|b| b.reverse_bits()).collect::<Vec<_>>().into() } else { raw.into() };
        let settings = DecodeSettings {
            columns: width,
            rows: rows as u32,
            end_of_block: true,
            end_of_line: matches!(compression, tags::CCITT_G3),
            rows_are_byte_aligned: aligned,
            encoding,
            // libtiff's reading: a white run is a 0 bit, which BlackIsZero (1) shows as black.
            invert_black: photometric == 1,
        };
        let mut sink = Rows { out: &mut out, stride, width: w, row: top as usize, rows: (top as usize + rows).min(h), x: 0, done: 0 };
        let result = hayro_ccitt::decode(&data, &mut sink, &mut DecoderContext::new(settings));
        // A row cut off midway still shows what was decoded of it.
        let partial = usize::from(sink.x > 0);
        rows_read += (sink.done + partial).min(rows);
        if let Err(e) = result {
            first_error.get_or_insert(e.to_string());
        }
    }
    if rows_read == 0 {
        return Err(first_error.unwrap_or_else(|| "the page has no readable rows".into()));
    }
    Ok(out)
}
