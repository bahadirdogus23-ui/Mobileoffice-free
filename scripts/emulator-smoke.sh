#!/usr/bin/env bash
# Smoke test of the minified release APK on a running emulator or device (CI: the
# "emulator-smoke" job). Installs the APK, starts the app, then opens one sample of each format
# through a VIEW intent, the way a file manager's "Open with" does, and fails on any crash.
#
#   scripts/emulator-smoke.sh APP.apk SAMPLES_DIR OUT_DIR
#
# SAMPLES_DIR comes from scripts/make_smoke_samples.py (its samples.tsv says how to open each
# file). OUT_DIR receives logcat, a screenshot and the screen's UI tree for every step.
#
# How a document reaches the app: the samples are pushed to a hidden folder in Download and
# handed over as content://org.mobileofficefree.app.files/storage/... URIs. That authority is the
# app's own FileProvider (external-path "."), so no URI grant from the shell is involved; the app
# reads the file under "All files access" (ADR-0002), which is granted with appops the way a
# person grants it in Settings. The hidden folder keeps the samples off the home screen's list.
#
# A step passes when the document's screen is up (its "Back" button and the file name in the
# title bar are in the UI tree), the app process is still alive a few seconds later, the screen
# shows no "could not open" message, and logcat has no crash, ANR, JNI error or missing
# class/method/native library for the app's process. R8 problems often surface as
# NoClassDefFoundError inside runCatching, which the app shows as "could not open"; that is why the
# screen is checked, not just logcat. Two samples get one more step: the picture's text recognition
# (ocr-png) and, for the PDF in a non-embedded Helvetica (mo-smoke-pdf-base14.pdf), whether its
# Ğ ğ İ Ş ş are drawn, counted in the screenshot by colour (pdf-base14-letters).
#
# It is also the performance baseline (plan phase 5). For the home screen and every sample it
# records, in the summary table and in metrics.tsv:
#   - "am start": the TotalTime that `am start -W` reports, the cold start until the activity's
#     first frame (the process is force-stopped before every step);
#   - "Visible": from just before the intent is sent until the UI poll sees the document screen
#     (or its import notes, which only appear over an opened document). The poll cannot see the
#     moment itself, so it is a range: after the start of the last dump that did not show the
#     document, by the end of the dump that did (one poll, about 1-3 s on the emulator);
#   - "PSS": the app's TOTAL PSS from `dumpsys meminfo` after the document has settled.
# Slow opens and large memory use produce GitHub ::warning annotations (soft budgets), never a
# failure. The launch is measured twice: the first start after installing, then a second cold start.
#
# Second pass: afterwards the app is run the way most of its users run it, in Turkish (tr-TR), with
# the font scale at 2.0 and the dark theme, on the formats in SAMPLES_DIR/samples-tr.tsv: a subset
# of the first pass plus copies named like "RAPOR-İŞ.DOCX", "ARŞİV.ZIP" or "GİDER LİSTESİ.CSV"
# (upper-case extensions, Turkish letters, a space; percent-encoded in the content:// URI as the
# FileProvider encodes them). Under tr-TR a locale-sensitive lower-casing turns "ZIP" into "zıp"
# and breaks routing by extension (AGENTS.md invariant 6). The language is the app's own locale
# (`cmd locale set-app-locales`, Android 13+; the app declares tr and en in its localeConfig), so
# the system and the shell stay in English; the document screen must say "Geri" to pass. The
# title may be cut with "…" at that font size: a long enough prefix of the name is accepted. The
# pass has its own section in the summary and metrics-tr.tsv; the font scale, night mode and the
# app's locale are put back afterwards (also when the script stops early).
#
# Third pass, "Kaydetme" (saving; AGENTS.md invariant 4): back in English, the files in
# SAMPLES_DIR/samples-save.tsv are edited through the UI and saved over, and the file is then
# pulled with adb and checked on the host. Each case is a cold start (open_document), then:
#   - save-udf (a UYAP UDF): the same as save-docx; the pulled file must be a UDF again (the same
#     ZIP entries in the same order, the typed word and the old text in content.xml's CDATA).
#   - save-docx: "Edit", `input text` at the caret (the start of the document), Ctrl+S
#     (`input keycombination`); if the file did not change, Back out of editing and the top bar's
#     "Save". The pulled file must differ, be a valid ZIP and hold the typed word and the old text.
#   - save-xlsx: the formula bar's field (A1 is selected), its text deleted, a number typed, Enter;
#     then the top bar's "Save" (shown after any change: `hasUnsaved`) and the "Saved"
#     snackbar. The pulled file must differ, be a valid ZIP and hold the number and the old text.
#   - save-pptx (three slides): "Edit", the slide bar's "Text box", the word typed into its dialog,
#     "Apply" (a new text box on the first slide), then the top bar's "Save". The pulled file must
#     differ, be a valid ZIP with as many slides as before, hold the typed word on one slide and
#     every old text (taking the typed word away gives the old texts back).
#   - save-pptx-huge: the same on a presentation of 160 MB (six pictures of 27 MB), more than the
#     Java heap Android gives an app has room for: it did not open while files were read into it.
#   - save-txt-utf8, save-txt-1254: "Edit", a tap in the text, a word typed, "Save". Removing the
#     typed word from the pulled file must give back the original bytes: the same encoding
#     (Windows-1254 letters stay single bytes), no byte order mark added, CRLF kept.
#   - block-xlsx-slicer, block-xlsx-vba (the engine cannot write a slicer / a VBA project in an
#     .xlsx back): the same cell edit, then the top bar's "Save" must come up (every editor shows it
#     after a change) and tapping it must open the system's "Save as" (after a one-line reason in a
#     snackbar) instead of writing; it is cancelled. Ctrl+S must do the same, and the file keeps its
#     bytes. A missing "Save" fails only after save-xlsx showed that the same edit brings it up.
#   - block-docx-damaged (a comments part cut short: mo-word's `Loss::Damaged`), block-pptx-slide (a
#     slide whose XML does not parse: DeckCraft leaves it out): the same edit as save-docx /
#     save-pptx, then Ctrl+S (and, if nothing came up, the top bar's "Save", which Word shows after
#     any change, also while editing) must open "Save as" instead of saving over the file; it is cancelled and the
#     file keeps its bytes. Without "Save as" coming up an unchanged file proves nothing: SKIP.
#   - block-txt-mixed (CRLF and LF mixed): edit and "Save"; the viewer does not write over the file
#     (a toast says why) but opens the system's "Save as", which is cancelled; the file keeps its bytes.
#   - redact-scan (mo-save-scan.pdf: one picture of the whole page under an invisible text layer):
#     "Black out", the word under the box typed, the sheet's OCR switch turned on (the sheet is
#     dragged up to reach its lower controls), "Find and mark", "Black out for good" and its
#     confirmation, then saved as a new file as save-pdf is. Poppler draws the pulled copy: the box
#     must be black and the page outside it as before (a mark once removed the whole scan), the
#     word gone from the text. WARN-only: a failed check is a warning, unless the opened file was
#     written over or the app crashed.
#   - save-pdf (a copy of rust/mo-pdf/testdata/jspdf-form.pdf): a PDF is never saved over
#     (docs/KAYIP-DENETIMI.md). The tool bar's "Fill in form" (the bar is swiped sideways until it
#     shows), the word typed into the form's first field (a text field), "Apply", then the top
#     bar's "Save", which must open the system's "Save as" with "<name>-duzenlendi.pdf" suggested;
#     its save button is tapped in the folder it opens on (Downloads on a fresh device). The opened
#     file must keep its bytes, nothing else may appear next to it, and the new file (found by name
#     anywhere in shared storage, pulled) must be a whole PDF ("%PDF-", "%%EOF") whose field holds
#     the word, with the form's fields and pages (and, when pdftotext is installed, the word and
#     the old text on the page). Without "Save as" or its save button the case is a SKIP that still
#     checks the opened file's bytes.
#   - block-pdf-nopages (a page tree that lists no page; mo-pdf's `PdfError::NoPages`): not opened
#     first; the cold start with it must show "Could not open the file: no page of this PDF could
#     be read…" (`pdf_no_pages`), not a document screen, keep its bytes and add nothing to its
#     folder.
# When a Word, slides or PDF case fails, the app's own "BadoSave" log lines for the file (save
# requested, refused and why, written, failed; for PDF also an opening refused) are added to its
# detail, as "BadoText" for text.
# Toasts (Word, text) are not in uiautomator's tree, so their messages are not checked; snackbars
# (sheets) are. A UI path that cannot be found (no Edit button, no text field…) is a SKIP with the
# reason and a warning, not a failure; a file that changed when it must not, or a valid save path
# that left the file unchanged or broken, is a failure. Its own summary section and
# metrics-save.tsv (for the opens).
#
# Fourth pass, "Kurtarma" (recovery of unsaved edits; AGENTS.md invariant 4): the files in
# SAMPLES_DIR/samples-recovery.tsv are edited and NOT saved. Once the app's recovery copy is
# written (RecoveryHub copies unsaved edits about 5 s after the first one; the app logs
# "copy written" with the tag "BadoRecovery"; at least SMOKE_RECOVERY_WAIT s are waited), the app
# is ended with `am force-stop`, which runs no onStop and so is as close as adb gets to a crash or
# the system ending it in the background. The cold start with the same file must then offer the
# copy ("Unsaved changes found": "Restore" / "Discard"). Each case is a cold start, then:
#   - recover-xlsx: the save pass's cell edit (A1 becomes TYPED_NUMBER; the top bar's "Save" must
#     come up, which shows the edit was taken), then "Restore": the formula bar (A1 is selected
#     again) must show the typed number.
#   - recover-docx: the save pass's Word edit, then Back out of editing until the top bar shows
#     "Save" (the document is changed); then a copy written after the edit is waited for (at most
#     RECOVERY_SETTLE s): the first copy is often made while the word is being typed, and the app
#     copies again once the edits pause. After "Restore" the top bar must show "Save" again (only a
#     changed document has it; the opened file is not changed) and the viewer's own search
#     ("Search", the typed word) must find the word: the page itself is a picture uiautomator
#     cannot read. When it does not, the word's first letters are searched for too, which tells a
#     copy made in the middle of the typing from one without any of it. Without the search field
#     only the prompt, "Restore" and "Save" are checked.
#   - discard-xlsx: the same cell edit, then "Discard": the formula bar shows A1's old text and
#     there is no "Save"; a third cold start must not offer anything (the copy was deleted).
#   - recover-txt: the save pass's text edit without "Save" ("Edit", the word typed; the top bar's
#     "Save" must be enabled), then a copy written after the edit is waited for, as for Word.
#     After "Restore" the editor's field must hold the typed word and "Save" must be enabled (the
#     draft differs from the file).
#   - recover-pdf (a copy of jspdf-form.pdf): the save pass's form fill ("Fill in form", the word
#     typed into the first field, "Apply"; the top bar's "Save" must come up: only an edited PDF
#     has it), not saved. After "Restore" "Save" must be in the top bar again, and "Fill in form"
#     must show the typed word in the first field (closed with "Cancel"; without the sheet only
#     "Save" is checked).
#   The text and PDF cases come last in samples-recovery.tsv, so a late run skips them first.
#   - recover-new-xlsx (no file, so no row in samples-recovery.tsv; after the rows): "New" → "New
#     spreadsheet" on the home screen, the same cell edit, the copy logged as written (under the
#     new workbook's own key, "bado-new:…"), `am force-stop`, a cold start of the home screen: the
#     card "Unsaved new workbook" must show; its "Restore" must bring A1 = TYPED_NUMBER back. Then
#     Back and "Exit without saving" must delete the copy: no card at one more cold start.
# In every case the opened file must keep its bytes (nothing was saved; recovery never writes
# over the file by itself) and nothing may appear next to it. On a failure the app's
# "BadoRecovery" log lines for the file are added to the detail. A UI path that cannot be found
# is a SKIP, as in the save pass. Its own summary section.
#
# Before it, "Dosya yönetimi" (file management; cosmetic, never fails the run, a problem is a warning;
# SMOKE_FILES_PASS=0 leaves it out): a small text file is pushed to Documents as mo-files-test.txt
# and the home screen is started cold (its first scan indexes the file). The row's "More options"
# (⋮, the one beside the name) opens its action sheet → "Rename": the dialog's field must show the
# whole name with the base selected, so typing "mo-files-renamed" gives "mo-files-renamed.txt"; its
# "Rename" button, then the device's folder must have the new name and not the old one, and the
# keyboard must be gone within 3 s of the dialog closing ("keyboard"; the input method's window in
# `dumpsys window` and mInputShown/mImeWindowVis, never the input method's lagging
# mIsInputViewShown, and the dumpsys lines go to the job log). Then ⋮ →
# "Delete": the confirmation must come up with the file still there; "Move to trash" (or "Delete
# permanently") and Android's own "Allow" if it asks; the file must be gone from the folder (moved to
# ".trashed-…" by the trash; with "All files access" the app trashes it itself, without a system
# dialog). If the app instead says the trash is not available, its "Delete permanently" is tapped and
# the step is a warning. When the file went to the trash: the home screen's "Trash" segment must list
# "mo-files-renamed.txt"; its "Restore" (on the same row; when it is not on screen the list is
# dragged up and read again) must bring the file back to the folder under its name
# ("restore"). Then it is deleted again the same way, and in "Trash" its "Delete permanently" and the
# confirmation's "Delete permanently" must leave neither the file nor a ".trashed-…" copy ("purge").
# When a step does not happen, the app's "BadoFiles" log lines, the labels on screen and the folder
# are printed into the job log (for a missing trash button also every node of the trash list, with
# its bounds, and `logcat -d -s BadoFiles`). Notes in OUT_DIR/file-actions.tsv and its summary section; the files
# are removed afterwards.
#
# After it, "Yeni özellikler" (new features; non-fatal: each step is OK, WARN or SKIP with a reason
# and diagnostics, FAIL only when the app crashed or its process died, or for the sharing
# regressions below; SMOKE_FEATURES_PASS=0 leaves it out). The earlier passes' files are deleted first (as before the screenshots), then the files
# of SAMPLES_DIR/features (scripts/make_smoke_samples.py) are pushed to Documents:
#   - search: mo-feat-search.docx holds the made-up "ŞİRKETLÜK". On a cold home screen the search
#     field gets "sirketluk" (its folded form), "Search inside files" is turned on if it is off
#     (the chip is selectable; the choice is remembered), and within 90 s "Found inside (n)" must
#     list mo-feat-search.docx with a snippet showing "ŞİRKETLÜK" as the document writes it.
#   - template: "New" → "Templates…" → "Petition (general)"; the system's "Save as" is saved in the
#     folder it opens on (as save-pdf does); the document screen must come up with its name
#     ("Dilekçe") and the file, found in shared storage and pulled, must be a ZIP with
#     word/document.xml.
#   - pdf-measure: mo-feat-plan.pdf (A4) from Documents, "Measure" in its tool bar, the panel's
#     "Scale" → "Scale and units" → the "1:100" chip (for every page), Back; then two taps on the
#     page (found by its measuring layer's description, a quarter and three quarters across): the
#     card must show "Length <number> <unit>", between 1 and 100 m (about 10.5 m expected).
#   - xlsx-export: on from there, "Measurements" → "Export to Excel (.xlsx)" → "Save as"; the app
#     must say "Excel file saved" and mo-feat-plan-*.xlsx, pulled, must start with "PK" and list
#     xl/workbook.xml (`unzip -l` on the host).
#   Sharing (Share.files; run right after search, before template). Each tap on "Share" must bring
#   up the system's chooser within 20-30 s (FAIL otherwise). While it is in front, the chooser's
#   intent in `dumpsys activity activities` (else its "START … CHOOSER" line in logcat) shows the
#   ClipData's type: a wildcard for one file FAILs, another concrete type than the file's is a
#   WARN. `dumpsys activity permissions` must list a new read grant (to the chooser's package) on
#   content://org.mobileofficefree.app.files/share/<ms>-<n>/<name>, the copy the app made: a grant
#   on another address for the file (the original went out) FAILs, none at all is a WARN. Back
#   (only Back) must close the chooser and leave the app in front.
#   - share-home: a cold home screen, mo-feat-search.docx's row ⋮ → "Share" (.docx type).
#   - share-word: mo-feat-search.docx opened, "Edit", a word typed ("Save" in the top bar), ⋮ →
#     "Share": "Share with your changes?" must offer "Save and share", "Share last saved" and
#     "Cancel" (FAIL without the last two; without "Save and share" "Share last saved" is taken,
#     a WARN); "Save and share", then the chooser, and the file must be written (its hash changes
#     and holds, its word/document.xml has the word; FAIL if unchanged within 15 s). A chooser
#     without the question FAILs.
#   - share-sheet: mo-feat-share.xlsx (a copy of the save pass's mo-save-xlsx.xlsx) opened
#     unchanged; its ⋮ menu must have "Share" (FAIL when the menu opened without it) and no
#     question may come up (WARN); then the chooser checks (.xlsx type).
#   - cell-long (after share-sheet): the same workbook, F2 on the selected cell and a long text
#     typed: the field over the cell must wrap to stay on the screen, also after the sheet is
#     panned sideways (FAIL if it is one line high: the cursor at its end cannot be reached).
#     Nothing is entered or saved.
#   - photo (last): mo-feat-deck.pptx (a copy of the save pass's three slides), "Edit", the slide
#     bar's "Picture" and mo-feat-photo.jpg in the system's file picker: a photo of a phone held
#     upright, 4000 x 3000 pixels lying on their side with an EXIF note to turn them. Its red
#     quarter must be above and left of its blue one on the screen, and in the saved, pulled file
#     the picture must be a JPEG higher than wide in a frame higher than wide (FAIL otherwise: the
#     photo lies on its side). A picker that does not list the photo is a SKIP.
# Upward drags and sideways swipes only (a downward swipe from the top opens the shade); the
# keyboard is closed only with hide_keyboard. A step that does not happen prints the labels on
# screen, the window in front, the keyboard and `logcat -d` for the app's tags into the job log
# (OUT_DIR/feat-*.app-log.txt). Notes in OUT_DIR/new-features.tsv and its summary section; the
# files it made are deleted afterwards. Its steps stop at SMOKE_FEATURES_TIME_LIMIT.
#
# Last pass, "Mağaza ekran görüntüleri" (Google Play phone screenshots; cosmetic, never fails the
# run, a problem is a warning): with SAMPLES_DIR/store from scripts/make_store_samples.py, the
# display is set to 1080x1920 at 420 dpi (9:16, as Play recommends), the font scale to 1.0, the light
# theme, and the status bar to System UI's demo mode (12:00, full battery, no notifications). The
# earlier passes' files are deleted from shared storage and from MediaStore's index (the home
# screen lists what MediaStore knows, hidden folders included); 01-home is a SKIP if it still
# shows one. For
# each store language (tr-TR, en-US) the app's data is cleared (no recent files from the earlier
# passes) and its locale set, that language's files are put in Documents (and the earlier
# language's taken away), and `screencap` saves, in OUT_DIR/play-screenshots/<locale>/: 02-word,
# 03-sheet, 04-slides, 05-pdf (each a cold start with a VIEW intent, once the document screen is
# up), 06-pdf-annotate (the PDF's "Write & draw" tool, if it can be reached) and then 01-home (the
# home screen listing those files). The names follow fastlane's phoneScreenshots order. Demo mode,
# the display size and density and the app's locale are put back afterwards. Its notes go to
# OUT_DIR/play-screenshots.tsv and its own summary section; its steps stop at SMOKE_SHOTS_TIME_LIMIT.
#
# Environment: SMOKE_OPEN_TIMEOUT (s, default 60) and SMOKE_BIG_OPEN_TIMEOUT (s, default 180, for
# the samples marked "big" in samples.tsv), SMOKE_OPEN_BUDGET (s, default 15) and
# SMOKE_BIG_OPEN_BUDGET (s, default 45), SMOKE_PSS_BUDGET_MB (default 768) (budgets are whole
# numbers), SMOKE_POLL (s between UI polls, default 1), SMOKE_SETTLE (s, default 6), SMOKE_OCR (1/0, default 1: run text recognition
# on the picture), SMOKE_LOG_IGNORE (extended regex of logcat lines to disregard, for a known
# harmless message), SMOKE_SECOND_PASS (1/0, default 1), SMOKE_TR_LOCALE (default tr-TR),
# SMOKE_TR_FONT_SCALE (default 2.0), SMOKE_TIME_LIMIT (min since the script started, default 34:
# second-pass steps that would start later are skipped, so the CI job stays within its timeout),
# SMOKE_SAVE_PASS (1/0, default 1), SMOKE_SAVE_TIME_LIMIT (min since the script started, default
# SMOKE_TIME_LIMIT + 4: save cases that would start later are skipped, and the whole pass when
# fewer than 4 min are left), SMOKE_RECOVERY_PASS (1/0, default 1), SMOKE_RECOVERY_TIME_LIMIT (min
# since the script started, default SMOKE_SAVE_TIME_LIMIT + 2: recovery cases that would start later
# are skipped, and the whole pass when fewer than 3 min are left), SMOKE_RECOVERY_WAIT (s, default 7:
# the least time between the edit and stopping the app), SMOKE_FEATURES_PASS (1/0, default 1),
# SMOKE_FEATURES_TIME_LIMIT (min since the script started, default SMOKE_RECOVERY_TIME_LIMIT + 4:
# later steps of the new features pass are skipped, and the whole pass when fewer than 3 min are
# left; the file actions pass is skipped from 1 min before it), SMOKE_SHOTS_PASS (1/0, default 1),
# SMOKE_SHOTS_TIME_LIMIT (min since the script started, default SMOKE_FEATURES_TIME_LIMIT + 4: the
# whole pass is skipped when fewer than 3 min are left, later screenshots when it is reached),
# SMOKE_SHOTS_LOCALES (default "tr-TR en-US"), SMOKE_SHOTS_SIZE (default 1080x1920),
# SMOKE_SHOTS_DENSITY (default 420), SMOKE_SHOTS_SETTLE (s after a document is up, default 3),
# SMOKE_SHOTS_OPEN_TIMEOUT (s, default 30).

set -euo pipefail

if [ $# -ne 3 ]; then
    echo "usage: $0 APP.apk SAMPLES_DIR OUT_DIR" >&2
    exit 2
fi
APK=$1
SAMPLES=$2
OUT=$3

PKG=org.mobileofficefree.app
ACTIVITY=$PKG/.MainActivity
# Intent extra that turns the automatic update check off (UpdateConfig.EXTRA_NO_UPDATE_CHECK).
NO_UPDATE_CHECK=$PKG.extra.NO_UPDATE_CHECK
DEVICE_DIR=/sdcard/Download/.mo-smoke
URI_BASE=content://$PKG.files/storage/Download/.mo-smoke
OPEN_TIMEOUT=${SMOKE_OPEN_TIMEOUT:-60}
BIG_OPEN_TIMEOUT=${SMOKE_BIG_OPEN_TIMEOUT:-180}
OPEN_BUDGET=${SMOKE_OPEN_BUDGET:-15}
BIG_OPEN_BUDGET=${SMOKE_BIG_OPEN_BUDGET:-45}
PSS_BUDGET_MB=${SMOKE_PSS_BUDGET_MB:-768}
POLL=${SMOKE_POLL:-1}
SETTLE=${SMOKE_SETTLE:-6}
OCR=${SMOKE_OCR:-1}
LOG_IGNORE=${SMOKE_LOG_IGNORE:-}
SECOND_PASS=${SMOKE_SECOND_PASS:-1}
TR_LOCALE=${SMOKE_TR_LOCALE:-tr-TR}
TR_FONT_SCALE=${SMOKE_TR_FONT_SCALE:-2.0}
TIME_LIMIT=${SMOKE_TIME_LIMIT:-34}
SAVE_PASS=${SMOKE_SAVE_PASS:-1}
SAVE_TIME_LIMIT=${SMOKE_SAVE_TIME_LIMIT:-$((TIME_LIMIT + 4))}
RECOVERY_PASS=${SMOKE_RECOVERY_PASS:-1}
RECOVERY_TIME_LIMIT=${SMOKE_RECOVERY_TIME_LIMIT:-$((SAVE_TIME_LIMIT + 2))}
RECOVERY_WAIT=${SMOKE_RECOVERY_WAIT:-7}
# How long a copy written after a Word edit is waited for (the app copies once the edits have
# paused for one of its 5 s looks, so within about 10 s).
RECOVERY_SETTLE=${SMOKE_RECOVERY_SETTLE:-15}
SHOTS_PASS=${SMOKE_SHOTS_PASS:-1}
FILES_PASS=${SMOKE_FILES_PASS:-1}
FEATURES_PASS=${SMOKE_FEATURES_PASS:-1}
FEATURES_TIME_LIMIT=${SMOKE_FEATURES_TIME_LIMIT:-$((RECOVERY_TIME_LIMIT + 4))}
SHOTS_TIME_LIMIT=${SMOKE_SHOTS_TIME_LIMIT:-$((FEATURES_TIME_LIMIT + 4))}
SHOTS_LOCALES=${SMOKE_SHOTS_LOCALES:-tr-TR en-US}
SHOTS_SIZE=${SMOKE_SHOTS_SIZE:-1080x1920}
SHOTS_DENSITY=${SMOKE_SHOTS_DENSITY:-420}
SHOTS_SETTLE=${SMOKE_SHOTS_SETTLE:-3}
SHOTS_OPEN_TIMEOUT=${SMOKE_SHOTS_OPEN_TIMEOUT:-30}

# What the app says on screen (English and Turkish, android/app/src/main/res/values*/strings.xml).
FAILURE_TEXTS=(
    "Could not open the file" "Dosya açılamadı"                                 # open_failed
    "This file type is not supported yet" "Bu dosya türü henüz desteklenmiyor"  # unsupported_file
    "The app closed unexpectedly" "Uygulama beklenmedik şekilde kapandı"        # crash_title
)
NOTICE_TEXTS=("opens in an upcoming version" "gelecek sürümde açılacak")       # coming_soon
BACK_LABELS=("Back" "Geri")                                                     # back
IMPORT_NOTES=("Import notes" "İçe aktarma notları")                             # import_notes
OCR_LABELS=("Recognise text" "Metni tanı")                                      # ocr
OCR_WORKING=("Reading the text on the phone" "Metin telefonda okunuyor")        # ocr_working
OCR_DONE=("No text was found" "Metin bulunamadı" "Recognised on the phone" "Telefonda tanındı")
# Home screen texts that tell which language the app shows (settings, home_title, search_files,
# recently_opened).
HOME_TR=("Ayarlar" "Belgeler" "Dosya adında ara" "Son açılanlar")
HOME_EN=("Settings" "Documents" "Search file names" "Recently opened")
# The save pass (save, saved, edit, tool_keyboard, save_failed, save_over_incomplete, save_over_truncated).
SAVE_LABELS=("Save" "Kaydet")
# The unsaved-changes question every editor asks on leaving (UnsavedChangesDialog: save_as,
# leave_discard, leave_stay; "Save" is SAVE_LABELS). Matched exactly, so "Save as…" is not "Save".
SAVE_AS_LABELS=("Save as…" "Farklı kaydet…")
LEAVE_DISCARD_LABELS=("Exit without saving" "Kaydetmeden çık")
LEAVE_STAY_LABELS=("Keep editing" "Vazgeç")
SAVED_TEXTS=("Saved" "Kaydedildi")
EDIT_LABELS=("Edit" "Düzenle")
KEYBOARD_LABELS=("Keyboard" "Klavye")
SAVE_PROBLEM_TEXTS=("Could not save" "Kaydedilemedi" "Not saved:" "Kaydedilmedi:")
# The slide editing bar's new text box and its dialog's button (slide_add_text, apply).
TEXT_BOX_LABELS=("Text box" "Metin kutusu")
APPLY_LABELS=("Apply" "Uygula")
# The PDF screen's form tool, two tools that are always on screen at the start of its tool bar
# (to find the bar to swipe), and the reason a PDF without a readable page does not open
# (form_fill; pages, reading; pdf_no_pages).
FORM_FILL_LABELS=("Fill in form" "Formu doldur")
# The black-out sheet (redact, redact_title, redact_scan_images, redact_find, redact_apply,
# redact_apply_short): the sheet is taller than half the screen, so its lower controls are
# reached by dragging it up (sheet_reveal).
REDACT_LABELS=("Black out" "Karart")
REDACT_TITLES=("Black out personal data" "Kişisel bilgileri karart")
REDACT_OCR_LABELS=("Also recognise text in pictures (OCR)" "Resimlerdeki yazıları da tara (OCR)")
REDACT_FIND_LABELS=("Find and mark" "Bul ve işaretle")
REDACT_APPLY_LABELS=("Black out for good" "Kalıcı olarak karart")
REDACT_CONFIRM_LABELS=("Black out" "Karart")
# The word under the black-out box of the scanned sample (scripts/make_smoke_samples.py).
REDACT_WORD="GIZLI-4815"
TOOLBAR_LABELS=("Pages" "Sayfalar" "Reading" "Okuma")
NO_PAGES_TEXTS=("no page of this PDF could be read" "hiçbir sayfası okunamadı")
# The app's logcat tag for Word, slide and PDF saves (SAVE_LOG_TAG in PagedViewModel.kt).
SAVE_LOG_TAG=BadoSave
# The recovery pass: the prompt's title and buttons (recovery_title, recovery_restore,
# recovery_discard), the viewer's search and its "no match" (search, no_matches), and the app's
# logcat tag for recovery copies (RECOVERY_LOG_TAG in Recovery.kt).
RECOVERY_TITLES=("Unsaved changes found" "Kaydedilmemiş değişiklikler bulundu")
RESTORE_LABELS=("Restore" "Geri yükle")
DISCARD_LABELS=("Discard" "Sil")
SEARCH_LABELS=("Search" "Ara")
NO_MATCH_TEXTS=("None" "Yok")
# The PDF form sheet's "Cancel" (cancel), to close it after the restored field was read.
CANCEL_LABELS=("Cancel" "İptal")
RECOVERY_LOG_TAG=BadoRecovery
# The new-workbook case: the "New" menu's entry (new_spreadsheet) and the home screen's card for a
# new workbook's recovery copy (recovery_new_title; its buttons are RESTORE_LABELS / DISCARD_LABELS).
NEW_SHEET_LABELS=("New spreadsheet" "Yeni tablo")
UNSAVED_NEW_TITLES=("Unsaved new workbook" "Kaydedilmemiş yeni çalışma kitabı")
# The PDF screen's drawing tool (annotate), for the last store screenshot.
ANNOTATE_LABELS=("Write & draw" "Yaz ve çiz")
# What is typed: ASCII, as `input text` sends it; the cell gets a number.
TYPED_WORD=Smoke42
TYPED_NUMBER=4242

# Logcat lines from the app's own process that mean a crash or a build that R8 broke.
PID_PATTERNS='FATAL EXCEPTION|JNI DETECTED ERROR|UnsatisfiedLinkError|ClassNotFoundException|NoClassDefFoundError|NoSuchMethodError|NoSuchFieldError|ExceptionInInitializerError|AbstractMethodError|VerifyError|Fatal signal|Abort message'
# Lines any process prints about the app (the system server reports ANRs, debuggerd native crashes).
PKG_RE='org\.mobileofficefree\.app'
GLOBAL_PATTERNS="Process: $PKG_RE, PID|ANR in $PKG_RE|>>> $PKG_RE <<<"

mkdir -p "$OUT"
OUT=$(cd "$OUT" && pwd)
LOGCAT="$OUT/logcat.txt"
METRICS="$OUT/metrics.tsv"
RESULTS=()
RESULTS_TR=()
RESULTS_SAVE=()
RESULTS_RECOVERY=()
FAILED=0
SLOW=0
SLOW_TR=0
SLOW_SAVE=0
SLOW_RECOVERY=0
# The result of the last record() call.
LAST_RESULT=""
# 1: en-US as the emulator comes; 2: tr-TR, font scale 2.0, dark (second_pass); 3: saving (save_pass);
# 4: recovery (recovery_pass).
PASS=1
# How the file name is looked for in the title bar (ui_query mode).
TITLE_MODE=exact
RUN_STARTED=$(date +%s)

log() { printf '[smoke %s] %s\n' "$(date +%H:%M:%S)" "$*"; }

now_ms() { date +%s%3N; }
seconds() { awk -v ms="$1" 'BEGIN { printf "%.1f", ms / 1000 }'; }
megabytes() { awk -v kb="$1" 'BEGIN { printf "%.0f", kb / 1024 }'; }

# stdin from /dev/null: "adb shell" would otherwise swallow the rest of a while-read loop's input.
sh_adb() { timeout 90 adb shell "$@" < /dev/null; }

# --------------------------------------------------------------------------------------------
# UI tree helpers (uiautomator dump of the active window, read with Python on the host)

ui_dump() {  # ui_dump FILE: the active window's UI tree, or an empty file if uiautomator failed
    local file=$1
    : > "$file"
    for _ in 1 2 3; do
        sh_adb rm -f /sdcard/mo-smoke-window.xml > /dev/null 2>&1 || true
        if sh_adb uiautomator dump /sdcard/mo-smoke-window.xml > /dev/null 2>&1 &&
            timeout 30 adb exec-out cat /sdcard/mo-smoke-window.xml > "$file" 2> /dev/null < /dev/null &&
            grep -q '<hierarchy' "$file"; then
            return 0
        fi
        : > "$file"
        sleep 1
    done
    return 1
}

# ui_query FILE MODE LABEL...: MODE "contains" (a node's text or content-desc contains a label),
# "exact" (equals a label, or one comma-separated part of a merged node does), "title" (like exact,
# Unicode-normalised, and a value cut with "…" matches when what is left is a prefix of a label
# at least 6 characters long, or the whole label if shorter), "center" (prints "x y" of the first
# node containing a label), "center-exact" (the same for the first node matching like "exact"),
# "enabled" / "center-enabled" (like "exact" / "center-exact", skipping nodes that are, or sit in,
# a disabled control: the slide bar keeps a greyed-out Save), "show" (prints every value containing a label), "field-center" / "field-text" (no labels: "x y"
# or the text of the first text field, class EditText, on screen), "picker-save" / "picker-name"
# (no labels: "x y" of the system file picker's enabled save button, its android:id/button1 or a
# button reading "Save" in any case, or the text of its file name field), "after-field" (no labels:
# the first non-empty text after the first text field, outside it: the viewer's search counter),
# "checked" (prints "true" or "false": the state of the first node containing a label, or of the
# checkable control it sits in; status 1 if there is none), "selected" (prints "true" or "false":
# whether the first node containing a label, or the clickable control it sits in, is selected: a
# BadoChip is selectable, not checkable), "bounds" (prints "x1 y1 x2 y2" of the first node
# containing a label, as on screen).
# Exit status 0 when found.
ui_query() {
    python3 - "$@" << 'PY'
import re
import sys
import unicodedata
import xml.etree.ElementTree as ET


def center(node):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "[0,0][0,0]")))
    return f"{(x1 + x2) // 2} {(y1 + y2) // 2}"


def title_hit(value, labels):
    value = unicodedata.normalize("NFC", value).strip()
    for label in (unicodedata.normalize("NFC", l) for l in labels):
        if value == label:
            return True
        if "…" in value or value.endswith("..."):
            prefix = value.split("…")[0].removesuffix("...").rstrip()
            if len(prefix) >= min(6, len(label)) and label.startswith(prefix):
                return True
    return False


path, mode, labels = sys.argv[1], sys.argv[2], sys.argv[3:]
found = False
try:
    root = ET.parse(path).getroot()
except (ET.ParseError, OSError):
    sys.exit(1)
nodes = list(root.iter("node"))
parents = {child: parent for parent in root.iter() for child in parent}


def disabled(node):
    while node is not None:
        if node.get("enabled") == "false":
            return True
        node = parents.get(node)
    return False


if mode in ("picker-save", "picker-name"):
    mine = [n for n in nodes if "documentsui" in n.get("package", "")]
    if mode == "picker-name":
        for node in mine:
            if node.get("class", "").endswith("EditText"):
                print(node.get("text") or "")
                sys.exit(0)
        sys.exit(1)
    for pick in (lambda n: n.get("resource-id", "").endswith(":id/button1"),
                 lambda n: (n.get("text") or "").strip().casefold() == "save"):
        for node in mine:
            if pick(node) and not disabled(node):
                print(center(node))
                sys.exit(0)
    sys.exit(1)
if mode == "after-field":
    field = next((n for n in nodes if n.get("class", "").endswith("EditText")), None)
    if field is None:
        sys.exit(1)
    inside = set(field.iter())
    passed = False
    for node in nodes:
        if node is field:
            passed = True
        elif passed and node not in inside and (node.get("text") or "").strip():
            print((node.get("text") or "").strip())
            sys.exit(0)
    sys.exit(1)
if mode == "checked":
    for node in nodes:
        if any(l in (node.get("text") or "") or l in (node.get("content-desc") or "") for l in labels):
            at = node
            while at is not None and at.get("checkable") != "true":
                at = parents.get(at)
            if at is None:
                sys.exit(1)
            print(at.get("checked", "false"))
            sys.exit(0)
    sys.exit(1)
if mode in ("selected", "bounds"):
    for node in nodes:
        if any(l in (node.get("text") or "") or l in (node.get("content-desc") or "") for l in labels):
            if mode == "bounds":
                print(" ".join(re.findall(r"\d+", node.get("bounds", "[0,0][0,0]"))))
                sys.exit(0)
            at = node
            while at is not None and at.get("selected") != "true" and at.get("clickable") != "true":
                at = parents.get(at)
            print("true" if at is not None and at.get("selected") == "true" else "false")
            sys.exit(0)
    sys.exit(1)
if mode in ("field-center", "field-text"):
    for node in nodes:
        if node.get("class", "").endswith("EditText"):
            print(center(node) if mode == "field-center" else node.get("text") or "")
            sys.exit(0)
    sys.exit(1)
for node in nodes:
    for value in (node.get("text") or "", node.get("content-desc") or ""):
        if not value:
            continue
        if mode in ("enabled", "center-enabled") and disabled(node):
            continue
        if mode in ("exact", "center-exact", "enabled", "center-enabled"):
            hit = any(value == l or l in [p.strip() for p in value.split(",")] for l in labels)
        elif mode == "title":
            hit = any(title_hit(p, labels) for p in [value] + value.split(","))
        else:
            hit = any(l in value for l in labels)
        if hit:
            if mode == "show":
                print(value[:300])
                found = True
                continue
            if mode in ("center", "center-exact", "center-enabled"):
                print(center(node))
            sys.exit(0)
sys.exit(0 if found else 1)
PY
}

# --------------------------------------------------------------------------------------------
# Process and logcat checks

alive() { [ -n "$(sh_adb pidof "$PKG" 2> /dev/null | tr -d '\r')" ]; }

log_mark() { sleep 1; wc -l < "$LOGCAT" | tr -d ' '; }

# check_logs STEP MARK: scans the logcat lines written since MARK; prints offenders, returns 1.
check_logs() {
    local step=$1 mark=$2 slice="$OUT/$1.logcat.txt" pids bad
    sleep 1
    tail -n +"$((mark + 1))" "$LOGCAT" > "$slice" || true
    # The app's processes during this step: started ones (ActivityManager) and the live one.
    pids=$( {
        grep -oE "Start proc [0-9]+:$PKG_RE/" "$slice" | grep -oE '[0-9]+' || true
        sh_adb pidof "$PKG" 2> /dev/null | tr -d '\r' | tr ' ' '\n' || true
    } | sort -u | tr '\n' ' ')
    bad=$( {
        if [ -n "${pids// /}" ]; then
            awk -v pids="$pids" 'BEGIN { n = split(pids, p, " "); for (i = 1; i <= n; i++) want[p[i]] = 1 } ($3 in want)' "$slice" |
                grep -E "$PID_PATTERNS" || true
        fi
        grep -E "$GLOBAL_PATTERNS" "$slice" || true
    } | { if [ -n "$LOG_IGNORE" ]; then grep -vE "$LOG_IGNORE" || true; else cat; fi; })
    if [ -n "$bad" ]; then
        echo "::group::logcat problems in step $step (app pids: ${pids:-none})"
        echo "$bad"
        echo "--- logcat of the step around them ---"
        grep -E -A40 "$PID_PATTERNS|$GLOBAL_PATTERNS" "$slice" | head -200 || true
        echo "::endgroup::"
        return 1
    fi
    return 0
}

# --------------------------------------------------------------------------------------------
# Measurements. A step fills the M_* variables it measured; record() writes them to the summary
# table and metrics.tsv, checks the soft budgets and clears them for the next step.

M_FIELDS=(M_SIZE M_BYTES M_STATE M_TOTAL M_WAIT M_SEEN_LOW M_SEEN M_BUDGET M_PSS M_JAVA M_NATIVE M_GRAPHICS)
# Their columns in metrics.tsv, after "step" and "result".
M_COLUMNS=(size_class file_bytes launch_state am_total_ms am_wait_ms visible_after_ms visible_by_ms open_budget_s
    pss_kb java_heap_kb native_heap_kb graphics_kb)
metrics_clear() { local v; for v in "${M_FIELDS[@]}"; do printf -v "$v" '%s' ""; done; }
metrics_clear

# am_times FILE: M_STATE, M_TOTAL and M_WAIT from the output of `am start -W`.
am_times() {
    M_STATE=$(sed -n 's/^LaunchState: *\([A-Z_]*\).*/\1/p' "$1" | head -1)
    M_TOTAL=$(sed -n 's/^TotalTime: *\([0-9][0-9]*\).*/\1/p' "$1" | head -1)
    M_WAIT=$(sed -n 's/^WaitTime: *\([0-9][0-9]*\).*/\1/p' "$1" | head -1)
}

# measure_memory STEP: M_PSS (TOTAL PSS) and the Java heap, native heap and graphics lines of
# the app summary, all in kB, from `dumpsys meminfo`; kept as STEP.meminfo.txt.
measure_memory() {
    local file="$OUT/$1.meminfo.txt"
    sh_adb dumpsys meminfo "$PKG" > "$file" 2>&1 || true
    M_PSS=$(sed -n 's/.*TOTAL PSS: *\([0-9][0-9]*\).*/\1/p' "$file" | head -1)
    # Older layouts have no "TOTAL PSS:" line; the first column of the TOTAL row is the PSS.
    [ -n "$M_PSS" ] || M_PSS=$(awk '$1 == "TOTAL" && $2 ~ /^[0-9]+$/ { print $2; exit }' "$file")
    M_JAVA=$(sed -n 's/^ *Java Heap: *\([0-9][0-9]*\).*/\1/p' "$file" | head -1)
    M_NATIVE=$(sed -n 's/^ *Native Heap: *\([0-9][0-9]*\).*/\1/p' "$file" | head -1)
    M_GRAPHICS=$(sed -n 's/^ *Graphics: *\([0-9][0-9]*\).*/\1/p' "$file" | head -1)
}

count_slow() {
    case "$PASS" in
        1) SLOW=$((SLOW + 1)) ;;
        2) SLOW_TR=$((SLOW_TR + 1)) ;;
        3) SLOW_SAVE=$((SLOW_SAVE + 1)) ;;
        *) SLOW_RECOVERY=$((SLOW_RECOVERY + 1)) ;;
    esac
}

record() {  # record STEP RESULT DETAIL
    local step=$1 result=$2 detail=$3 start="" visible="" pss=""
    if [ -n "$M_TOTAL" ]; then start="$M_TOTAL ms"; fi
    if [ -n "$M_SEEN" ] && [ -n "$M_SEEN_LOW" ]; then
        visible="$(seconds "$M_SEEN_LOW")–$(seconds "$M_SEEN") s"
    elif [ -n "$M_SEEN" ]; then
        visible="≤ $(seconds "$M_SEEN") s"
    fi
    if [ -n "$M_PSS" ]; then pss="$(megabytes "$M_PSS") MB"; fi
    if [ "$result" = PASS ] && [ -n "$M_SEEN" ] && [ -n "$M_BUDGET" ] && [ "$M_SEEN" -gt $((M_BUDGET * 1000)) ]; then
        count_slow
        visible="$visible ⚠"
        echo "::warning title=Slow open on the emulator: $step::visible after $(seconds "$M_SEEN") s, over the soft budget of $M_BUDGET s"
    fi
    if [ "$result" = PASS ] && [ -n "$M_PSS" ] && [ "$M_PSS" -gt $((PSS_BUDGET_MB * 1024)) ]; then
        count_slow
        pss="$pss ⚠"
        echo "::warning title=Large memory use on the emulator: $step::TOTAL PSS $(megabytes "$M_PSS") MB, over the soft budget of $PSS_BUDGET_MB MB"
    fi
    case "$PASS" in
        1) RESULTS+=("| $step | $result | $start | $visible | $pss | ${detail//|//} |") ;;
        2) RESULTS_TR+=("| $step | $result | $start | $visible | $pss | ${detail//|//} |") ;;
        3) RESULTS_SAVE+=("| $step | $result | $start | $visible | $pss | ${detail//|//} |") ;;
        *) RESULTS_RECOVERY+=("| $step | $result | $start | $visible | $pss | ${detail//|//} |") ;;
    esac
    LAST_RESULT=$result
    if [ -n "$M_TOTAL$M_SEEN$M_PSS" ]; then
        local v row=("$step" "$result")
        for v in "${M_FIELDS[@]}"; do row+=("${!v}"); done
        (IFS=$'\t'; printf '%s\n' "${row[*]}") >> "$METRICS"
    fi
    metrics_clear
    if [ "$result" = "FAIL" ]; then
        FAILED=$((FAILED + 1))
        echo "::error title=Emulator smoke test: $step::$detail"
    fi
    log "$step: $result - $detail${start:+ [am start $start]}${visible:+ [visible $visible]}${pss:+ [PSS $pss]}"
}

screenshot() { timeout 30 adb exec-out screencap -p > "$OUT/$1.png" 2> /dev/null < /dev/null || true; }

# After a crash the next start shows the "app closed unexpectedly" dialog once; start once to
# clear it so it does not hide the next document.
clear_crash_report() {
    sh_adb am force-stop "$PKG" || true
    sh_adb am start -W -n "$ACTIVITY" > /dev/null 2>&1 || true
    sleep 3
    sh_adb am force-stop "$PKG" || true
}

# --------------------------------------------------------------------------------------------
# Steps

# uri_encode NAME: NAME as one percent-encoded path segment (UTF-8), the way FileProvider
# writes it; ASCII letters, digits and "-_.~" stay as they are.
uri_encode() { python3 -c 'import sys, urllib.parse; print(urllib.parse.quote(sys.argv[1], safe=""))' "$1"; }

# open_document NAME MIME ROUTE EXPECT SIZE [STEP]: cold start with a VIEW intent for one sample;
# SIZE "big" gives it the longer timeout and the larger time budget. STEP names the output files
# (default: from NAME).
open_document() {
    local name=$1 mime=$2 route=$3 expect=$4 size=${5:-small}
    local base="${name%.*}"
    local step="${6:-open-${base#mo-smoke-}}" uri
    uri="$URI_BASE/$(uri_encode "$name")"
    local xml="$OUT/$step.window.xml" mark started output deadline outcome="" detail="" notes_dismissed=0
    local open_timeout=$OPEN_TIMEOUT budget=$OPEN_BUDGET t0 dump_start last_miss="" seen=""
    if [ "$size" = big ]; then
        open_timeout=$BIG_OPEN_TIMEOUT
        budget=$BIG_OPEN_BUDGET
    fi
    sh_adb am force-stop "$PKG" || true
    mark=$(log_mark)
    started=$(date +%s)
    t0=$(now_ms)
    if [ "$route" = filter ]; then
        # Implicit, limited to the app: the manifest's intent filter has to accept the type.
        output=$(sh_adb am start -W -a android.intent.action.VIEW -d "$uri" -t "$mime" -p "$PKG" 2>&1 || true)
    else
        output=$(sh_adb am start -W -a android.intent.action.VIEW -d "$uri" -t "$mime" -n "$ACTIVITY" 2>&1 || true)
    fi
    echo "$output" > "$OUT/$step.am.txt"
    am_times "$OUT/$step.am.txt"
    M_SIZE=$size
    M_BYTES=$(stat -c %s "$SAMPLES/$name" 2> /dev/null || true)
    M_BUDGET=$budget
    if grep -qE '^Error|Exception|unable to resolve' <<< "$output"; then
        outcome=FAIL
        detail="the intent did not start the app: $(grep -m1 -E 'Error|Exception|unable' <<< "$output")"
    fi
    deadline=$((started + open_timeout))
    while [ -z "$outcome" ]; do
        if ! alive; then
            outcome=FAIL
            detail="the app process died while opening"
            break
        fi
        dump_start=$(now_ms)
        if ui_dump "$xml"; then
            if ui_query "$xml" contains "${FAILURE_TEXTS[@]}"; then
                outcome=FAIL
                detail="the app reported a problem on screen: $(ui_query "$xml" show "${FAILURE_TEXTS[@]}" | head -3 | tr '\n' ' ')"
                break
            fi
            if ui_query "$xml" exact "${BACK_LABELS[@]}" && ui_query "$xml" "$TITLE_MODE" "$base" "$name"; then
                outcome=PASS
                [ -n "$seen" ] || seen=$(($(now_ms) - t0))
                detail="document screen \"$base\" shown after $(($(date +%s) - started)) s"
                if [ "$PASS" = 2 ] && ! ui_query "$xml" exact "Geri"; then
                    outcome=FAIL
                    detail="$detail, but not in Turkish (no \"Geri\"): the $TR_LOCALE locale did not reach the app"
                fi
                break
            fi
            if [ "$expect" = viewer-or-notice ] && ui_query "$xml" contains "${NOTICE_TEXTS[@]}"; then
                outcome=PASS
                detail="the app announced the format as upcoming (no viewer yet)"
                break
            fi
            # Import notes are shown over the document after it opened: read them away once.
            if [ "$notes_dismissed" = 0 ] && ui_query "$xml" exact "${IMPORT_NOTES[@]}"; then
                # The document is open under them: this is when it became visible.
                seen=$(($(now_ms) - t0))
                log "$step: import notes shown, dismissing them"
                sh_adb input keyevent KEYCODE_BACK || true
                notes_dismissed=1
            elif [ -z "$seen" ]; then
                last_miss=$((dump_start - t0))
            fi
        fi
        if [ "$(date +%s)" -ge "$deadline" ]; then
            outcome=FAIL
            detail="no document screen for \"$base\" within $open_timeout s (on screen: $(ui_labels "$xml"); see $step.png / $step.window.xml)"
            break
        fi
        sleep "$POLL"
    done
    if [ "$outcome" = PASS ] && [ -n "$seen" ]; then
        M_SEEN=$seen
        # Before the first dump nothing was seen: the activity's first frame is the lower bound.
        M_SEEN_LOW=${last_miss:-$M_TOTAL}
    fi
    if [ "$outcome" = PASS ]; then
        # Pages render and engines keep working after the first frame: give a late crash time.
        sleep "$SETTLE"
        if ! alive; then
            outcome=FAIL
            detail="the app process died within $SETTLE s after the document appeared"
        else
            measure_memory "$step"
        fi
    fi
    screenshot "$step"
    if ! check_logs "$step" "$mark"; then
        outcome=FAIL
        detail="${detail}; crash signals in logcat (see the log above and $step.logcat.txt)"
    fi
    record "$step" "$outcome" "$detail"
    if [ "$outcome" = PASS ] && [ "$name" = mo-smoke-png.png ] && [ "$OCR" = 1 ] && [ "$PASS" = 1 ]; then
        recognise_text
    fi
    if [ "$outcome" = PASS ] && [ "$name" = mo-smoke-pdf-base14.pdf ] && [ "$PASS" = 1 ]; then
        check_pdf_letters "$step"
    fi
    if [ "$outcome" = FAIL ]; then clear_crash_report; fi
}

# colour_pixels PNG: "RED BLUE RED_X RED_Y BLUE_X BLUE_Y", the number of pure red and pure blue
# pixels in a screenshot (8-bit RGB or RGBA, not interlaced, as screencap writes it) and the middle
# of each colour (0 0 for none); status 1 if it cannot be read.
colour_pixels() {
    python3 - "$1" << 'PY'
import struct, sys, zlib
try:
    data = open(sys.argv[1], "rb").read()
    assert data[:8] == b"\x89PNG\r\n\x1a\n"
    pos, idat = 8, b""
    while pos < len(data):
        length, kind = struct.unpack(">I4s", data[pos:pos + 8])
        body = data[pos + 8:pos + 8 + length]
        if kind == b"IHDR":
            width, height, depth, ctype, _, _, interlace = struct.unpack(">IIBBBBB", body)
            assert depth == 8 and ctype in (2, 6) and not interlace
            bpp = 3 if ctype == 2 else 4
        elif kind == b"IDAT":
            idat += body
        pos += 12 + length
    raw = zlib.decompress(idat)
except Exception:
    sys.exit(1)
stride = width * bpp
prev = bytearray(stride)
red = blue = i = 0
places = [0, 0, 0, 0]
for y in range(height):
    f, line = raw[i], bytearray(raw[i + 1:i + 1 + stride])
    i += 1 + stride
    if f:
        for x in range(stride):
            a = line[x - bpp] if x >= bpp else 0
            b = prev[x]
            c = prev[x - bpp] if x >= bpp else 0
            if f == 1:
                line[x] = (line[x] + a) & 255
            elif f == 2:
                line[x] = (line[x] + b) & 255
            elif f == 3:
                line[x] = (line[x] + (a + b) // 2) & 255
            else:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                line[x] = (line[x] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
    for x in range(0, stride, bpp):
        r, g, bl = line[x], line[x + 1], line[x + 2]
        if r > 190 and g < 70 and bl < 70:
            red += 1
            places[0] += x // bpp
            places[1] += y
        elif bl > 190 and r < 70 and g < 70:
            blue += 1
            places[2] += x // bpp
            places[3] += y
    prev = line
print(red, blue, *(total // max(count, 1) for total, count in zip(places, (red, red, blue, blue))))
PY
}

# Letters of fonts a PDF names without embedding (mo-smoke-pdf-base14.pdf, see
# make_smoke_samples.py): Android's renderer has no Ğ ğ İ Ş ş in its built-in Helvetica, so the
# app shows such a file from a copy with a stand-in font (rust/mo-pdf/src/standin.rs). The letters
# it would lose are pure red on the page, a control line it always draws pure blue: in the open
# step's screenshot the red pixels must be at least a third of the blue ones. Too little blue (the
# page not drawn, or not where the screenshot sees it) is a SKIP.
check_pdf_letters() {
    local step=pdf-base14-letters counts red blue
    if ! counts=$(colour_pixels "$OUT/$1.png"); then
        record "$step" SKIP "the screenshot $1.png could not be read"
        return
    fi
    read -r red blue _ <<< "$counts"
    if [ "$blue" -lt 500 ]; then
        record "$step" SKIP "the control letters are not in $1.png ($blue blue pixels): the page was not drawn"
    elif [ $((red * 3)) -lt "$blue" ]; then
        record "$step" FAIL "Ğ ğ İ Ş ş of a non-embedded Helvetica are missing on screen ($red red pixels for $blue blue control ones; see $1.png)"
    else
        record "$step" PASS "Ğ ğ İ Ş ş of a non-embedded Helvetica drawn ($red red pixels, $blue blue control ones)"
    fi
}

# Text recognition on the open picture: loads Tesseract's JNI library and its Java classes.
recognise_text() {
    local step=ocr-png xml="$OUT/ocr-png.window.xml" mark at deadline outcome="" detail=""
    ui_dump "$xml" || true
    if ! at=$(ui_query "$xml" center "${OCR_LABELS[@]}"); then
        record "$step" SKIP "no \"Recognise text\" button found on the picture screen"
        return
    fi
    mark=$(log_mark)
    # shellcheck disable=SC2086  # "x y"
    sh_adb input tap $at
    deadline=$(($(date +%s) + 90))
    while [ -z "$outcome" ]; do
        sleep 3
        if ! alive; then
            outcome=FAIL
            detail="the app process died during text recognition"
        elif ui_dump "$xml"; then
            if ui_query "$xml" contains "${FAILURE_TEXTS[@]}"; then
                outcome=FAIL
                detail="text recognition reported an error on screen"
            elif ui_query "$xml" contains "${OCR_DONE[@]}"; then
                outcome=PASS
                detail="text recognition finished"
            elif ! ui_query "$xml" contains "${OCR_WORKING[@]}" && [ "$(date +%s)" -ge "$deadline" ]; then
                outcome=FAIL
                detail="text recognition showed no result within 90 s"
            fi
        fi
        if [ -z "$outcome" ] && [ "$(date +%s)" -ge "$((deadline + 60))" ]; then
            outcome=FAIL
            detail="text recognition still running after 150 s"
        fi
    done
    screenshot "$step"
    if ! check_logs "$step" "$mark"; then
        outcome=FAIL
        detail="${detail}; crash signals in logcat"
    fi
    record "$step" "$outcome" "$detail"
}

# launch_home STEP: cold start of the home screen (the app's launcher entry).
launch_home() {
    local step=$1 xml="$OUT/$1.window.xml" mark started poll_start last_miss="" outcome=FAIL
    local detail="the main screen did not come up within 30 s"
    sh_adb am force-stop "$PKG" || true
    mark=$(log_mark)
    started=$(now_ms)
    # The extra turns the app's automatic update check off (docs/adr/0007; honoured only while
    # USB debugging is on). The check also never runs in the first hour after the first start,
    # which covers the passes that clear the app's data (`pm clear`).
    sh_adb am start -W -n "$ACTIVITY" --ez "$NO_UPDATE_CHECK" true > "$OUT/$step.am.txt" 2>&1 || true
    am_times "$OUT/$step.am.txt"
    M_BUDGET=$OPEN_BUDGET
    while [ $(($(now_ms) - started)) -lt 30000 ]; do
        sleep "$POLL"
        alive || { detail="the app process died at start"; break; }
        poll_start=$(now_ms)
        if sh_adb dumpsys window 2> /dev/null | grep -E 'mCurrentFocus|mFocusedApp' | grep -q "$PKG"; then
            outcome=PASS
            M_SEEN=$(($(now_ms) - started))
            M_SEEN_LOW=${last_miss:-$M_TOTAL}
            detail="main screen focused after $(seconds "$M_SEEN") s"
            break
        fi
        last_miss=$((poll_start - started))
    done
    if [ "$outcome" = PASS ]; then
        sleep "$SETTLE"
        if alive; then
            measure_memory "$step"
        else
            outcome=FAIL
            detail="the app process died within $SETTLE s after start"
        fi
        if ui_dump "$xml" && ui_query "$xml" contains "${FAILURE_TEXTS[@]}"; then
            outcome=FAIL
            detail="the main screen shows a problem message"
        fi
    fi
    screenshot "$step"
    check_logs "$step" "$mark" || { outcome=FAIL; detail="${detail}; crash signals in logcat"; }
    record "$step" "$outcome" "$detail"
}

# --------------------------------------------------------------------------------------------
# Second pass: tr-TR, font scale 2.0, dark theme

ORIG_FONT_SCALE=""
ORIG_NIGHT=""
ORIG_LOCALES=""
DEVICE_CHANGED=0
PASS2_STARTED=""
PASS2_ENDED=""

# The app's own locales ("" when it follows the system), from `cmd locale get-app-locales`,
# which prints "Locales for PKG for user 0 are [tr-TR]".
app_locales() {
    sh_adb cmd locale get-app-locales "$PKG" 2> /dev/null | tr -d '\r' | sed -n 's/.*are \[\(.*\)\].*/\1/p' | head -1 || true
}

night_mode() { sh_adb cmd uimode night 2> /dev/null | tr -d '\r' | sed -n 's/^Night mode: *//p' | head -1 || true; }

font_scale() { sh_adb settings get system font_scale 2> /dev/null | tr -d '\r' || true; }

# Puts the font scale, night mode and the app's locales back as they were before the second pass.
restore_device() {
    [ "$DEVICE_CHANGED" = 1 ] || return 0
    DEVICE_CHANGED=0
    log "restoring font scale ${ORIG_FONT_SCALE:-1.0}, night mode ${ORIG_NIGHT:-no}, app locales [${ORIG_LOCALES}]"
    case "$ORIG_FONT_SCALE" in
        "" | null) sh_adb settings put system font_scale 1.0 || true ;;
        *) sh_adb settings put system font_scale "$ORIG_FONT_SCALE" || true ;;
    esac
    case "$ORIG_NIGHT" in
        yes | no | auto) sh_adb cmd uimode night "$ORIG_NIGHT" > /dev/null || true ;;
        *) sh_adb cmd uimode night no > /dev/null || true ;;
    esac
    if [ -n "$ORIG_LOCALES" ]; then
        sh_adb cmd locale set-app-locales "$PKG" --locales "$ORIG_LOCALES" || true
    else
        # Without --locales the app follows the system language again.
        sh_adb cmd locale set-app-locales "$PKG" || true
    fi
}

# The language check of the home screen at the start of the pass (the documents check "Geri").
check_home_language() {
    local xml="$OUT/tr-launch.window.xml"
    if [ ! -s "$xml" ]; then
        record tr-language SKIP "no UI tree of the home screen to check the language on"
    elif ui_query "$xml" contains "${HOME_TR[@]}"; then
        record tr-language PASS "home screen in Turkish: $(ui_query "$xml" show "${HOME_TR[@]}" | head -2 | tr '\n' ' ')"
    elif ui_query "$xml" contains "${HOME_EN[@]}"; then
        record tr-language FAIL "home screen still in English with app locales [$(app_locales)]: $(ui_query "$xml" show "${HOME_EN[@]}" | head -2 | tr '\n' ' ')"
    else
        record tr-language SKIP "neither the Turkish nor the English home screen texts found (see tr-launch.png)"
    fi
}

second_pass() {
    local list="$SAMPLES/samples-tr.tsv" elapsed name mime route expect size step got_scale got_night got_locales problems=""
    PASS=2
    TITLE_MODE=title
    METRICS="$OUT/metrics-tr.tsv"
    (IFS=$'\t'; columns=(step result "${M_COLUMNS[@]}"); printf '%s\n' "${columns[*]}") > "$METRICS"
    PASS2_STARTED=$(date +%s)
    elapsed=$(((PASS2_STARTED - RUN_STARTED) / 60))
    if [ ! -s "$list" ]; then
        record tr-setup SKIP "no samples-tr.tsv in $SAMPLES"
        return
    fi
    if [ "$elapsed" -ge $((TIME_LIMIT - 6)) ]; then
        echo "::warning title=Emulator smoke test: second pass skipped::the first pass took $elapsed min (limit $TIME_LIMIT min)"
        record tr-setup SKIP "skipped: the first pass took $elapsed min, too close to the $TIME_LIMIT min limit"
        return
    fi
    log "second pass: $TR_LOCALE, font scale $TR_FONT_SCALE, dark theme"
    # Names with Turkish letters and spaces: adb's sync protocol takes them as they are.
    while IFS=$'\t' read -r name _ <&3; do
        timeout 60 adb push "$SAMPLES/$name" "$DEVICE_DIR/$name" > /dev/null < /dev/null
    done 3< "$list"
    sh_adb ls -la "$DEVICE_DIR"

    ORIG_FONT_SCALE=$(font_scale)
    ORIG_NIGHT=$(night_mode)
    ORIG_LOCALES=$(app_locales)
    DEVICE_CHANGED=1
    sh_adb am force-stop "$PKG" || true
    sh_adb cmd locale set-app-locales "$PKG" --locales "$TR_LOCALE" || true
    sh_adb settings put system font_scale "$TR_FONT_SCALE" || true
    sh_adb cmd uimode night yes > /dev/null || true
    # The system redraws in the dark theme and the new configuration reaches every process.
    sleep 5
    got_scale=$(font_scale)
    got_night=$(night_mode)
    got_locales=$(app_locales)
    [[ "$got_locales" == *"${TR_LOCALE%%-*}"* ]] || problems+=" app locales are [$got_locales], not [$TR_LOCALE];"
    awk -v a="$got_scale" -v b="$TR_FONT_SCALE" 'BEGIN { exit !(a + 0 == b + 0) }' || problems+=" font scale is \"$got_scale\";"
    [ "$got_night" = yes ] || problems+=" night mode is \"$got_night\";"
    if [ -n "$problems" ]; then
        record tr-setup FAIL "the device did not take the settings:${problems%;}"
    else
        record tr-setup PASS "app locales [$got_locales], font scale $got_scale, night mode $got_night"
    fi

    launch_home tr-launch
    check_home_language
    while IFS=$'\t' read -r name mime route expect size step <&3; do
        if [ $((($(date +%s) - RUN_STARTED) / 60)) -ge "$TIME_LIMIT" ]; then
            record "$step" SKIP "skipped: the run reached its $TIME_LIMIT min limit"
            continue
        fi
        open_document "$name" "$mime" "$route" "$expect" "${size:-small}" "$step"
    done 3< "$list"
    sh_adb am force-stop "$PKG" || true
    restore_device
    PASS2_ENDED=$(date +%s)
}

# --------------------------------------------------------------------------------------------
# Third pass: edit, save over the file, check it with adb ("Kaydetme")

SAVE_STARTED=""
SAVE_ENDED=""
# 1 once save-xlsx showed that the cell edit brings up the top bar's Save button.
SHEET_EDIT_SEEN=0
# A save case's outcome as its driver leaves it: S_RESULT is PASS, FAIL, SKIP or WRITTEN (the file
# changed; save_case then checks S_COPY, the pulled file), S_DETAIL says what happened.
S_RESULT=""
S_DETAIL=""
S_COPY=""

save_note() { S_DETAIL="${S_DETAIL:+$S_DETAIL; }$*"; }
save_outcome() { S_RESULT=$1; save_note "$2"; }

hash_of() { sha256sum "$1" 2> /dev/null | cut -d' ' -f1; }

# pull_sample NAME DEST: copies the device's NAME to DEST; status 1 if adb could not read it.
pull_sample() {
    rm -f "$2"
    timeout 60 adb pull "$DEVICE_DIR/$1" "$2" > /dev/null 2>&1 < /dev/null && [ -f "$2" ]
}

# wait_written NAME HASH SECONDS: pulls NAME to S_COPY until its hash is not HASH and the same
# on two pulls in a row (status 0) or SECONDS have passed (status 1).
wait_written() {
    local deadline=$(($(date +%s) + $3)) seen=""
    while :; do
        # Saving in place truncates the file ("wt") and then writes it, so a pull can land
        # in between and see a short file: only a changed hash that holds for two pulls in a
        # row counts as written.
        if pull_sample "$1" "$S_COPY"; then
            local now
            now=$(hash_of "$S_COPY")
            if [ "$now" != "$2" ] && [ "$now" = "$seen" ]; then return 0; fi
            seen=$now
        fi
        [ "$(date +%s)" -lt "$deadline" ] || return 1
        sleep 1
    done
}

tap_at() { sh_adb input tap "${1% *}" "${1#* }"; }

# tap_label STEP MODE LABEL...: taps the first node matching (ui_query center MODE); status 1 if none.
tap_label() {
    local xml="$OUT/$1.window.xml" mode=$2 at
    shift 2
    ui_dump "$xml" || return 1
    at=$(ui_query "$xml" "$mode" "$@") || return 1
    tap_at "$at"
}

# wait_label STEP SECONDS MODE LABEL...: polls the screen until a node matches; status 1 if none did.
wait_label() {
    local xml="$OUT/$1.window.xml" deadline=$(($(date +%s) + $2)) mode=$3
    shift 3
    while :; do
        if ui_dump "$xml" && ui_query "$xml" "$mode" "$@"; then return 0; fi
        [ "$(date +%s)" -lt "$deadline" ] || return 1
        sleep 1
    done
}

field_text() { ui_query "$OUT/$1.window.xml" field-text 2> /dev/null || true; }

screen_height() {
    local h
    h=$(sh_adb wm size 2> /dev/null | tr -d '\r' | tail -n 1 | sed -n 's/.*: *[0-9][0-9]*x\([0-9][0-9]*\).*/\1/p')
    echo "${h:-1920}"
}

# ime_state: one line, "shown" or "hidden" first, then what it was decided from. Sources: the
# input method's window in `dumpsys window windows` (the "Window{… InputMethod}" block:
# isVisible=, else mHasSurface= with mViewVisibility=0x0), and the system's own view in
# `dumpsys input_method` (mInputShown, mImeWindowVis: bit 2 = visible). "shown" needs one of them
# to say shown and none to say hidden. mIsInputViewShown is printed but not used: the input
# method's flag stays true after the keyboard has gone, and a Back sent on it leaves the screen.
ime_state() {
    local wfile mfile out
    # Through files, not arguments: the window dump can pass the kernel's 128 KiB limit for one
    # argument, and python3 would then not start at all.
    wfile=$(mktemp) mfile=$(mktemp)
    sh_adb dumpsys window windows > "$wfile" 2> /dev/null || true
    sh_adb dumpsys input_method > "$mfile" 2> /dev/null || true
    out=$(python3 -c '
import re
import sys

windows = open(sys.argv[1], encoding="utf-8", errors="replace").read()
methods = open(sys.argv[2], encoding="utf-8", errors="replace").read()
block, inside = [], False
for line in windows.splitlines():
    if re.search(r"Window #\d+ Window\{", line):
        if inside:
            break
        inside = re.search(r"Window\{[^}]* InputMethod\}", line) is not None
        continue
    if inside:
        block.append(line)
text = "\n".join(block)
window = None
if block:
    vis = re.search(r"\bisVisible=(true|false)", text)
    if vis:
        window = vis.group(1) == "true"
    else:
        window = bool(re.search(r"\bmHasSurface=true", text) and re.search(r"\bmViewVisibility=0x0\b", text))


def flag(name):
    m = re.search(r"(?:^|\s)" + name + r"=(\S+)", methods)
    return m.group(1) if m else None


shown_flag = flag("mInputShown")
input_shown = None if shown_flag is None else shown_flag == "true"
vis_flag = flag("mImeWindowVis")
try:
    window_vis = None if vis_flag is None else bool(int(vis_flag, 0) & 2)
except ValueError:
    window_vis = None
says = [s for s in (window, input_shown, window_vis) if s is not None]
shown = bool(says) and all(says) and (window is True or input_shown is True)
print(
    "%s (input method window visible: %s, mInputShown=%s, mImeWindowVis=%s, mIsInputViewShown=%s)"
    % ("shown" if shown else "hidden", "none" if window is None else window, shown_flag, vis_flag, flag("mIsInputViewShown"))
)
' "$wfile" "$mfile" 2>&1) || out="hidden (could not read: $(tail -n 1 <<< "$out"))"
    rm -f "$wfile" "$mfile"
    tr -d '\r' <<< "$out"
}

# ime_shown: status 0 while the on-screen keyboard is up (ime_state).
ime_shown() {
    local state
    state=$(ime_state)
    [ "${state%% *}" = shown ]
}

# ime_report: the keyboard's state and the dumpsys lines it comes from, for the job log.
ime_report() {
    local windows methods
    echo "--- keyboard: $(ime_state)"
    windows=$(sh_adb dumpsys window windows 2> /dev/null || true)
    awk '/Window #[0-9]+ Window\{/ { inside = ($0 ~ /InputMethod\}/); if (inside) print "    " $0; next }
        inside && /isVisible=|isOnScreen=|mHasSurface=|mViewVisibility=/ { print "    " $0 }' <<< "$windows" | tr -d '\r' | head -n 12 || true
    methods=$(sh_adb dumpsys input_method 2> /dev/null || true)
    grep -oE '(mInputShown|mImeWindowVis|mIsInputViewShown|mShowInputRequested|mWindowVisible|mDecorViewVisible)=[^ ]*' <<< "$methods" |
        tr -d '\r' | sort | uniq -c | sed 's/^/    /' || true
}

# focused_window: the window and activity in front (mCurrentFocus, mFocusedApp), on one line.
focused_window() {
    local windows
    windows=$(sh_adb dumpsys window 2> /dev/null || true)
    grep -E 'mCurrentFocus=|mFocusedApp=' <<< "$windows" | tr -d '\r' | sed 's/^ *//' | sort -u | tr '\n' ' ' || true
}

# hide_keyboard: closes the on-screen keyboard if it is up. Back goes to the keyboard first; it
# is only sent while the keyboard's window shows, so it should not leave a screen or close a
# sheet. Should it still take the app out of the front (the keyboard went away in between), the
# job log says so and the app is brought back.
hide_keyboard() {
    ime_shown || return 0
    sh_adb input keyevent KEYCODE_BACK > /dev/null 2>&1 || true
    sleep 1
    local windows focus
    windows=$(sh_adb dumpsys window 2> /dev/null || true)
    focus=$(grep -E 'mCurrentFocus=' <<< "$windows" || true)
    if [[ "$focus" != *"$PKG"* ]]; then
        log "hide_keyboard: Back left the app (in front: $(focused_window); $(ime_state)); bringing it back"
        app_to_front
    fi
}

# collapse_shade: closes the notification shade / quick settings if a stray swipe opened them
# (a downward swipe while the launcher was in front does that); later steps can't see the app.
collapse_shade() {
    sh_adb cmd statusbar collapse > /dev/null 2>&1 || true
}

# app_to_front: brings the app back if something else is in front (shade, launcher, a dialog of
# another app), without starting a new task.
app_to_front() {
    collapse_shade
    if ! sh_adb dumpsys window 2> /dev/null | grep -E 'mCurrentFocus' | grep -q "$PKG"; then
        sh_adb monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1 || true
        sleep 2
    fi
}

# drag_up: a slow drag from low on the screen upward (expands a bottom sheet, then scrolls it).
drag_up() {
    local w h
    w=$(screen_width)
    h=$(screen_height)
    sh_adb input touchscreen swipe $((w / 2)) $((h * 80 / 100)) $((w / 2)) $((h * 40 / 100)) 700 || true
    sleep 1
}

# sheet_reveal STEP MODE TRIES LABEL...: reads the screen until a node matches (ui_query MODE;
# MODE "field" is the first text field), dragging the bottom sheet up between reads: Android
# leaves controls below the screen's edge out of the window dump. Status 1 if it never shows.
sheet_reveal() {
    local step=$1 mode=$2 tries=$3 xml="$OUT/$1.window.xml" try
    shift 3
    for ((try = 1; try <= tries; try++)); do
        if ui_dump "$xml"; then
            if [ "$mode" = field ]; then
                ui_query "$xml" field-center > /dev/null && return 0
            elif ui_query "$xml" "$mode" "$@" > /dev/null; then
                return 0
            fi
        fi
        [ "$try" -ge "$tries" ] || drag_up
    done
    return 1
}

# Ctrl+S as a keyboard sends it; MainActivity turns it into Shortcut.SAVE.
press_ctrl_s() { sh_adb input keycombination KEYCODE_CTRL_LEFT KEYCODE_S > /dev/null 2>&1 || true; }

# The system's file picker ("Save as") in front: prints its package.
picker_package() { sh_adb dumpsys window 2> /dev/null | grep -m1 'mCurrentFocus' | grep -oiE '[a-z.]*documentsui' | head -n 1 || true; }

# close_picker: Back out of the picker (the app gets "cancelled"; the first Back may only close
# the keyboard over its file name field); stopped if it stays.
close_picker() {
    local pkg
    for _ in 1 2; do
        sh_adb input keyevent KEYCODE_BACK || true
        sleep 2
        pkg=$(picker_package)
        [ -n "$pkg" ] || return 0
    done
    sh_adb am force-stop "$pkg" || true
}

# verify_saved CASE ORIGINAL SAVED: what the pulled file holds; status 1 when it is not what
# saving in place must write.
verify_saved() {
    python3 - "$@" "$TYPED_WORD" "$TYPED_NUMBER" << 'PY'
import collections
import re
import shutil
import subprocess
import sys
import zipfile
import zlib

case, original, saved, word, number = sys.argv[1:6]
old = open(original, "rb").read()
new = open(saved, "rb").read()
good, bad = [], []


def check(ok, yes, no):
    (good if ok else bad).append(yes if ok else no)


def package(required):
    try:
        z = zipfile.ZipFile(saved)
    except zipfile.BadZipFile as e:
        bad.append(f"not a ZIP package any more ({e})")
        return None
    broken = z.testzip()
    check(broken is None, f"valid ZIP ({len(z.namelist())} parts)", f"ZIP entry {broken} fails its CRC check")
    missing = [n for n in required if n not in z.namelist()]
    check(not missing, "its main parts are there", "parts missing: " + ", ".join(missing))
    return z


def part(z, name):
    try:
        return z.read(name).decode("utf-8")
    except (KeyError, UnicodeDecodeError):
        return ""


if case == "docx":
    z = package(["[Content_Types].xml", "word/document.xml"])
    if z:
        text = "".join(re.findall(r"<w:t(?:\s[^>]*)?>([^<]*)</w:t>", part(z, "word/document.xml")))
        check(word in text, f"holds the typed \"{word}\"", f"the typed \"{word}\" is not in word/document.xml")
        check("Duman testi" in text and "İstanbul" in text, "the old text is kept", "the old text (\"Duman testi\", \"İstanbul\") is missing")
elif case == "udf":
    # Saved over in its own format: the same ZIP entries in the same order, the text in content.xml's CDATA.
    z = package(["content.xml", "documentproperties.xml"])
    if z:
        check(z.namelist() == zipfile.ZipFile(original).namelist(), "the same entries in the same order", "entries changed: " + ", ".join(z.namelist()))
        xml = part(z, "content.xml")
        text = "".join(re.findall(r"<!\[CDATA\[(.*?)\]\]>", xml, re.S))
        check("<template" in xml and "<elements" in xml, "still a UDF content.xml", "content.xml is not a UDF template")
        check(word in text, f"holds the typed \"{word}\"", f"the typed \"{word}\" is not in content.xml")
        check("Duman testi" in text and "İstanbul" in text, "the old text is kept", "the old text (\"Duman testi\", \"İstanbul\") is missing")
elif case == "xlsx":
    z = package(["[Content_Types].xml", "xl/workbook.xml"])
    if z:
        xml = "".join(part(z, n) for n in z.namelist() if n.startswith("xl/worksheets/") or n == "xl/sharedStrings.xml")
        check(re.search(rf">{number}<", xml), f"holds the typed {number}", f"the typed {number} is not in the sheet")
        check("İstanbul" in xml and "Ağrı" in xml, "the other cells are kept", "other cells (\"İstanbul\", \"Ağrı\") are missing")
elif case == "pptx":
    z = package(["[Content_Types].xml", "ppt/presentation.xml"])
    if z:
        def slides(pkg):
            names = [n for n in pkg.namelist() if re.fullmatch(r"ppt/slides/slide\d+\.xml", n)]
            return {n: re.findall(r"<a:t(?:\s[^>]*)?>([^<]*)</a:t>", part(pkg, n)) for n in names}

        before, after = slides(zipfile.ZipFile(original)), slides(z)
        listed = len(re.findall(r"<p:sldId\s", part(z, "ppt/presentation.xml")))
        check(len(after) == len(before) == listed, f"{len(after)} slides as before", f"{len(after)} slide parts and {listed} listed, not {len(before)}")
        typed_on = [n for n, texts in after.items() if word in texts]
        check(len(typed_on) == 1, f"holds the typed \"{word}\" on {''.join(typed_on)}", f"the typed \"{word}\" is on {len(typed_on)} slides, not 1")
        old_texts = collections.Counter(t for texts in before.values() for t in texts)
        new_texts = collections.Counter(t for texts in after.values() for t in texts)
        new_texts[word] = max(new_texts[word] - 1, 0)
        lost = old_texts - new_texts
        check(not lost, f"every old text kept ({sum(old_texts.values())})", "old texts missing: " + ", ".join(sorted(lost)))
elif case in ("txt-utf8", "txt-1254"):
    encoding = "utf-8" if case == "txt-utf8" else "cp1254"
    check(new.count(word.encode()) == 1, f"holds the typed \"{word}\" once", f"\"{word}\" is in it {new.count(word.encode())} times")
    check(new.startswith(b"\xef\xbb\xbf") == old.startswith(b"\xef\xbb\xbf"), "no byte order mark added", "a UTF-8 byte order mark was added or removed")
    if b"\r\n" in old:
        check(new.count(b"\n") == new.count(b"\r\n"), "CRLF line ends kept", "line ends changed (bare LF in a CRLF file)")
    else:
        check(b"\r" not in new, "LF line ends kept", "CR added to the line ends")
    letters = "ığüşöç İĞÜŞÖÇ"
    check(letters.encode(encoding) in new, f"Turkish letters still in {encoding}", f"the Turkish letters are no longer {encoding} bytes")
    if encoding != "utf-8":
        check(letters.encode("utf-8") not in new, "not re-encoded to UTF-8", "the Turkish letters were re-encoded to UTF-8")
    rest = new.replace(word.encode(), b"", 1)
    first = next((i for i, (a, b) in enumerate(zip(rest, old)) if a != b), min(len(rest), len(old)))
    check(rest == old, "every other byte as before", f"other bytes changed too (from byte {first}; {len(old)} → {len(rest)} B without the typed word)")
elif case == "redact-scan":
    # Drawn by Poppler, an independent reader: the box over the word black, the page outside it
    # as before (the scan kept), the word gone from the text and the rest of the text kept.
    def draw(path, out):
        try:
            run = subprocess.run(["pdftoppm", "-r", "36", "-gray", "-singlefile", path, out], capture_output=True, timeout=120)
        except (OSError, subprocess.TimeoutExpired):
            return None
        if run.returncode != 0:
            return None
        data = open(out + ".pgm", "rb").read()
        parts = data.split(maxsplit=4)
        w, h = int(parts[1]), int(parts[2])
        return w, h, parts[4][-w * h:]

    check(new.startswith(b"%PDF-") and b"%%EOF" in new[-1024:], f"a complete PDF ({len(new)} B)", "not a complete PDF")
    base = saved + ".page"
    a, b = draw(original, base + "-before"), draw(saved, base + "-after")
    if a is None or b is None or a[:2] != b[:2]:
        bad.append("could not draw the pages with pdftoppm (install poppler-utils)")
    else:
        w, h, before_px = a
        after_px = b[2]
        # The word's box in fractions of the page (x right, y down), as the sample places it.
        box = (0.30, 0.215, 0.50, 0.24)
        inside, outside = [], []
        for y in range(h):
            for x in range(w):
                fx, fy = (x + 0.5) / w, (y + 0.5) / h
                i = y * w + x
                if box[0] + 0.02 < fx < box[2] - 0.02 and box[1] + 0.008 < fy < box[3] - 0.008:
                    inside.append(after_px[i])
                elif not (box[0] - 0.05 < fx < box[2] + 0.05 and box[1] - 0.05 < fy < box[3] + 0.05):
                    outside.append((before_px[i], after_px[i]))
        dark = sum(1 for v in inside if v < 60) / max(1, len(inside))
        check(dark > 0.95, f"the box is black ({dark:.0%} of it)", f"only {dark:.0%} of the box over the word is black")
        kept = sum(1 for p, q in outside if abs(p - q) <= 40) / max(1, len(outside))
        ink_before = sum(1 for p, _ in outside if p < 200) / max(1, len(outside))
        ink_after = sum(1 for _, q in outside if q < 200) / max(1, len(outside))
        check(kept > 0.97 and ink_after > 0.9 * ink_before > 0,
              f"the scan is kept outside the box ({kept:.0%} of the page as before, ink {ink_after:.0%} vs {ink_before:.0%})",
              f"the page changed outside the box: {kept:.0%} as before, ink {ink_after:.0%} (was {ink_before:.0%}): the scan was lost")
    try:
        run = subprocess.run(["pdftotext", "-q", saved, "-"], capture_output=True, timeout=60)
        text = run.stdout.decode("utf-8", "replace") if run.returncode == 0 else None
    except (OSError, subprocess.TimeoutExpired):
        text = None
    if text is not None:
        check("GIZLI" not in text and "Kalacak" in text, "the word under the box is gone, the other text kept", f"text after: {text.strip()[:80]!r}")
elif case == "pdf":
    # A new file (the opened one is not written): a complete PDF holding the filled-in value and
    # every field and page of the form. PdfCraft writes objects into compressed object streams,
    # so the streams are inflated before looking.
    def readable(data):
        parts = [data]
        for m in re.finditer(rb"stream\r?\n(.*?)endstream", data, re.S):
            try:
                parts.append(zlib.decompressobj().decompress(m.group(1)))
            except zlib.error:
                pass  # not Flate (or not compressed): already in the raw bytes
        return b"\n".join(parts)

    def pages(text):
        return len(re.findall(rb"/Type\s*/Page(?![A-Za-z])", text))

    def text_of(path):
        try:
            run = subprocess.run(["pdftotext", "-q", path, "-"], capture_output=True, timeout=60)
        except (OSError, subprocess.TimeoutExpired):
            return None
        return run.stdout.decode("utf-8", "replace") if run.returncode == 0 else None

    check(new.startswith(b"%PDF-"), f"a PDF ({new[:8].decode('latin-1').strip()}, {len(new)} B)", f"no %PDF- header (starts {new[:8]!r})")
    check(b"%%EOF" in new[-1024:], "ends with %%EOF (written whole)", "no %%EOF at the end: cut short")
    before, after = readable(old), readable(new)
    check(re.search(rb"/V\s*\(" + word.encode() + rb"\)", after), f"the field's value is \"{word}\"", f"no field value (/V ({word})) in the PDF")
    names = sorted(set(re.findall(rb"/T\s*\(([^()]*)\)", before)))
    lost = [n.decode("latin-1") for n in names if not re.search(rb"/T\s*\(" + re.escape(n) + rb"\)", after)]
    check(names and not lost, f"its {len(names)} fields kept", "fields missing: " + (", ".join(lost) or "none found in the original"))
    check(pages(after) == pages(before) > 0, f"{pages(after)} page(s) as before", f"{pages(after)} pages, not {pages(before)}")
    if shutil.which("pdftotext"):
        shown, was = text_of(saved), text_of(original)
        if shown is None:
            bad.append("pdftotext could not read it")
        else:
            check(word in shown, f"pdftotext shows \"{word}\"", f"pdftotext does not show \"{word}\"")
            kept = [line for line in (was or "").split("\n") if line.strip() and line.strip() not in shown]
            check(not kept, "and the old text", "pdftotext no longer shows: " + ", ".join(kept[:3]))
    else:
        good.append("pdftotext not installed: text not rendered")
else:
    bad.append(f"no check for case {case}")
print("; ".join(bad + good))
sys.exit(1 if bad else 0)
PY
}

# word_edit STEP: "Edit", then the word typed at the caret (the start of the document). Status 1
# (and a SKIP) when the editor does not come up.
word_edit() {
    local step=$1
    tap_label "$step" center-exact "${EDIT_LABELS[@]}" || { save_outcome SKIP "no \"Edit\" on the document screen"; return 1; }
    wait_label "$step" 15 exact "${KEYBOARD_LABELS[@]}" || { save_outcome SKIP "the editing tool bar did not come up after \"Edit\""; return 1; }
    sleep 1
    sh_adb input text "$TYPED_WORD"
    sleep 2
}

# save_word STEP NAME HASH: word_edit, Ctrl+S; if that did not write, the top bar's Save (shown after
# any change, also while editing), or, after Back, the leave dialog's Save.
save_word() {
    local step=$1 name=$2 old=$3 xml="$OUT/$1.window.xml" how="" picker
    word_edit "$step" || return 0
    press_ctrl_s
    if wait_written "$name" "$old" 15; then
        how="Ctrl+S"
    else
        picker=$(picker_package)
        if [ -n "$picker" ]; then
            close_picker
            save_outcome FAIL "Ctrl+S opened \"Save as\" ($picker) instead of saving over the file: in-place save is off for a clean .docx"
            return
        fi
        # Save is in the top bar after the change; Back (the first may only close the keyboard)
        # ends in the leave dialog, which has its own Save.
        for _ in 1 2 3; do
            if ui_dump "$xml" && ui_query "$xml" exact "${SAVE_LABELS[@]}"; then
                if ui_query "$xml" exact "${LEAVE_DISCARD_LABELS[@]}"; then
                    # The leave dialog: Save, Save as…, Exit without saving and Keep editing.
                    if ui_query "$xml" exact "${SAVE_AS_LABELS[@]}" && ui_query "$xml" exact "${LEAVE_STAY_LABELS[@]}"; then
                        save_note "the leave dialog (Save, Save as…, Exit without saving, Keep editing)"
                    else
                        save_note "the leave dialog lacks \"Save as…\" or \"Keep editing\""
                    fi
                fi
                break
            fi
            sh_adb input keyevent KEYCODE_BACK || true
            sleep 2
        done
        if ! tap_label "$step" center-exact "${SAVE_LABELS[@]}"; then
            save_outcome SKIP "Ctrl+S did not write and no \"Save\" button came up after leaving editing (did the typed text reach the document?)"
            return
        fi
        if wait_written "$name" "$old" 20; then
            how="the Save button (Ctrl+S did not write)"
        else
            picker=$(picker_package)
            [ -z "$picker" ] || close_picker
            save_outcome FAIL "the file did not change after Ctrl+S and the Save button${picker:+ (\"Save as\" opened instead)}"
            return
        fi
    fi
    save_outcome WRITTEN "typed \"$TYPED_WORD\", saved with $how"
}

# sheet_edit STEP: A1 (selected on opening) changed in the formula bar: its text deleted,
# TYPED_NUMBER typed, Enter. Status 1 (and a SKIP) without a formula bar field.
sheet_edit() {
    local step=$1 xml="$OUT/$1.window.xml" at before keys=(KEYCODE_MOVE_END)
    ui_dump "$xml" || true
    at=$(ui_query "$xml" field-center) || { save_outcome SKIP "no formula bar field on the sheet screen"; return 1; }
    before=$(field_text "$step")
    tap_at "$at"
    sleep 1
    for _ in $(seq 1 24); do keys+=(KEYCODE_DEL); done
    sh_adb input keyevent "${keys[@]}"
    sh_adb input text "$TYPED_NUMBER"
    sleep 1
    sh_adb input keyevent KEYCODE_ENTER
    sleep 2
    save_note "A1 \"$before\" → $TYPED_NUMBER in the formula bar, Enter"
}

# save_sheet STEP NAME HASH: the cell edit, then the top bar's Save; the "Saved" snackbar is noted.
save_sheet() {
    local step=$1 name=$2 old=$3 xml="$OUT/$1.window.xml" said="" deadline
    sheet_edit "$step" || return 0
    if ! wait_label "$step" 10 exact "${SAVE_LABELS[@]}"; then
        save_outcome SKIP "no \"Save\" in the top bar after the edit (field shows \"$(field_text "$step")\"): the edit was not committed"
        return
    fi
    SHEET_EDIT_SEEN=1
    tap_label "$step" center-exact "${SAVE_LABELS[@]}" || { save_outcome SKIP "the \"Save\" button went away before it could be tapped"; return; }
    deadline=$(($(date +%s) + 20))
    while :; do
        if [ -z "$said" ] && ui_dump "$xml"; then
            if ui_query "$xml" contains "${SAVE_PROBLEM_TEXTS[@]}"; then
                save_outcome FAIL "the app reported: $(ui_query "$xml" show "${SAVE_PROBLEM_TEXTS[@]}" | head -1)"
                return
            fi
            if ui_query "$xml" exact "${SAVED_TEXTS[@]}"; then said="\"Saved\" shown"; fi
        fi
        if pull_sample "$name" "$S_COPY" && [ "$(hash_of "$S_COPY")" != "$old" ]; then
            # Written: one more look for the snackbar, which stays a few seconds.
            if [ -z "$said" ] && ui_dump "$xml" && ui_query "$xml" exact "${SAVED_TEXTS[@]}"; then said="\"Saved\" shown"; fi
            save_outcome WRITTEN "saved with the top bar's Save, ${said:-no \"Saved\" snackbar seen}"
            return
        fi
        if [ "$(date +%s)" -ge "$deadline" ]; then
            save_outcome FAIL "the file did not change within 20 s of tapping Save (${said:-no message})"
            return
        fi
        sleep 1
    done
}

# block_sheet STEP NAME HASH: a workbook that must not be saved over: the same edit, then the top
# bar's Save must come up and open "Save as" (cancelled), Ctrl+S too, and the bytes stay.
block_sheet() {
    local step=$1 name=$2 old=$3 picker shown how="" ctrl_s="did not write"
    sheet_edit "$step" || return 0
    if ! wait_label "$step" 10 exact "${SAVE_LABELS[@]}"; then
        if [ "$SHEET_EDIT_SEEN" = 1 ]; then
            save_outcome FAIL "no \"Save\" in the top bar after the edit (field shows \"$(field_text "$step")\"): it must show and lead to \"Save as\""
        else
            save_outcome SKIP "no \"Save\" in the top bar after the edit, and save-xlsx did not show that this edit brings it up"
        fi
        return
    fi
    shown=$(field_text "$step")
    if tap_label "$step" center-exact "${SAVE_LABELS[@]}"; then
        sleep 4
        picker=$(picker_package)
        if [ -n "$picker" ]; then
            how="the top bar's Save opened \"Save as\" (cancelled)"
            close_picker
        fi
    fi
    press_ctrl_s
    sleep 4
    picker=$(picker_package)
    if [ -n "$picker" ]; then
        ctrl_s="opened \"Save as\" (cancelled)"
        close_picker
    fi
    sleep 2
    if ! pull_sample "$name" "$S_COPY"; then
        save_outcome SKIP "adb could not pull the file back"
    elif [ "$(hash_of "$S_COPY")" != "$old" ]; then
        save_outcome FAIL "the file was written over (its hash changed) although the engine did not read it whole"
    elif [ -z "$how" ]; then
        save_outcome FAIL "the top bar's \"Save\" neither wrote nor opened \"Save as\" (Ctrl+S $ctrl_s; the file is unchanged)"
    else
        save_outcome PASS "field shows \"$shown\", $how, Ctrl+S $ctrl_s, the bytes are unchanged"
    fi
}

# slide_edit STEP: "Edit", the slide bar's "Text box", the word typed into its dialog's field,
# "Apply": a new text box on the slide shown (the first after opening), made on the engine thread;
# an enabled "Save" comes up once the slides are edited (the slide bar greys its own out until
# then). Status 1 (and a SKIP) when a step is not there.
slide_edit() {
    local step=$1 xml="$OUT/$1.window.xml" at typed
    tap_label "$step" center-exact "${EDIT_LABELS[@]}" || { save_outcome SKIP "no \"Edit\" on the slides screen"; return 1; }
    wait_label "$step" 10 exact "${TEXT_BOX_LABELS[@]}" || { save_outcome SKIP "the slide editing bar (\"Text box\") did not come up after \"Edit\""; return 1; }
    tap_label "$step" center-exact "${TEXT_BOX_LABELS[@]}" || { save_outcome SKIP "\"Text box\" went away before it could be tapped"; return 1; }
    sleep 2
    ui_dump "$xml" || true
    at=$(ui_query "$xml" field-center) || { save_outcome SKIP "no text field in the \"Text box\" dialog"; return 1; }
    tap_at "$at"
    sleep 1
    sh_adb input text "$TYPED_WORD"
    sleep 1
    ui_dump "$xml" || true
    typed=$(field_text "$step")
    [[ "$typed" == *"$TYPED_WORD"* ]] || { save_outcome SKIP "the typed \"$TYPED_WORD\" did not reach the dialog's field (it shows \"$typed\")"; return 1; }
    tap_label "$step" center-exact "${APPLY_LABELS[@]}" || { save_outcome SKIP "no \"Apply\" in the \"Text box\" dialog"; return 1; }
    if ! wait_label "$step" 10 enabled "${SAVE_LABELS[@]}"; then
        save_outcome SKIP "no enabled \"Save\" after \"Apply\": the text box was not added"
        return 1
    fi
    save_note "\"Edit\", \"Text box\", typed \"$TYPED_WORD\", \"Apply\""
}

# save_slides STEP NAME HASH [SECONDS]: slide_edit, then the top bar's Save must write the file
# within SECONDS (default 20).
save_slides() {
    local step=$1 name=$2 old=$3 seconds=${4:-20} picker
    slide_edit "$step" || return 0
    tap_label "$step" center-enabled "${SAVE_LABELS[@]}" || { save_outcome SKIP "the \"Save\" button went away before it could be tapped"; return; }
    if wait_written "$name" "$old" "$seconds"; then
        save_outcome WRITTEN "saved with the top bar's Save"
        return
    fi
    picker=$(picker_package)
    if [ -n "$picker" ]; then
        close_picker
        save_outcome FAIL "Save opened \"Save as\" ($picker) instead of saving over the file: in-place save is off for a clean .pptx"
    else
        save_outcome FAIL "the file did not change within $seconds s of tapping Save"
    fi
}

# expect_save_as STEP NAME HASH: after an edit of a document the app must not save over (Word,
# slides): Ctrl+S and, if no "Save as" came up and nothing was written, the top bar's Save (Word
# shows it once editing is left; the first Back may only close the keyboard) must open the
# system's "Save as", which is cancelled; the file must keep its bytes. Only "Save as" coming up
# shows that the guard kept the file, rather than a key press or tap that went nowhere.
expect_save_as() {
    local step=$1 name=$2 old=$3 xml="$OUT/$1.window.xml" picker how=""
    press_ctrl_s
    sleep 4
    picker=$(picker_package)
    if [ -n "$picker" ]; then
        how="Ctrl+S opened \"Save as\" (cancelled)"
        close_picker
    elif pull_sample "$name" "$S_COPY" && [ "$(hash_of "$S_COPY")" = "$old" ]; then
        for _ in 1 2 3; do
            if ui_dump "$xml" && ui_query "$xml" enabled "${SAVE_LABELS[@]}"; then break; fi
            sh_adb input keyevent KEYCODE_BACK || true
            sleep 2
        done
        if tap_label "$step" center-enabled "${SAVE_LABELS[@]}"; then
            sleep 4
            picker=$(picker_package)
            if [ -n "$picker" ]; then
                how="Ctrl+S did not, but the Save button opened \"Save as\" (cancelled)"
                close_picker
            fi
        fi
    fi
    sleep 2
    if ! pull_sample "$name" "$S_COPY"; then
        save_outcome SKIP "adb could not pull the file back"
    elif [ "$(hash_of "$S_COPY")" != "$old" ]; then
        save_outcome FAIL "the file was written over (its hash changed) although the engine did not read it whole"
    elif [ -n "$how" ]; then
        save_outcome PASS "$how, the bytes are unchanged"
    else
        save_outcome SKIP "the bytes are unchanged, but neither Ctrl+S nor a Save button opened \"Save as\", so this proves nothing about the guard"
    fi
}

block_word() {
    word_edit "$1" || return 0
    save_note "typed \"$TYPED_WORD\" after \"Edit\""
    expect_save_as "$@"
}

block_slides() {
    slide_edit "$1" || return 0
    expect_save_as "$@"
}

# app_log TAG [TEXT]: the app's last logcat lines with TAG (those containing TEXT), on one line.
app_log() { sh_adb logcat -d -s "$1:*" 2> /dev/null | grep -F -- "${2:-}" | tail -n 6 | tr '\n' ' ' || true; }

# text_type STEP: "Edit", a tap in the text (below it: the caret goes to the end), the word typed
# and seen in the field. Status 1 (and a SKIP) when a step is not there.
text_type() {
    local step=$1 xml="$OUT/$1.window.xml" at typed
    tap_label "$step" center-exact "${EDIT_LABELS[@]}" || { save_outcome SKIP "no \"Edit\" on the text screen"; return 1; }
    sleep 2
    ui_dump "$xml" || true
    at=$(ui_query "$xml" field-center) || { save_outcome SKIP "no text field after \"Edit\""; return 1; }
    tap_at "$at"
    sleep 1
    sh_adb input text "$TYPED_WORD"
    sleep 1
    ui_dump "$xml" || true
    typed=$(field_text "$step")
    [[ "$typed" == *"$TYPED_WORD"* ]] || { save_outcome SKIP "the typed \"$TYPED_WORD\" did not reach the text field"; return 1; }
}

# text_edit STEP: text_type, then "Save". Status 1 (and a SKIP) when a step is not there.
text_edit() {
    local step=$1
    text_type "$step" || return 1
    tap_label "$step" center-exact "${SAVE_LABELS[@]}" || { save_outcome SKIP "no \"Save\" while editing"; return 1; }
    save_note "typed \"$TYPED_WORD\", tapped Save"
}

save_text() {
    local step=$1 name=$2 old=$3
    text_edit "$step" || return 0
    if wait_written "$name" "$old" 15; then
        save_outcome WRITTEN "written"
    else
        # The app's own explanation (a toast uiautomator cannot see) is also logged.
        local why
        why=$(sh_adb logcat -d -s 'BadoText:*' 2>/dev/null | grep -E 'save|Exception|Error' | tail -n 6 | tr '\n' ' ' || true)
        save_outcome FAIL "the file did not change within 15 s of tapping Save${why:+ (app log: $why)}"
    fi
}

block_text() {
    local step=$1 name=$2 old=$3 picker how=""
    text_edit "$step" || return 0
    sleep 4
    # "Save" says why (a toast, which uiautomator does not see) and opens "Save as" instead.
    picker=$(picker_package)
    if [ -n "$picker" ]; then
        how="\"Save\" opened \"Save as\" (cancelled)"
        close_picker
    fi
    sleep 1
    if ! pull_sample "$name" "$S_COPY"; then
        save_outcome SKIP "adb could not pull the file back"
    elif [ "$(hash_of "$S_COPY")" != "$old" ]; then
        save_outcome FAIL "the file was written over although its line ends would not come back the same"
    elif [ -z "$how" ]; then
        save_outcome FAIL "the bytes are unchanged, but \"Save\" did not open \"Save as\" (it must lead there when it cannot write over the file)"
    else
        save_outcome PASS "$how, the bytes are unchanged"
    fi
}

# PDF: the opened file is never written; an edited PDF goes into a new file the person picks
# (PagedScreen's "Save" opens the system's "Save as" with "<name>-duzenlendi.pdf" suggested).

# device_find GLOB: the files in shared storage named like GLOB, one device path per line.
device_find() { sh_adb "find /storage/emulated/0/ -type f -name '$1' 2> /dev/null" 2> /dev/null | tr -d '\r' || true; }

# folder_list: the names in the samples' folder, sorted (to see whether anything was added to it).
folder_list() { sh_adb ls -a "$DEVICE_DIR" 2> /dev/null | tr -d '\r' | sort || true; }

# added_files BEFORE AFTER [SKIP_GLOB]: the names in the AFTER listing that are not in BEFORE
# (except those matching SKIP_GLOB), on one line.
added_files() {
    local name out=""
    while IFS= read -r name; do
        [ -n "$name" ] || continue
        if [ -n "${3:-}" ]; then
            # shellcheck disable=SC2053  # a glob on purpose
            [[ "$name" == $3 ]] && continue
        fi
        grep -qxF -- "$name" <<< "$1" || out="$out $name"
    done <<< "$2"
    printf '%s' "${out# }"
}

# pdf_complete FILE: the file ends like a PDF written whole (%%EOF in its last KiB).
pdf_complete() { [ "$(tail -c 1024 "$1" 2> /dev/null | grep -ac '%%EOF' || true)" -gt 0 ]; }

screen_width() {
    local w
    w=$(sh_adb wm size 2> /dev/null | tr -d '\r' | tail -n 1 | sed -n 's/.*: *\([0-9][0-9]*\)x[0-9]*.*/\1/p')
    echo "${w:-1080}"
}

# ui_labels XML: the texts and content descriptions on screen, for a SKIP's detail.
ui_labels() {
    python3 - "$1" <<'PY' 2>/dev/null || true
import sys, xml.etree.ElementTree as ET
try:
    seen = []
    for n in ET.parse(sys.argv[1]).iter("node"):
        for k in ("text", "content-desc"):
            v = (n.get(k) or "").strip()
            if v and v not in seen and len(v) < 40:
                seen.append(v)
    print(" | ".join(seen[:40]))
except Exception:
    pass
PY
}

# ui_lower_nodes XML: every node of the dump's lower third (by its centre, against the tallest
# bounds in the dump), one raw line each: class, text, content-desc, clickable/enabled and bounds.
# Unlike ui_labels it keeps nodes without a text, such as a button whose name was left out.
ui_lower_nodes() {
    python3 - "$1" <<'PY' 2>/dev/null || true
import re, sys, xml.etree.ElementTree as ET
try:
    nodes = list(ET.parse(sys.argv[1]).iter("node"))
except Exception:
    sys.exit(0)
def box(n):
    return list(map(int, re.findall(r"\d+", n.get("bounds", "[0,0][0,0]"))))
height = max((box(n)[3] for n in nodes), default=0)
for n in nodes:
    x1, y1, x2, y2 = box(n)
    if height and (y1 + y2) / 2 >= height * 2 / 3:
        print(f'    {n.get("class", "")} text="{n.get("text", "")}" desc="{n.get("content-desc", "")}" '
              f'clickable={n.get("clickable", "")} enabled={n.get("enabled", "")} bounds={n.get("bounds", "")}')
PY
}

# bar_tool STEP SEEN LABEL...: taps a tool of a bar that scrolls sideways: the bar is swiped, at the
# height of its first tools (one of those in the array named SEEN), until the tool is on screen.
# Status 1 if it never is.
bar_tool() {
    local step=$1 xml="$OUT/$1.window.xml" at y="" width
    local -n seen=$2
    shift 2
    width=$(screen_width)
    for _ in 1 2 3 4 5; do
        ui_dump "$xml" || return 1
        if at=$(ui_query "$xml" center-exact "$@"); then
            tap_at "$at"
            return 0
        fi
        if [ -z "$y" ]; then
            at=$(ui_query "$xml" center-exact "${seen[@]}") || return 1
            y=${at#* }
        fi
        # A slow drag (a fast one is a fling the bar may ignore on a busy emulator), from the
        # middle of the bar's height (the label's own centre sits low in the tool).
        sh_adb input touchscreen swipe $((width * 9 / 10)) "$((y - 20))" $((width / 10)) "$((y - 20))" 900 || true
        sleep 2
    done
    return 1
}

# pdf_tool STEP LABEL...: bar_tool for the PDF screen's bottom bar.
pdf_tool() { bar_tool "$1" TOOLBAR_LABELS "${@:2}"; }

# original_kept NAME HASH: status 0 when the device's NAME still has HASH; ORIGINAL_STATE says what
# was found (status 1 also when adb could not read it back).
ORIGINAL_STATE=""
original_kept() {
    if ! pull_sample "$1" "$OUT/original-check.tmp"; then
        ORIGINAL_STATE="adb could not pull the opened file back"
        return 1
    fi
    if [ "$(hash_of "$OUT/original-check.tmp")" != "$2" ]; then
        ORIGINAL_STATE="the opened file was written over (its hash changed)"
        return 1
    fi
    ORIGINAL_STATE="the opened file keeps its bytes"
}

# save_pdf STEP NAME HASH: "Fill in form", the word typed into the first field (the form's text
# field), "Apply", then the top bar's "Save", which must open the system's "Save as" with
# "<name>-duzenlendi.pdf" suggested; its save button is tapped in the folder it opens on
# (Downloads on a fresh device). The new file is looked for in the whole shared storage and pulled
# into S_COPY; the opened file must keep its bytes and nothing else may appear next to it.
save_pdf() {
    local step=$1 name=$2 old=$3 xml="$OUT/$1.window.xml" at typed before path
    local stem="${name%.*}-duzenlendi"
    # A copy left by an earlier run would make the picker call the new one "… (1)".
    while IFS= read -r path; do
        [ -z "$path" ] || sh_adb "rm -f '$path'" || true
    done <<< "$(device_find "$stem*.pdf")"
    before=$(folder_list)
    pdf_tool "$step" "${FORM_FILL_LABELS[@]}" || { save_outcome SKIP "no \"Fill in form\" in the PDF tool bar (on screen: $(ui_labels "$OUT/$step.window.xml"))"; return 0; }
    wait_label "$step" 15 exact "${APPLY_LABELS[@]}" || { save_outcome SKIP "the form sheet (\"Apply\") did not come up after \"Fill in form\""; return 0; }
    at=$(ui_query "$xml" field-center) || { save_outcome SKIP "no text field in the form sheet"; return 0; }
    tap_at "$at"
    sleep 1
    sh_adb input text "$TYPED_WORD"
    sleep 1
    ui_dump "$xml" || true
    typed=$(field_text "$step")
    [[ "$typed" == *"$TYPED_WORD"* ]] || { save_outcome SKIP "the typed \"$TYPED_WORD\" did not reach the form's first field (it shows \"$typed\")"; return 0; }
    tap_label "$step" center-enabled "${APPLY_LABELS[@]}" || { save_outcome SKIP "no enabled \"Apply\" in the form sheet"; return 0; }
    wait_label "$step" 20 enabled "${SAVE_LABELS[@]}" || { save_outcome SKIP "no enabled \"Save\" in the top bar after \"Apply\": the form was not filled"; return 0; }
    save_note "\"Fill in form\", typed \"$TYPED_WORD\" into its first field, \"Apply\""
    save_copy_as "$step" "$name" "$old" "$stem" "$before"
}

# save_copy_as STEP NAME HASH STEM BEFORE: the top bar's "Save", which must open the system's
# "Save as" with "STEM.pdf" suggested; its save button is tapped in the folder it opens on
# (Downloads on a fresh device). The new file is looked for in the whole shared storage and pulled
# into S_COPY; the opened file must keep its bytes (HASH) and nothing else may appear next to it
# (BEFORE is the folder's listing before the edit).
save_copy_as() {
    local step=$1 name=$2 old=$3 stem=$4 before=$5 xml="$OUT/$1.window.xml" at picker="" suggested after added out="" deadline
    tap_label "$step" center-enabled "${SAVE_LABELS[@]}" || { save_outcome SKIP "the \"Save\" button went away before it could be tapped"; return 0; }
    deadline=$(($(date +%s) + 10))
    while [ -z "$picker" ] && [ "$(date +%s)" -lt "$deadline" ]; do
        sleep 1
        picker=$(picker_package)
    done
    if [ -z "$picker" ]; then
        if original_kept "$name" "$old"; then
            save_outcome SKIP "\"Save\" did not bring up the system's \"Save as\" within 10 s; $ORIGINAL_STATE"
        else
            save_outcome FAIL "\"Save\" did not bring up \"Save as\"; $ORIGINAL_STATE"
        fi
        return 0
    fi
    # The picker lists its folder and fills in the name.
    sleep 3
    ui_dump "$xml" || true
    suggested=$(ui_query "$xml" picker-name 2> /dev/null || true)
    if ! at=$(ui_query "$xml" picker-save); then
        close_picker
        if original_kept "$name" "$old"; then
            save_outcome SKIP "\"Save as\" ($picker) came up for \"$suggested\", but no enabled save button was found in it: the new file was not checked; $ORIGINAL_STATE"
        else
            save_outcome FAIL "$ORIGINAL_STATE (\"Save as\" came up, its save button was not found)"
        fi
        return 0
    fi
    tap_at "$at"
    save_note "\"Save\" opened \"Save as\" ($picker) for \"$suggested\", its save button tapped"
    deadline=$(($(date +%s) + 30))
    while :; do
        out=$(device_find "$stem*.pdf" | head -n 1)
        if [ -n "$out" ] && timeout 60 adb pull "$out" "$S_COPY" > /dev/null 2>&1 < /dev/null && pdf_complete "$S_COPY"; then break; fi
        if [ "$(date +%s)" -ge "$deadline" ]; then
            out=""
            break
        fi
        sleep 2
    done
    picker=$(picker_package)
    [ -z "$picker" ] || close_picker
    after=$(folder_list)
    added=$(added_files "$before" "$after" "$stem*")
    if ! original_kept "$name" "$old"; then
        save_outcome FAIL "$ORIGINAL_STATE"
    elif [ -n "$added" ]; then
        save_outcome FAIL "files appeared next to the opened one: $added"
    elif [ -n "$out" ]; then
        save_outcome WRITTEN "written as $out, $ORIGINAL_STATE"
    elif [ -n "$picker" ]; then
        save_outcome SKIP "\"Save as\" was still open after its save button was tapped (closed now): no new file to check; $ORIGINAL_STATE"
    else
        save_outcome FAIL "no complete $stem*.pdf appeared in shared storage within 30 s of saving in \"Save as\"; $ORIGINAL_STATE"
    fi
}

# save_redact_scan STEP NAME HASH: a scanned page (one picture of the whole page, under an
# invisible text layer as "Make searchable" or a scanner's OCR leaves it): "Black out" opens the
# black-out sheet ("Black out personal data"); the word under the box is typed into "Also these
# words or names", "Also recognise text in pictures (OCR)" is turned on, then "Find and mark",
# "Black out for good" and its confirmation, then saved as a new "<name>-duzenlendi.pdf"
# (save_copy_as). The sheet opens half way and its field, OCR switch and buttons sit below that,
# so it is dragged up until each shows (sheet_reveal). verify_saved then draws the page with
# Poppler: the box must be black, the rest of the page as before (the picture must not have
# gone, as it did when a mark removed a scan whole). WARN-only (see save_case): the sheet's
# controls are reached by label, which is fragile on a busy emulator.
save_redact_scan() {
    local step=$1 name=$2 old=$3 xml="$OUT/$1.window.xml" at typed before path state deadline found=""
    local stem="${name%.*}-duzenlendi"
    while IFS= read -r path; do
        [ -z "$path" ] || sh_adb "rm -f '$path'" || true
    done <<< "$(device_find "$stem*.pdf")"
    before=$(folder_list)
    pdf_tool "$step" "${REDACT_LABELS[@]}" || { save_outcome SKIP "no \"Black out\" in the PDF tool bar (on screen: $(ui_labels "$OUT/$step.window.xml"))"; return 0; }
    wait_label "$step" 15 contains "${REDACT_TITLES[@]}" || { save_outcome SKIP "the black-out sheet (\"${REDACT_TITLES[0]}\") did not come up after \"Black out\" (on screen: $(ui_labels "$xml"))"; return 0; }
    sheet_reveal "$step" field 5 || { save_outcome SKIP "no text field in the black-out sheet (on screen: $(ui_labels "$xml"))"; return 0; }
    at=$(ui_query "$xml" field-center)
    tap_at "$at"
    sleep 1
    sh_adb input text "$REDACT_WORD"
    sleep 1
    ui_dump "$xml" || true
    typed=$(field_text "$step")
    [[ "$typed" == *"$REDACT_WORD"* ]] || { save_outcome SKIP "the typed \"$REDACT_WORD\" did not reach the sheet's field (it shows \"$typed\")"; return 0; }
    # The keyboard covers the controls below the field (and the drags would land on it).
    hide_keyboard
    # The scan's words are found by text recognition: the sheet's OCR switch starts off.
    sheet_reveal "$step" contains 5 "${REDACT_OCR_LABELS[@]}" || { save_outcome SKIP "no \"${REDACT_OCR_LABELS[0]}\" switch in the black-out sheet (on screen: $(ui_labels "$xml"))"; return 0; }
    state=$(ui_query "$xml" checked "${REDACT_OCR_LABELS[@]}" 2> /dev/null || true)
    if [ "$state" != true ]; then
        at=$(ui_query "$xml" center "${REDACT_OCR_LABELS[@]}")
        tap_at "$at"
        sleep 1
        ui_dump "$xml" || true
        state=$(ui_query "$xml" checked "${REDACT_OCR_LABELS[@]}" 2> /dev/null || true)
        [ "$state" = true ] || { save_outcome SKIP "the switch \"${REDACT_OCR_LABELS[0]}\" did not turn on (checked: \"$state\")"; return 0; }
    fi
    sheet_reveal "$step" enabled 5 "${REDACT_FIND_LABELS[@]}" || { save_outcome SKIP "no enabled \"Find and mark\" in the black-out sheet (on screen: $(ui_labels "$xml"))"; return 0; }
    tap_label "$step" center-enabled "${REDACT_FIND_LABELS[@]}" || { save_outcome SKIP "\"Find and mark\" went away before it could be tapped"; return 0; }
    # Text recognition reads the page first (slow on an emulator; a progress dialog covers the
    # sheet meanwhile). "Black out for good" then comes up under "Find and mark", maybe below the
    # screen's edge: the sheet is dragged up while "Find and mark" is enabled again.
    deadline=$(($(date +%s) + 180))
    while [ "$(date +%s)" -lt "$deadline" ]; do
        sleep 2
        ui_dump "$xml" || continue
        if ui_query "$xml" enabled "${REDACT_APPLY_LABELS[@]}" > /dev/null; then
            found=1
            break
        fi
        if ui_query "$xml" enabled "${REDACT_FIND_LABELS[@]}" > /dev/null; then drag_up; fi
    done
    [ -n "$found" ] || { save_outcome SKIP "nothing was marked: no \"Black out for good\" within 180 s (on screen: $(ui_labels "$xml"))"; return 0; }
    tap_label "$step" center-enabled "${REDACT_APPLY_LABELS[@]}" || { save_outcome SKIP "\"Black out for good\" went away before it could be tapped"; return 0; }
    wait_label "$step" 10 enabled "${REDACT_CONFIRM_LABELS[@]}" || { save_outcome SKIP "no confirmation came up after \"Black out for good\""; return 0; }
    tap_label "$step" center-enabled "${REDACT_CONFIRM_LABELS[@]}" || { save_outcome SKIP "the confirmation's \"Black out\" could not be tapped"; return 0; }
    wait_label "$step" 60 enabled "${SAVE_LABELS[@]}" || { save_outcome SKIP "no enabled \"Save\" in the top bar within 60 s of blacking out"; return 0; }
    save_note "\"Black out\", typed \"$REDACT_WORD\", OCR on, \"Find and mark\", \"Black out for good\", confirmed"
    save_copy_as "$step" "$name" "$old" "$stem" "$before"
}

# refused_open STEP NAME MIME ROUTE HASH: a file the app must not open (a PDF without a readable
# page). A cold start with it must show the open failure with that reason instead of a document
# screen, keep the file's bytes and add nothing to its folder.
refused_open() {
    local step=$1 name=$2 mime=$3 route=$4 old=$5 xml="$OUT/$1.window.xml" uri output before after added deadline
    local seen=0 opened=0 shown=""
    uri="$URI_BASE/$(uri_encode "$name")"
    before=$(folder_list)
    sh_adb am force-stop "$PKG" || true
    if [ "$route" = filter ]; then
        output=$(sh_adb am start -W -a android.intent.action.VIEW -d "$uri" -t "$mime" -p "$PKG" 2>&1 || true)
    else
        output=$(sh_adb am start -W -a android.intent.action.VIEW -d "$uri" -t "$mime" -n "$ACTIVITY" 2>&1 || true)
    fi
    echo "$output" > "$OUT/$step.am.txt"
    if grep -qE '^Error|Exception|unable to resolve' <<< "$output"; then
        save_outcome SKIP "the intent did not start the app: $(grep -m1 -E 'Error|Exception|unable' <<< "$output")"
        return 0
    fi
    deadline=$(($(date +%s) + OPEN_TIMEOUT))
    while :; do
        if ui_dump "$xml"; then
            if ui_query "$xml" contains "${FAILURE_TEXTS[@]}"; then
                shown=$(ui_query "$xml" show "${FAILURE_TEXTS[@]}" | head -n 1 || true)
                if ui_query "$xml" contains "${NO_PAGES_TEXTS[@]}"; then seen=1; fi
                break
            fi
            if ui_query "$xml" exact "${BACK_LABELS[@]}" && ui_query "$xml" "$TITLE_MODE" "${name%.*}" "$name"; then
                opened=1
                break
            fi
        fi
        alive || break
        [ "$(date +%s)" -lt "$deadline" ] || break
        sleep "$POLL"
    done
    # Anything written after the message (a copy, a repaired file) has time to show.
    sleep 3
    after=$(folder_list)
    added=$(added_files "$before" "$after")
    if ! original_kept "$name" "$old"; then
        save_outcome FAIL "$ORIGINAL_STATE"
    elif [ -n "$added" ]; then
        save_outcome FAIL "files appeared next to it: $added"
    elif [ "$opened" = 1 ]; then
        save_outcome FAIL "a document screen opened for a PDF without a readable page (an empty viewer, from which an empty PDF could be saved); $ORIGINAL_STATE"
    elif [ "$seen" = 1 ]; then
        save_outcome PASS "\"$shown\" shown, $ORIGINAL_STATE, nothing added to its folder"
    elif [ -n "$shown" ]; then
        save_outcome FAIL "opening failed for another reason: \"$shown\" (expected \"${NO_PAGES_TEXTS[0]}\"); $ORIGINAL_STATE"
    else
        save_outcome SKIP "neither the open failure nor a document screen was seen within $OPEN_TIMEOUT s; $ORIGINAL_STATE, nothing added to its folder"
    fi
}

# save_case NAME MIME ROUTE STEP CASE: cold start with the document, then the case's driver
# (block-pdf-open: the start itself is the case).
save_case() {
    local name=$1 mime=$2 route=$3 step=$4 case=$5 old mark found why
    S_RESULT=""
    S_DETAIL=""
    S_COPY="$OUT/$step.saved-$name"
    old=$(hash_of "$SAMPLES/$name")
    if [ "$case" != block-pdf-open ]; then
        open_document "$name" "$mime" "$route" viewer small "$step-open"
        if [ "$LAST_RESULT" != PASS ]; then
            record "$step" SKIP "the document did not open (see $step-open)"
            return
        fi
    fi
    mark=$(log_mark)
    # A driver leaves its outcome in S_RESULT and returns 0: under set -e any other status would
    # end the whole run.
    case "$case" in
        docx | udf) save_word "$step" "$name" "$old" ;;
        xlsx) save_sheet "$step" "$name" "$old" ;;
        pptx) save_slides "$step" "$name" "$old" ;;
        pptx-huge) save_slides "$step" "$name" "$old" 60 ;;
        txt-utf8 | txt-1254) save_text "$step" "$name" "$old" ;;
        block-xlsx) block_sheet "$step" "$name" "$old" ;;
        block-docx) block_word "$step" "$name" "$old" ;;
        block-pptx) block_slides "$step" "$name" "$old" ;;
        block-txt) block_text "$step" "$name" "$old" ;;
        pdf) save_pdf "$step" "$name" "$old" ;;
        redact-scan) save_redact_scan "$step" "$name" "$old" ;;
        block-pdf-open) refused_open "$step" "$name" "$mime" "$route" "$old" ;;
        *) save_outcome SKIP "unknown case \"$case\" in samples-save.tsv" ;;
    esac
    if [ "$S_RESULT" = WRITTEN ]; then
        if found=$(verify_saved "${case%-huge}" "$SAMPLES/$name" "$S_COPY" 2>&1); then S_RESULT=PASS; else S_RESULT=FAIL; fi
        save_note "pulled file: $found"
    fi
    # 160 MB are not kept with the logs.
    if [[ "$case" = *-huge ]]; then rm -f "$S_COPY"; fi
    if ! alive; then
        S_RESULT=FAIL
        save_note "the app process is gone after saving"
    fi
    screenshot "$step"
    if ! check_logs "$step" "$mark"; then
        S_RESULT=FAIL
        save_note "crash signals in logcat (see the log above and $step.logcat.txt)"
    fi
    if [ "$S_RESULT" = FAIL ]; then
        case "$case" in
            docx | udf | pptx | pptx-huge | block-docx | block-pptx | pdf | redact-scan | block-pdf-open)
                why=$(app_log "$SAVE_LOG_TAG" "$name")
                [ -z "$why" ] || save_note "app log: $why"
                ;;
        esac
    fi
    # Blacking out a scan is checked WARN-only: a failed check is reported as a warning unless the
    # opened file was written over or the app crashed (those stay failures).
    if [ "$case" = redact-scan ] && [ "$S_RESULT" = FAIL ] && [[ "$S_DETAIL" != *"written over"* ]] && [[ "$S_DETAIL" != *"crash"* ]] && [[ "$S_DETAIL" != *"process is gone"* ]]; then
        echo "::warning title=Emulator smoke test: $step (black-out of a scan)::$S_DETAIL"
        S_RESULT=WARN
    fi
    if [ "$S_RESULT" = SKIP ]; then echo "::warning title=Emulator smoke test: $step skipped::$S_DETAIL"; fi
    record "$step" "${S_RESULT:-SKIP}" "${S_DETAIL:-the driver decided nothing}"
    sh_adb am force-stop "$PKG" || true
    if [ "$S_RESULT" = FAIL ]; then clear_crash_report; fi
}

save_pass() {
    local list="$SAMPLES/samples-save.tsv" elapsed name mime route step case
    # Shorter than the open-only passes: the edit that follows also gives a late crash time.
    local SETTLE=3
    PASS=3
    TITLE_MODE=title
    METRICS="$OUT/metrics-save.tsv"
    (IFS=$'\t'; columns=(step result "${M_COLUMNS[@]}"); printf '%s\n' "${columns[*]}") > "$METRICS"
    SAVE_STARTED=$(date +%s)
    elapsed=$(((SAVE_STARTED - RUN_STARTED) / 60))
    if [ ! -s "$list" ]; then
        record save-setup SKIP "no samples-save.tsv in $SAMPLES"
        return
    fi
    if [ "$elapsed" -ge $((SAVE_TIME_LIMIT - 4)) ]; then
        echo "::warning title=Emulator smoke test: save pass skipped::the earlier passes took $elapsed min (limit $SAVE_TIME_LIMIT min)"
        record save-setup SKIP "skipped: the earlier passes took $elapsed min, too close to the $SAVE_TIME_LIMIT min limit"
        return
    fi
    log "save pass: edit, save over the file, check it with adb"
    while IFS=$'\t' read -r name _ <&3; do
        timeout 60 adb push "$SAMPLES/$name" "$DEVICE_DIR/$name" > /dev/null < /dev/null
    done 3< "$list"
    while IFS=$'\t' read -r name mime route _ _ step case <&3; do
        if [ $((($(date +%s) - RUN_STARTED) / 60)) -ge "$SAVE_TIME_LIMIT" ]; then
            record "$step" SKIP "skipped: the run reached its $SAVE_TIME_LIMIT min limit"
            continue
        fi
        save_case "$name" "$mime" "$route" "$step" "$case"
    done 3< "$list"
    sh_adb am force-stop "$PKG" || true
    SAVE_ENDED=$(date +%s)
}

# --------------------------------------------------------------------------------------------
# Fourth pass: edit, stop the app without saving, reopen and restore or discard ("Kurtarma")

RECOVERY_STARTED=""
RECOVERY_ENDED=""
# What recovery_open saw: "prompt" (the recovery prompt), "document" (the document screen and no
# prompt), "failed" (an open failure, a dead process or nothing in time); R_DETAIL says more.
R_SEEN=""
R_DETAIL=""
# How long recovery_open keeps looking for the prompt once the document screen is up (a workbook
# shows it only after its import notes were read on the engine thread).
RECOVERY_GRACE=5

# recovery_lines MARK [TEXT]: the app's "BadoRecovery" lines in the recorded logcat since MARK
# (those containing TEXT).
recovery_lines() { tail -n +"$(($1 + 1))" "$LOGCAT" 2> /dev/null | grep -F " $RECOVERY_LOG_TAG: " | grep -F -- "${2:-}" || true; }

# recovery_open STEP NAME MIME ROUTE: a cold start with the document (a VIEW intent, as in
# open_document); the screen is watched until the recovery prompt shows or the document screen has
# been up for RECOVERY_GRACE s without one. Sets R_SEEN and R_DETAIL; import notes are read away
# once. Always status 0.
recovery_open() {
    local step=$1 name=$2 mime=$3 route=$4 xml="$OUT/$1.window.xml" uri output started deadline doc_at="" notes=0
    R_SEEN=""
    R_DETAIL=""
    uri="$URI_BASE/$(uri_encode "$name")"
    sh_adb am force-stop "$PKG" || true
    started=$(date +%s)
    if [ "$route" = filter ]; then
        output=$(sh_adb am start -W -a android.intent.action.VIEW -d "$uri" -t "$mime" -p "$PKG" 2>&1 || true)
    else
        output=$(sh_adb am start -W -a android.intent.action.VIEW -d "$uri" -t "$mime" -n "$ACTIVITY" 2>&1 || true)
    fi
    echo "$output" > "$OUT/$step.am.txt"
    if grep -qE '^Error|Exception|unable to resolve' <<< "$output"; then
        R_SEEN=failed
        R_DETAIL="the intent did not start the app: $(grep -m1 -E 'Error|Exception|unable' <<< "$output")"
        return 0
    fi
    deadline=$((started + OPEN_TIMEOUT))
    while :; do
        if ! alive; then
            R_SEEN=failed
            R_DETAIL="the app process died while opening"
            break
        fi
        if ui_dump "$xml"; then
            if ui_query "$xml" exact "${RESTORE_LABELS[@]}" && ui_query "$xml" contains "${RECOVERY_TITLES[@]}"; then
                R_SEEN=prompt
                R_DETAIL="recovery prompt shown after $(($(date +%s) - started)) s"
                break
            fi
            if ui_query "$xml" contains "${FAILURE_TEXTS[@]}"; then
                R_SEEN=failed
                R_DETAIL="the app reported a problem on screen: $(ui_query "$xml" show "${FAILURE_TEXTS[@]}" | head -3 | tr '\n' ' ')"
                break
            fi
            if [ "$notes" = 0 ] && ui_query "$xml" exact "${IMPORT_NOTES[@]}"; then
                sh_adb input keyevent KEYCODE_BACK || true
                notes=1
            elif [ -z "$doc_at" ] && ui_query "$xml" exact "${BACK_LABELS[@]}" && ui_query "$xml" "$TITLE_MODE" "${name%.*}" "$name"; then
                doc_at=$(date +%s)
            fi
        fi
        if [ -n "$doc_at" ] && [ "$(date +%s)" -ge $((doc_at + RECOVERY_GRACE)) ]; then
            R_SEEN=document
            R_DETAIL="document screen after $((doc_at - started)) s and no recovery prompt within $RECOVERY_GRACE s more"
            break
        fi
        if [ "$(date +%s)" -ge "$deadline" ]; then
            R_SEEN=failed
            R_DETAIL="neither the document screen nor the recovery prompt within $OPEN_TIMEOUT s (see $step.png / $step.window.xml)"
            break
        fi
        sleep "$POLL"
    done
    screenshot "$step"
}

# recovery_word_edit STEP: the save pass's Word edit, then (Back out of editing if needed) until the
# top bar shows "Save" (only a changed document has it). Status 1 (and a SKIP) when it does not.
recovery_word_edit() {
    local step=$1 xml="$OUT/$1.window.xml" i
    word_edit "$step" || return 1
    # The first Back may only close the keyboard; leaving editing brings Save to the top bar.
    for i in 1 2 3 4; do
        if ui_dump "$xml" && ui_query "$xml" exact "${SAVE_LABELS[@]}"; then
            save_note "typed \"$TYPED_WORD\" after \"Edit\", left editing: \"Save\" in the top bar"
            return 0
        fi
        if [ "$i" -lt 4 ]; then
            sh_adb input keyevent KEYCODE_BACK || true
            sleep 2
        fi
    done
    save_outcome SKIP "no \"Save\" in the top bar after typing \"$TYPED_WORD\" and leaving editing: the edit did not reach the document"
    return 1
}

# recovery_text_edit STEP: the save pass's text edit without "Save": "Edit", the word typed into
# the text; the top bar's "Save" must be enabled (only a changed draft enables it). Status 1 (and a
# SKIP) when it is not.
recovery_text_edit() {
    local step=$1
    text_type "$step" || return 1
    if ! wait_label "$step" 5 enabled "${SAVE_LABELS[@]}"; then
        save_outcome SKIP "no enabled \"Save\" in the top bar after typing \"$TYPED_WORD\": the draft did not count as changed"
        return 1
    fi
    save_note "typed \"$TYPED_WORD\" after \"Edit\", not saved: \"Save\" enabled in the top bar"
}

# recovery_pdf_edit STEP: the save pass's form fill without saving: "Fill in form", the word typed
# into the form's first field (a text field), "Apply"; the top bar's "Save" must come up enabled
# (only an edited PDF has it). Status 1 (and a SKIP) when a step is not there.
recovery_pdf_edit() {
    local step=$1 xml="$OUT/$1.window.xml" at typed
    pdf_tool "$step" "${FORM_FILL_LABELS[@]}" || { save_outcome SKIP "no \"Fill in form\" in the PDF tool bar (on screen: $(ui_labels "$xml"))"; return 1; }
    wait_label "$step" 15 exact "${APPLY_LABELS[@]}" || { save_outcome SKIP "the form sheet (\"Apply\") did not come up after \"Fill in form\""; return 1; }
    at=$(ui_query "$xml" field-center) || { save_outcome SKIP "no text field in the form sheet"; return 1; }
    tap_at "$at"
    sleep 1
    sh_adb input text "$TYPED_WORD"
    sleep 1
    ui_dump "$xml" || true
    typed=$(field_text "$step")
    [[ "$typed" == *"$TYPED_WORD"* ]] || { save_outcome SKIP "the typed \"$TYPED_WORD\" did not reach the form's first field (it shows \"$typed\")"; return 1; }
    tap_label "$step" center-enabled "${APPLY_LABELS[@]}" || { save_outcome SKIP "no enabled \"Apply\" in the form sheet"; return 1; }
    wait_label "$step" 20 enabled "${SAVE_LABELS[@]}" || { save_outcome SKIP "no enabled \"Save\" in the top bar after \"Apply\": the form was not filled"; return 1; }
    save_note "\"Fill in form\", typed \"$TYPED_WORD\" into its first field, \"Apply\", not saved: \"Save\" in the top bar"
}

# recovery_wait_copy MARK NAME: waits at least RECOVERY_WAIT s, and until the app logged the
# recovery copy of NAME as written (at most 25 s); notes which.
recovery_wait_copy() {
    local mark=$1 name=$2 started waited
    started=$(date +%s)
    while :; do
        waited=$(($(date +%s) - started))
        if [ "$waited" -ge "$RECOVERY_WAIT" ] && [ -n "$(recovery_lines "$mark" "copy written: $name")" ]; then
            save_note "recovery copy logged as written, app force-stopped after $waited s"
            return 0
        fi
        if [ "$waited" -ge 25 ]; then
            save_note "no \"copy written\" log line within $waited s of the edit, app force-stopped anyway"
            return 0
        fi
        sleep 1
    done
}

# recovery_wait_settled MARK NAME: after a Word edit (MARK taken once it was done): waits until the
# app logged a copy of NAME written after MARK, at most RECOVERY_SETTLE s; notes which. A copy made
# before MARK may hold only the start of the typing.
recovery_wait_settled() {
    local mark=$1 name=$2 started waited line
    started=$(date +%s)
    while :; do
        waited=$(($(date +%s) - started))
        line=$(recovery_lines "$mark" "copy written: $name" | tail -n 1)
        if [ -n "$line" ]; then
            save_note "a copy written after the edit ($(printf '%s' "$line" | grep -oE '[0-9]+ bytes' || true), $waited s after it)"
            return 0
        fi
        if [ "$waited" -ge "$RECOVERY_SETTLE" ]; then
            save_note "no copy written within $waited s after the edit, only before (the search after \"Restore\" tells whether it holds the whole word)"
            return 0
        fi
        sleep 1
    done
}

# recovery_restored_sheet STEP: after "Restore", the formula bar (A1 is selected again) must show
# the typed number; status 1 when it does not within 15 s. R_DETAIL says what was seen.
recovery_restored_sheet() {
    local step=$1 xml="$OUT/$1.window.xml" deadline shown="" bar="no \"Save\" in the top bar"
    deadline=$(($(date +%s) + 15))
    while :; do
        if ui_dump "$xml"; then
            shown=$(field_text "$step")
            if [ "$shown" = "$TYPED_NUMBER" ]; then
                if ui_query "$xml" exact "${SAVE_LABELS[@]}"; then bar="\"Save\" in the top bar"; fi
                R_DETAIL="the formula bar shows A1 = $shown again, $bar"
                return 0
            fi
        fi
        if [ "$(date +%s)" -ge "$deadline" ]; then
            R_DETAIL="the formula bar shows \"$shown\" after \"Restore\", not the typed $TYPED_NUMBER: the edit did not come back"
            return 1
        fi
        sleep 1
    done
}

# recovery_restored_text STEP: after "Restore" the editor's field must hold the typed word (the
# draft comes back into editing) and the top bar's "Save" must be enabled (the draft differs from
# the file); status 1 when not within 15 s. R_DETAIL says what was seen.
recovery_restored_text() {
    local step=$1 xml="$OUT/$1.window.xml" deadline shown="" has_word=0
    deadline=$(($(date +%s) + 15))
    while :; do
        if ui_dump "$xml"; then
            shown=$(field_text "$step")
            has_word=0
            if [[ "$shown" == *"$TYPED_WORD"* ]]; then has_word=1; fi
            if [ "$has_word" = 1 ] && ui_query "$xml" enabled "${SAVE_LABELS[@]}"; then
                R_DETAIL="the editor holds \"$TYPED_WORD\" again, \"Save\" enabled in the top bar"
                return 0
            fi
        fi
        if [ "$(date +%s)" -ge "$deadline" ]; then
            if [ "$has_word" = 1 ]; then
                R_DETAIL="the editor holds \"$TYPED_WORD\" after \"Restore\", but the top bar has no enabled \"Save\" (the draft does not count as changed)"
            elif [ -z "$shown" ]; then
                R_DETAIL="no text field with the restored draft within 15 s of \"Restore\" (on screen: $(ui_labels "$xml"))"
            else
                R_DETAIL="the editor's text lacks the typed \"$TYPED_WORD\" after \"Restore\": the edit did not come back"
            fi
            return 1
        fi
        sleep 1
    done
}

# recovery_restored_pdf STEP: after "Restore" the top bar must show an enabled "Save" (only an
# edited PDF has it; status 1 when it does not within 20 s); then "Fill in form" again: its first
# field must show the typed word (status 1 when it shows something else). Without the form sheet
# only "Save" is checked. The sheet is closed with "Cancel". R_DETAIL says what was seen.
recovery_restored_pdf() {
    local step=$1 xml="$OUT/$1.window.xml" shown
    if ! wait_label "$step" 20 enabled "${SAVE_LABELS[@]}"; then
        R_DETAIL="no enabled \"Save\" in the top bar within 20 s of \"Restore\": the copy was not opened as an edited document"
        return 1
    fi
    R_DETAIL="\"Save\" in the top bar (the document counts as edited)"
    if ! pdf_tool "$step" "${FORM_FILL_LABELS[@]}" || ! wait_label "$step" 15 exact "${APPLY_LABELS[@]}"; then
        R_DETAIL="$R_DETAIL; the form sheet could not be opened again, so the restored field was not checked"
        return 0
    fi
    if ! ui_query "$xml" field-center > /dev/null; then
        R_DETAIL="$R_DETAIL; no text field in the form sheet, so the restored field was not checked"
        tap_label "$step" center-exact "${CANCEL_LABELS[@]}" || true
        return 0
    fi
    shown=$(field_text "$step")
    tap_label "$step" center-exact "${CANCEL_LABELS[@]}" || true
    if [[ "$shown" != *"$TYPED_WORD"* ]]; then
        R_DETAIL="$R_DETAIL, but the form's first field shows \"$shown\", not the typed \"$TYPED_WORD\": the copy lacks the edit"
        return 1
    fi
    R_DETAIL="$R_DETAIL; the form's first field shows \"$TYPED_WORD\" again"
}

# recovery_restored_word STEP: after "Restore" the top bar must show "Save" (status 1 when it does
# not within 15 s); then the viewer's search for the typed word sets W_FOUND to "yes", "no" or ""
# (the search could not be used). R_DETAIL says what was seen.
W_FOUND=""
recovery_restored_word() {
    local step=$1 xml="$OUT/$1.window.xml" at counter="" deadline
    W_FOUND=""
    if ! wait_label "$step" 15 exact "${SAVE_LABELS[@]}"; then
        R_DETAIL="no \"Save\" in the top bar within 15 s of \"Restore\": the copy was not opened"
        return 1
    fi
    R_DETAIL="\"Save\" in the top bar again"
    if ! tap_label "$step" center-exact "${SEARCH_LABELS[@]}"; then
        R_DETAIL="$R_DETAIL; no \"Search\" in the top bar, so the restored text was not checked"
        return 0
    fi
    sleep 1
    ui_dump "$xml" || true
    if ! at=$(ui_query "$xml" field-center); then
        R_DETAIL="$R_DETAIL; no search field after \"Search\", so the restored text was not checked"
        return 0
    fi
    tap_at "$at"
    sleep 1
    sh_adb input text "$TYPED_WORD"
    deadline=$(($(date +%s) + 15))
    while :; do
        sleep 1
        if ui_dump "$xml"; then
            # The counter beside the field ("1/1"); the top bar's page counter looks the same.
            counter=$(ui_query "$xml" after-field 2> /dev/null || true)
            if [[ "$counter" =~ ^[0-9]+/[0-9]+$ ]]; then
                W_FOUND=yes
                R_DETAIL="$R_DETAIL; the search finds \"$TYPED_WORD\" ($counter)"
                return 0
            fi
            if ui_query "$xml" exact "${NO_MATCH_TEXTS[@]}"; then
                W_FOUND=no
                R_DETAIL="$R_DETAIL; the search finds no \"$TYPED_WORD\": the restored document lacks the typed word"
                recovery_word_prefix "$step"
                return 0
            fi
        fi
        if [ "$(date +%s)" -ge "$deadline" ]; then
            R_DETAIL="$R_DETAIL; the search showed no result within 15 s (beside the field: \"$counter\"), so the restored text was not checked"
            return 0
        fi
    done
}

# recovery_word_prefix STEP: after the search found no TYPED_WORD, the field is cut back to the
# word's first three letters: found, the copy holds part of the typing (it was made while the word
# was typed and not again after it); not found, none of it (or the search itself does not work).
# Adds to R_DETAIL.
recovery_word_prefix() {
    local step=$1 xml="$OUT/$1-prefix.window.xml" prefix=${TYPED_WORD:0:3} counter="" i deadline
    for ((i = 3; i < ${#TYPED_WORD}; i++)); do sh_adb input keyevent KEYCODE_DEL || true; done
    deadline=$(($(date +%s) + 10))
    while :; do
        sleep 1
        if ui_dump "$xml"; then
            counter=$(ui_query "$xml" after-field 2> /dev/null || true)
            if [[ "$counter" =~ ^[0-9]+/[0-9]+$ ]]; then
                R_DETAIL="$R_DETAIL; \"$prefix\" is found ($counter): the copy holds only part of the typed word, made while it was typed and not again after"
                return 0
            fi
            if ui_query "$xml" exact "${NO_MATCH_TEXTS[@]}"; then
                R_DETAIL="$R_DETAIL; \"$prefix\" is not found either: none of the typing is in the copy (or the search does not work)"
                return 0
            fi
        fi
        if [ "$(date +%s)" -ge "$deadline" ]; then
            R_DETAIL="$R_DETAIL; the search for \"$prefix\" showed no result within 10 s (beside the field: \"$counter\")"
            return 0
        fi
    done
}

# recovery_discarded STEP FIRST: after "Discard" the formula bar must show A1's old text FIRST and
# the top bar no "Save"; then a third cold start must offer nothing. Leaves its outcome in S_RESULT.
recovery_discarded() {
    local step=$1 first=$2 name=$3 mime=$4 route=$5 xml="$OUT/$1.window.xml" shown again_mark
    sleep 3
    ui_dump "$xml" || true
    shown=$(field_text "$step")
    if [ "$shown" = "$TYPED_NUMBER" ] || { [ -n "$first" ] && [ "$shown" != "$first" ]; }; then
        save_outcome FAIL "after \"Discard\" the formula bar shows \"$shown\", not A1's old \"$first\""
        return 0
    fi
    if ui_query "$xml" exact "${SAVE_LABELS[@]}"; then
        save_outcome FAIL "after \"Discard\" the top bar still offers \"Save\" (the workbook counts as changed)"
        return 0
    fi
    save_note "\"Discard\": A1 shows \"$shown\" again, no \"Save\""
    again_mark=$(log_mark)
    recovery_open "$step-again" "$name" "$mime" "$route"
    if [ "$R_SEEN" = prompt ]; then
        tap_label "$step" center-exact "${DISCARD_LABELS[@]}" || true
        save_outcome FAIL "the third cold start offered a recovery copy again: \"Discard\" did not delete it"
    elif [ "$R_SEEN" != document ]; then
        save_outcome FAIL "the third cold start failed: $R_DETAIL"
    elif [ -n "$(recovery_lines "$again_mark" "offered: $name")" ]; then
        save_outcome FAIL "the third cold start found a recovery copy (app log), though no prompt was seen"
    else
        save_outcome PASS "third cold start: $R_DETAIL"
    fi
}

# recovery_case NAME MIME ROUTE STEP CASE: cold start, the edit, the wait for the recovery copy,
# `am force-stop`, a cold start with the same file, then "Restore" or "Discard" and the checks.
recovery_case() {
    local name=$1 mime=$2 route=$3 step=$4 case=$5 xml="$OUT/$4.window.xml" old mark before after added first="" why
    S_RESULT=""
    S_DETAIL=""
    old=$(hash_of "$SAMPLES/$name")
    before=$(folder_list)
    mark=$(log_mark)
    recovery_open "$step-open" "$name" "$mime" "$route"
    if [ "$R_SEEN" = prompt ]; then
        # A copy left by an earlier run on this device: thrown away so the case starts clean.
        tap_label "$step" center-exact "${DISCARD_LABELS[@]}" || true
        save_note "a recovery copy from an earlier run was offered and discarded"
        if wait_label "$step" 15 exact "${BACK_LABELS[@]}"; then R_SEEN=document; fi
    fi
    if [ "$R_SEEN" != document ]; then
        save_outcome SKIP "the document did not open: $R_DETAIL"
    else
        case "$case" in
            recover-xlsx | discard-xlsx)
                ui_dump "$xml" || true
                first=$(field_text "$step")
                if sheet_edit "$step" && ! wait_label "$step" 10 exact "${SAVE_LABELS[@]}"; then
                    save_outcome SKIP "no \"Save\" in the top bar after the edit (field shows \"$(field_text "$step")\"): the edit was not taken"
                fi
                ;;
            recover-docx)
                if recovery_word_edit "$step"; then recovery_wait_settled "$(log_mark)" "$name"; fi
                ;;
            recover-txt)
                if recovery_text_edit "$step"; then recovery_wait_settled "$(log_mark)" "$name"; fi
                ;;
            recover-pdf) recovery_pdf_edit "$step" || true ;;
            *) save_outcome SKIP "unknown case \"$case\" in samples-recovery.tsv" ;;
        esac
    fi
    if [ -z "$S_RESULT" ]; then
        recovery_wait_copy "$mark" "$name"
        # No onStop, no copy on leaving: what a crash or the system ending the app leaves behind.
        sh_adb am force-stop "$PKG" || true
        sleep 1
        if alive; then save_note "the process was still there after am force-stop"; fi
        recovery_open "$step-reopen" "$name" "$mime" "$route"
        if [ "$R_SEEN" = document ]; then
            save_outcome FAIL "reopened without saving: $R_DETAIL, so the unsaved edit is lost"
        elif [ "$R_SEEN" != prompt ]; then
            save_outcome FAIL "reopening failed: $R_DETAIL"
        elif [ "$case" = discard-xlsx ]; then
            save_note "$R_DETAIL"
            if tap_label "$step" center-exact "${DISCARD_LABELS[@]}"; then
                recovery_discarded "$step" "$first" "$name" "$mime" "$route"
            else
                save_outcome SKIP "the prompt's \"Discard\" could not be tapped"
            fi
        else
            save_note "$R_DETAIL"
            if ! tap_label "$step" center-exact "${RESTORE_LABELS[@]}"; then
                save_outcome SKIP "the prompt's \"Restore\" could not be tapped"
            elif [ "$case" = recover-xlsx ]; then
                if recovery_restored_sheet "$step"; then save_outcome PASS "\"Restore\": $R_DETAIL"; else save_outcome FAIL "$R_DETAIL"; fi
            elif [ "$case" = recover-txt ]; then
                if recovery_restored_text "$step"; then save_outcome PASS "\"Restore\": $R_DETAIL"; else save_outcome FAIL "$R_DETAIL"; fi
            elif [ "$case" = recover-pdf ]; then
                if recovery_restored_pdf "$step"; then save_outcome PASS "\"Restore\": $R_DETAIL"; else save_outcome FAIL "$R_DETAIL"; fi
            elif ! recovery_restored_word "$step"; then
                save_outcome FAIL "$R_DETAIL"
            elif [ "$W_FOUND" = no ]; then
                save_outcome FAIL "\"Restore\": $R_DETAIL"
            else
                save_outcome PASS "\"Restore\": $R_DETAIL"
            fi
        fi
    fi
    # Whatever happened, nothing was saved: the opened file keeps its bytes and has no company.
    after=$(folder_list)
    added=$(added_files "$before" "$after")
    if ! original_kept "$name" "$old"; then
        S_RESULT=FAIL
        save_note "$ORIGINAL_STATE although nothing was saved"
    else
        save_note "$ORIGINAL_STATE"
    fi
    if [ -n "$added" ]; then
        S_RESULT=FAIL
        save_note "files appeared next to it: $added"
    fi
    screenshot "$step"
    if ! check_logs "$step" "$mark"; then
        S_RESULT=FAIL
        save_note "crash signals in logcat (see the log above and $step.logcat.txt)"
    fi
    if [ "$S_RESULT" = FAIL ]; then
        why=$(app_log "$RECOVERY_LOG_TAG" "$name")
        save_note "app log: ${why:-no $RECOVERY_LOG_TAG line for $name}"
    fi
    if [ "$S_RESULT" = SKIP ]; then echo "::warning title=Emulator smoke test: $step skipped::$S_DETAIL"; fi
    record "$step" "${S_RESULT:-SKIP}" "${S_DETAIL:-the driver decided nothing}"
    sh_adb am force-stop "$PKG" || true
    if [ "$S_RESULT" = FAIL ]; then clear_crash_report; fi
}

# recovery_home STEP: a cold start of the home screen (the update check off, as in launch_home),
# the keyboard closed.
recovery_home() {
    sh_adb am force-stop "$PKG" || true
    sh_adb am start -W -n "$ACTIVITY" --ez "$NO_UPDATE_CHECK" true > "$OUT/$1.am.txt" 2>&1 || true
    sleep 2
    hide_keyboard
}

# recovery_new_drop STEP: on a new workbook's screen with unsaved edits, Back (after the keyboard
# is closed) until the unsaved-changes question shows, then "Exit without saving", which deletes
# its recovery copy. Status 1 when the question did not come up (or the home screen was already
# back) within three tries.
recovery_new_drop() {
    local step=$1 xml="$OUT/$1.window.xml" i
    for i in 1 2 3; do
        hide_keyboard
        if ui_dump "$xml" && ui_query "$xml" exact "${UNSAVED_NEW_TITLES[@]}"; then return 1; fi
        sh_adb input keyevent KEYCODE_BACK || true
        if wait_label "$step" 5 exact "${LEAVE_DISCARD_LABELS[@]}"; then
            tap_label "$step" center-exact "${LEAVE_DISCARD_LABELS[@]}" || return 1
            sleep 2
            return 0
        fi
    done
    return 1
}

# recovery_new_case STEP (recover-new-xlsx): "New" → "New spreadsheet" on the home screen (a
# workbook with no file), the save pass's cell edit (A1 becomes TYPED_NUMBER; "Save" must come
# up), the copy logged as written ("copy written: bado-new:…"), `am force-stop`, a cold start of
# the home screen: the card "Unsaved new workbook" must be there. Its "Restore" must open the
# workbook with A1 = TYPED_NUMBER in the formula bar. Then Back and "Exit without saving" (the
# person throws it away), and one more cold start must show no card: nothing is left behind for
# the later passes. No file may appear in the samples folder. A card left by an earlier run is
# opened and closed without saving first.
recovery_new_case() {
    local step=$1 xml="$OUT/$1.window.xml" mark copy_mark before after added why
    S_RESULT=""
    S_DETAIL=""
    before=$(folder_list)
    mark=$(log_mark)
    recovery_home "$step-home"
    if wait_label "$step" 5 exact "${UNSAVED_NEW_TITLES[@]}"; then
        tap_label "$step" center-exact "${RESTORE_LABELS[@]}" || true
        sleep 3
        if recovery_new_drop "$step-old"; then save_note "a card from an earlier run was opened and closed without saving"; fi
        recovery_home "$step-home"
    fi
    # The home screen remembers its segment: in the trash "New" is hidden.
    files_segment "$step-all" "${ALL_DOCUMENTS_LABELS[@]}" || true
    hide_keyboard
    # Copies written while an earlier run's card was cleared up are not this case's.
    copy_mark=$(log_mark)
    if ! wait_label "$step" 30 exact "${NEW_LABELS[@]}"; then
        save_outcome SKIP "no \"${NEW_LABELS[0]}\" button on the home screen within 30 s (on screen: $(ui_labels "$xml"))"
    else
        tap_label "$step" center-exact "${NEW_LABELS[@]}" || true
        if ! wait_label "$step" 10 exact "${NEW_SHEET_LABELS[@]}"; then
            save_outcome SKIP "the \"${NEW_LABELS[0]}\" menu has no \"${NEW_SHEET_LABELS[0]}\""
        else
            tap_label "$step" center-exact "${NEW_SHEET_LABELS[@]}" || true
            if ! wait_label "$step" 20 exact "${BACK_LABELS[@]}"; then
                save_outcome SKIP "the new workbook did not open within 20 s (on screen: $(ui_labels "$xml"))"
            elif sheet_edit "$step" && ! wait_label "$step" 10 exact "${SAVE_LABELS[@]}"; then
                save_outcome SKIP "no \"Save\" in the top bar after the edit (field shows \"$(field_text "$step")\"): the edit was not taken"
            fi
        fi
    fi
    if [ -z "$S_RESULT" ]; then
        recovery_wait_copy "$copy_mark" "bado-new:"
        # No onStop, no copy on leaving: what a crash or the system ending the app leaves behind.
        sh_adb am force-stop "$PKG" || true
        sleep 1
        recovery_home "$step-reopen"
        if ! wait_label "$step" 15 exact "${UNSAVED_NEW_TITLES[@]}"; then
            save_outcome FAIL "no \"${UNSAVED_NEW_TITLES[0]}\" card on the home screen after the cold start: the unsaved new workbook is lost (on screen: $(ui_labels "$xml"))"
        elif ! tap_label "$step" center-exact "${RESTORE_LABELS[@]}"; then
            save_outcome SKIP "the card's \"Restore\" could not be tapped"
        elif ! recovery_restored_sheet "$step"; then
            save_outcome FAIL "$R_DETAIL"
            # Not left for the later passes.
            recovery_new_drop "$step-drop" || true
        else
            save_note "the home card was shown, \"Restore\": $R_DETAIL"
            if ! recovery_new_drop "$step-drop"; then
                save_outcome PASS "the workbook could not be closed with \"Exit without saving\", so its copy may stay"
                echo "::warning title=Emulator smoke test: $step::the restored workbook could not be closed without saving; its home card may show in later passes"
            else
                recovery_home "$step-again"
                if wait_label "$step" 8 exact "${UNSAVED_NEW_TITLES[@]}"; then
                    save_outcome FAIL "after \"Exit without saving\" the home card is still there: the copy was not deleted"
                else
                    save_outcome PASS "\"Exit without saving\" deleted the copy: no card at the next cold start"
                fi
            fi
        fi
    fi
    after=$(folder_list)
    added=$(added_files "$before" "$after")
    if [ -n "$added" ]; then
        S_RESULT=FAIL
        save_note "files appeared in the samples folder although nothing was saved: $added"
    fi
    screenshot "$step"
    if ! check_logs "$step" "$mark"; then
        S_RESULT=FAIL
        save_note "crash signals in logcat (see the log above and $step.logcat.txt)"
    fi
    if [ "$S_RESULT" = FAIL ]; then
        why=$(app_log "$RECOVERY_LOG_TAG" "bado-new:")
        save_note "app log: ${why:-no $RECOVERY_LOG_TAG line for a new workbook}"
    fi
    if [ "$S_RESULT" = SKIP ]; then echo "::warning title=Emulator smoke test: $step skipped::$S_DETAIL"; fi
    record "$step" "${S_RESULT:-SKIP}" "${S_DETAIL:-the driver decided nothing}"
    sh_adb am force-stop "$PKG" || true
    if [ "$S_RESULT" = FAIL ]; then clear_crash_report; fi
}

recovery_pass() {
    local list="$SAMPLES/samples-recovery.tsv" elapsed name mime route step case
    PASS=4
    TITLE_MODE=title
    RECOVERY_STARTED=$(date +%s)
    elapsed=$(((RECOVERY_STARTED - RUN_STARTED) / 60))
    if [ ! -s "$list" ]; then
        record recovery-setup SKIP "no samples-recovery.tsv in $SAMPLES"
        return
    fi
    if [ "$elapsed" -ge $((RECOVERY_TIME_LIMIT - 3)) ]; then
        echo "::warning title=Emulator smoke test: recovery pass skipped::the earlier passes took $elapsed min (limit $RECOVERY_TIME_LIMIT min)"
        record recovery-setup SKIP "skipped: the earlier passes took $elapsed min, too close to the $RECOVERY_TIME_LIMIT min limit"
        return
    fi
    log "recovery pass: edit, stop the app without saving, reopen, restore or discard"
    while IFS=$'\t' read -r name _ <&3; do
        timeout 60 adb push "$SAMPLES/$name" "$DEVICE_DIR/$name" > /dev/null < /dev/null
    done 3< "$list"
    while IFS=$'\t' read -r name mime route _ _ step case <&3; do
        if [ $((($(date +%s) - RUN_STARTED) / 60)) -ge "$RECOVERY_TIME_LIMIT" ]; then
            record "$step" SKIP "skipped: the run reached its $RECOVERY_TIME_LIMIT min limit"
            continue
        fi
        recovery_case "$name" "$mime" "$route" "$step" "$case"
    done 3< "$list"
    # A new workbook has no file, so no row in samples-recovery.tsv: driven from the home screen.
    if [ $((($(date +%s) - RUN_STARTED) / 60)) -ge "$RECOVERY_TIME_LIMIT" ]; then
        record recover-new-xlsx SKIP "skipped: the run reached its $RECOVERY_TIME_LIMIT min limit"
    else
        recovery_new_case recover-new-xlsx
    fi
    sh_adb am force-stop "$PKG" || true
    RECOVERY_ENDED=$(date +%s)
}

# --------------------------------------------------------------------------------------------
# Last pass: Google Play phone screenshots ("Mağaza ekran görüntüleri"). Cosmetic: it runs in a
# subshell whose errors are ignored, and a problem is a ::warning, never a failed step.

SHOTS_STORE="$SAMPLES/store"
SHOTS_DIR="$OUT/play-screenshots"
# One line per screenshot: locale, name, OK/SKIP/FAIL, detail (finish() puts it in the summary).
SHOTS_LOG="$OUT/play-screenshots.tsv"
SHOTS_DEVICE_DIR=/sdcard/Documents
SHOTS_URI_BASE=content://$PKG.files/storage/Documents
SHOTS_STARTED=""
SHOTS_ENDED=""

# shot_note LOCALE NAME RESULT DETAIL
shot_note() {
    printf '%s\t%s\t%s\t%s\n' "$1" "$2" "$3" "$4" >> "$SHOTS_LOG"
    log "screenshot $1/$2: $3 - $4"
    [ "$3" = OK ] || echo "::warning title=Play screenshot $1/$2::$4"
}

shots_time_left() { [ $((($(date +%s) - RUN_STARTED) / 60)) -lt "$SHOTS_TIME_LIMIT" ]; }

# A path quoted for the device's shell (adb shell joins its arguments into one command line).
device_quote() { printf "'%s'" "${1//\'/\'\\\'\'}"; }

# png_check FILE: prints "WIDTHxHEIGHT" of a PNG; status 1 if it is not one, 2 if Play would refuse
# its size (each side 320-3840 px, the long side at most twice the short one).
png_check() {
    python3 - "$1" <<'PY'
import struct, sys
try:
    head = open(sys.argv[1], "rb").read(24)
except OSError:
    sys.exit(1)
if len(head) < 24 or head[:8] != b"\x89PNG\r\n\x1a\n" or head[12:16] != b"IHDR":
    sys.exit(1)
w, h = struct.unpack(">II", head[16:24])
print(f"{w}x{h}")
sys.exit(0 if 320 <= min(w, h) and max(w, h) <= 3840 and max(w, h) <= 2 * min(w, h) else 2)
PY
}

# shot_capture LOCALE NAME: the screen as LOCALE/NAME.png.
shot_capture() {
    local file="$SHOTS_DIR/$1/$2.png" size status=0
    timeout 30 adb exec-out screencap -p > "$file" 2> /dev/null < /dev/null || true
    size=$(png_check "$file") || status=$?
    case "$status" in
        0) shot_note "$1" "$2" OK "$size" ;;
        2) shot_note "$1" "$2" FAIL "$size is outside Play's limits (320-3840 px, at most 2:1); kept" ;;
        *) rm -f "$file"; shot_note "$1" "$2" FAIL "screencap gave no PNG" ;;
    esac
}

demo() { sh_adb am broadcast -a com.android.systemui.demo -e command "$@" > /dev/null 2>&1 || true; }

# System UI's demo mode: a fixed clock, full battery and signal, no notification icons.
demo_enter() {
    sh_adb settings put global sysui_demo_allowed 1 || true
    demo enter
    demo clock -e hhmm 1200
    demo battery -e level 100 -e plugged false -e powersave false
    demo network -e wifi show -e level 4 -e fully true
    demo network -e mobile show -e datatype none -e level 4 -e fully true
    demo notifications -e visible false
    demo status -e volume hide -e bluetooth hide -e location hide -e alarm hide -e sync hide -e mute hide -e speakerphone hide
}

# Puts back what shots_pass changed on the device (run in the main shell, whatever happened).
shots_cleanup() {
    log "screenshots: leaving demo mode, display size and density back, app locale follows the system"
    demo exit
    sh_adb settings put global sysui_demo_allowed 0 > /dev/null 2>&1 || true
    sh_adb wm size reset > /dev/null 2>&1 || true
    sh_adb wm density reset > /dev/null 2>&1 || true
    sh_adb cmd locale set-app-locales "$PKG" > /dev/null 2>&1 || true
    SHOTS_ENDED=$(date +%s)
}

# shot_document LOCALE NAME FILE MIME: cold start with FILE, then the screenshot once its document
# screen (Back and the file name in the title bar) is up and has settled. Status 1 if it never was.
shot_document() {
    local locale=$1 shot=$2 name=$3 mime=$4 step="shot-$1-$2" uri base deadline notes=0 xml
    xml="$OUT/$step.window.xml"
    base="${name%.*}"
    uri="$SHOTS_URI_BASE/$(uri_encode "$name")"
    sh_adb am force-stop "$PKG" || true
    sh_adb am start -W -a android.intent.action.VIEW -d "$uri" -t "$mime" -n "$ACTIVITY" > "$OUT/$step.am.txt" 2>&1 || true
    deadline=$(($(date +%s) + SHOTS_OPEN_TIMEOUT))
    while :; do
        if ui_dump "$xml"; then
            if ui_query "$xml" contains "${FAILURE_TEXTS[@]}"; then
                shot_note "$locale" "$shot" FAIL "the app reported a problem opening $name: $(ui_query "$xml" show "${FAILURE_TEXTS[@]}" | head -1)"
                return 1
            fi
            if [ "$notes" = 0 ] && ui_query "$xml" exact "${IMPORT_NOTES[@]}"; then
                sh_adb input keyevent KEYCODE_BACK || true
                notes=1
                sleep 1
                continue
            fi
            if ui_query "$xml" exact "${BACK_LABELS[@]}" && ui_query "$xml" title "$base" "$name"; then break; fi
        fi
        if [ "$(date +%s)" -ge "$deadline" ]; then
            shot_note "$locale" "$shot" FAIL "no document screen for $name within $SHOTS_OPEN_TIMEOUT s (on screen: $(ui_labels "$xml"))"
            return 1
        fi
        sleep 1
    done
    sleep "$SHOTS_SETTLE"
    shot_capture "$locale" "$shot"
}

# shot_home LOCALE FIRST_NAME: cold start of the home screen; the screenshot once it shows the
# language's own texts and FIRST_NAME in its list (or after 30 s, with a note).
shot_home() {
    local locale=$1 first="${2%.*}" step="shot-$1-01-home" xml deadline labels=("${HOME_EN[@]}") seen=0
    xml="$OUT/$step.window.xml"
    [ "${locale%%-*}" = tr ] && labels=("${HOME_TR[@]}")
    sh_adb am force-stop "$PKG" || true
    sh_adb am start -W -n "$ACTIVITY" > "$OUT/$step.am.txt" 2>&1 || true
    deadline=$(($(date +%s) + 30))
    while [ "$(date +%s)" -lt "$deadline" ]; do
        sleep 1
        if ui_dump "$xml" && ui_query "$xml" contains "${labels[@]}" && ui_query "$xml" contains "$first"; then
            seen=1
            break
        fi
    done
    sleep 2
    ui_dump "$xml" || true
    shot_capture "$locale" 01-home
    if [ "$seen" != 1 ]; then
        shot_note "$locale" 01-home SKIP "taken without seeing the language's home texts and \"$first\" in the list (on screen: $(ui_labels "$xml"))"
    elif ui_query "$xml" contains mo-smoke- mo-save- mo-recover- mo-feat- -duzenlendi; then
        shot_note "$locale" 01-home SKIP "the list still shows earlier passes' files: $(ui_query "$xml" show mo-smoke- mo-save- mo-recover- mo-feat- -duzenlendi | head -3 | tr '\n' ' ')"
    fi
}

# shots_locale LOCALE: every screenshot of one store language.
shots_locale() {
    local locale=$1 list="$SHOTS_STORE/shots.tsv" row_locale shot name mime first="" pushed=()
    mkdir -p "$SHOTS_DIR/$locale"
    # Only this language's files on the device: the home screen lists everything in shared storage.
    while IFS=$'\t' read -r row_locale _ name _ <&3; do
        sh_adb "rm -f $(device_quote "$SHOTS_DEVICE_DIR/$name")" > /dev/null 2>&1 || true
        if [ "$row_locale" = "$locale" ]; then
            timeout 60 adb push "$SHOTS_STORE/$row_locale/$name" "$SHOTS_DEVICE_DIR/$name" > /dev/null 2>&1 < /dev/null &&
                pushed+=("$name")
        fi
    done 3< "$list"
    log "screenshots $locale: ${#pushed[@]} files in $SHOTS_DEVICE_DIR"
    # No recent files or settings from the earlier passes; the language is the app's own.
    sh_adb pm clear "$PKG" > /dev/null 2>&1 || true
    sh_adb appops set "$PKG" MANAGE_EXTERNAL_STORAGE allow || true
    sh_adb cmd locale set-app-locales "$PKG" --locales "$locale" || true
    sleep 2
    demo_enter
    while IFS=$'\t' read -r row_locale shot name mime <&3; do
        [ "$row_locale" = "$locale" ] && [ "$shot" != "-" ] || continue
        [ -n "$first" ] || first=$name
        if ! shots_time_left; then
            shot_note "$locale" "$shot" SKIP "the run reached its $SHOTS_TIME_LIMIT min limit"
            continue
        fi
        if shot_document "$locale" "$shot" "$name" "$mime" && [ "$shot" = 05-pdf ]; then
            # The PDF stays open: its drawing tools are the optional sixth screenshot.
            if pdf_tool "shot-$locale-06-pdf-annotate" "${ANNOTATE_LABELS[@]}"; then
                sleep 2
                shot_capture "$locale" 06-pdf-annotate
            else
                shot_note "$locale" 06-pdf-annotate SKIP "no \"${ANNOTATE_LABELS[0]}\" tool found on the PDF screen"
            fi
        fi
    done 3< "$list"
    if shots_time_left; then
        shot_home "$locale" "$first"
    else
        shot_note "$locale" 01-home SKIP "the run reached its $SHOTS_TIME_LIMIT min limit"
    fi
    sh_adb am force-stop "$PKG" || true
}

# What the earlier passes left in shared storage, deleted and forgotten by MediaStore: the home
# screen lists every document MediaStore knows, and it indexes files pushed into the hidden smoke
# folder too (the first run's home screenshot listed mo-smoke-big-xlsx and "22 documents"). That
# folder (with the second pass's "RAPOR-İŞ.DOCX"-style copies), every "mo-smoke-", "mo-save-" and
# "mo-recover-" file anywhere, and the save pass's "…-duzenlendi" copies (Download) go; MediaStore
# rows left for them are deleted too. What MediaStore still lists is logged.
SAMPLE_ROWS="_data LIKE '%/.mo-smoke/%' OR _display_name LIKE 'mo-smoke-%' OR _display_name LIKE 'mo-save-%'"
SAMPLE_ROWS="$SAMPLE_ROWS OR _display_name LIKE 'mo-recover-%' OR _display_name LIKE '%-duzenlendi%' OR _display_name LIKE '%mo-files-%'"
SAMPLE_ROWS="$SAMPLE_ROWS OR _display_name LIKE 'mo-feat-%'"
shots_forget_samples() {
    local left
    sh_adb rm -rf "$DEVICE_DIR" > /dev/null 2>&1 || true
    sh_adb "find /storage/emulated/0/ -type f \\( -name 'mo-smoke-*' -o -name 'mo-save-*' -o -name 'mo-recover-*' -o -name 'mo-feat-*' -o -name '*-duzenlendi*' \\) -delete" > /dev/null 2>&1 || true
    sh_adb content delete --uri content://media/external/file --where "\"$SAMPLE_ROWS\"" > /dev/null 2>&1 || true
    left=$(sh_adb content query --uri content://media/external/file --projection _data --where "\"$SAMPLE_ROWS\"" 2> /dev/null | grep -c '_data=' || true)
    if [ "${left:-0}" -gt 0 ]; then
        echo "::warning title=Play screenshots::MediaStore still lists $left of the earlier passes' files; the home screenshot may show them"
    fi
    log "screenshots: earlier passes' files deleted from shared storage and MediaStore (${left:-0} rows left)"
}

shots_pass() {
    collapse_shade
    local elapsed locale
    : > "$SHOTS_LOG"
    if [ ! -s "$SHOTS_STORE/shots.tsv" ]; then
        shot_note all setup SKIP "no store/shots.tsv in $SAMPLES (run scripts/make_store_samples.py $SAMPLES/store)"
        return 0
    fi
    elapsed=$((($(date +%s) - RUN_STARTED) / 60))
    if [ "$elapsed" -ge $((SHOTS_TIME_LIMIT - 3)) ]; then
        shot_note all setup SKIP "the earlier passes took $elapsed min, too close to the $SHOTS_TIME_LIMIT min limit"
        return 0
    fi
    log "screenshots: $SHOTS_LOCALES at $SHOTS_SIZE, $SHOTS_DENSITY dpi, font scale 1.0, light theme, demo status bar"
    mkdir -p "$SHOTS_DIR"
    sh_adb am force-stop "$PKG" || true
    shots_forget_samples
    sh_adb mkdir -p "$SHOTS_DEVICE_DIR" || true
    sh_adb settings put system font_scale 1.0 || true
    sh_adb cmd uimode night no > /dev/null || true
    sh_adb wm size "$SHOTS_SIZE" || true
    sh_adb wm density "$SHOTS_DENSITY" || true
    # System UI redraws for the new size and density before demo mode is set.
    sleep 4
    for locale in $SHOTS_LOCALES; do
        shots_locale "$locale"
    done
    # The last language's files are taken away again.
    while IFS=$'\t' read -r _ _ name _ <&3; do
        sh_adb "rm -f $(device_quote "$SHOTS_DEVICE_DIR/$name")" > /dev/null 2>&1 || true
    done 3< "$SHOTS_STORE/shots.tsv"
    log "screenshots: $(find "$SHOTS_DIR" -name '*.png' | wc -l) saved in $SHOTS_DIR"
}

# --------------------------------------------------------------------------------------------
# File management pass (cosmetic: a problem is a warning, never a failure)

FILES_LOG="$OUT/file-actions.tsv"
FILES_DEVICE_DIR=/sdcard/Documents
FILES_OLD=mo-files-test
FILES_NEW=mo-files-renamed
FILES_STARTED=""
FILES_ENDED=""
# The row menu and its dialogs (a11y_more, file_rename, delete, delete_trash_confirm,
# delete_permanent_confirm); the system's trash/delete confirmation button.
MORE_LABELS=("More options" "Diğer seçenekler")
RENAME_LABELS=("Rename" "Yeniden adlandır")
DELETE_LABELS=("Delete" "Sil")
DELETE_CONFIRM_LABELS=("Move to trash" "Delete permanently" "Çöp kutusuna taşı" "Kalıcı olarak sil")
SYSTEM_ALLOW_LABELS=("Allow" "ALLOW" "İzin ver")
# The app's second question when Android would not take the file into its trash
# (delete_trash_failed_title, delete_permanent_confirm).
TRASH_REFUSED_TITLES=("Trash not available" "Çöp kutusu kullanılamıyor")
PERMANENT_LABELS=("Delete permanently" "Kalıcı olarak sil")
# The home screen's segments (trash_tab, all_documents), a trashed row's "Restore" (trash_restore) and
# the trash's "Delete permanently" confirmation title (trash_purge_title).
TRASH_TAB_LABELS=("Trash" "Çöp kutusu")
ALL_DOCUMENTS_LABELS=("All documents" "Tüm belgeler")
RESTORE_LABELS=("Restore" "Geri yükle")
PURGE_TITLES=("Delete permanently?" "Kalıcı olarak silinsin mi?")
# The app's logcat tag for file actions (FILES_LOG_TAG in FileOps.kt).
FILES_LOG_TAG=BadoFiles
FILES_AT=""

# files_note STEP RESULT DETAIL
files_note() {
    printf '%s\t%s\t%s\n' "$1" "$2" "$3" >> "$FILES_LOG"
    log "file actions $1: $2 - $3"
    [ "$2" = OK ] || echo "::warning title=File actions $1::$3"
}

# files_sheet_tap STEP LABEL...: taps LABEL in the file's action sheet (FileActionSheet, a bottom
# sheet the row's ⋮ opens). Android leaves rows below the screen's edge out of the window dump, so
# when LABEL is not there the sheet is dragged up and the screen read again (at 2× text or on a
# short screen the lower actions, Rename and Delete, may need it). Status 1 if it never shows; the
# labels on screen go to $OUT/STEP.diag.window.xml.
files_sheet_tap() {
    local step=$1 xml="$OUT/$1.window.xml" at w h try
    shift
    sleep 1
    for try in 1 2 3 4; do
        if ui_dump "$xml" && at=$(ui_query "$xml" center-exact "$@"); then
            tap_at "$at"
            return 0
        fi
        [ "$try" -lt 4 ] || break
        w=$(screen_width)
        h=$(sh_adb wm size 2> /dev/null | tr -d '\r' | tail -n 1 | sed -n 's/.*: *[0-9][0-9]*x\([0-9][0-9]*\).*/\1/p')
        h=${h:-1920}
        # A slow drag from low in the sheet upward: expands it, then scrolls its list.
        sh_adb input touchscreen swipe $((w / 2)) $((h * 85 / 100)) $((w / 2)) $((h * 35 / 100)) 700 || true
        sleep 1
    done
    files_diag "$step"
    return 1
}

# files_more_near FILE NAME: "x y" of the "More options" button on the row that shows NAME (the
# one nearest to it vertically); status 1 if either is not on screen.
files_more_near() { files_near "$1" "$2" "${MORE_LABELS[@]}"; }

# files_near FILE NAME LABEL...: "x y" of the control (text or description LABEL) on the row that
# shows NAME (the one nearest to it vertically); status 1 if either is not on screen.
files_near() {
    python3 - "$@" << 'PY'
import re
import sys
import xml.etree.ElementTree as ET

path, name, more = sys.argv[1], sys.argv[2], sys.argv[3:]
try:
    nodes = list(ET.parse(path).getroot().iter("node"))
except (ET.ParseError, OSError):
    sys.exit(1)


def box(node):
    return list(map(int, re.findall(r"\d+", node.get("bounds", "[0,0][0,0]"))))


def parts(node):
    return [p.strip() for v in (node.get("text") or "", node.get("content-desc") or "") for p in v.split(",")]


# The name as a node's own text; else (a row merged into one node) as its description or one
# comma-separated part, as wait_label's "exact" finds it.
rows = [box(n) for n in nodes if (n.get("text") or "") == name] or [box(n) for n in nodes if name in parts(n)]
buttons = [box(n) for n in nodes if (n.get("content-desc") or "") in more or (n.get("text") or "") in more]
if not rows or not buttons:
    sys.exit(1)
y = (rows[0][1] + rows[0][3]) // 2
best = min(buttons, key=lambda b: abs((b[1] + b[3]) // 2 - y))
if abs((best[1] + best[3]) // 2 - y) > 200:
    sys.exit(1)
print(f"{(best[0] + best[2]) // 2} {(best[1] + best[3]) // 2}")
PY
}

# files_diag STEP: prints the app's file-action log lines (FILES_LOG_TAG), the labels on screen
# and the test files in the folder into the job log (and OUT_DIR/STEP.files-log.txt), so a step
# that did not happen can be understood without the uploaded screenshots and window dumps.
files_diag() {
    local xml="$OUT/$1.diag.window.xml"
    ui_dump "$xml" || true
    { sh_adb logcat -d -v time -s "$FILES_LOG_TAG:*" 2> /dev/null || true; } | tr -d '\r' | tail -n 40 > "$OUT/$1.files-log.txt" || true
    echo "::group::file actions $1: app log ($FILES_LOG_TAG), screen and folder"
    cat "$OUT/$1.files-log.txt" || true
    echo "--- on screen: $(ui_labels "$xml")"
    echo "--- in front: $(focused_window)"
    ime_report
    echo "--- in $FILES_DEVICE_DIR: $(sh_adb "ls -a $FILES_DEVICE_DIR" 2> /dev/null | tr -d '\r' | grep mo-files | tr '\n' ' ' || true)"
    echo "::endgroup::"
}

files_exists() { [ -n "$(sh_adb "ls $(device_quote "$FILES_DEVICE_DIR/$1") 2> /dev/null" 2> /dev/null | tr -d '\r')" ]; }

# How many ".trashed-…" copies of $FILES_NEW the folder holds.
files_trashed_count() { sh_adb "ls -a $FILES_DEVICE_DIR" 2> /dev/null | tr -d '\r' | grep -c "^\.trashed-.*$FILES_NEW" || true; }

# files_text_center FILE LABEL...: "x y" of a node whose text (not its description) is LABEL: a
# dialog's button rather than an icon with the same description behind it.
files_text_center() {
    python3 - "$@" << 'PY'
import re
import sys
import xml.etree.ElementTree as ET

try:
    nodes = list(ET.parse(sys.argv[1]).getroot().iter("node"))
except (ET.ParseError, OSError):
    sys.exit(1)
for n in nodes:
    if (n.get("text") or "") in sys.argv[2:]:
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds", "[0,0][0,0]")))
        print(f"{(x1 + x2) // 2} {(y1 + y2) // 2}")
        sys.exit(0)
sys.exit(1)
PY
}

# files_segment STEP LABEL...: taps one of the home screen's segments (All documents / Recently
# opened / Trash). They sit in the list's header (under the shortcut card and the filter chips),
# which the home screen leaves out while the keyboard is up and which scrolls away with the list:
# when the segment is not on screen the keyboard is closed and the list dragged back to its top.
files_segment() {
    local step=$1 try
    shift
    for try in 1 2 3; do
        if wait_label "$step" $((try == 1 ? 10 : 4)) exact "$@"; then
            tap_label "$step" center-exact "$@"
            return
        fi
        [ "$try" -lt 3 ] || break
        # No downward swipes here: with anything but the app in front they open the shade.
        app_to_front
        hide_keyboard
        collapse_shade
        sh_adb monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1 || true
        sleep 2
    done
    return 1
}

# files_delete NOTE PREFIX: deletes $FILES_NEW.txt through its row's ⋮ sheet ("Delete", the
# confirmation, then Android's "Allow" or the app's second question if one comes up). Status 0 once
# the file has left the folder; FILES_HOW then says how (empty: the app moved it to the trash itself).
# Otherwise a SKIP or WARN is noted under NOTE and the status is 1. PREFIX names the window dumps.
files_delete() {
    local note=$1 pre=$2 at deadline sys
    FILES_HOW=""
    if ! wait_label "$pre-list" 20 exact "$FILES_NEW"; then
        files_diag "$pre-list"
        files_note "$note" SKIP "the home list did not show $FILES_NEW within 20 s; in front: $(focused_window); on screen: $(ui_labels "$OUT/$pre-list.diag.window.xml")"
        return 1
    fi
    at=$(files_more_near "$OUT/$pre-list.window.xml" "$FILES_NEW") || { files_note "$note" SKIP "no \"More options\" button next to $FILES_NEW"; return 1; }
    tap_at "$at"
    if ! files_sheet_tap "$pre-menu" "${DELETE_LABELS[@]}"; then
        files_note "$note" SKIP "the row's action sheet has no \"Delete\""
        return 1
    fi
    if ! wait_label "$pre-confirm" 10 exact "${DELETE_CONFIRM_LABELS[@]}"; then
        files_note "$note" WARN "no delete confirmation came up"
        return 1
    fi
    screenshot "$pre-dialog"
    # Nothing may be deleted before the confirmation: the file is still there.
    if ! files_exists "$FILES_NEW.txt"; then
        files_note "$note" WARN "the file was gone before the confirmation was answered"
        return 1
    fi
    if ! tap_label "$pre-confirm" center-exact "${DELETE_CONFIRM_LABELS[@]}"; then
        files_diag "$pre-confirm"
        files_note "$note" WARN "could not tap the confirmation's button; on screen: $(ui_labels "$OUT/$pre-confirm.diag.window.xml")"
        return 1
    fi
    # With "All files access" the app moves the file to the trash itself. Otherwise Android may ask
    # ("Allow"), or the app may ask once more when Android would not take the file into its trash
    # (then "Delete permanently": it is the test file, and the note says the trash was not used).
    sleep 3
    sys="$OUT/$pre-system.window.xml"
    if ui_dump "$sys"; then
        if at=$(ui_query "$sys" center-exact "${SYSTEM_ALLOW_LABELS[@]}"); then
            tap_at "$at"
            FILES_HOW="Android asked first (\"Allow\" tapped)"
        elif ui_query "$sys" exact "${TRASH_REFUSED_TITLES[@]}" > /dev/null; then
            files_diag "$pre-trash-refused"
            FILES_HOW="the trash was refused, deleted for good after the app's second confirmation"
            if ! tap_label "$pre-system" center-exact "${PERMANENT_LABELS[@]}"; then
                files_note "$note" WARN "the app said the trash was not available and its \"Delete permanently\" could not be tapped"
                return 1
            fi
        fi
    fi
    deadline=$(($(date +%s) + 20))
    while files_exists "$FILES_NEW.txt"; do
        if [ "$(date +%s)" -ge "$deadline" ]; then
            files_diag "$pre-stuck"
            files_note "$note" WARN "after 20 s $FILES_NEW.txt is still in the folder${FILES_HOW:+ ($FILES_HOW)}; on screen: $(ui_labels "$OUT/$pre-stuck.diag.window.xml"); app log: $(tail -n 3 "$OUT/$pre-stuck.files-log.txt" 2> /dev/null | tr '\n' ' ' || true)"
            return 1
        fi
        sleep 1
    done
    return 0
}

# files_open_trash NOTE: the home screen's "Trash" segment, until it lists $FILES_NEW.txt (its rows show
# the whole name). Status 1 (and a WARN under NOTE) if it does not within 20 s.
files_open_trash() {
    local note=$1
    if ! files_segment "files-$note-tab" "${TRASH_TAB_LABELS[@]}"; then
        files_diag "files-$note-tab"
        files_note "$note" WARN "no \"Trash\" segment on the home screen (Android 11+; keyboard closed, list at its top); on screen: $(ui_labels "$OUT/files-$note-tab.diag.window.xml")"
        return 1
    fi
    if ! wait_label "files-$note-trash" 20 exact "$FILES_NEW.txt"; then
        files_diag "files-$note-trash"
        echo "::group::file actions $note: the trash list's nodes"
        files_screen_nodes "$OUT/files-$note-trash.diag.window.xml"
        echo "::endgroup::"
        files_note "$note" WARN "the app's trash did not list $FILES_NEW.txt within 20 s; on screen: $(ui_labels "$OUT/files-$note-trash.diag.window.xml")"
        return 1
    fi
    screenshot "files-$note-trash"
    return 0
}

# files_screen_nodes FILE: every node with a text or description in the window dump FILE, one per
# line with its class, bounds and enabled state (ui_labels keeps only short, distinct labels).
files_screen_nodes() {
    python3 - "$1" << 'PY' 2> /dev/null || true
import sys
import xml.etree.ElementTree as ET

try:
    nodes = list(ET.parse(sys.argv[1]).getroot().iter("node"))
except (ET.ParseError, OSError):
    print("    (no window dump)")
    sys.exit(0)
for n in nodes:
    text, desc = (n.get("text") or "").strip(), (n.get("content-desc") or "").strip()
    if text or desc:
        cls = (n.get("class") or "").rsplit(".", 1)[-1]
        print(f"    {cls} {n.get('bounds', '')} enabled={n.get('enabled', '?')} text={text[:80]!r} desc={desc[:80]!r}")
PY
}

# files_trash_button NOTE LABEL...: sets FILES_AT to "x y" of the control LABEL ("Restore", "Delete permanently") on
# the trash row of $FILES_NEW.txt. The row may sit at the bottom of the screen, under the delete's
# snackbar or cut by the screen's edge: when the control is not found the list is dragged up (an
# upward drag never opens the shade) and the screen read again. When it never shows: the trash
# list's nodes and the app's log ($FILES_LOG_TAG) go to the job log, a WARN under NOTE, status 1.
files_trash_button() {
    local note=$1 xml="$OUT/files-$1-trash.window.xml" try w h
    shift
    FILES_AT=""
    for try in 1 2 3 4; do
        if [ "$try" -gt 1 ]; then
            hide_keyboard
            w=$(screen_width)
            h=$(screen_height)
            sh_adb input touchscreen swipe $((w / 3)) $((h * 70 / 100)) $((w / 3)) $((h * 45 / 100)) 600 || true
            sleep 2
            ui_dump "$xml" || true
        fi
        if FILES_AT=$(files_near "$xml" "$FILES_NEW.txt" "$@"); then
            [ "$try" -eq 1 ] || log "file actions $note: \"$1\" found on $FILES_NEW.txt's trash row after $((try - 1)) upward drag(s)"
            return 0
        fi
    done
    files_diag "files-$note-nobutton"
    echo "::group::file actions $note: the trash list's nodes (no \"$1\" next to $FILES_NEW.txt)"
    files_screen_nodes "$xml"
    echo "--- logcat -d -s $FILES_LOG_TAG:"
    { sh_adb logcat -d -s "$FILES_LOG_TAG" 2> /dev/null || true; } | tr -d '\r' | tail -n 60
    echo "::endgroup::"
    files_note "$note" WARN "no \"$1\" button next to $FILES_NEW.txt in the trash; on screen: $(ui_labels "$xml"); app log: $(tail -n 3 "$OUT/files-$note-nobutton.files-log.txt" 2> /dev/null | tr '\n' ' ' || true)"
    return 1
}

files_cleanup() {
    sh_adb "rm -f $FILES_DEVICE_DIR/mo-files-* $FILES_DEVICE_DIR/.trashed-*mo-files-*" > /dev/null 2>&1 || true
    sh_adb content delete --uri content://media/external/file --where "\"_display_name LIKE '%mo-files-%'\"" > /dev/null 2>&1 || true
}

# A copy of a text file in Documents is renamed and then deleted through the home list's row menu;
# the device's folder must show the new name, then no file by that name (the trash keeps it as
# ".trashed-…"). The app indexes the pushed file itself on its first scan ("All files access").
files_pass() {
    collapse_shade
    local xml at deadline trashed how sys
    FILES_HOW=""
    : > "$FILES_LOG"
    files_cleanup
    printf 'BadoOffice dosya yönetimi denemesi\r\n' > "$OUT/$FILES_OLD.txt"
    sh_adb mkdir -p "$FILES_DEVICE_DIR" || true
    if ! timeout 60 adb push "$OUT/$FILES_OLD.txt" "$FILES_DEVICE_DIR/$FILES_OLD.txt" > /dev/null 2>&1 < /dev/null; then
        files_note setup SKIP "could not push the test file"
        return 0
    fi
    sh_adb am force-stop "$PKG" || true
    sh_adb am start -W -n "$ACTIVITY" > /dev/null 2>&1 || true
    if ! wait_label files-list 45 exact "$FILES_OLD"; then
        files_note rename SKIP "the home list did not show $FILES_OLD within 45 s"
        return 0
    fi
    xml="$OUT/files-list.window.xml"
    at=$(files_more_near "$xml" "$FILES_OLD") || { files_note rename SKIP "no \"More options\" button next to $FILES_OLD"; return 0; }
    tap_at "$at"
    if ! files_sheet_tap files-menu "${RENAME_LABELS[@]}"; then
        files_note rename SKIP "the row's action sheet has no \"Rename\"; on screen: $(ui_labels "$OUT/files-menu.diag.window.xml")"
        return 0
    fi
    sleep 2
    ui_dump "$OUT/files-rename.window.xml" || true
    if [ "$(field_text files-rename)" != "$FILES_OLD.txt" ]; then
        files_note rename SKIP "the rename dialog's field shows \"$(field_text files-rename)\", not $FILES_OLD.txt"
        sh_adb input keyevent KEYCODE_ESCAPE > /dev/null 2>&1 || true
        return 0
    fi
    # The name without its extension is selected: typing replaces just that.
    sh_adb input text "$FILES_NEW" || true
    sleep 1
    ui_dump "$OUT/files-rename-typed.window.xml" || true
    if [ "$(field_text files-rename-typed)" != "$FILES_NEW.txt" ]; then
        files_note rename WARN "after typing, the field shows \"$(field_text files-rename-typed)\" (expected $FILES_NEW.txt: the base name was not selected?)"
        sh_adb input keyevent KEYCODE_ESCAPE > /dev/null 2>&1 || true
        return 0
    fi
    screenshot files-rename-dialog
    if ! tap_label files-rename-typed center-enabled "${RENAME_LABELS[@]}"; then
        files_note rename WARN "no enabled \"Rename\" button in the dialog"
        return 0
    fi
    deadline=$(($(date +%s) + 20))
    until files_exists "$FILES_NEW.txt" && ! files_exists "$FILES_OLD.txt"; do
        if [ "$(date +%s)" -ge "$deadline" ]; then
            files_diag files-rename
            files_note rename WARN "after 20 s the folder has: $(sh_adb "ls $FILES_DEVICE_DIR" 2> /dev/null | tr -d '\r' | grep mo-files | tr '\n' ' '); on screen: $(ui_labels "$OUT/files-rename.diag.window.xml")"
            return 0
        fi
        sleep 1
    done
    files_note rename OK "$FILES_OLD.txt renamed to $FILES_NEW.txt on the device"
    # A keyboard left up by the rename dialog hides the home list's header (the segments). The
    # dialog hides it on "Rename" and "Cancel"; it may take a moment to slide away. Measured by
    # the input method's window (ime_state), not the input method's own lagging flags.
    deadline=$(($(date +%s) + 3))
    while ime_shown && [ "$(date +%s)" -lt "$deadline" ]; do sleep 1; done
    echo "::group::file actions keyboard: state after the rename dialog closed"
    ime_report
    echo "--- in front: $(focused_window)"
    echo "::endgroup::"
    if ime_shown; then
        files_note keyboard WARN "the keyboard was still up 3 s after the rename dialog closed ($(ime_state))"
        hide_keyboard
    else
        files_note keyboard OK "the keyboard closed with the rename dialog ($(ime_state))"
    fi

    files_delete delete files-delete || return 0
    trashed=$(files_trashed_count)
    if [ "${trashed:-0}" -gt 0 ]; then
        files_note delete OK "$FILES_NEW.txt moved to the system trash${FILES_HOW:+ ($FILES_HOW)}"
    elif [ -n "$FILES_HOW" ] && [ "${FILES_HOW#the trash was refused}" != "$FILES_HOW" ]; then
        files_note delete WARN "$FILES_NEW.txt gone, but $FILES_HOW"
        files_note trash SKIP "the file did not go to the trash: nothing to restore"
        return 0
    else
        files_diag files-delete-done
        files_note delete OK "$FILES_NEW.txt deleted (no .trashed- copy in the folder)${FILES_HOW:+ ($FILES_HOW)}"
        files_note trash SKIP "no .trashed- copy in the folder: nothing to restore"
        return 0
    fi

    # The app's own trash lists it; "Restore" brings it back under its name.
    files_open_trash restore || return 0
    files_trash_button restore "${RESTORE_LABELS[@]}" || return 0
    tap_at "$FILES_AT"
    deadline=$(($(date +%s) + 20))
    until files_exists "$FILES_NEW.txt"; do
        if [ "$(date +%s)" -ge "$deadline" ]; then
            files_diag files-restore-stuck
            files_note restore WARN "after 20 s $FILES_NEW.txt is not back in the folder; on screen: $(ui_labels "$OUT/files-restore-stuck.diag.window.xml"); app log: $(tail -n 3 "$OUT/files-restore-stuck.files-log.txt" 2> /dev/null | tr '\n' ' ' || true)"
            return 0
        fi
        sleep 1
    done
    files_note restore OK "$FILES_NEW.txt listed in the app's trash and restored to $FILES_DEVICE_DIR"

    # Deleted again, then deleted for good from the trash.
    if ! files_segment files-all-tab "${ALL_DOCUMENTS_LABELS[@]}"; then
        files_note purge SKIP "could not go back to \"All documents\""
        return 0
    fi
    files_delete purge files-delete2 || return 0
    if [ "$(files_trashed_count)" -eq 0 ]; then
        files_note purge SKIP "the second delete did not use the trash${FILES_HOW:+ ($FILES_HOW)}"
        return 0
    fi
    files_open_trash purge || return 0
    files_trash_button purge "${PERMANENT_LABELS[@]}" || return 0
    tap_at "$FILES_AT"
    if ! wait_label files-purge-dialog 10 exact "${PURGE_TITLES[@]}" || ! at=$(files_text_center "$OUT/files-purge-dialog.window.xml" "${PERMANENT_LABELS[@]}"); then
        files_diag files-purge-dialog
        files_note purge WARN "no \"Delete permanently?\" confirmation came up"
        return 0
    fi
    screenshot files-purge-dialog
    # Nothing is deleted before the confirmation: the trashed copy is still there.
    if [ "$(files_trashed_count)" -eq 0 ]; then
        files_note purge WARN "the trashed copy was gone before the confirmation was answered"
        return 0
    fi
    tap_at "$at"
    sleep 3
    sys="$OUT/files-purge-system.window.xml"
    how=""
    if ui_dump "$sys" && at=$(ui_query "$sys" center-exact "${SYSTEM_ALLOW_LABELS[@]}"); then
        tap_at "$at"
        how="Android asked first (\"Allow\" tapped)"
    fi
    deadline=$(($(date +%s) + 20))
    while [ "$(files_trashed_count)" -gt 0 ] || files_exists "$FILES_NEW.txt"; do
        if [ "$(date +%s)" -ge "$deadline" ]; then
            files_diag files-purge-stuck
            files_note purge WARN "after 20 s the folder still has: $(sh_adb "ls -a $FILES_DEVICE_DIR" 2> /dev/null | tr -d '\r' | grep mo-files | tr '\n' ' ')${how:+ ($how)}"
            return 0
        fi
        sleep 1
    done
    files_note purge OK "$FILES_NEW.txt deleted for good from the app's trash${how:+ ($how)}"
}

# --------------------------------------------------------------------------------------------
# New features pass, "Yeni özellikler" (non-fatal: a step is OK, WARN or SKIP; FAIL only for a crash
# or a sharing regression)

FEAT_LOG="$OUT/new-features.tsv"
# Device paths of the files the pass made (the template and the workbook), deleted afterwards.
FEAT_CREATED="$OUT/new-features-created.txt"
FEAT_SAMPLES="$SAMPLES/features"
FEAT_DEVICE_DIR=/sdcard/Documents
FEAT_URI_BASE=content://$PKG.files/storage/Documents
FEAT_SEARCH_FILE=mo-feat-search.docx
FEAT_PLAN_FILE=mo-feat-plan.pdf
FEAT_PHOTO_FILE=mo-feat-photo.jpg
# The presentation the photo goes into: a copy of the save pass's clean .pptx.
FEAT_DECK_FILE=mo-feat-deck.pptx
FEAT_DECK_SOURCE=mo-save-pptx.pptx
# The slide bar's "Picture" (slide_add_picture).
PICTURE_LABELS=("Picture" "Resim")
# The made-up word in mo-feat-search.docx (scripts/make_smoke_samples.py, FEATURE_WORD) and what
# is typed: its Turkish search form (ContentSearch folds Ş→s, İ→i, Ü→u), as `input text` sends it.
FEAT_WORD="ŞİRKETLÜK"
FEAT_TYPED=sirketluk
# A second word from the file's heading ("İçerikte arama denemesi"), typed after the first: the two
# words stand in other paragraphs and the other order, so only a search for every word finds them.
FEAT_SECOND_WORD=denemesi
# A result row's match count (search_match_count: "%d match(es)", "%d eşleşme").
MATCH_COUNT_TEXTS=(" eşleşme" " match")
FEATURES_STARTED=""
FEATURES_ENDED=""
# The home screen's search inside files (search_contents) and what its results say
# (search_contents_found; search_contents_none, _no_candidates, _no_readable).
SEARCH_CONTENTS_LABELS=("Search inside files" "İçerikte ara")
CONTENT_FOUND_TEXTS=("Found inside (" "İçinde geçenler (")
CONTENT_NONE_TEXTS=("Not found inside the files." "Dosyaların içinde bulunamadı."
    "No searchable files in this view." "Bu görünümde içeriği aranabilen dosya yok."
    "None of these files could be searched." "Bu dosyaların içeriği okunamadı.")
# The home screen's "New" button, its "Templates…" entry, the gallery's title and its general
# petition (new_document, new_from_template, template_gallery_title; the engine's title_en /
# title_tr and file_name of the "dilekce" template in rust/mo-ffi/src/templates.rs).
NEW_LABELS=("New" "Yeni")
TEMPLATES_LABELS=("Templates…" "Şablonlar…")
TEMPLATE_TITLES=("Templates" "Şablonlar")
PETITION_LABELS=("Petition (general)" "Dilekçe (genel)")
PETITION_GLOB='Dilek*.docx'
# The PDF screen's measuring (pdf_measure, measure_kind_distance, pdf_measure_scale,
# pdf_scale_title, measure_list, a11y_pdf_measure_overlay, xlsx_export, xlsx_saved_title, close).
MEASURE_LABELS=("Measure" "Ölç")
DISTANCE_LABELS=("Distance" "Mesafe")
SCALE_LABELS=("Scale" "Ölçek")
SCALE_TITLES=("Scale and units" "Ölçek ve birimler")
CLOSE_SHEET_LABELS=("Close sheet" "Sayfayı kapat" "Paneli kapat")
SCALE_RATIO="1:100"
MEASURE_OVERLAY_TEXTS=("measurements on this page" "Bu sayfada")
# The page itself (a11y_page_of), where the measuring layer is not in the dump.
PAGE_ONE_TEXTS=("Page 1 of 1" "Sayfa 1 / 1")
MEASURE_LIST_LABELS=("Measurements" "Ölçümler")
CSV_TOOL_LABELS=("Share CSV" "CSV paylaş" "Save CSV" "CSV kaydet")
XLSX_EXPORT_LABELS=("Export to Excel (.xlsx)" "Excel'e aktar (.xlsx)")
XLSX_SAVED_TITLES=("Excel file saved" "Excel dosyası kaydedildi")
CLOSE_LABELS=("Close" "Kapat")
# Sharing (Share.files): the menus' "Share" (share), the question an editor with unsaved edits asks
# (share_unsaved_title, share_save_and_share, share_last_saved, share_cancel) and the ⋮ menu's
# "Save as…" (save_as, to tell an open menu without "Share" from a menu that never opened).
SHARE_LABELS=("Share" "Paylaş")
SHARE_UNSAVED_TITLES=("Share with your changes?" "Değişikliklerinizle mi paylaşılsın?")
SHARE_SAVE_LABELS=("Save and share" "Kaydedip paylaş")
SHARE_LAST_LABELS=("Share last saved" "Son kaydedileni paylaş")
SHARE_CANCEL_LABELS=("Cancel" "İptal")
# The workbook shared from the spreadsheet screen: a copy of the save pass's clean .xlsx.
SHARE_XLSX_FILE=mo-feat-share.xlsx
SHARE_XLSX_SOURCE=mo-save-xlsx.xlsx
DOCX_MIME=application/vnd.openxmlformats-officedocument.wordprocessingml.document
XLSX_MIME=application/vnd.openxmlformats-officedocument.spreadsheetml.sheet
PPTX_MIME=application/vnd.openxmlformats-officedocument.presentationml.presentation
# A share copy's address: the app's provider (ArchiveFiles.authority) and the cache path "share"
# (res/xml/file_paths.xml), one folder per share ("<ms>-<n>", ShareCopies.folderName).
SHARE_URI_RE="content://$PKG_RE\.files/share/[0-9]+-[0-9]+/"
# What a step found (share_mark): OK, WARN or FAIL and why.
SH_RESULT=""
SH_DETAIL=""
# The app's own logcat tags (FILES_LOG_TAG, SAVE_LOG_TAG, …) and crashes, for a step's diagnostics.
# Quoted for the device's shell, which would otherwise expand the "*".
FEAT_LOG_FILTER="'BadoFiles:*' 'BadoSave:*' 'BadoText:*' 'BadoRecovery:*' 'BadoShare:*' 'AndroidRuntime:E'"
# What a step leaves: OK, WARN, SKIP or FAIL and why (feat_set); FEAT_STARTED 1 once it started the
# app (only then can a dead process be a crash); FEAT_MEASURED 1 once pdf-measure placed a distance
# (xlsx-export goes on from that screen).
FEAT_RESULT=""
FEAT_DETAIL=""
FEAT_STARTED=0
FEAT_MEASURED=0
FEAT_SUGGESTED=""
FEAT_PICKER=""
FEAT_FOUND=""
FEAT_ZIP=""
FEAT_CRASH=""

# feat_note STEP RESULT DETAIL
feat_note() {
    printf '%s\t%s\t%s\n' "$1" "$2" "$3" >> "$FEAT_LOG"
    log "new features $1: $2 - $3"
    case "$2" in
        OK) ;;
        FAIL) echo "::error title=New features $1::$3" ;;
        *) echo "::warning title=New features $1::$3" ;;
    esac
}

feat_set() { FEAT_RESULT=$1; FEAT_DETAIL=$2; }

feat_time_left() { [ $((($(date +%s) - RUN_STARTED) / 60)) -lt "$FEATURES_TIME_LIMIT" ]; }

# feat_diag STEP: the labels on screen, the window in front, the keyboard and the app's own log
# lines (`logcat -d` for its tags, then its process) into the job log and OUT_DIR/STEP.app-log.txt.
feat_diag() {
    local xml="$OUT/$1.diag.window.xml" pid
    ui_dump "$xml" || true
    {
        sh_adb "logcat -d -v time -s $FEAT_LOG_FILTER" 2> /dev/null | tail -n 40 || true
        pid=$(sh_adb pidof "$PKG" 2> /dev/null | tr -d '\r' | cut -d' ' -f1 || true)
        if [ -n "$pid" ]; then
            echo "--- logcat -d --pid=$pid (last lines)"
            sh_adb logcat -d -v time --pid="$pid" 2> /dev/null | tail -n 25 || true
        fi
    } | tr -d '\r' > "$OUT/$1.app-log.txt"
    echo "::group::new features $1: screen, window in front, app log"
    echo "--- on screen: $(ui_labels "$xml")"
    echo "--- in front: $(focused_window)"
    ime_report
    echo "--- in $FEAT_DEVICE_DIR: $(sh_adb "ls $FEAT_DEVICE_DIR" 2> /dev/null | tr -d '\r' | tr '\n' ' ' || true)"
    echo "--- logcat -d -s $FEAT_LOG_FILTER:"
    cat "$OUT/$1.app-log.txt" || true
    echo "::endgroup::"
}

# feat_crash STEP MARK: status 0 when the app's process has died or logcat shows a crash since
# MARK (check_logs); FEAT_CRASH says which.
feat_crash() {
    FEAT_CRASH=""
    check_logs "$1" "$2" || FEAT_CRASH="crash signals in logcat (see $1.logcat.txt)"
    alive || FEAT_CRASH="the app process died${FEAT_CRASH:+; $FEAT_CRASH}"
    [ -n "$FEAT_CRASH" ]
}

# feat_step NAME FUNCTION: runs one step and notes what it left (feat_set), FAIL instead when the
# app crashed while the step had it running; anything but OK gets diagnostics.
feat_step() {
    local name=$1 fn=$2 step="feat-$1" mark result detail
    if ! feat_time_left; then
        feat_note "$name" SKIP "the run reached its $FEATURES_TIME_LIMIT min limit"
        return 0
    fi
    feat_set SKIP "the step stopped before it reached a result"
    FEAT_STARTED=0
    collapse_shade
    mark=$(log_mark)
    "$fn" "$step" || true
    result=$FEAT_RESULT
    detail=$FEAT_DETAIL
    screenshot "$step"
    if [ "$FEAT_STARTED" = 1 ] && feat_crash "$step" "$mark"; then
        result=FAIL
        detail="$FEAT_CRASH; $detail"
    fi
    if [ "$result" != OK ]; then
        feat_diag "$step"
        detail="$detail (on screen: $(ui_labels "$OUT/$step.diag.window.xml"); in front: $(focused_window))"
    fi
    feat_note "$name" "$result" "$detail"
}

# feat_home STEP: cold start of the home screen (the update check off, as in launch_home).
feat_home() {
    sh_adb am force-stop "$PKG" || true
    sh_adb am start -W -n "$ACTIVITY" --ez "$NO_UPDATE_CHECK" true > "$OUT/$1.am.txt" 2>&1 || true
    FEAT_STARTED=1
    sleep 2
}

# feat_picker_save STEP: the system's "Save as" (DocumentsUI) the app just asked for, driven as
# the save pass does (save_copy_as): waits up to 10 s for it, reads the suggested name
# (FEAT_SUGGESTED) and taps its save button in the folder it opens on, then waits for it to go.
# Status 0 once tapped, 1 when no picker came up, 2 when it had no enabled save button (closed).
feat_picker_save() {
    local xml="$OUT/$1-picker.window.xml" picker="" deadline at
    FEAT_SUGGESTED=""
    FEAT_PICKER=""
    deadline=$(($(date +%s) + 10))
    while [ -z "$picker" ] && [ "$(date +%s)" -lt "$deadline" ]; do
        sleep 1
        picker=$(picker_package)
    done
    [ -n "$picker" ] || return 1
    FEAT_PICKER=$picker
    # The picker lists its folder and fills in the name.
    sleep 3
    ui_dump "$xml" || true
    FEAT_SUGGESTED=$(ui_query "$xml" picker-name 2> /dev/null || true)
    if ! at=$(ui_query "$xml" picker-save); then
        close_picker
        return 2
    fi
    tap_at "$at"
    deadline=$(($(date +%s) + 15))
    while [ -n "$(picker_package)" ] && [ "$(date +%s)" -lt "$deadline" ]; do sleep 1; done
    return 0
}

# feat_find GLOB DEST SECONDS: polls shared storage for a non-empty file named like GLOB, pulls the
# first one to DEST and keeps its device path in FEAT_FOUND (and FEAT_CREATED); status 1 if none.
feat_find() {
    local deadline=$(($(date +%s) + $3)) path
    FEAT_FOUND=""
    while :; do
        path=$(device_find "$1" | head -n 1)
        if [ -n "$path" ] && timeout 60 adb pull "$path" "$2" > /dev/null 2>&1 < /dev/null && [ -s "$2" ]; then
            FEAT_FOUND=$path
            printf '%s\n' "$path" >> "$FEAT_CREATED"
            return 0
        fi
        [ "$(date +%s)" -lt "$deadline" ] || return 1
        sleep 2
    done
}

# feat_zip_check FILE ENTRY: the file starts with "PK" and lists ENTRY (`unzip -l`, else Python's
# zipfile); FEAT_ZIP says what was found.
feat_zip_check() {
    local file=$1 entry=$2 magic listing
    magic=$(head -c 2 "$file" 2> /dev/null || true)
    if [ "$magic" != PK ]; then
        FEAT_ZIP="not a ZIP: it starts with \"$(head -c 8 "$file" 2> /dev/null | tr -c '[:print:]' '.')\""
        return 1
    fi
    if command -v unzip > /dev/null 2>&1; then
        listing=$(unzip -l "$file" 2> /dev/null || true)
    else
        listing=$(python3 -c 'import sys, zipfile; print("\n".join(zipfile.ZipFile(sys.argv[1]).namelist()))' "$file" 2> /dev/null || true)
    fi
    if grep -qF -- "$entry" <<< "$listing"; then
        FEAT_ZIP="a ZIP (PK header) listing $entry, $(stat -c %s "$file") bytes"
        return 0
    fi
    FEAT_ZIP="a PK file whose listing has no $entry ($(grep -c . <<< "$listing" || true) lines)"
    return 1
}

# feat_distance FILE: "NUMBER UNIT METRES" of the measuring card's main result ("Length 10.50 m",
# "Uzunluk 10,50 m"; MeasureFormat in either locale); status 1 if the screen shows none.
feat_distance() {
    python3 - "$1" << 'PY'
import re
import sys
import xml.etree.ElementTree as ET

try:
    nodes = list(ET.parse(sys.argv[1]).getroot().iter("node"))
except (ET.ParseError, OSError):
    sys.exit(1)
factor = {"mm": 0.001, "cm": 0.01, "m": 1.0, "km": 1000.0}
for n in nodes:
    for v in (n.get("text") or "", n.get("content-desc") or ""):
        m = re.fullmatch(r"\s*(Length|Uzunluk)\s+([0-9][0-9.,   ]*?)\s*(mm|cm|km|m)\s*", v)
        if not m:
            continue
        number = re.sub(r"[   ]", "", m.group(2))
        number = number.replace(".", "").replace(",", ".") if m.group(1) == "Uzunluk" else number.replace(",", "")
        try:
            value = float(number)
        except ValueError:
            continue
        print(f"{m.group(2).strip()} {m.group(3)} {value * factor[m.group(3)]:.3f}")
        sys.exit(0)
sys.exit(1)
PY
}

# Step search: a DOCX in Documents whose text holds FEAT_WORD; the home search gets the folded
# FEAT_TYPED, "Search inside files" is turned on (it is remembered: tapped only when off), and the
# results must list the file with a snippet that shows the word as the document writes it.
feat_search() {
    local step=$1 xml="$OUT/$1.window.xml" at state deadline typed outcome=""
    if [ ! -s "$FEAT_SAMPLES/$FEAT_SEARCH_FILE" ]; then
        feat_set SKIP "no $FEAT_SEARCH_FILE in $FEAT_SAMPLES (scripts/make_smoke_samples.py writes it)"
        return 0
    fi
    feat_home "$step"
    # The first scan lists (and so indexes) the pushed file; its row shows the name without extension.
    if ! wait_label "$step-list" 45 exact "${FEAT_SEARCH_FILE%.*}" "$FEAT_SEARCH_FILE"; then
        log "new features search: the home list did not show $FEAT_SEARCH_FILE within 45 s; searching anyway"
    fi
    ui_dump "$xml" || true
    if ! at=$(ui_query "$xml" field-center); then
        feat_set SKIP "no search field on the home screen"
        return 0
    fi
    tap_at "$at"
    sleep 1
    sh_adb input text "$FEAT_TYPED" || true
    sleep 2
    ui_dump "$xml" || true
    typed=$(field_text "$step")
    if [[ "$typed" != *"$FEAT_TYPED"* ]]; then
        feat_set SKIP "the typed \"$FEAT_TYPED\" did not reach the search field (it shows \"$typed\")"
        hide_keyboard
        return 0
    fi
    if ! state=$(ui_query "$xml" selected "${SEARCH_CONTENTS_LABELS[@]}"); then
        feat_set SKIP "no \"${SEARCH_CONTENTS_LABELS[0]}\" chip under the search field after typing \"$FEAT_TYPED\""
        hide_keyboard
        return 0
    fi
    if [ "$state" != true ]; then
        tap_label "$step" center-exact "${SEARCH_CONTENTS_LABELS[@]}" || true
        sleep 1
        ui_dump "$xml" || true
        state=$(ui_query "$xml" selected "${SEARCH_CONTENTS_LABELS[@]}" || echo unknown)
    fi
    # A pause in typing (400 ms), then every listed document not read yet is read once.
    deadline=$(($(date +%s) + 90))
    while :; do
        if ui_dump "$xml"; then
            if ui_query "$xml" contains "${CONTENT_FOUND_TEXTS[@]}"; then
                outcome=found
                break
            fi
            if ui_query "$xml" contains "${CONTENT_NONE_TEXTS[@]}"; then
                outcome=none
                break
            fi
        fi
        [ "$(date +%s)" -lt "$deadline" ] || break
        sleep 2
    done
    screenshot "$step-results"
    case "$outcome" in
        found)
            if ui_query "$xml" contains "$FEAT_SEARCH_FILE" && ui_query "$xml" contains "$FEAT_WORD"; then
                feat_set OK "\"$FEAT_TYPED\" found $FEAT_SEARCH_FILE: \"$(ui_query "$xml" show "${CONTENT_FOUND_TEXTS[@]}" | head -n 1)\", snippet \"$(ui_query "$xml" show "$FEAT_WORD" | head -n 1)\""
                feat_search_words "$step"
            elif ui_query "$xml" contains "$FEAT_SEARCH_FILE"; then
                feat_set WARN "$FEAT_SEARCH_FILE listed for \"$FEAT_TYPED\", but no snippet with \"$FEAT_WORD\" on screen"
            else
                feat_set WARN "results came (\"$(ui_query "$xml" show "${CONTENT_FOUND_TEXTS[@]}" | head -n 1)\") without $FEAT_SEARCH_FILE"
            fi
            ;;
        none) feat_set WARN "the search inside files found nothing for \"$FEAT_TYPED\": \"$(ui_query "$xml" show "${CONTENT_NONE_TEXTS[@]}" | head -n 1)\" (chip selected: $state)" ;;
        *) feat_set WARN "no result of the search inside files within 90 s of typing \"$FEAT_TYPED\" (chip selected: $state)" ;;
    esac
    hide_keyboard
}

# After feat_search found the file: a second word typed after the first ("sirketluk denemesi").
# Every word must be found, in any order, and the row shows its match count. Adds to the step's
# detail; WARN (never FAIL) when the file is not listed again.
feat_search_words() {
    local step=$1 xml="$OUT/$1-words.window.xml" deadline note=""
    sh_adb input text "%s$FEAT_SECOND_WORD" || true
    deadline=$(($(date +%s) + 30))
    while :; do
        sleep 2
        if ui_dump "$xml" && ui_query "$xml" contains "${CONTENT_FOUND_TEXTS[@]}" && ui_query "$xml" contains "$FEAT_SEARCH_FILE"; then
            if ui_query "$xml" contains "${MATCH_COUNT_TEXTS[@]}"; then
                note="\"$FEAT_TYPED $FEAT_SECOND_WORD\" found it too: \"$(ui_query "$xml" show "${MATCH_COUNT_TEXTS[@]}" | head -n 1)\""
            else
                note="\"$FEAT_TYPED $FEAT_SECOND_WORD\" found it too, but no match count on screen"
            fi
            break
        fi
        [ "$(date +%s)" -lt "$deadline" ] || break
    done
    screenshot "$step-words"
    if [ -n "$note" ]; then
        FEAT_DETAIL="$FEAT_DETAIL; $note"
    else
        feat_set WARN "$FEAT_DETAIL; but \"$FEAT_TYPED $FEAT_SECOND_WORD\" (two words) did not list $FEAT_SEARCH_FILE within 30 s"
    fi
}

# Step template: "New" → "Templates…" → the general petition; the system's "Save as" is saved in
# the folder it opens on; the document must open (Back and its name in the title bar) and the file
# must be on the device as a DOCX (a ZIP with word/document.xml).
feat_template() {
    local step=$1 xml="$OUT/$1.window.xml" rc=0 base deadline notes=0 opened="" path
    # A petition left by an earlier run would make the picker call the new one "… (1)".
    while IFS= read -r path; do
        [ -z "$path" ] || sh_adb "rm -f $(device_quote "$path")" > /dev/null 2>&1 || true
    done <<< "$(device_find "$PETITION_GLOB")"
    feat_home "$step"
    # The home screen remembers its segment: after the file pass it may still show the trash,
    # where "New" is hidden.
    files_segment "$step-all" "${ALL_DOCUMENTS_LABELS[@]}" || true
    hide_keyboard
    if ! wait_label "$step" 30 exact "${NEW_LABELS[@]}"; then
        # The button's name comes from its icon's description (BadoFab): an unnamed clickable in
        # the bottom right means the name went missing, no clickable there that it is not shown.
        echo "::group::new features $step: no \"${NEW_LABELS[0]}\"; the last dump's lower third, keyboard"
        ui_lower_nodes "$xml"
        ime_report
        echo "::endgroup::"
        feat_set SKIP "no \"${NEW_LABELS[0]}\" button on the home screen within 30 s"
        return 0
    fi
    tap_label "$step" center-exact "${NEW_LABELS[@]}" || true
    if ! wait_label "$step-menu" 10 exact "${TEMPLATES_LABELS[@]}"; then
        feat_set SKIP "the \"${NEW_LABELS[0]}\" menu has no \"${TEMPLATES_LABELS[0]}\""
        return 0
    fi
    tap_label "$step-menu" center-exact "${TEMPLATES_LABELS[@]}" || true
    # The engine's list is read off the main thread; the sheet opens once it is in (title and rows
    # together, fully expanded). The pause lets its opening slide settle before the rows are read.
    # On a small screen the first row can still sit below the sheet's visible part: dragged up.
    wait_label "$step-gallery" 20 exact "${TEMPLATE_TITLES[@]}" || true
    sleep 2
    if ! sheet_reveal "$step-gallery" exact 6 "${PETITION_LABELS[@]}"; then
        echo "::group::new features $step: template gallery, the last dump's lower third"
        ui_lower_nodes "$OUT/$step-gallery.window.xml"
        echo "::endgroup::"
        feat_set SKIP "the template gallery did not list \"${PETITION_LABELS[0]}\" within 20 s (title shown: $(ui_query "$OUT/$step-gallery.window.xml" exact "${TEMPLATE_TITLES[@]}" && echo yes || echo no))"
        return 0
    fi
    screenshot "$step-gallery"
    tap_label "$step-gallery" center-exact "${PETITION_LABELS[@]}" || true
    feat_picker_save "$step" || rc=$?
    case "$rc" in
        1) feat_set SKIP "picking \"${PETITION_LABELS[0]}\" did not bring up the system's \"Save as\" within 10 s"; return 0 ;;
        2) feat_set SKIP "\"Save as\" ($FEAT_PICKER) came up for \"$FEAT_SUGGESTED\" without an enabled save button"; return 0 ;;
    esac
    base=${FEAT_SUGGESTED%.*}
    [ -n "$base" ] || base=Dilekçe
    deadline=$(($(date +%s) + 45))
    while :; do
        if ui_dump "$xml"; then
            if ui_query "$xml" contains "${FAILURE_TEXTS[@]}"; then
                opened="the app reported a problem: $(ui_query "$xml" show "${FAILURE_TEXTS[@]}" | head -n 1)"
                break
            fi
            if [ "$notes" = 0 ] && ui_query "$xml" exact "${IMPORT_NOTES[@]}"; then
                sh_adb input keyevent KEYCODE_BACK || true
                notes=1
            elif ui_query "$xml" exact "${BACK_LABELS[@]}" && ui_query "$xml" title "$base" "$FEAT_SUGGESTED"; then
                opened=yes
                break
            fi
        fi
        [ "$(date +%s)" -lt "$deadline" ] || break
        sleep 1
    done
    if ! feat_find "$PETITION_GLOB" "$OUT/$step.saved.docx" 20; then
        feat_set WARN "saved in \"Save as\" as \"$FEAT_SUGGESTED\", but no $PETITION_GLOB appeared in shared storage within 20 s (opened: ${opened:-no})"
        return 0
    fi
    if ! feat_zip_check "$OUT/$step.saved.docx" word/document.xml; then
        feat_set WARN "$FEAT_FOUND is $FEAT_ZIP (opened: ${opened:-no})"
        return 0
    fi
    if [ "$opened" != yes ]; then
        feat_set WARN "$FEAT_FOUND written ($FEAT_ZIP), but its document screen did not come up within 45 s${opened:+: $opened}"
        return 0
    fi
    feat_set OK "\"${PETITION_LABELS[0]}\" saved through \"Save as\" ($FEAT_PICKER) as $FEAT_FOUND ($FEAT_ZIP) and opened"
}

# Step pdf-measure: the plan PDF opened from Documents, "Measure" in its tool bar, the scale set to
# 1:100 with the ratio chip of "Scale and units" (for every page), then two taps on the page, a
# quarter and three quarters of its width across: the card must show a length with a unit, in a
# sane range (half an A4 width at 1:100 is about 10.5 m; 1 to 100 m is accepted).
feat_measure() {
    local step=$1 xml="$OUT/$1.window.xml" uri deadline notes=0 at box x1 y1 x2 y2 y pct shown meters scale_note
    FEAT_MEASURED=0
    if [ ! -s "$FEAT_SAMPLES/$FEAT_PLAN_FILE" ]; then
        feat_set SKIP "no $FEAT_PLAN_FILE in $FEAT_SAMPLES (scripts/make_smoke_samples.py writes it)"
        return 0
    fi
    uri="$FEAT_URI_BASE/$(uri_encode "$FEAT_PLAN_FILE")"
    sh_adb am force-stop "$PKG" || true
    sh_adb am start -W -a android.intent.action.VIEW -d "$uri" -t application/pdf -n "$ACTIVITY" > "$OUT/$step.am.txt" 2>&1 || true
    FEAT_STARTED=1
    deadline=$(($(date +%s) + 45))
    while :; do
        if ui_dump "$xml"; then
            if ui_query "$xml" contains "${FAILURE_TEXTS[@]}"; then
                feat_set WARN "the app reported a problem opening $FEAT_PLAN_FILE: $(ui_query "$xml" show "${FAILURE_TEXTS[@]}" | head -n 1)"
                return 0
            fi
            if [ "$notes" = 0 ] && ui_query "$xml" exact "${IMPORT_NOTES[@]}"; then
                sh_adb input keyevent KEYCODE_BACK || true
                notes=1
            elif ui_query "$xml" exact "${BACK_LABELS[@]}" && ui_query "$xml" title "${FEAT_PLAN_FILE%.*}" "$FEAT_PLAN_FILE"; then
                break
            fi
        fi
        if [ "$(date +%s)" -ge "$deadline" ]; then
            feat_set SKIP "no document screen for $FEAT_PLAN_FILE within 45 s"
            return 0
        fi
        sleep 1
    done
    sleep 2
    if ! pdf_tool "$step" "${MEASURE_LABELS[@]}"; then
        feat_set SKIP "no \"${MEASURE_LABELS[0]}\" in the PDF tool bar"
        return 0
    fi
    if ! wait_label "$step" 10 exact "${DISTANCE_LABELS[@]}"; then
        feat_set SKIP "the measuring panel (\"${DISTANCE_LABELS[0]}\" chip) did not come up after \"${MEASURE_LABELS[0]}\""
        return 0
    fi
    # The scale: the panel's "Scale" chip (the bar's "Scale" opens the same sheet).
    tap_label "$step" center-exact "${SCALE_LABELS[@]}" || true
    if ! wait_label "$step-scale" 10 contains "${SCALE_TITLES[@]}"; then
        feat_set SKIP "\"${SCALE_LABELS[0]}\" did not open \"${SCALE_TITLES[0]}\""
        return 0
    fi
    if ! sheet_reveal "$step-scale" center-exact 4 "$SCALE_RATIO"; then
        feat_set SKIP "no \"$SCALE_RATIO\" ratio chip in \"${SCALE_TITLES[0]}\""
        hide_keyboard
        return 0
    fi
    at=$(ui_query "$OUT/$step-scale.window.xml" center-exact "$SCALE_RATIO")
    tap_at "$at"
    sleep 1
    screenshot "$step-scale"
    # Closed with Back only while the sheet is up: on the measuring screen Back stops measuring.
    hide_keyboard
    if wait_label "$step-scale" 2 contains "${SCALE_TITLES[@]}"; then
        sh_adb input keyevent KEYCODE_BACK || true
        sleep 1
    fi
    # Back can be taken by the sheet's own field; its "Close sheet" handle closes it for sure.
    if wait_label "$step-panel" 2 contains "${SCALE_TITLES[@]}"; then
        tap_label "$step-panel" center-exact "${CLOSE_SHEET_LABELS[@]}" || true
        sleep 1
    fi
    if wait_label "$step-panel" 3 contains "${SCALE_TITLES[@]}"; then
        feat_set SKIP "\"${SCALE_TITLES[0]}\" stayed open after Back and \"${CLOSE_SHEET_LABELS[0]}\""
        return 0
    fi
    if ui_query "$OUT/$step-panel.window.xml" exact "$SCALE_RATIO"; then
        scale_note="the panel's scale chip shows $SCALE_RATIO"
    else
        scale_note="the panel's scale chip does not show $SCALE_RATIO"
    fi
    # Two taps on the page (its measuring layer describes itself); the panel above the pages may
    # change height after the first point, so the page is read again before the second.
    for pct in 25 75; do
        ui_dump "$xml" || true
        if ! box=$(ui_query "$xml" bounds "${MEASURE_OVERLAY_TEXTS[@]}") && ! box=$(ui_query "$xml" bounds "${PAGE_ONE_TEXTS[@]}"); then
            feat_set SKIP "no measuring layer (\"…${MEASURE_OVERLAY_TEXTS[0]}\") over the page; $scale_note"
            return 0
        fi
        read -r x1 y1 x2 y2 <<< "$box"
        y=$((y1 + (y2 - y1) * 35 / 100))
        sh_adb input tap $((x1 + (x2 - x1) * pct / 100)) "$y" || true
        sleep 2
    done
    deadline=$(($(date +%s) + 10))
    shown=""
    while [ -z "$shown" ]; do
        if ui_dump "$xml"; then shown=$(feat_distance "$xml" || true); fi
        [ -n "$shown" ] || [ "$(date +%s)" -lt "$deadline" ] || break
        [ -n "$shown" ] || sleep 1
    done
    screenshot "$step-result"
    if [ -z "$shown" ]; then
        feat_set WARN "two taps on the page (layer at $box) gave no \"Length …\" result; $scale_note"
        return 0
    fi
    FEAT_MEASURED=1
    meters=${shown##* }
    if awk -v m="$meters" 'BEGIN { exit !(m >= 1 && m <= 100) }'; then
        feat_set OK "scale $SCALE_RATIO set ($scale_note); two taps measured \"${shown% *}\" (about $meters m)"
    else
        feat_set WARN "two taps measured \"${shown% *}\" ($meters m), outside 1-100 m: the $SCALE_RATIO scale may not have applied; $scale_note"
    fi
}

# Step xlsx-export: from the measuring screen pdf-measure left, "Measurements" → "Export to Excel
# (.xlsx)", saved through the system's "Save as"; the file must be in shared storage, a ZIP (PK)
# listing xl/workbook.xml (`unzip -l` on the host after adb pull), and the app must say it saved.
feat_xlsx() {
    local step=$1 rc=0 path at w try saved=no
    local glob="${FEAT_PLAN_FILE%.*}-*.xlsx"
    if [ "$FEAT_MEASURED" != 1 ]; then
        feat_set SKIP "no measurement from pdf-measure to export"
        return 0
    fi
    FEAT_STARTED=1
    while IFS= read -r path; do
        [ -z "$path" ] || sh_adb "rm -f $(device_quote "$path")" > /dev/null 2>&1 || true
    done <<< "$(device_find "$glob")"
    if ! tap_label "$step" center-exact "${MEASURE_LIST_LABELS[@]}"; then
        feat_set SKIP "no \"${MEASURE_LIST_LABELS[0]}\" in the measuring tool bar"
        return 0
    fi
    # The sheet's tool row scrolls sideways: swiped from its "CSV" tools until the export shows.
    for try in 1 2 3; do
        wait_label "$step-list" 5 contains "${XLSX_EXPORT_LABELS[@]}" && break
        [ "$try" -lt 3 ] || break
        at=$(ui_query "$OUT/$step-list.window.xml" center "${CSV_TOOL_LABELS[@]}") || break
        w=$(screen_width)
        sh_adb input touchscreen swipe $((w * 8 / 10)) "${at#* }" $((w * 2 / 10)) "${at#* }" 700 || true
        sleep 1
    done
    if ! at=$(ui_query "$OUT/$step-list.window.xml" center-enabled "${XLSX_EXPORT_LABELS[@]}"); then
        feat_set SKIP "no enabled \"${XLSX_EXPORT_LABELS[0]}\" in the measurements sheet"
        return 0
    fi
    tap_at "$at"
    feat_picker_save "$step" || rc=$?
    case "$rc" in
        1) feat_set SKIP "\"${XLSX_EXPORT_LABELS[0]}\" did not bring up the system's \"Save as\" within 10 s"; return 0 ;;
        2) feat_set SKIP "\"Save as\" ($FEAT_PICKER) came up for \"$FEAT_SUGGESTED\" without an enabled save button"; return 0 ;;
    esac
    if wait_label "$step-saved" 20 contains "${XLSX_SAVED_TITLES[@]}"; then
        saved=yes
        screenshot "$step-saved"
        at=$(files_text_center "$OUT/$step-saved.window.xml" "${CLOSE_LABELS[@]}") && tap_at "$at"
    fi
    if ! feat_find "$glob" "$OUT/$step.saved.xlsx" 20; then
        feat_set WARN "saved in \"Save as\" as \"$FEAT_SUGGESTED\", but no $glob appeared in shared storage within 20 s (\"${XLSX_SAVED_TITLES[0]}\" shown: $saved)"
        return 0
    fi
    if ! feat_zip_check "$OUT/$step.saved.xlsx" xl/workbook.xml; then
        feat_set WARN "$FEAT_FOUND is $FEAT_ZIP"
        return 0
    fi
    if [ "$saved" != yes ]; then
        feat_set WARN "$FEAT_FOUND written ($FEAT_ZIP), but the app did not say \"${XLSX_SAVED_TITLES[0]}\""
        return 0
    fi
    feat_set OK "measurements exported through \"Save as\" ($FEAT_PICKER) as $FEAT_FOUND ($FEAT_ZIP); \"${XLSX_SAVED_TITLES[0]}\" shown"
}

# --- Sharing (Share.files): the chooser's intent and the read grant it was given.

# share_mark RESULT DETAIL: adds DETAIL to SH_DETAIL; RESULT (OK, WARN, FAIL) only makes SH_RESULT worse.
share_mark() {
    case "$1" in
        FAIL) SH_RESULT=FAIL ;;
        WARN) [ "$SH_RESULT" = FAIL ] || SH_RESULT=WARN ;;
    esac
    SH_DETAIL="${SH_DETAIL:+$SH_DETAIL; }$2"
}

# share_chooser_front: status 0 while the system's chooser (IntentResolver's ChooserActivity on
# Android 14, the framework's ChooserActivity / ResolverActivity before) is the window in front.
share_chooser_front() {
    local focus
    focus=$(share_focus)
    [[ "$focus" =~ ChooserActivity|ResolverActivity|intentresolver ]]
}

# share_focus: the mCurrentFocus line of `dumpsys window` (the window in front).
share_focus() {
    local windows
    windows=$(sh_adb dumpsys window 2> /dev/null || true)
    grep -m1 'mCurrentFocus' <<< "$windows" || true
}

# share_wait_chooser SECONDS: polls until the chooser is in front; status 1 if it never was.
share_wait_chooser() {
    local deadline=$(($(date +%s) + $1))
    until share_chooser_front; do
        [ "$(date +%s)" -lt "$deadline" ] || return 1
        sleep 1
    done
}

# share_grants FILE: the content:// addresses `dumpsys activity permissions` lists as granted
# (one per line, sorted), into FILE.
share_grants() {
    { sh_adb dumpsys activity permissions 2> /dev/null || true; } | tr -d '\r' |
        { grep -oE 'content://[^ }]*' || true; } | sort -u > "$1"
}

# share_check STEP NAME MIME BEFORE MARK: with the chooser in front, what it was handed for NAME.
# Its intent (`dumpsys activity activities`, else the "START … CHOOSER" line in logcat since MARK)
# shows the ClipData's type: a wildcard for a single file is a FAIL, another concrete type than MIME
# a WARN. `dumpsys activity permissions` must list a new read grant (not in the BEFORE list) on a
# copy of NAME under the app's provider's share/ path: that grant is what lets the chooser and the
# app picked in it read the file. A new grant for NAME elsewhere (the original address went out) is
# a FAIL; none at all a WARN (the dump's format varies). The chooser showing NAME (its file
# preview reads the name through the grant) is noted.
share_check() {
    local step=$1 name=$2 want=$3 before=$4 mark=$5 acts="$OUT/$1.activities.txt" after="$OUT/$1.grants-after.txt"
    local mime="" from="dumpsys activity activities" new uri uid holder=""
    sh_adb dumpsys activity activities 2> /dev/null | tr -d '\r' > "$acts" || true
    mime=$(grep -F 'act=android.intent.action.CHOOSER' "$acts" | { grep -oE 'clip=\{[^ {}]+' || true; } | head -n 1 | sed 's/^clip={//' || true)
    if [ -z "$mime" ]; then
        from=logcat
        mime=$(tail -n +"$((mark + 1))" "$LOGCAT" 2> /dev/null | grep -F 'act=android.intent.action.CHOOSER' |
            { grep -oE 'clip=\{[^ {}]+' || true; } | tail -n 1 | sed 's/^clip={//' || true)
    fi
    if [ -z "$mime" ]; then
        share_mark WARN "the chooser's intent shows no ClipData type (neither in dumpsys activity activities nor in logcat)"
    elif [[ "$mime" == *'*'* ]]; then
        share_mark FAIL "a single $name went out as \"$mime\" (a wildcard type; $from)"
    elif [ "$mime" != "$want" ]; then
        share_mark WARN "shared as \"$mime\", expected \"$want\" ($from)"
    else
        share_mark OK "the chooser's ClipData type is $mime ($from)"
    fi
    share_grants "$after"
    new=$(comm -13 "$before" "$after" | grep -F "/$name" || true)
    uri=$(grep -E "^$SHARE_URI_RE" <<< "$new" | head -n 1 || true)
    if [ -n "$uri" ]; then
        uid=$(sh_adb dumpsys activity permissions 2> /dev/null | tr -d '\r' |
            awk -v u="$uri" '/UID [0-9]+ holds/ { id = $0; sub(/.*UID /, "", id); sub(/ .*/, "", id) } index($0, u) { print id; exit }' || true)
        if [ -n "$uid" ]; then
            holder=$(sh_adb pm list packages --uid "$uid" 2> /dev/null | tr -d '\r' | sed -n 's/^package:\([^ ]*\).*/\1/p' | head -n 1 || true)
        fi
        share_mark OK "read grant on $uri${uid:+ held by uid $uid${holder:+ ($holder)}}"
    elif [ -n "$new" ]; then
        share_mark FAIL "the read grant is on $(head -n 1 <<< "$new"), not on a copy under share/: the original address went out"
    else
        share_mark WARN "no new read grant for $name in dumpsys activity permissions ($(grep -c . "$after" || true) grants listed)"
        echo "::group::sharing $step: dumpsys activity permissions, CHOOSER records"
        sh_adb dumpsys activity permissions 2> /dev/null | tr -d '\r' | head -n 40 || true
        grep -F 'act=android.intent.action.CHOOSER' "$acts" | head -n 3 || true
        echo "::endgroup::"
    fi
    if ui_dump "$OUT/$step-chooser.window.xml" && ui_query "$OUT/$step-chooser.window.xml" contains "$name" "${name%.*}"; then
        share_mark OK "the chooser shows $name"
    fi
}

# share_back: closes the chooser with Back (a second Back only if it is still there after 4 s);
# the app must be in front again.
share_back() {
    local try deadline focus
    for try in 1 2; do
        sh_adb input keyevent KEYCODE_BACK > /dev/null 2>&1 || true
        deadline=$(($(date +%s) + 4))
        while share_chooser_front && [ "$(date +%s)" -lt "$deadline" ]; do sleep 1; done
        share_chooser_front || break
    done
    if share_chooser_front; then
        share_mark WARN "the chooser was still in front after $try Backs"
        return 1
    fi
    deadline=$(($(date +%s) + 3))
    while :; do
        focus=$(share_focus)
        [[ "$focus" != *"$PKG"* ]] || break
        if [ "$(date +%s)" -ge "$deadline" ]; then
            share_mark WARN "after Back closed the chooser the app is not in front ($(focused_window))"
            return 1
        fi
        sleep 1
    done
    share_mark OK "Back closed the chooser"
}

# share_verify STEP NAME MIME BEFORE MARK SECONDS: after "Share" was tapped, the chooser must come up
# within SECONDS (a FAIL otherwise); then share_check and share_back.
share_verify() {
    local step=$1 name=$2 want=$3 before=$4 mark=$5 wait=$6 t0
    t0=$(date +%s)
    if ! share_wait_chooser "$wait"; then
        share_mark FAIL "no chooser within $wait s of \"${SHARE_LABELS[0]}\" (in front: $(focused_window))"
        return 1
    fi
    share_mark OK "the chooser came up after $(($(date +%s) - t0)) s"
    screenshot "$step-chooser"
    share_check "$step" "$name" "$want" "$before" "$mark"
    share_back
}

# feat_open STEP NAME MIME: cold start with a VIEW intent for NAME in Documents (as pdf-measure
# opens its plan) until its document screen is up; status 1 (and a SKIP or WARN) otherwise.
feat_open() {
    local step=$1 name=$2 mime=$3 xml="$OUT/$1.window.xml" uri deadline notes=0
    uri="$FEAT_URI_BASE/$(uri_encode "$name")"
    sh_adb am force-stop "$PKG" || true
    sh_adb am start -W -a android.intent.action.VIEW -d "$uri" -t "$mime" -n "$ACTIVITY" --ez "$NO_UPDATE_CHECK" true > "$OUT/$step.am.txt" 2>&1 || true
    FEAT_STARTED=1
    deadline=$(($(date +%s) + 45))
    while :; do
        if ui_dump "$xml"; then
            if ui_query "$xml" contains "${FAILURE_TEXTS[@]}"; then
                feat_set WARN "the app reported a problem opening $name: $(ui_query "$xml" show "${FAILURE_TEXTS[@]}" | head -n 1)"
                return 1
            fi
            if [ "$notes" = 0 ] && ui_query "$xml" exact "${IMPORT_NOTES[@]}"; then
                sh_adb input keyevent KEYCODE_BACK || true
                notes=1
            elif ui_query "$xml" exact "${BACK_LABELS[@]}" && ui_query "$xml" title "${name%.*}" "$name"; then
                sleep 1
                return 0
            fi
        fi
        if [ "$(date +%s)" -ge "$deadline" ]; then
            feat_set SKIP "no document screen for $name within 45 s"
            return 1
        fi
        sleep 1
    done
}

# share_menu STEP: the top bar's ⋮ and its "Share"; status 1 (and a SKIP, or a FAIL when the menu
# opened without "Share") when it cannot be tapped.
share_menu() {
    local step=$1
    if ! tap_label "$step" center-exact "${MORE_LABELS[@]}"; then
        feat_set SKIP "no \"${MORE_LABELS[0]}\" (⋮) in the top bar"
        return 1
    fi
    if ! wait_label "$step-menu" 5 exact "${SHARE_LABELS[@]}"; then
        if ui_query "$OUT/$step-menu.window.xml" exact "${SAVE_AS_LABELS[@]}"; then
            feat_set FAIL "the ⋮ menu (with \"${SAVE_AS_LABELS[0]}\") has no \"${SHARE_LABELS[0]}\""
        else
            feat_set SKIP "the ⋮ menu did not open"
        fi
        return 1
    fi
    tap_label "$step-menu" center-exact "${SHARE_LABELS[@]}" || { feat_set SKIP "\"${SHARE_LABELS[0]}\" went away before it could be tapped"; return 1; }
}

# Step share-home: the home list's row menu (⋮ → "Share") for mo-feat-search.docx; the chooser
# must come up for a copy under share/ typed as a .docx (share_verify).
feat_share_home() {
    local step=$1 xml="$OUT/$1-list.window.xml" at="" label before="$OUT/$1.grants-before.txt" mark
    if [ ! -s "$FEAT_SAMPLES/$FEAT_SEARCH_FILE" ]; then
        feat_set SKIP "no $FEAT_SEARCH_FILE in $FEAT_SAMPLES"
        return 0
    fi
    feat_home "$step"
    if ! wait_label "$step-list" 45 exact "${FEAT_SEARCH_FILE%.*}" "$FEAT_SEARCH_FILE"; then
        feat_set SKIP "the home list did not show $FEAT_SEARCH_FILE within 45 s"
        return 0
    fi
    for label in "${FEAT_SEARCH_FILE%.*}" "$FEAT_SEARCH_FILE"; do
        at=$(files_more_near "$xml" "$label") && break
    done
    if [ -z "$at" ]; then
        feat_set SKIP "no \"${MORE_LABELS[0]}\" button next to $FEAT_SEARCH_FILE"
        return 0
    fi
    share_grants "$before"
    mark=$(log_mark)
    tap_at "$at"
    if ! files_sheet_tap "$step-menu" "${SHARE_LABELS[@]}"; then
        # The sheet opened (it has "Rename") without "Share": a regression; else the tap missed.
        if ui_query "$OUT/$step-menu.diag.window.xml" exact "${RENAME_LABELS[@]}"; then
            feat_set FAIL "the row's action sheet (with \"${RENAME_LABELS[0]}\") has no \"${SHARE_LABELS[0]}\""
        else
            feat_set SKIP "the row's action sheet did not open"
        fi
        return 0
    fi
    SH_RESULT=OK SH_DETAIL="⋮ → ${SHARE_LABELS[0]} on the home list"
    share_verify "$step" "$FEAT_SEARCH_FILE" "$DOCX_MIME" "$before" "$mark" 20 || true
    feat_set "$SH_RESULT" "$SH_DETAIL"
}

# Step share-word: mo-feat-search.docx opened, "Edit", a word typed (the top bar's "Save" shows the
# document changed), then ⋮ → "Share": the question must offer "Save and share", "Share last
# saved" and "Cancel"; "Save and share" must write the file (wait_written: its hash changes and
# holds; the pulled copy's word/document.xml has the typed word) and open the chooser for the copy
# (share_verify). Without "Save and share" (the file cannot be saved over) "Share last saved" is
# taken and the step is a WARN.
feat_share_word() {
    local step=$1 name=$FEAT_SEARCH_FILE before="$OUT/$1.grants-before.txt" mark old saving=yes
    local S_COPY="$OUT/$1.saved.docx"
    if [ ! -s "$FEAT_SAMPLES/$name" ]; then
        feat_set SKIP "no $name in $FEAT_SAMPLES"
        return 0
    fi
    if ! timeout 60 adb pull "$FEAT_DEVICE_DIR/$name" "$S_COPY" > /dev/null 2>&1 < /dev/null; then
        feat_set SKIP "could not pull $name before the edit"
        return 0
    fi
    old=$(hash_of "$S_COPY")
    feat_open "$step" "$name" "$DOCX_MIME" || return 0
    tap_label "$step" center-exact "${EDIT_LABELS[@]}" || { feat_set SKIP "no \"${EDIT_LABELS[0]}\" on the document screen"; return 0; }
    wait_label "$step" 15 exact "${KEYBOARD_LABELS[@]}" || { feat_set SKIP "the editing tool bar did not come up after \"${EDIT_LABELS[0]}\""; return 0; }
    sleep 1
    sh_adb input text "$TYPED_WORD"
    sleep 2
    hide_keyboard
    if ! wait_label "$step-edited" 10 exact "${SAVE_LABELS[@]}"; then
        feat_set SKIP "no \"${SAVE_LABELS[0]}\" in the top bar after typing: the edit did not register"
        return 0
    fi
    share_grants "$before"
    mark=$(log_mark)
    share_menu "$step-edited" || return 0
    SH_RESULT=OK SH_DETAIL="typed \"$TYPED_WORD\", ⋮ → ${SHARE_LABELS[0]}"
    if ! wait_label "$step-ask" 10 contains "${SHARE_UNSAVED_TITLES[@]}"; then
        if share_chooser_front; then
            share_mark FAIL "the chooser opened without asking about the unsaved edit"
            share_back || true
        else
            share_mark WARN "no \"${SHARE_UNSAVED_TITLES[0]}\" question within 10 s"
        fi
        feat_set "$SH_RESULT" "$SH_DETAIL"
        return 0
    fi
    screenshot "$step-ask"
    if ! ui_query "$OUT/$step-ask.window.xml" exact "${SHARE_LAST_LABELS[@]}" ||
        ! ui_query "$OUT/$step-ask.window.xml" exact "${SHARE_CANCEL_LABELS[@]}"; then
        share_mark FAIL "the question lacks \"${SHARE_LAST_LABELS[0]}\" or \"${SHARE_CANCEL_LABELS[0]}\""
    fi
    if ui_query "$OUT/$step-ask.window.xml" exact "${SHARE_SAVE_LABELS[@]}"; then
        share_mark OK "the question offered \"${SHARE_SAVE_LABELS[0]}\", \"${SHARE_LAST_LABELS[0]}\", \"${SHARE_CANCEL_LABELS[0]}\""
        tap_label "$step-ask" center-exact "${SHARE_SAVE_LABELS[@]}" || true
    else
        saving=no
        share_mark WARN "no \"${SHARE_SAVE_LABELS[0]}\" (the file cannot be saved over?); took \"${SHARE_LAST_LABELS[0]}\""
        if ! tap_label "$step-ask" center-exact "${SHARE_LAST_LABELS[@]}"; then
            feat_set "$SH_RESULT" "$SH_DETAIL"
            return 0
        fi
    fi
    # Saving comes first, then the copy, then the chooser: a longer wait than from the home list.
    share_verify "$step" "$name" "$DOCX_MIME" "$before" "$mark" 30 || true
    if [ "$saving" = yes ]; then
        if DEVICE_DIR=$FEAT_DEVICE_DIR wait_written "$name" "$old" 15; then
            if python3 -c 'import sys, zipfile; sys.exit(0 if sys.argv[2] in zipfile.ZipFile(sys.argv[1]).read("word/document.xml").decode("utf-8", "replace") else 1)' "$S_COPY" "$TYPED_WORD" 2> /dev/null; then
                share_mark OK "$name written before sharing (holds \"$TYPED_WORD\")"
            else
                share_mark WARN "$name changed, but its word/document.xml has no \"$TYPED_WORD\""
            fi
        else
            share_mark FAIL "\"${SHARE_SAVE_LABELS[0]}\" did not write $name within 15 s"
        fi
    fi
    feat_set "$SH_RESULT" "$SH_DETAIL"
}

# Step share-sheet: mo-feat-share.xlsx opened unchanged; its ⋮ menu must have "Share", which (no
# question: nothing changed) opens the chooser for a copy under share/ typed as an .xlsx.
feat_share_sheet() {
    local step=$1 name=$SHARE_XLSX_FILE before="$OUT/$1.grants-before.txt" mark
    if [ -z "$(sh_adb "ls $FEAT_DEVICE_DIR/$name" 2> /dev/null | tr -d '\r')" ]; then
        feat_set SKIP "no $name in $FEAT_DEVICE_DIR (copied from $SHARE_XLSX_SOURCE)"
        return 0
    fi
    feat_open "$step" "$name" "$XLSX_MIME" || return 0
    share_grants "$before"
    mark=$(log_mark)
    share_menu "$step" || return 0
    SH_RESULT=OK SH_DETAIL="⋮ → ${SHARE_LABELS[0]} on the unchanged workbook"
    if wait_label "$step-ask" 3 contains "${SHARE_UNSAVED_TITLES[@]}"; then
        share_mark WARN "the unchanged workbook asked \"${SHARE_UNSAVED_TITLES[0]}\"; took \"${SHARE_LAST_LABELS[0]}\""
        tap_label "$step-ask" center-exact "${SHARE_LAST_LABELS[@]}" || true
    fi
    share_verify "$step" "$name" "$XLSX_MIME" "$before" "$mark" 20 || true
    feat_set "$SH_RESULT" "$SH_DETAIL"
}

# cell_field_box STEP: "x1 y1 x2 y2" of the field typed in over a cell: the text field holding
# LONG_CELL_TEXT's first word that is not the formula bar's. The formula bar shows the same text
# and Compose does not put its name on the text field's own node, so it is told by its place: it is
# above the grid. Status 1 if there is no second field.
cell_field_box() {
    ui_dump "$OUT/$1.window.xml" || return 1
    python3 - "$OUT/$1.window.xml" "${LONG_CELL_TEXT%% *}" << 'PY'
import re
import sys
import xml.etree.ElementTree as ET

path, word = sys.argv[1:]
try:
    nodes = ET.parse(path).getroot().iter("node")
except (ET.ParseError, OSError):
    sys.exit(1)
boxes = [
    [int(n) for n in re.findall(r"-?\d+", node.get("bounds", ""))]
    for node in nodes
    if node.get("class", "").endswith("EditText") and word in (node.get("text") or "")
]
if len(boxes) < 2:
    sys.exit(1)
print(*max(boxes, key=lambda b: b[1]))
PY
}

# Step cell-long: a text longer than the screen is wide, typed in the cell itself, stays in sight.
LONG_CELL_TEXT="Smokelong text typed into one cell that is much wider than the screen of a phone so that it has to wrap and the cursor at its very end stays in sight"
feat_cell_long() {
    local step=$1 name=$SHARE_XLSX_FILE when box w h dpi low x1 y1 x2 y2
    if [ -z "$(sh_adb "ls $FEAT_DEVICE_DIR/$name" 2> /dev/null | tr -d '\r')" ]; then
        feat_set SKIP "no $name in $FEAT_DEVICE_DIR (copied from $SHARE_XLSX_SOURCE)"
        return 0
    fi
    feat_open "$step" "$name" "$XLSX_MIME" || return 0
    sh_adb input keyevent KEYCODE_F2 || true
    sleep 2
    sh_adb input text "${LONG_CELL_TEXT// /%s}" || true
    sleep 2
    w=$(screen_width)
    h=$(screen_height)
    dpi=$(sh_adb wm density 2> /dev/null | tr -d '\r' | grep -oE '[0-9]+' | tail -n 1 || true)
    dpi=${dpi:-420}
    for when in typed panned; do
        if ! box=$(cell_field_box "$step"); then
            feat_set WARN "no field over the cell with the typed text ($when)"
            return 0
        fi
        screenshot "$step-$when"
        read -r x1 y1 x2 y2 <<< "$box"
        # The dump cuts bounds at the screen's edge, so a field running off it shows in its height:
        # this many characters take several lines on a phone, one line means the rest is off screen.
        low=$(((y2 - y1) * 160 / dpi))
        if [ "$low" -lt 60 ]; then
            feat_set FAIL "the field over the cell does not wrap ($when: $box, $low dp high on a ${w}x$h screen): its end is off the screen"
            return 0
        fi
        # Sideways, just below the field (further down is the keyboard).
        [ "$when" = panned ] || sh_adb input touchscreen swipe $((w * 85 / 100)) $((y2 + 15)) $((w * 25 / 100)) $((y2 + 15)) 500 || true
        sleep 1
    done
    feat_set OK "F2, ${#LONG_CELL_TEXT} characters: the field over the cell wraps ($low dp high) and is still at $box after panning"
}

# Step photo: a photo of a phone held upright put on a slide. Phones store it lying on its side with
# a note of how to turn it (EXIF orientation), which neither Office programs nor the engine read, so
# the app must turn it itself. The picker lists the photo in "Recent" or in the folder it opens on.
feat_photo() {
    local step=$1 xml="$OUT/$1.window.xml" picker="" deadline old at="" counts red blue rx ry bx by found
    local S_COPY="$OUT/$1.saved.pptx"
    if [ ! -s "$FEAT_SAMPLES/$FEAT_PHOTO_FILE" ] || [ ! -s "$SAMPLES/$FEAT_DECK_SOURCE" ]; then
        feat_set SKIP "no $FEAT_PHOTO_FILE in $FEAT_SAMPLES or no $FEAT_DECK_SOURCE in $SAMPLES"
        return 0
    fi
    old=$(hash_of "$SAMPLES/$FEAT_DECK_SOURCE")
    feat_open "$step" "$FEAT_DECK_FILE" "$PPTX_MIME" || return 0
    tap_label "$step" center-exact "${EDIT_LABELS[@]}" || { feat_set SKIP "no \"${EDIT_LABELS[0]}\" on the slides screen"; return 0; }
    # On a narrow screen "Picture" is past the right edge of the slide bar.
    if ! wait_label "$step" 10 exact "${TEXT_BOX_LABELS[@]}" || ! bar_tool "$step" TEXT_BOX_LABELS "${PICTURE_LABELS[@]}"; then
        feat_set SKIP "no \"${PICTURE_LABELS[0]}\" in the slide bar after \"${EDIT_LABELS[0]}\""
        return 0
    fi
    deadline=$(($(date +%s) + 10))
    while [ -z "$picker" ] && [ "$(date +%s)" -lt "$deadline" ]; do
        sleep 1
        picker=$(picker_package)
    done
    [ -n "$picker" ] || { feat_set SKIP "\"${PICTURE_LABELS[0]}\" did not bring up the system's file picker within 10 s"; return 0; }
    # The picker reads the thumbnails first; a grid names each picture under it.
    if ! wait_label "$step-picker" 20 contains "${FEAT_PHOTO_FILE%.*}"; then
        screenshot "$step-picker"
        feat_set SKIP "the file picker ($picker) did not list $FEAT_PHOTO_FILE within 20 s (it shows: $(ui_labels "$OUT/$step-picker.window.xml"))"
        close_picker
        return 0
    fi
    at=$(ui_query "$OUT/$step-picker.window.xml" center "${FEAT_PHOTO_FILE%.*}")
    tap_at "$at"
    if ! wait_label "$step" 30 enabled "${SAVE_LABELS[@]}"; then
        feat_set WARN "$FEAT_PHOTO_FILE picked, but no enabled \"${SAVE_LABELS[0]}\" within 30 s: the photo was not added"
        return 0
    fi
    # Drawn on the slide in the middle of the screen's upper part.
    sleep 3
    screenshot "$step-slide"
    counts=$(colour_pixels "$OUT/$step-slide.png" || echo "0 0 0 0 0 0")
    read -r red blue rx ry bx by <<< "$counts"
    if [ "$red" -lt 500 ] || [ "$blue" -lt 500 ]; then
        feat_set WARN "the photo is not on the slide shown ($red red and $blue blue pixels; see $step-slide.png)"
        return 0
    fi
    if [ "$rx" -ge "$bx" ] || [ "$ry" -ge "$by" ]; then
        feat_set FAIL "the photo does not stand upright: its red quarter is at $rx,$ry and its blue one at $bx,$by (see $step-slide.png)"
        return 0
    fi
    tap_label "$step" center-enabled "${SAVE_LABELS[@]}" || true
    if ! DEVICE_DIR=$FEAT_DEVICE_DIR wait_written "$FEAT_DECK_FILE" "$old" 20; then
        feat_set WARN "the photo stands upright on the slide, but $FEAT_DECK_FILE was not written within 20 s of \"${SAVE_LABELS[0]}\""
        return 0
    fi
    if found=$(python3 - "$SAMPLES/$FEAT_DECK_SOURCE" "$S_COPY" << 'PY'
import re
import struct
import sys
import zipfile

old, new = (zipfile.ZipFile(p) for p in sys.argv[1:3])
before = {old.read(n) for n in old.namelist() if n.startswith("ppt/media/")}
added = [n for n in new.namelist() if n.startswith("ppt/media/") and new.read(n) not in before]
if len(added) != 1 or not new.read(added[0]).startswith(b"\xff\xd8"):
    print(f"{len(added)} new pictures ({', '.join(added)}), not one JPEG")
    sys.exit(1)
data, at, size = new.read(added[0]), 2, None
while size is None and at + 9 < len(data) and data[at] == 0xFF:
    if 0xC0 <= data[at + 1] <= 0xC2:
        size = struct.unpack(">HH", data[at + 5:at + 9])[::-1]
    at += 2 + struct.unpack(">H", data[at + 2:at + 4])[0]
slide = new.read("ppt/slides/slide1.xml").decode("utf-8")
frames = [tuple(map(int, m)) for m in re.findall(r'<p:pic>.*?<a:ext cx="(\d+)" cy="(\d+)"', slide, re.S)]
print(f"saved as {added[0]}, {size[0]} x {size[1]} pixels, {len(data) // 1024} KB, in a frame of {frames[-1][0] // 12700} x {frames[-1][1] // 12700} pt" if size and frames else f"no size ({size}) or frame ({frames})")
sys.exit(0 if size and frames and size[1] > size[0] and frames[-1][1] > frames[-1][0] else 1)
PY
    ); then
        feat_set OK "$FEAT_PHOTO_FILE picked in $picker stands upright on the slide (red at $rx,$ry, blue at $bx,$by); $found"
    else
        feat_set FAIL "the photo stands upright on the slide, but the saved file does not have it so: $found"
    fi
}

# Deletes what the pass put in shared storage (its samples, the petition and the workbook it made)
# and MediaStore's rows for them, so the store screenshots' home list does not show them.
features_cleanup() {
    local path
    if [ -s "$FEAT_CREATED" ]; then
        while IFS= read -r path <&3; do
            # Paths come from `find` for the app's own names ("Dilekçe.docx", "mo-feat-…"): no quotes.
            [ -n "$path" ] && [[ "$path" != *\'* ]] || continue
            sh_adb "rm -f '$path'" > /dev/null 2>&1 || true
            sh_adb content delete --uri content://media/external/file --where "\"_data = '$path'\"" > /dev/null 2>&1 || true
        done 3< "$FEAT_CREATED"
    fi
    sh_adb "find /storage/emulated/0/ -type f -name 'mo-feat-*' -delete" > /dev/null 2>&1 || true
    sh_adb content delete --uri content://media/external/file --where "\"_display_name LIKE 'mo-feat-%'\"" > /dev/null 2>&1 || true
}

features_pass() {
    collapse_shade
    local name
    : > "$FEAT_CREATED"
    # Only this pass's documents in the list: the earlier passes' files go now (as before the
    # screenshots), so the search reads a handful of files rather than the large samples.
    sh_adb am force-stop "$PKG" || true
    shots_forget_samples
    features_cleanup
    sh_adb mkdir -p "$FEAT_DEVICE_DIR" || true
    for name in "$FEAT_SEARCH_FILE" "$FEAT_PLAN_FILE" "$FEAT_PHOTO_FILE"; do
        if [ -s "$FEAT_SAMPLES/$name" ]; then
            timeout 60 adb push "$FEAT_SAMPLES/$name" "$FEAT_DEVICE_DIR/$name" > /dev/null 2>&1 < /dev/null ||
                log "new features: could not push $name"
        fi
    done
    if [ -s "$SAMPLES/$SHARE_XLSX_SOURCE" ]; then
        timeout 60 adb push "$SAMPLES/$SHARE_XLSX_SOURCE" "$FEAT_DEVICE_DIR/$SHARE_XLSX_FILE" > /dev/null 2>&1 < /dev/null ||
            log "new features: could not push $SHARE_XLSX_FILE"
    fi
    if [ -s "$SAMPLES/$FEAT_DECK_SOURCE" ]; then
        timeout 60 adb push "$SAMPLES/$FEAT_DECK_SOURCE" "$FEAT_DEVICE_DIR/$FEAT_DECK_FILE" > /dev/null 2>&1 < /dev/null ||
            log "new features: could not push $FEAT_DECK_FILE"
    fi
    log "new features: $(sh_adb "ls $FEAT_DEVICE_DIR" 2> /dev/null | tr -d '\r' | grep -c mo-feat- || true) files in $FEAT_DEVICE_DIR"
    feat_step search feat_search
    # Sharing right after the search (which reads mo-feat-search.docx as it was): share-word saves
    # over that file.
    feat_step share-home feat_share_home
    feat_step share-word feat_share_word
    feat_step share-sheet feat_share_sheet
    feat_step cell-long feat_cell_long
    feat_step template feat_template
    feat_step pdf-measure feat_measure
    feat_step xlsx-export feat_xlsx
    feat_step photo feat_photo
    sh_adb am force-stop "$PKG" || true
}

finish() {
    local status=$?
    [ -n "${LOGCAT_PID:-}" ] && kill "$LOGCAT_PID" 2> /dev/null || true
    # Every buffer, including "crash", for the uploaded artifact.
    timeout 60 adb logcat -d -b all -v threadtime > "$OUT/logcat-all-buffers.txt" 2>&1 || true
    restore_device || true
    {
        echo "### Release APK on the emulator"
        echo
        echo "| Step | Result | am start | Visible | PSS | Detail |"
        echo "|---|---|---|---|---|---|"
        printf '%s\n' "${RESULTS[@]}"
        echo
        echo "*am start*: TotalTime of \`am start -W\` (cold start to the first frame). *Visible*: from the" \
            "intent until the UI poll saw the document (for the launch: the focused main screen), as" \
            "a range one poll wide. *PSS*: TOTAL PSS from \`dumpsys meminfo\` after ${SETTLE} s of settling." \
            "Soft budgets (warnings only): open ${OPEN_BUDGET} s, large files ${BIG_OPEN_BUDGET} s," \
            "PSS ${PSS_BUDGET_MB} MB; ${SLOW} over budget (⚠). Whole run: $((($(date +%s) - RUN_STARTED) / 60)) min." \
            "Device: $(head -1 "$OUT/device.txt" 2> /dev/null | tr -d '\r')."
        if [ "${#RESULTS_TR[@]}" -gt 0 ]; then
            echo
            echo "### tr-TR · yazı 2× · koyu"
            echo
            echo "| Step | Result | am start | Visible | PSS | Detail |"
            echo "|---|---|---|---|---|---|"
            printf '%s\n' "${RESULTS_TR[@]}"
            echo
            echo "The same checks with the app in Turkish (\`cmd locale set-app-locales $PKG --locales $TR_LOCALE\`)," \
                "font scale $TR_FONT_SCALE and the dark theme (\`cmd uimode night yes\`), on a subset of the formats" \
                "and on copies with upper-case extensions, Turkish letters and a space in their names; a document" \
                "screen passes only if its Back button says \"Geri\". ${SLOW_TR} over budget (⚠)." \
                "Pass: $(((${PASS2_ENDED:-$(date +%s)} - ${PASS2_STARTED:-$(date +%s)}) / 60)) min."
        fi
        if [ "${#RESULTS_SAVE[@]}" -gt 0 ]; then
            echo
            echo "### Kaydetme"
            echo
            echo "| Step | Result | am start | Visible | PSS | Detail |"
            echo "|---|---|---|---|---|---|"
            printf '%s\n' "${RESULTS_SAVE[@]}"
            echo
            echo "Edit and save over the file through the UI, then \`adb pull\` it and check it on the host" \
                "(*-open* rows: opening it, as above). *save-*: saving in place must write a valid file that holds" \
                "the edit and everything else (text files byte for byte, in their own encoding and line ends)." \
                "*save-pdf*: a filled-in form saved through \"Save as\" as a new *-duzenlendi.pdf*, the opened PDF unchanged." \
                "*block-*: files the app must not save over (a slicer, a VBA project in .xlsx; a damaged part in" \
                ".docx and an unreadable slide in .pptx, for which \"Save as\" must come up instead; mixed line ends)" \
                "or open (a PDF without a readable page); the file must keep its bytes. Pulled copies are in the logs artifact as *.saved-*. ${SLOW_SAVE} over budget (⚠)." \
                "Pass: $(((${SAVE_ENDED:-$(date +%s)} - ${SAVE_STARTED:-$(date +%s)}) / 60)) min."
        fi
        if [ "${#RESULTS_RECOVERY[@]}" -gt 0 ]; then
            echo
            echo "### Kurtarma"
            echo
            echo "| Step | Result | am start | Visible | PSS | Detail |"
            echo "|---|---|---|---|---|---|"
            printf '%s\n' "${RESULTS_RECOVERY[@]}"
            echo
            echo "Edit without saving, wait for the app's recovery copy (\`$RECOVERY_LOG_TAG\` \"copy written\" in logcat," \
                "at least ${RECOVERY_WAIT} s), end the app with \`am force-stop\` (no onStop: like a crash or the system" \
                "ending it), then open the same file again: the recovery prompt must come up. *recover-*: \"Restore\" must" \
                "bring the edit back (the formula bar shows the typed number; for Word, \"Save\" in the top bar and the" \
                "viewer's search finds the typed word; for text, the editor holds the typed word and \"Save\" is enabled;" \
                "for PDF, \"Save\" in the top bar and the form's first field shows the typed word). *discard-*: \"Discard\" must show the file as it is and the next" \
                "open must offer nothing. Every case: the opened file keeps its bytes and nothing appears next to it." \
                "Pass: $(((${RECOVERY_ENDED:-$(date +%s)} - ${RECOVERY_STARTED:-$(date +%s)}) / 60)) min."
        fi
        if [ -s "$FILES_LOG" ]; then
            echo
            echo "### Dosya yönetimi"
            echo
            echo "| Step | Result | Detail |"
            echo "|---|---|---|"
            awk -F '\t' '{ gsub(/\|/, "\\|", $3); printf "| %s | %s | %s |\n", $1, $2, $3 }' "$FILES_LOG"
            echo
            echo "A text file in Documents renamed and then deleted through the home list's row menu (⋮ → Rename," \
                "⋮ → Delete), checked with \`ls\` on the device (cosmetic: problems are warnings, never a failure)." \
                "Pass: $(((${FILES_ENDED:-$(date +%s)} - ${FILES_STARTED:-$(date +%s)}) / 60)) min."
        fi
        if [ -s "$FEAT_LOG" ]; then
            echo
            echo "### Yeni özellikler"
            echo
            echo "| Step | Result | Detail |"
            echo "|---|---|---|"
            awk -F '\t' '{ gsub(/\|/, "\\|", $3); printf "| %s | %s | %s |\n", $1, $2, $3 }' "$FEAT_LOG"
            echo
            echo "*search*: a DOCX in Documents holding \"$FEAT_WORD\" found by \"$FEAT_TYPED\" with \"Search inside files\" on." \
                "*template*: New → Templates… → the general petition, saved through \"Save as\", opened and pulled (a ZIP with word/document.xml)." \
                "*pdf-measure*: Measure on a plan PDF, scale $SCALE_RATIO, two taps: a length with a unit in 1-100 m." \
                "*xlsx-export*: those measurements exported through \"Save as\" and pulled (PK header, xl/workbook.xml in \`unzip -l\`)." \
                "*share-home*, *share-word*, *share-sheet*: \"Share\" from the home list's row menu, from a Word document with an" \
                "unsaved edit (\"Save and share\" must write the file) and from a workbook's ⋮ menu; the system's chooser must come up" \
                "with the file's own type and a read grant on the app's copy under share/ (\`dumpsys activity activities\` / \`permissions\`)," \
                "and Back must close it. *cell-long*: a long text typed in a cell must wrap on the screen." \
                "Non-fatal: problems are warnings (WARN/SKIP, diagnostics in the job log); only a crash or a sharing regression" \
                "(no chooser, a wildcard type, the original address shared, no question before sharing unsaved edits) fails the run." \
                "Pass: $(((${FEATURES_ENDED:-$(date +%s)} - ${FEATURES_STARTED:-$(date +%s)}) / 60)) min."
        fi
        if [ -s "$SHOTS_LOG" ]; then
            echo
            echo "### Mağaza ekran görüntüleri"
            echo
            echo "| Locale | Screenshot | Result | Detail |"
            echo "|---|---|---|---|"
            awk -F '\t' '{ gsub(/\|/, "\\|", $4); printf "| %s | %s | %s | %s |\n", $1, $2, $3, $4 }' "$SHOTS_LOG"
            echo
            echo "Google Play phone screenshots (cosmetic: problems are warnings, never a failure), in the logs" \
                "artifact and the *play-screenshots* artifact as play-screenshots/<locale>/NN-name.png;" \
                "see docs/GOOGLE-PLAY.md. $(find "$SHOTS_DIR" -name '*.png' 2> /dev/null | wc -l) saved." \
                "Pass: $(((${SHOTS_ENDED:-$(date +%s)} - ${SHOTS_STARTED:-$(date +%s)}) / 60)) min."
        fi
    } > "$OUT/summary.md"
    cat "$OUT/summary.md"
    if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then cat "$OUT/summary.md" >> "$GITHUB_STEP_SUMMARY"; fi
    exit "$status"
}

# --------------------------------------------------------------------------------------------
# Main

[ -s "$APK" ] || { echo "APK not found: $APK" >&2; exit 2; }
[ -s "$SAMPLES/samples.tsv" ] || { echo "No samples.tsv in $SAMPLES (run scripts/make_smoke_samples.py)" >&2; exit 2; }

adb wait-for-device
for _ in $(seq 1 60); do
    [ "$(sh_adb getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ] && break
    sleep 2
done
# Screen on, unlocked and staying on; no animations (uiautomator waits for an idle screen).
sh_adb input keyevent KEYCODE_WAKEUP || true
sh_adb wm dismiss-keyguard || true
sh_adb svc power stayon true || true
sh_adb settings put system screen_off_timeout 1800000 || true
for scale in window_animation_scale transition_animation_scale animator_duration_scale; do
    sh_adb settings put global "$scale" 0 || true
done
sh_adb getprop ro.build.fingerprint | tee "$OUT/device.txt"
sh_adb grep -E 'MemTotal|MemAvailable' /proc/meminfo | tee -a "$OUT/device.txt" || true
(IFS=$'\t'; columns=(step result "${M_COLUMNS[@]}"); printf '%s\n' "${columns[*]}") > "$METRICS"

adb logcat -c || true
adb logcat -v threadtime > "$LOGCAT" 2>&1 < /dev/null &
LOGCAT_PID=$!
trap finish EXIT

log "installing $APK"
if ! timeout 300 adb install -r -g "$APK" < /dev/null; then
    record install FAIL "adb install failed"
    exit 1
fi
# The release build must be the minified, non-debuggable one this test is about.
if sh_adb dumpsys package "$PKG" | grep -E '^\s*(pkgFlags|flags)=' | grep -q DEBUGGABLE; then
    record install FAIL "the installed package is debuggable: not the release build"
    exit 1
fi
sh_adb dumpsys package "$PKG" | grep -E 'versionName|versionCode' | head -2 || true
# "All files access", as granted in Settings (ADR-0002); the app reads the samples with it.
sh_adb appops set "$PKG" MANAGE_EXTERNAL_STORAGE allow
sh_adb appops get "$PKG" MANAGE_EXTERNAL_STORAGE || true
record install PASS "release APK installed, all-files access granted"

sh_adb rm -rf "$DEVICE_DIR"
sh_adb mkdir -p "$DEVICE_DIR"
sh_adb touch "$DEVICE_DIR/.nomedia"
while IFS=$'\t' read -r name _ _ _ <&3; do
    timeout 60 adb push "$SAMPLES/$name" "$DEVICE_DIR/$name" > /dev/null < /dev/null
done 3< "$SAMPLES/samples.tsv"
sh_adb ls -la "$DEVICE_DIR"

# The first start after installing, then a plain cold start for the baseline.
launch_home launch
launch_home launch-again
while IFS=$'\t' read -r name mime route expect size <&3; do
    open_document "$name" "$mime" "$route" "$expect" "${size:-small}"
done 3< "$SAMPLES/samples.tsv"
sh_adb am force-stop "$PKG" || true

if [ "$SECOND_PASS" = 1 ]; then
    second_pass
fi

# Last, in English again (second_pass put the app's locale back): it changes files.
if [ "$SAVE_PASS" = 1 ]; then
    save_pass
fi

# After saving, still in English: it leaves recovery copies in the app's own folder.
if [ "$RECOVERY_PASS" = 1 ]; then
    recovery_pass
fi

# Cosmetic, like the screenshots: rename and delete through the home list's row menu. A subshell
# on the left of `||` runs without errexit and cannot change FAILED.
if [ "$FILES_PASS" = 1 ]; then
    FILES_STARTED=$(date +%s)
    if [ $((($(date +%s) - RUN_STARTED) / 60)) -lt $((FEATURES_TIME_LIMIT - 1)) ]; then
        (files_pass) || echo "::warning title=File actions::the file actions pass stopped early (status $?)"
    else
        : > "$FILES_LOG"
        files_note all SKIP "too close to the $SHOTS_TIME_LIMIT min limit"
    fi
    files_cleanup
    sh_adb am force-stop "$PKG" || true
    FILES_ENDED=$(date +%s)
fi

# The new features (search inside files, templates, PDF measuring, Excel export), before the
# screenshots, whose cleanup also covers its files. Non-fatal like the file actions: its subshell
# cannot change FAILED, so a crash it found (a FAIL row in its notes) is counted here.
if [ "$FEATURES_PASS" = 1 ]; then
    FEATURES_STARTED=$(date +%s)
    : > "$FEAT_LOG"
    if [ $((($(date +%s) - RUN_STARTED) / 60)) -lt $((FEATURES_TIME_LIMIT - 3)) ]; then
        (features_pass) || echo "::warning title=New features::the new features pass stopped early (status $?)"
    else
        feat_note all SKIP "too close to the $FEATURES_TIME_LIMIT min limit"
    fi
    features_cleanup
    sh_adb am force-stop "$PKG" || true
    FEATURES_FAILED=$(awk -F '\t' '$2 == "FAIL"' "$FEAT_LOG" | wc -l)
    FAILED=$((FAILED + FEATURES_FAILED))
    FEATURES_ENDED=$(date +%s)
fi

# Last and cosmetic: the Google Play screenshots. A subshell on the left of `||` runs without
# errexit, and nothing in it touches FAILED: whatever happens there, the run's result stays the same.
if [ "$SHOTS_PASS" = 1 ]; then
    SHOTS_STARTED=$(date +%s)
    (shots_pass) || echo "::warning title=Play screenshots::the screenshot pass stopped early (status $?)"
    shots_cleanup
fi

if [ "$FAILED" -gt 0 ]; then
    log "$FAILED step(s) failed"
    exit 1
fi
log "all steps passed"
