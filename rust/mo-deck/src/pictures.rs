//! The decoded pictures DeckCraft's renderer keeps for drawing a slide again, for the whole process
//! (vendor/deckcraft-render/PATCHES.md). A presentation of phone photos fills hundreds of
//! megabytes with them, so they are bounded by the phone's memory and go when the last
//! presentation closes.

use std::sync::atomic::{AtomicUsize, Ordering};

/// Presentations open now.
static OPEN: AtomicUsize = AtomicUsize::new(0);

/// Held by an open presentation.
pub(crate) struct Open(());

impl Open {
    pub(crate) fn new() -> Open {
        OPEN.fetch_add(1, Ordering::SeqCst);
        Open(())
    }
}

impl Drop for Open {
    fn drop(&mut self) {
        if OPEN.fetch_sub(1, Ordering::SeqCst) == 1 {
            deckcraft_render::forget_pictures();
        }
    }
}

/// What [`keep_pictures`] was last asked to keep.
static KEEP: AtomicUsize = AtomicUsize::new(512 << 20);

/// At most `bytes` of decoded pictures are kept from now on (512 MB until this is called).
pub fn keep_pictures(bytes: usize) {
    KEEP.store(bytes, Ordering::SeqCst);
    deckcraft_render::set_picture_budget(bytes);
}

/// While this is held, only a few decoded pictures are kept. A PDF draws every slide once: photos
/// kept for drawing it again took half a gigabyte beside a presentation of 160 MB.
pub(crate) struct Few(());

impl Few {
    pub(crate) fn new() -> Few {
        deckcraft_render::set_picture_budget(KEEP.load(Ordering::SeqCst).min(64 << 20));
        Few(())
    }
}

impl Drop for Few {
    fn drop(&mut self) {
        deckcraft_render::set_picture_budget(KEEP.load(Ordering::SeqCst));
    }
}
