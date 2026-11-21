#!/usr/bin/env bash
# Verify persisted redaction with Poppler, independently of the Rust PDF reader.
set -euo pipefail
command -v pdftotext >/dev/null || { echo 'Install poppler-utils (pdftotext) first.' >&2; exit 1; }
root="$(cd "$(dirname "$0")/.." && pwd)"
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
cd "$root/rust"
DUMP="$scratch/redacted.pdf" cargo test --locked -p mo-pdf tests::blacks_out_personal_data_for_good -- --exact
test -s "$scratch/redacted.pdf"
pdftotext -layout "$scratch/redacted.pdf" "$scratch/redacted.txt"
python3 - "$scratch/redacted.txt" <<'PY'
import pathlib
import sys

text = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
for secret in ("10000000146", "TR33", "0532", "sule@ornek", "Şule"):
    if secret in text:
        raise SystemExit(f"Redacted text remains extractable: {secret}")
for retained in ("Yılmaz", "İSTANBUL"):
    if retained not in text:
        raise SystemExit(f"Expected non-redacted text missing: {retained}")
print("Saved PDF: sensitive text absent and non-redacted text preserved (Poppler).")
PY
MO_REDACTION_CORPUS_DIR="$scratch" cargo test --locked -p mo-pdf tests::redacts_all_58_ids_after_reopening_marks -- --exact
pdftotext -layout "$scratch/before.pdf" "$scratch/before.txt"
pdftotext -layout "$scratch/after.pdf" "$scratch/after.txt"
python3 - "$scratch" <<'PY'
import pathlib
import sys

root = pathlib.Path(sys.argv[1])
before = (root / "before.txt").read_text(encoding="utf-8")
after = (root / "after.txt").read_text(encoding="utf-8")
ids = (root / "ids.txt").read_text().splitlines()
if len(ids) != 58 or len(set(ids)) != 58:
    raise SystemExit("Expected 58 distinct synthetic identifiers")
compact_before = "".join(before.split())
for identity in ids:
    if compact_before.count(identity) != 1:
        raise SystemExit("Original PDF does not expose every expected identifier exactly once")
if any(c.isascii() and c.isdigit() for c in after):
    raise SystemExit("Redacted PDF still exposes digits")
if before.count("KEEP THIS TEXT") != 3 or after.count("KEEP THIS TEXT") != 3:
    raise SystemExit("Non-redacted text was lost on one or more pages")
print("Three-page PDF: all 58 identifiers removed, all page markers preserved (Poppler).")
PY

# A page-sized inline JPEG used to disappear when even a small part was marked. Inspect the
# saved page with an independent renderer, not just our resource dictionaries/text reader.
command -v pdftoppm >/dev/null || { echo 'Install poppler-utils (pdftoppm) first.' >&2; exit 1; }
MO_REDACTION_IMAGE_CORPUS="$scratch" cargo test --locked -p mo-pdf redact_images::tests::inline_scan_keeps_the_pixels_outside_the_mark -- --exact
pdftoppm -scale-to 842 -singlefile "$scratch/inline-before.pdf" "$scratch/inline-before"
pdftoppm -scale-to 842 -singlefile "$scratch/inline-after.pdf" "$scratch/inline-after"
MO_REDACTION_IMAGE_CORPUS="$scratch" cargo test --locked -p mo-pdf redact_images::tests::ocr_blackout_covers_the_recognition_box_on_cropped_rotated_pages -- --exact
for turn in 0 90 180 270; do
  for phase in before after; do
    pdftoppm -cropbox -scale-to 842 -singlefile "$scratch/rotated-$turn-$phase.pdf" "$scratch/rotated-$turn-$phase"
  done
  pdftotext "$scratch/rotated-$turn-after.pdf" "$scratch/rotated-$turn-after.txt"
done
python3 - "$scratch" <<'PY'
import pathlib
import sys

root = pathlib.Path(sys.argv[1])

def read(name):
    with (root / name).open("rb") as f:
        assert f.readline().strip() == b"P6"
        width, height = map(int, f.readline().split())
        assert f.readline().strip() == b"255"
        pixels = f.read()
        assert len(pixels) == width * height * 3
        return width, height, pixels

w, h, before = read("inline-before.ppm")
aw, ah, after = read("inline-after.ppm")
assert (w, h) == (aw, ah)
for y in range(int(h * .065), int(h * .085)):
    for x in range(int(w * .10), int(w * .20)):
        start = (y * w + x) * 3
        assert max(after[start:start + 3]) < 10, "The marked area is not black"
for y in range(int(h * .40), int(h * .90)):
    for x in range(int(w * .40), int(w * .90)):
        start = (y * w + x) * 3
        assert max(abs(a-b) for a, b in zip(before[start:start+3], after[start:start+3])) < 15, "Unmarked scan pixels were lost"
print("Inline scan: marked pixels are black; the rest of the page is preserved (Poppler).")

for turn in (0, 90, 180, 270):
    w, h, before = read(f"rotated-{turn}-before.ppm")
    aw, ah, after = read(f"rotated-{turn}-after.ppm")
    assert (w, h) == (aw, ah)
    for fx, fy in ((.12, .153), (.33, .197)):
        start = (int(fy * h) * w + int(fx * w)) * 3
        assert max(after[start:start+3]) < 15, f"Rotation {turn}: OCR box edge is not black"
    for y in range(int(h * .40), int(h * .90)):
        for x in range(int(w * .40), int(w * .90)):
            start = (y * w + x) * 3
            assert max(abs(a-b) for a, b in zip(before[start:start+3], after[start:start+3])) < 15, f"Rotation {turn}: image outside OCR box changed"
    text = (root / f"rotated-{turn}-after.txt").read_text(encoding="utf-8")
    assert "10000000146" not in text and "Kalacak" in text, f"Rotation {turn}: saved text is incorrect"
print("Cropped scans at 0/90/180/270 degrees: both OCR edges covered, picture and other text preserved (Poppler).")
PY
