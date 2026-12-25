#!/usr/bin/env python3
"""Sample documents for the emulator smoke test of the release APK (scripts/emulator-smoke.sh).

`make_smoke_samples.py [--small-only] DIR` writes one small file per format the app opens into DIR,
a few large ones for the performance baseline (skipped with --small-only), plus `samples.tsv` that
tells the smoke test how to hand each one to the app:

    file name <TAB> MIME type <TAB> route <TAB> expectation <TAB> size class

route: `filter` sends an implicit VIEW intent restricted to the app's package, so the manifest's
intent filter has to match; `explicit` names MainActivity directly, for types the filter does not
list (the app still opens them from its own picker and file list).
expectation: `viewer` means a document screen must appear; `viewer-or-notice` also accepts the
app's "this format opens in an upcoming version" notice.
size class: `small`, or `big` for the large generated files, which get a longer open timeout and
a larger soft time budget in the smoke test.

`samples-tr.tsv` lists what the smoke test's second pass opens (Turkish locale, font scale 2.0,
dark theme): a subset of the files above plus copies whose names are written the way people name
files here: upper-case extensions, Turkish letters, a space. An extension containing "I" (.ZIP,
.ICS) is lower-cased to "ı" by a locale-sensitive conversion under tr-TR, which is the bug class
this pass is for. Its rows have a sixth column, the ASCII step name used in the smoke test's
output files.

`samples-save.tsv` lists what the smoke test's save pass edits and saves over (section "Kaydetme"
in scripts/emulator-smoke.sh): the five columns above, the step name, then the case:

    docx, xlsx, pptx, txt-utf8, txt-1254            saving in place must work (the file changes
                                                    and stays valid)
    pdf                                             a form field filled and saved as a new
                                                    "-duzenlendi" file; the opened one keeps its bytes
    redact-scan                                     a word on a scanned page blacked out and saved
                                                    as a new "-duzenlendi" file: the box black, the
                                                    rest of the scan kept (WARN-only)
    block-xlsx, block-docx, block-pptx, block-txt   saving in place must be refused (the file
                                                    keeps its bytes)
    block-pdf-open                                  opening must fail with "no readable page" and
                                                    write nothing

They are separate copies ("mo-save-…"), so the open-only passes never see an edited file. The
blocked ones mirror rust/mo-grid's tests (an .xlsx with a slicer part, `Loss::Slicers`, and one
with a VBA project, `Loss::Macros`), rust/mo-word's `a_docx_part_the_engine_skips_is_reported` (a
comments part cut short, `Loss::Damaged`), rust/mo-deck's
`what_deckcraft_leaves_out_on_opening_is_flagged` (a slide whose XML does not parse) and the text
viewer's rule for a file that mixes CRLF and LF line ends (saved only as a copy). The PDF form is
a copy of rust/mo-pdf/testdata/jspdf-form.pdf; the PDF without pages mirrors the "empty page tree"
file of rust/mo-pdf's `a_file_whose_pages_cannot_be_found_does_not_open` (`PdfError::NoPages`).

`samples-recovery.tsv` lists what the smoke test's recovery pass edits without saving (section
"Kurtarma"): the same seven columns, with the case `recover-xlsx`, `recover-docx`, `recover-txt`,
`recover-pdf` (the app is stopped after its recovery copy is written, the file reopened and the
copy restored; the PDF is a copy of rust/mo-pdf/testdata/jspdf-form.pdf, whose first form field is
filled) or `discard-xlsx` (the copy thrown away instead). Separate copies again ("mo-recover-…"): the app
keys its recovery copies by the file's URI, so no other pass's edits can be offered back here.

`features/` holds the files of the smoke test's "Yeni özellikler" pass (new features), which puts them
in Documents rather than the hidden folder: `mo-feat-search.docx`, whose text holds the made-up
word "ŞİRKETLÜK" (Turkish capitals; the in-document search must find it from "sirketluk", and
from "sirketluk denemesi" with the heading's word in another paragraph, before it), and
`mo-feat-plan.pdf`, an A4 page with a simple drawn plan to measure on (PDF measuring and its
Excel export). Nothing in them is personal data.

Legacy binary formats: only .xls has a file in the repository's test data (mo-grid); there is no
.doc or .ppt file to copy, so those two are not covered here.

Everything is written here with the Python standard library or copied from test data that is
already in the repository: nothing is downloaded and no binary file is committed.
"""

import pathlib
import random
import re
import shutil
import struct
import sys
import unicodedata
import zipfile
import zlib

REPO = pathlib.Path(__file__).resolve().parent.parent
TURKISH = "İstanbul'da ılık bir gün: Şişli, Ağrı, Üsküdar, Ödemiş, Çeşme — ığüşöç İĞÜŞÖÇ."

# Every name in the first pass starts with "mo-smoke-" (its step names are derived from it).
SAMPLES = []  # (name, mime, route, expectation, size)

# Second pass (tr-TR, font scale 2.0, dark): (step, existing sample) for the formats it repeats,
# then (new name, copied from, step) for the names an ASCII, en-US test never sees. NFC, as a
# Turkish keyboard writes them.
TR_SUBSET = [
    ("tr-docx", "mo-smoke-docx.docx"),
    ("tr-xlsx", "mo-smoke-xlsx.xlsx"),
    ("tr-pptx", "mo-smoke-pptx.pptx"),
    ("tr-pdf", "mo-smoke-pdf.pdf"),
    ("tr-txt", "mo-smoke-txt.txt"),
    ("tr-csv", "mo-smoke-csv.csv"),
    ("tr-png", "mo-smoke-png.png"),
    ("tr-epub", "mo-smoke-epub.epub"),
]
TR_RENAMED = [
    ("RAPOR-İŞ.DOCX", "mo-smoke-docx.docx", "tr-upper-docx"),
    ("TABLO_ı.XLSX", "mo-smoke-xlsx.xlsx", "tr-upper-xlsx"),
    ("SUNUM.PPTX", "mo-smoke-pptx.pptx", "tr-upper-pptx"),
    ("BELGE.PDF", "mo-smoke-pdf.pdf", "tr-upper-pdf"),
    ("NOT_ğüşöç.TXT", "mo-smoke-txt.txt", "tr-upper-txt"),
    ("GİDER LİSTESİ.CSV", "mo-smoke-csv.csv", "tr-upper-csv"),
    # "ZIP".lowercase(tr) is "zıp", "ICS" is "ıcs": routing by extension has to use Locale.ROOT.
    ("ARŞİV.ZIP", "mo-smoke-zip.zip", "tr-upper-zip"),
    ("TAKVİM.ICS", "mo-smoke-ics.ics", "tr-upper-ics"),
]


def sample(name, mime, route="filter", expect="viewer", size="small"):
    SAMPLES.append((name, mime, route, expect, size))
    return name


def write_zip(path, entries, first_stored=None):
    """A ZIP with `first_stored` (name, bytes) stored uncompressed first, as ODF and EPUB require."""
    with zipfile.ZipFile(path, "w") as z:
        if first_stored:
            z.writestr(zipfile.ZipInfo(first_stored[0]), first_stored[1], compress_type=zipfile.ZIP_STORED)
        for name, data in entries:
            z.writestr(name, data, compress_type=zipfile.ZIP_DEFLATED)


def xml_escape(text):
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


# --------------------------------------------------------------------------------------------
# Word processing


def make_docx(path):
    paragraphs = [
        ("Heading1", "Duman testi"),
        (None, TURKISH),
        (None, "Bu belge sürüm derlemesinin açılıp açılmadığını denemek için üretildi."),
    ]
    write_docx(path, "".join(docx_paragraph(text, style) for style, text in paragraphs))


def docx_paragraph(text, style=None, page_break_before=False):
    return (
        "<w:p>"
        + (f'<w:pPr><w:pStyle w:val="{style}"/></w:pPr>' if style else "")
        + ('<w:r><w:br w:type="page"/></w:r>' if page_break_before else "")
        + f'<w:r><w:t xml:space="preserve">{xml_escape(text)}</w:t></w:r></w:p>'
    )


TABLE_GRID_STYLE = (
    '<w:style w:type="table" w:styleId="TableGrid"><w:name w:val="Table Grid"/><w:tblPr><w:tblBorders>'
    + "".join(
        f'<w:{side} w:val="single" w:sz="4" w:space="0" w:color="000000"/>'
        for side in ("top", "left", "bottom", "right", "insideH", "insideV")
    )
    + "</w:tblBorders></w:tblPr></w:style>"
)


def write_docx(path, body, table_style=False):
    """A minimal DOCX package (document and styles) whose body holds `body`; `table_style` adds a
    bordered "TableGrid" table style."""
    w = 'xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"'
    write_zip(
        path,
        [
            (
                "[Content_Types].xml",
                '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
                '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
                '<Default Extension="xml" ContentType="application/xml"/>'
                '<Override PartName="/word/document.xml" '
                'ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>'
                '<Override PartName="/word/styles.xml" '
                'ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml"/>'
                "</Types>",
            ),
            (
                "_rels/.rels",
                '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                '<Relationship Id="rId1" '
                'Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" '
                'Target="word/document.xml"/></Relationships>',
            ),
            (
                "word/_rels/document.xml.rels",
                '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                '<Relationship Id="rId1" '
                'Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" '
                'Target="styles.xml"/></Relationships>',
            ),
            (
                "word/styles.xml",
                f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:styles {w}>'
                '<w:style w:type="paragraph" w:default="1" w:styleId="Normal"><w:name w:val="Normal"/></w:style>'
                '<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/>'
                '<w:basedOn w:val="Normal"/><w:pPr><w:outlineLvl w:val="0"/></w:pPr>'
                '<w:rPr><w:b/><w:sz w:val="32"/></w:rPr></w:style>'
                + (TABLE_GRID_STYLE if table_style else "")
                + "</w:styles>",
            ),
            (
                "word/document.xml",
                f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document {w}><w:body>{body}'
                '<w:sectPr><w:pgSz w:w="11906" w:h="16838"/>'
                '<w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440"/></w:sectPr>'
                "</w:body></w:document>",
            ),
        ],
    )


def make_odf(path, mime, body):
    """A minimal ODF package (ODT/ODS) whose content.xml holds `body`."""
    ns = (
        'xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0" '
        'xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0" '
        'xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0" '
        'office:version="1.3"'
    )
    write_zip(
        path,
        [
            (
                "META-INF/manifest.xml",
                '<?xml version="1.0" encoding="UTF-8"?>'
                '<manifest:manifest xmlns:manifest="urn:oasis:names:tc:opendocument:xmlns:manifest:1.0" '
                'manifest:version="1.3">'
                f'<manifest:file-entry manifest:full-path="/" manifest:media-type="{mime}"/>'
                '<manifest:file-entry manifest:full-path="content.xml" manifest:media-type="text/xml"/>'
                "</manifest:manifest>",
            ),
            (
                "content.xml",
                f'<?xml version="1.0" encoding="UTF-8"?><office:document-content {ns}>'
                f"<office:body>{body}</office:body></office:document-content>",
            ),
        ],
        first_stored=("mimetype", mime),
    )


def make_odt(path):
    make_odf(
        path,
        "application/vnd.oasis.opendocument.text",
        "<office:text>"
        '<text:h text:outline-level="1">Duman testi</text:h>'
        f"<text:p>{xml_escape(TURKISH)}</text:p>"
        "</office:text>",
    )


def make_rtf(path):
    # RTF is 8-bit: Turkish letters as \uN escapes with a "?" fallback.
    escaped = "".join(c if ord(c) < 128 else f"\\u{ord(c) if ord(c) < 32768 else ord(c) - 65536}?" for c in TURKISH)
    path.write_text(
        "{\\rtf1\\ansi\\deff0{\\fonttbl{\\f0 Arial;}}\\f0\\fs24 {\\b Duman testi}\\par " + escaped + "\\par }\n",
        encoding="ascii",
    )


def make_epub(path):
    xhtml = (
        '<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml" '
        'xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="tr"><head><title>{title}</title></head>'
        "<body>{body}</body></html>"
    )
    write_zip(
        path,
        [
            (
                "META-INF/container.xml",
                '<?xml version="1.0" encoding="UTF-8"?>'
                '<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">'
                '<rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>'
                "</rootfiles></container>",
            ),
            (
                "OEBPS/content.opf",
                '<?xml version="1.0" encoding="UTF-8"?>'
                '<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id">'
                '<metadata xmlns:dc="http://purl.org/dc/elements/1.1/">'
                '<dc:identifier id="id">urn:uuid:6f1c1b2e-2f43-4d7c-9c55-0b1d6c1e0a01</dc:identifier>'
                "<dc:title>Duman testi</dc:title><dc:language>tr</dc:language>"
                '<meta property="dcterms:modified">2026-01-01T00:00:00Z</meta></metadata>'
                '<manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>'
                '<item id="c1" href="chapter1.xhtml" media-type="application/xhtml+xml"/></manifest>'
                '<spine><itemref idref="c1"/></spine></package>',
            ),
            (
                "OEBPS/nav.xhtml",
                xhtml.format(
                    title="İçindekiler",
                    body='<nav epub:type="toc"><ol><li><a href="chapter1.xhtml">Bölüm 1</a></li></ol></nav>',
                ),
            ),
            (
                "OEBPS/chapter1.xhtml",
                xhtml.format(title="Bölüm 1", body=f"<h1>Bölüm 1</h1><p>{xml_escape(TURKISH)}</p>"),
            ),
        ],
        first_stored=("mimetype", "application/epub+zip"),
    )


def make_eml(path):
    path.write_bytes(
        (
            "From: Ayşe Yılmaz <ayse@example.invalid>\r\n"
            "To: Mehmet Öztürk <mehmet@example.invalid>\r\n"
            "Subject: =?UTF-8?B?RHVtYW4gdGVzdGk=?=\r\n"
            "Date: Thu, 01 Jan 2026 10:00:00 +0300\r\n"
            "MIME-Version: 1.0\r\n"
            "Content-Type: text/plain; charset=UTF-8\r\n"
            "Content-Transfer-Encoding: 8bit\r\n"
            "\r\n"
            f"Merhaba,\r\n\r\n{TURKISH}\r\n"
        ).encode("utf-8")
    )


def make_vcf(path):
    path.write_bytes(
        (
            "BEGIN:VCARD\r\nVERSION:3.0\r\nN:Yılmaz;Ayşe;;;\r\nFN:Ayşe Yılmaz\r\n"
            "TEL;TYPE=CELL:+90 555 000 00 00\r\nEMAIL:ayse@example.invalid\r\n"
            "ADR;TYPE=WORK:;;Şişli Cd. 1;İstanbul;;34000;Türkiye\r\nEND:VCARD\r\n"
        ).encode("utf-8")
    )


def make_ics(path):
    path.write_bytes(
        (
            "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//mobileoffice-free//smoke//TR\r\n"
            "BEGIN:VEVENT\r\nUID:smoke-1@example.invalid\r\nDTSTAMP:20260101T080000Z\r\n"
            "DTSTART:20260105T090000Z\r\nDTEND:20260105T100000Z\r\nSUMMARY:Toplantı: Üsküdar şubesi\r\n"
            "LOCATION:İstanbul\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n"
        ).encode("utf-8")
    )


# --------------------------------------------------------------------------------------------
# Spreadsheets


def make_xlsx(path, **package):
    strings = ["Şehir", "Nüfus", "İstanbul", "Ağrı", "Toplam"]
    rows = [
        [("s", 0), ("s", 1)],
        [("s", 2), ("n", 15655924)],
        [("s", 3), ("n", 510626)],
        [("s", 4), ("f", "SUM(B2:B3)")],
    ]

    def cell(ref, kind, value):
        if kind == "s":
            return f'<c r="{ref}" t="s"><v>{value}</v></c>'
        if kind == "f":
            return f'<c r="{ref}"><f>{value}</f></c>'
        return f'<c r="{ref}"><v>{value}</v></c>'

    sheet_rows = "".join(
        f'<row r="{r + 1}">' + "".join(cell(f"{'AB'[c]}{r + 1}", k, v) for c, (k, v) in enumerate(row)) + "</row>"
        for r, row in enumerate(rows)
    )
    write_xlsx(path, sheet_rows, strings, **package)


def write_xlsx(path, sheet_rows, strings, sheet_name="Veri", sheet_tail="", sheet_rels="", workbook_rels="",
               content_types="", extra_parts=()):
    """A minimal XLSX package with one sheet whose <sheetData> holds `sheet_rows`. The rest is for
    the save pass's blocked files: `sheet_tail` goes after </sheetData>, `sheet_rels` are the
    sheet's relationships (no part when empty), `workbook_rels` and `content_types` are added to
    those parts, `extra_parts` are more (name, data) entries."""
    main = 'xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"'
    rel = 'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"'
    ct = "application/vnd.openxmlformats-officedocument.spreadsheetml"
    rt = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    write_zip(
        path,
        [
            (
                "[Content_Types].xml",
                '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
                '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
                '<Default Extension="xml" ContentType="application/xml"/>'
                f'<Override PartName="/xl/workbook.xml" ContentType="{ct}.sheet.main+xml"/>'
                f'<Override PartName="/xl/worksheets/sheet1.xml" ContentType="{ct}.worksheet+xml"/>'
                f'<Override PartName="/xl/sharedStrings.xml" ContentType="{ct}.sharedStrings+xml"/>'
                f'<Override PartName="/xl/styles.xml" ContentType="{ct}.styles+xml"/>'
                f"{content_types}</Types>",
            ),
            (
                "_rels/.rels",
                '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                f'<Relationship Id="rId1" Type="{rt}/officeDocument" Target="xl/workbook.xml"/></Relationships>',
            ),
            (
                "xl/workbook.xml",
                f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?><workbook {main} {rel}>'
                f'<sheets><sheet name="{xml_escape(sheet_name)}" sheetId="1" r:id="rId1"/></sheets></workbook>',
            ),
            (
                "xl/_rels/workbook.xml.rels",
                '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                f'<Relationship Id="rId1" Type="{rt}/worksheet" Target="worksheets/sheet1.xml"/>'
                f'<Relationship Id="rId2" Type="{rt}/sharedStrings" Target="sharedStrings.xml"/>'
                f'<Relationship Id="rId3" Type="{rt}/styles" Target="styles.xml"/>{workbook_rels}</Relationships>',
            ),
            (
                "xl/worksheets/sheet1.xml",
                f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?><worksheet {main}'
                + (f" {rel}" if sheet_rels else "")
                + f"><sheetData>{sheet_rows}</sheetData>{sheet_tail}</worksheet>",
            ),
            (
                "xl/sharedStrings.xml",
                f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                f'<sst {main} count="{len(strings)}" uniqueCount="{len(strings)}">'
                + "".join(f"<si><t>{xml_escape(s)}</t></si>" for s in strings)
                + "</sst>",
            ),
            (
                "xl/styles.xml",
                f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?><styleSheet {main}>'
                '<fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>'
                '<fills count="2"><fill><patternFill patternType="none"/></fill>'
                '<fill><patternFill patternType="gray125"/></fill></fills>'
                '<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>'
                '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>'
                '<cellXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/></cellXfs>'
                '<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>'
                "</styleSheet>",
            ),
            *(
                [
                    (
                        "xl/worksheets/_rels/sheet1.xml.rels",
                        '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                        '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                        f"{sheet_rels}</Relationships>",
                    )
                ]
                if sheet_rels
                else []
            ),
            *extra_parts,
        ],
    )


def make_csv(path):
    path.write_text("Şehir,Nüfus\nİstanbul,15655924\nAğrı,510626\n", encoding="utf-8")


# --------------------------------------------------------------------------------------------
# PDF, picture, text, archive


def make_pdf(path):
    """A one-page PDF with real text, written by hand with a correct cross-reference table."""
    content = b"BT /F1 24 Tf 72 760 Td (Duman testi - smoke test) Tj 0 -36 Td /F1 14 Tf (Istanbul, Agri, Uskudar) Tj ET"
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
        b"<< /Length " + str(len(content)).encode() + b" >>\nstream\n" + content + b"\nendstream",
    ]
    write_pdf(path, objects)


def make_pdf_base14_turkish(path):
    """Old Turkish PDFs' fonts: standard Helvetica, not embedded, its `/Differences` naming the
    letters WinAnsi lacks by glyph (Gbreve, gbreve, Idotaccent, Scedilla, scedilla; dotlessi too).
    Android's renderer draws such fonts in built-in faces without those glyphs, so the app shows
    them from a copy with a stand-in font embedded (rust/mo-pdf/src/standin.rs). The letters it
    would lose are pure red, a control line of letters it always had (Ç ç Ö ö Ü) pure blue: the
    smoke test compares the two colours' pixels in its screenshot (step pdf-base14-letters)."""
    codes = {"Ğ": 128, "ğ": 129, "İ": 130, "ı": 131, "Ş": 132, "ş": 133}

    def text(s):
        return bytes(codes[c] if c in codes else ord(c.encode("cp1252")) for c in s)

    content = (
        b"BT /F1 20 Tf 0 0 0 rg 56 780 Td (" + text("Eski PDF yazı tipleri - old base-14 fonts") + b") Tj ET\n"
        b"BT /F1 64 Tf 1 0 0 rg 56 640 Td (" + text("Ğ ğ İ Ş ş") + b") Tj ET\n"
        b"BT /F1 64 Tf 0 0 1 rg 56 520 Td (" + text("Ç ç Ö ö Ü") + b") Tj ET\n"
        b"BT /F1 16 Tf 0 0 0 rg 56 440 Td (" + text("Ağaç, işçi, İstanbul, Şişli, dağ başı") + b") Tj ET"
    )
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 6 0 R >>",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding 5 0 R >>",
        b"<< /Type /Encoding /BaseEncoding /WinAnsiEncoding /Differences [128 /Gbreve /gbreve /Idotaccent /dotlessi "
        b"/Scedilla /scedilla] >>",
        b"<< /Length " + str(len(content)).encode() + b" >>\nstream\n" + content + b"\nendstream",
    ]
    write_pdf(path, objects)


def write_pdf(path, objects):
    """A PDF of `objects` (object n is objects[n - 1], 1 the catalog) with a correct xref table."""
    out = bytearray(b"%PDF-1.4\n%\xe2\xe3\xcf\xd3\n")
    offsets = []
    for number, body in enumerate(objects, start=1):
        offsets.append(len(out))
        out += f"{number} 0 obj\n".encode() + body + b"\nendobj\n"
    xref = len(out)
    out += f"xref\n0 {len(objects) + 1}\n0000000000 65535 f \n".encode()
    out += b"".join(f"{o:010d} 00000 n \n".encode() for o in offsets)
    out += f"trailer\n<< /Size {len(objects) + 1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode()
    path.write_bytes(bytes(out))


def png_file(width, height, rows, level=9):
    """An RGB PNG of `rows` (each line's bytes after a 0, the "no filter" byte)."""

    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(rows, level)) + chunk(b"IEND", b"")


def png_bytes(width, height, pixel):
    return png_file(width, height, b"".join(b"\x00" + b"".join(bytes(pixel(x, y)) for x in range(width)) for y in range(height)))


def make_png(path):
    # Dark bars on white, like lines of print: enough for the OCR engine to have something to read.
    def pixel(x, y):
        line = (y - 20) % 40 < 14 and 20 <= y < 220 and 24 <= x < 24 + 280 - (y // 40) * 40
        return (25, 25, 25) if line else (250, 250, 250)

    path.write_bytes(png_bytes(320, 240, pixel))


class BitWriter:
    def __init__(self):
        self.bits = []

    def put(self, code):
        self.bits.extend(int(b) for b in code)

    def bytes(self):
        bits = self.bits + [0] * (-len(self.bits) % 8)
        return bytes(int("".join(map(str, bits[i:i + 8])), 2) for i in range(0, len(bits), 8))


def g4_page(width, rows):
    """CCITT Group 4 data of a page whose rows are lists of black bars (start, end), each bar
    starting 72 pixels after the previous one's end and 66 pixels wide. Only the codes such a
    page needs: horizontal mode with white 72 (makeup 64 + 8) and black 66 (makeup 64 + 2),
    vertical 0 for a row like the one above, pass mode for a row after bars, then EOFB."""
    out = BitWriter()
    above = []
    for bars in rows:
        if bars == above:
            out.put("1" * (2 * len(bars) + 1))
        elif not bars:
            out.put("0001" * len(above) + "1")
        else:
            assert not above, "a row of bars follows a white row"
            for _ in bars:
                out.put("001" + "11011" + "10011" + "0000001111" + "11")
            out.put("1")
        above = bars
    out.put("000000000001" * 2)
    return out.bytes()


def make_g4_tiff(path):
    # A three-page fax-style scan in CCITT Group 4 at 100 dpi: bars like lines of print, one more
    # bar a line on each page, so every page looks different. Nothing in it is personal data.
    width, height, dpi = 640, 480, 100
    pages = []
    for count in (1, 2, 3):
        bars = [(72 + i * 138, 138 + i * 138) for i in range(count)]
        rows = [bars if 40 <= y < 440 and (y - 40) % 40 < 14 else [] for y in range(height)]
        pages.append(g4_page(width, rows))
    out = bytearray(b"II*\0\0\0\0\0")
    link = 4
    for data in pages:
        strip = len(out)
        out += data + b"\0" * (len(data) % 2)
        res = len(out)
        out += struct.pack("<II", dpi, 1)
        ifd = len(out)
        out[link:link + 4] = struct.pack("<I", ifd)
        entries = [
            (254, 4, 2),  # NewSubfileType: one page of many
            (256, 3, width),
            (257, 3, height),
            (258, 3, 1),
            (259, 3, 4),  # CCITT Group 4
            (262, 3, 0),  # WhiteIsZero
            (273, 4, strip),
            (277, 3, 1),
            (278, 3, height),
            (279, 4, len(data)),
            (282, 5, res),
            (283, 5, res),
            (296, 3, 2),  # inches
        ]
        out += struct.pack("<H", len(entries))
        for tag, kind, value in entries:
            out += struct.pack("<HHI", tag, kind, 1) + (struct.pack("<HH", value, 0) if kind == 3 else struct.pack("<I", value))
        link = len(out)
        out += b"\0\0\0\0"
    path.write_bytes(bytes(out))


def make_txt(path):
    path.write_text(f"Duman testi\n\n{TURKISH}\nSatır 4\n", encoding="utf-8")


def make_md(path):
    path.write_text(f"# Duman testi\n\n{TURKISH}\n\n- madde bir\n- madde iki\n", encoding="utf-8")


def make_zip(path, docx, txt):
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.write(docx, "belgeler/rapor.docx")
        z.write(txt, "notlar.txt")


# --------------------------------------------------------------------------------------------
# The save pass (samples-save.tsv)

XLSX_MIME = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
DOCX_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
PPTX_MIME = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
NS_X14 = "http://schemas.microsoft.com/office/spreadsheetml/2009/9/main"
# (name, MIME type, step, case). The clean .xlsx comes before the blocked ones: it shows that the
# cell edit itself works, so a missing Save button there means the guard, not a lost edit.
SAVE_CASES = [
    ("mo-save-docx.docx", DOCX_MIME, "save-docx", "docx"),
    ("mo-save-udf.udf", "application/octet-stream", "save-udf", "udf"),
    ("mo-save-xlsx.xlsx", XLSX_MIME, "save-xlsx", "xlsx"),
    ("mo-save-pptx.pptx", PPTX_MIME, "save-pptx", "pptx"),
    ("mo-save-huge.pptx", PPTX_MIME, "save-pptx-huge", "pptx-huge"),
    ("mo-save-utf8.txt", "text/plain", "save-txt-utf8", "txt-utf8"),
    ("mo-save-1254.txt", "text/plain", "save-txt-1254", "txt-1254"),
    ("mo-save-pdf.pdf", "application/pdf", "save-pdf", "pdf"),
    ("mo-save-scan.pdf", "application/pdf", "redact-scan", "redact-scan"),
    ("mo-save-slicer.xlsx", XLSX_MIME, "block-xlsx-slicer", "block-xlsx"),
    ("mo-save-vba.xlsx", XLSX_MIME, "block-xlsx-vba", "block-xlsx"),
    ("mo-save-damaged.docx", DOCX_MIME, "block-docx-damaged", "block-docx"),
    ("mo-save-badslide.pptx", PPTX_MIME, "block-pptx-slide", "block-pptx"),
    ("mo-save-mixed.txt", "text/plain", "block-txt-mixed", "block-txt"),
    ("mo-save-nopages.pdf", "application/pdf", "block-pdf-nopages", "block-pdf-open"),
]


def make_slicer_xlsx(path):
    """make_xlsx's workbook with a slicer on its sheet (the x14 slicer list in the sheet's
    extensions, its relationship and part), as rust/mo-grid's
    `content_the_engine_skips_silently_blocks_saving_over_the_file` builds it: GridCraft neither
    models nor writes slicers back (`Loss::Slicers`)."""
    make_xlsx(
        path,
        sheet_tail=f'<extLst><ext uri="{{A8765BA9-456A-4dab-B4F3-ACF838C121DE}}" xmlns:x14="{NS_X14}">'
        '<x14:slicerList><x14:slicer r:id="rId7"/></x14:slicerList></ext></extLst>',
        sheet_rels='<Relationship Id="rId7" Type="http://schemas.microsoft.com/office/2007/relationships/slicer" '
        'Target="../slicers/slicer1.xml"/>',
        content_types='<Override PartName="/xl/slicers/slicer1.xml" ContentType="application/vnd.ms-excel.slicer+xml"/>',
        extra_parts=[
            (
                "xl/slicers/slicer1.xml",
                f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?><slicers xmlns="{NS_X14}">'
                '<slicer name="Ay" cache="Slicer_Ay" caption="Ay" rowHeight="241300"/></slicers>',
            )
        ],
    )


def make_vba_xlsx(path):
    """make_xlsx's workbook with a VBA project, as in rust/mo-grid's
    `macros_block_saving_over_an_xlsx_but_not_an_xlsm`: an .xlsx package cannot hold one, so the
    engine would not write it back (`Loss::Macros`)."""
    make_xlsx(
        path,
        workbook_rels='<Relationship Id="rId8" Type="http://schemas.microsoft.com/office/2006/relationships/vbaProject" '
        'Target="vbaProject.bin"/>',
        content_types='<Default Extension="bin" ContentType="application/vnd.ms-office.vbaProject"/>',
        extra_parts=[("xl/vbaProject.bin", "not really an OLE file")],
    )


def zip_parts(path):
    """The entries of the ZIP at `path`, in their order, as a dict of name to bytes."""
    with zipfile.ZipFile(path) as z:
        return {info.filename: z.read(info.filename) for info in z.infolist()}


def make_damaged_docx(path):
    """make_docx's document with a comments part cut off in the middle (its relationship and
    content type are there), like a file whose writing stopped half way. WordCraft opens the rest
    and skips the part with only a log line; mo-word reports `Loss::Damaged`, so the app must not
    save over it."""
    make_docx(path)
    parts = zip_parts(path)
    w = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    comments = (
        f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:comments xmlns:w="{w}">'
        '<w:comment w:id="0" w:author="Duman" w:date="2026-11-15T00:00:00Z" w:initials="D">'
        '<w:p><w:r><w:t xml:space="preserve">Bu açıklama kaydedilince silinirdi.</w:t></w:r></w:p></w:comment>'
        '<w:comment w:id="1" w:author="Duman" w:date="2026-11-15T00:00:00Z" w:initials="D">'
        '<w:p><w:r><w:t xml:space="preserve">İkinci açıklama: ığüşöç İĞÜŞÖÇ.</w:t></w:r></w:p></w:comment>'
        "</w:comments>"
    ).encode("utf-8")
    # Cut inside the second comment's text: its elements and the root are left open.
    parts["word/comments.xml"] = comments[: comments.index("İkinci".encode("utf-8")) + 4]
    parts["[Content_Types].xml"] = parts["[Content_Types].xml"].replace(
        b"</Types>",
        b'<Override PartName="/word/comments.xml" '
        b'ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.comments+xml"/></Types>',
    )
    parts["word/_rels/document.xml.rels"] = parts["word/_rels/document.xml.rels"].replace(
        b"</Relationships>",
        b'<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/comments" '
        b'Target="comments.xml"/></Relationships>',
    )
    write_zip(path, parts.items())


def make_bad_slide_pptx(path, source):
    """make_big_pptx's three-slide copy of `source` whose second slide is not XML any more (cut in
    the middle of a tag, end tags that match nothing after it): DeckCraft leaves the slide out with
    a warning and mo-deck reports the deck as opened incomplete, so the app must not save over it."""
    make_big_pptx(path, source, slides=3)
    parts = zip_parts(path)
    slide = parts["ppt/slides/slide2.xml"]
    parts["ppt/slides/slide2.xml"] = slide[: len(slide) // 2] + b"</p:cSld></p:sld><p:sld"
    write_zip(path, parts.items())


def make_scanned_pdf(path):
    """A scanned page as a phone's PDF writer stores it: one RGB picture of the whole page
    (Flate, as Android's PdfDocument writes a bitmap), with an invisible text layer over it as
    "Make searchable" or a scanner's OCR leaves it (text render mode 3). The word GIZLI-4815
    lies at 30-50 % across and 21-24 % down the page, where the save pass blacks it out
    (step redact-scan); "Kalacak" lines elsewhere stay."""
    w, h = 600, 848
    rows = bytearray()
    for y in range(h):
        rows.append(0)
        text_line = (y * 40 // h) % 2 == 1
        for x in range(w):
            if text_line and w // 12 < x < w - w // 12 and (x * 30 // w) % 4 != 3:
                rows += bytes((60, 40, 30))
            else:
                g = 215 + (x + y) * 25 // (w + h)
                rows += bytes((g - 20, g - 5, g))
    image = zlib.compress(bytes(rows), 9)
    # 595 x 842 pt: the word at x 178.5 pt, its baseline at 842 - 0.24 * 842 = 640 pt, 24 pt high.
    content = (
        b"q 595 0 0 842 0 0 cm /Im0 Do Q\n"
        b"BT 3 Tr /F1 24 Tf 178.5 645 Td (GIZLI-4815) Tj ET\n"
        b"BT 3 Tr /F1 14 Tf 60 120 Td (Kalacak metin bu satirda duruyor ve silinmez) Tj ET\n"
        b"BT 3 Tr /F1 14 Tf 60 90 Td (Kalacak ikinci satir da yerinde kalir) Tj ET"
    )
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> "
        b"/XObject << /Im0 6 0 R >> >> /Contents 5 0 R >>",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
        b"<< /Length " + str(len(content)).encode() + b" >>\nstream\n" + content + b"\nendstream",
        b"<< /Type /XObject /Subtype /Image /Width " + str(w).encode() + b" /Height " + str(h).encode()
        + b" /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /FlateDecode /DecodeParms << /Predictor 15 /Colors 3 "
        b"/Columns " + str(w).encode() + b" >> /Length " + str(len(image)).encode() + b" >>\nstream\n" + image + b"\nendstream",
    ]
    write_pdf(path, objects)


def make_pdf_without_pages(path):
    """A two-page PDF whose page tree lists no page (`/Kids []`, `/Count 0`) while both page
    objects are still in the file, like rust/mo-pdf's "empty page tree" file in
    `a_file_whose_pages_cannot_be_found_does_not_open`. PdfCraft opens it with no pages; mo-pdf
    refuses it with `PdfError::NoPages` and the app shows `pdf_no_pages` instead of an empty viewer
    from which an empty PDF could be saved."""
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [] /Count 0 >>",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
    ]
    for page in (1, 2):
        content = f"BT /F1 24 Tf 72 760 Td (Sayfa {page}) Tj ET".encode()
        first = len(objects) + 1
        objects += [
            f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 3 0 R >> >> "
            f"/Contents {first + 1} 0 R >>".encode(),
            b"<< /Length " + str(len(content)).encode() + b" >>\nstream\n" + content + b"\nendstream",
        ]
    write_pdf(path, objects)


# The recovery pass (samples-recovery.tsv): (name, MIME type, step, case).
RECOVERY_CASES = [
    ("mo-recover-xlsx.xlsx", XLSX_MIME, "recover-xlsx", "recover-xlsx"),
    ("mo-recover-docx.docx", DOCX_MIME, "recover-docx", "recover-docx"),
    ("mo-discard-xlsx.xlsx", XLSX_MIME, "discard-xlsx", "discard-xlsx"),
    # Last, so a late run skips these before the older cases.
    ("mo-recover-txt.txt", "text/plain", "recover-txt", "recover-txt"),
    ("mo-recover-pdf.pdf", "application/pdf", "recover-pdf", "recover-pdf"),
]
# recover-new-xlsx (a new workbook's recovery from the home screen) has no file, so no row here:
# emulator-smoke.sh runs it after these rows (recovery_new_case).


def make_recovery_samples(out):
    """Writes the recovery pass's files into `out`; returns the rows of samples-recovery.tsv."""
    make_xlsx(out / "mo-recover-xlsx.xlsx")
    make_docx(out / "mo-recover-docx.docx")
    make_xlsx(out / "mo-discard-xlsx.xlsx")
    make_txt(out / "mo-recover-txt.txt")
    # An AcroForm with a text field first: the recovery pass fills it and does not save.
    shutil.copyfile(REPO / "rust/mo-pdf/testdata/jspdf-form.pdf", out / "mo-recover-pdf.pdf")
    return [(name, mime, "filter", "viewer", "small", step, case) for name, mime, step, case in RECOVERY_CASES]


def make_udf(path):
    """A UYAP UDF as its editor writes it: content.xml (text in CDATA, runs by UTF-16 offset,
    each paragraph's last run covering its line end) and documentproperties.xml in a ZIP."""
    lines = ["Duman testi", TURKISH]
    text = "".join(line + "\n" for line in lines)
    paras, at = [], 0
    for i, line in enumerate(lines):
        n = len((line + "\n").encode("utf-16-le")) // 2
        bold = ' bold="true"' if i == 0 else ""
        paras.append(f'<paragraph Alignment="{1 if i == 0 else 3}"><content family="Times New Roman" size="12"{bold} startOffset="{at}" length="{n}"/></paragraph>')
        at += n
    xml = (
        '<?xml version="1.0" encoding="UTF-8" ?>\n\n<template format_id="1.8">\n'
        f"<content><![CDATA[{text}]]></content>\n"
        '<properties><pageFormat mediaSizeName="1" leftMargin="42.5" rightMargin="42.5" topMargin="42.5" bottomMargin="42.5" paperOrientation="1" headerFOffset="20.0" footerFOffset="20.0"/></properties>\n'
        f'<elements resolver="hvl-default">\n{"".join(paras)}\n</elements>\n'
        '<styles><style name="hvl-default" family="Times New Roman" size="12" description="Gövde"/></styles>\n</template>\n'
    )
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("content.xml", xml.encode("utf-8"))
        z.writestr("documentproperties.xml", b"<properties/>")


def make_save_samples(out):
    """Writes the save pass's files into `out`; returns the rows of samples-save.tsv."""
    make_docx(out / "mo-save-docx.docx")
    make_udf(out / "mo-save-udf.udf")
    make_xlsx(out / "mo-save-xlsx.xlsx")
    # Three slides, so the check can tell that the slides not edited were kept.
    make_big_pptx(out / "mo-save-pptx.pptx", REPO / "rust/mo-deck/testdata/grouped-text.pptx", slides=3)
    # Larger than the Java heap Android gives an app: it did not open while files were read into it.
    make_huge_pptx(out / "mo-save-huge.pptx", REPO / "rust/mo-deck/testdata/grouped-text.pptx")
    # LF line ends and no byte order mark: saving must add neither.
    (out / "mo-save-utf8.txt").write_bytes(f"Duman testi\n\n{TURKISH}\nSatır 4\n".encode("utf-8"))
    # Windows-1254 with CRLF, as old Turkish Windows programs write it. No em dash: its byte (0x97)
    # is a control character in ISO-8859-9, so the Turkish letters alone pick the code page.
    (out / "mo-save-1254.txt").write_bytes(
        f"Duman testi\r\n\r\n{TURKISH.replace(' — ', ' - ')}\r\nSatır 4\r\n".encode("cp1254")
    )
    make_slicer_xlsx(out / "mo-save-slicer.xlsx")
    make_vba_xlsx(out / "mo-save-vba.xlsx")
    make_damaged_docx(out / "mo-save-damaged.docx")
    make_bad_slide_pptx(out / "mo-save-badslide.pptx", REPO / "rust/mo-deck/testdata/grouped-text.pptx")
    # An AcroForm with a text field first ("adSoyad"): the save pass fills it and saves a copy.
    shutil.copyfile(REPO / "rust/mo-pdf/testdata/jspdf-form.pdf", out / "mo-save-pdf.pdf")
    make_pdf_without_pages(out / "mo-save-nopages.pdf")
    make_scanned_pdf(out / "mo-save-scan.pdf")
    # CRLF and LF mixed: saving would write one kind throughout, so the viewer refuses to save in place.
    (out / "mo-save-mixed.txt").write_bytes("Satır bir\r\nSatır iki\nSatır üç: ığüşöç\r\n".encode("utf-8"))
    return [(name, mime, "filter", "viewer", "small", step, case) for name, mime, step, case in SAVE_CASES]


# --------------------------------------------------------------------------------------------
# The "Yeni özellikler" pass (features/)

# A made-up word that is in no other sample, in Turkish capitals: the search types it folded.
FEATURE_WORD = "ŞİRKETLÜK"


def make_feature_search_docx(path):
    # The heading's "denemesi" is the second word of the smoke test's two-word search
    # (FEAT_SECOND_WORD): another paragraph, before the word, so only an every-word search finds both.
    paragraphs = [
        ("Heading1", "İçerikte arama denemesi"),
        (None, f"Bu paragrafta aranacak sözcük {FEATURE_WORD} olarak yazılmıştır; başka hiçbir örnekte geçmez."),
        (None, TURKISH),
    ]
    write_docx(path, "".join(docx_paragraph(text, style) for style, text in paragraphs))


def make_feature_plan_pdf(path):
    """An A4 page (595 x 842 points) with a drawn plan: an outer wall, two rooms and a scale note,
    like a small scanned project sheet. Vector lines only: measuring does not need text."""
    content = (
        b"0 0 0 RG 2 w 60 260 475 420 re S\n"
        b"1 w 60 470 m 535 470 l S 300 260 m 300 470 l S\n"
        b"BT /F1 18 Tf 60 720 Td (Olcum denemesi - kat plani) Tj ET\n"
        b"BT /F1 12 Tf 60 230 Td (Olcek 1:100) Tj ET"
    )
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 4 0 R >> >> /Contents 5 0 R >>",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
        b"<< /Length " + str(len(content)).encode() + b" >>\nstream\n" + content + b"\nendstream",
    ]
    write_pdf(path, objects)


def make_feature_photo(path, width=3000, height=4000):
    """A photo of a phone held upright: `width` x `height` pixels as it is seen, its top left
    quarter red and its bottom right one blue on light grey. It is stored as phones store it, lying
    on its side with an EXIF note (orientation 6: turn it a quarter clockwise). A baseline JPEG
    whose blocks of 8 x 8 pixels are each of one colour; every row of blocks is an entropy-coded
    segment of its own (a restart interval), so equal rows are the same bytes."""
    red, blue, grey = ((r * 0.299 + g * 0.587 + b * 0.114,) + (128 + (-0.1687 * r - 0.3313 * g + b / 2), 128 + (r / 2 - 0.4187 * g - 0.0813 * b))
                       for r, g, b in ((254, 0, 0), (0, 0, 254), (232, 232, 232)))
    # Code lengths of the changes in shade, by the number of bits a change takes (0 to 8).
    codes = {0: (0b00, 2), 1: (0b010, 3), 2: (0b011, 3), 3: (0b100, 3), 4: (0b101, 3), 5: (0b110, 3), 6: (0b1110, 4), 7: (0b11110, 5), 8: (0b111110, 6)}
    across, down = height // 8, width // 8

    def row(colours):
        bits, last = [], [0, 0, 0]
        for colour in colours:
            for c in range(3):
                shade = max(-127, min(127, round(colour[c]) - 128))
                change, last[c] = shade - last[c], shade
                size = abs(change).bit_length()
                code, length = codes[size]
                bits.append(f"{code:0{length}b}")
                if size:
                    bits.append(f"{change if change > 0 else change + (1 << size) - 1:0{size}b}")
                bits.append("0")  # Nothing more in this block.
        text = "".join(bits)
        text += "1" * (-len(text) % 8)
        return int(text, 2).to_bytes(len(text) // 8, "big").replace(b"\xff", b"\xff\x00")

    # Stored (x, y) is seen at (width - 1 - y, x): the first rows are the right side, bottom to the end.
    right = row([grey] * (across // 2) + [blue] * (across - across // 2))
    left = row([red] * (across // 2) + [grey] * (across - across // 2))
    scan = b"".join((left if y >= down // 2 else right) + (b"" if y == down - 1 else bytes([0xFF, 0xD0 + y % 8])) for y in range(down))
    exif = b"Exif\0\0II*\0" + struct.pack("<IHHHIHHI", 8, 1, 0x0112, 3, 1, 6, 0, 0)

    def segment(marker, data):
        return bytes([0xFF, marker]) + struct.pack(">H", len(data) + 2) + data

    path.write_bytes(
        b"\xff\xd8"
        + segment(0xE1, exif)
        + segment(0xDB, b"\0" + b"\x08" * 64)
        + segment(0xC0, struct.pack(">BHHB", 8, down * 8, across * 8, 3) + bytes([1, 0x11, 0, 2, 0x11, 0, 3, 0x11, 0]))
        + segment(0xC4, bytes([0x00, 0, 1, 5, 1, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0]) + bytes(range(9)))
        + segment(0xC4, bytes([0x10, 1] + [0] * 15) + b"\0")
        + segment(0xDD, struct.pack(">H", across))
        + segment(0xDA, bytes([3, 1, 0, 2, 0, 3, 0, 0, 63, 0]))
        + scan
        + b"\xff\xd9"
    )


def make_feature_samples(out):
    """Writes the "Yeni özellikler" pass's files into `out` (created)."""
    out.mkdir(parents=True, exist_ok=True)
    make_feature_search_docx(out / "mo-feat-search.docx")
    make_feature_plan_pdf(out / "mo-feat-plan.pdf")
    make_feature_photo(out / "mo-feat-photo.jpg")
    return sorted(p.name for p in out.iterdir())


# --------------------------------------------------------------------------------------------
# Large files for the performance baseline. Fixed seeds: the same bytes on every run, so open
# times can be compared between runs.

WORDS = (
    "belge rapor tablo satır sütun hücre toplam bütçe şirket müşteri sipariş fatura ödeme tarih "
    "İstanbul Ankara İzmir Bursa Ağrı Çorum Muğla Şanlıurfa Iğdır Ödemiş Üsküdar ılık güneşli "
    "toplantı karar öneri değerlendirme çalışma süreç hizmet ürün kalite güvenlik eğitim proje "
    "yıllık aylık haftalık günlük önemli gerekli yeni eski büyük küçük hızlı yavaş açık kapalı "
    "ve ile için gibi kadar sonra önce üzerinde altında arasında göre rağmen dolayı birlikte"
).split()


def sentence(rng, low=8, high=16):
    words = [rng.choice(WORDS) for _ in range(rng.randint(low, high))]
    text = " ".join(words)
    return text[:1].upper() + text[1:] + "."


def make_big_xlsx(path, rows=45_000):
    """`rows` data rows x 10 columns: numbers, shared strings, every 500th amount a formula with its
    cached value, and a total row with two SUMs over the whole sheet.

    45 000 rows, not 50 000: the spreadsheet engine reads at most 1 000 000 XML elements from a
    sheet part and reports the rest as damaged; 50 000 rows x 10 cells (<c> and <v> each) is just
    over that and would be cut at 49 995 rows. This file stays below it to measure a clean open."""
    rng = random.Random(45_000)
    header = ["No", "Şehir", "Kategori", "Adet", "Birim fiyat", "Tutar", "İndirim %", "Kod", "Tarih", "Not"]
    cities = ["İstanbul", "Ankara", "İzmir", "Bursa", "Ağrı", "Çorum", "Muğla", "Şanlıurfa", "Iğdır", "Ödemiş"]
    categories = [f"Kategori {i}: {w}" for i, w in enumerate(WORDS[:30])]
    codes = [f"KOD-{i:04d}" for i in range(2000)]
    notes = sorted({sentence(rng, 3, 7) for _ in range(300)})
    strings = header + cities + categories + codes + notes + ["Toplam"]
    index = {text: i for i, text in enumerate(strings)}

    def s(ref, text):
        return f'<c r="{ref}" t="s"><v>{index[text]}</v></c>'

    def n(ref, value):
        return f'<c r="{ref}"><v>{value}</v></c>'

    out = ['<row r="1">' + "".join(s(f"{chr(65 + c)}1", h) for c, h in enumerate(header)) + "</row>"]
    total_qty = 0
    total_amount = 0.0
    for r in range(2, rows + 2):
        qty = rng.randint(1, 500)
        price = round(rng.uniform(1, 2000), 2)
        amount = qty * price
        total_qty += qty
        total_amount += amount
        if r % 500 == 0:
            amount_cell = f'<c r="F{r}"><f>D{r}*E{r}</f><v>{amount!r}</v></c>'
        else:
            amount_cell = n(f"F{r}", repr(amount))
        out.append(
            f'<row r="{r}">'
            + n(f"A{r}", r - 1)
            + s(f"B{r}", rng.choice(cities))
            + s(f"C{r}", rng.choice(categories))
            + n(f"D{r}", qty)
            + n(f"E{r}", price)
            + amount_cell
            + n(f"G{r}", rng.choice((0, 5, 10, 12.5, 20)))
            + s(f"H{r}", rng.choice(codes))
            + n(f"I{r}", 45_000 + rng.randint(0, 1500))
            + s(f"J{r}", rng.choice(notes))
            + "</row>"
        )
    last, t = rows + 1, rows + 2
    out.append(
        f'<row r="{t}">'
        + s(f"A{t}", "Toplam")
        + f'<c r="D{t}"><f>SUM(D2:D{last})</f><v>{total_qty}</v></c>'
        + f'<c r="F{t}"><f>SUM(F2:F{last})</f><v>{total_amount!r}</v></c>'
        + "</row>"
    )
    write_xlsx(path, "".join(out), strings, sheet_name="Büyük veri")


def make_big_docx(path, pages=300):
    """`pages` chapters, each a heading on a new page and about 300 words, so the document is at
    least `pages` pages long; six chapters carry a 4-column table instead of part of their text."""
    rng = random.Random(300)
    cell = (
        '<w:tc><w:tcPr><w:tcW w:w="2256" w:type="dxa"/></w:tcPr>'
        '<w:p><w:r><w:t xml:space="preserve">{}</w:t></w:r></w:p></w:tc>'
    )
    parts = []
    for chapter in range(1, pages + 1):
        parts.append(docx_paragraph(f"Bölüm {chapter}", "Heading1", page_break_before=chapter > 1))
        with_table = chapter % 50 == 25
        for _ in range(2 if with_table else 4):
            parts.append(docx_paragraph(" ".join(sentence(rng) for _ in range(6))))
        if with_table:
            rows = [["Şehir", "Adet", "Tutar", "Not"]] + [
                [rng.choice(WORDS).capitalize(), str(rng.randint(1, 99)), f"{rng.uniform(1, 9999):.2f}", rng.choice(WORDS)]
                for _ in range(12)
            ]
            parts.append(
                '<w:tbl><w:tblPr><w:tblStyle w:val="TableGrid"/><w:tblW w:w="0" w:type="auto"/></w:tblPr>'
                + "<w:tblGrid>"
                + '<w:gridCol w:w="2256"/>' * 4
                + "</w:tblGrid>"
                + "".join("<w:tr>" + "".join(cell.format(xml_escape(v)) for v in row) + "</w:tr>" for row in rows)
                + "</w:tbl>"
            )
            parts.append(docx_paragraph(sentence(rng)))
    write_docx(path, "".join(parts), table_style=True)


def make_big_pdf(path, pages=200):
    """`pages` A4 pages of Helvetica text, one content stream per page, sharing one font."""
    rng = random.Random(200)
    ascii_words = [w for w in WORDS if w.isascii()]
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"",  # the page tree, written once the pages are numbered
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
    ]
    kids = []
    for page in range(1, pages + 1):
        lines = [f"BT /F1 18 Tf 56 790 Td (Sayfa {page} / {pages}) Tj /F1 11 Tf".encode()]
        for _ in range(48):
            text = " ".join(rng.choice(ascii_words) for _ in range(rng.randint(8, 13)))
            lines.append(f"0 -15 Td ({text}) Tj".encode())
        lines.append(b"ET")
        content = b"\n".join(lines)
        number = len(objects) + 1
        kids.append(f"{number} 0 R")
        objects.append(
            b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Resources << /Font << /F1 3 0 R >> >> "
            + f"/Contents {number + 1} 0 R >>".encode()
        )
        objects.append(b"<< /Length " + str(len(content)).encode() + b" >>\nstream\n" + content + b"\nendstream")
    objects[1] = f"<< /Type /Pages /Kids [{' '.join(kids)}] /Count {pages} >>".encode()
    write_pdf(path, objects)


def make_big_pptx(path, source, slides=60):
    """`source`'s one slide copied `slides` times (titles numbered), every copy listed in
    [Content_Types].xml, the presentation's relationships and its slide list."""
    with zipfile.ZipFile(source) as z:
        parts = {info.filename: z.read(info.filename) for info in z.infolist()}
    slide = parts["ppt/slides/slide1.xml"].decode("utf-8")
    slide_rels = parts["ppt/slides/_rels/slide1.xml.rels"]
    types = parts["[Content_Types].xml"].decode("utf-8")
    rels = parts["ppt/_rels/presentation.xml.rels"].decode("utf-8")
    presentation = parts["ppt/presentation.xml"].decode("utf-8")
    first = re.search(r'Id="(rId\d+)"[^>]*Target="slides/slide1\.xml"', rels)
    if slide.count("<a:t>Başlık</a:t>") != 1 or presentation.count("<p:sldId ") != 1 or not first:
        sys.exit(f"{source} no longer has the one-slide layout make_big_pptx expects")

    slide_type = "application/vnd.openxmlformats-officedocument.presentationml.slide+xml"
    rel_type = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide"
    next_rel = max(int(i) for i in re.findall(r'Id="rId(\d+)"', rels)) + 1
    slide_ids = [f'<p:sldId id="256" r:id="{first.group(1)}"/>']
    for number in range(1, slides + 1):
        parts[f"ppt/slides/slide{number}.xml"] = slide.replace(
            "<a:t>Başlık</a:t>", f"<a:t>Başlık {number} / {slides}</a:t>"
        ).encode("utf-8")
        if number == 1:
            continue
        parts[f"ppt/slides/_rels/slide{number}.xml.rels"] = slide_rels
        types = types.replace(
            "</Types>", f'<Override PartName="/ppt/slides/slide{number}.xml" ContentType="{slide_type}"/></Types>'
        )
        rels = rels.replace(
            "</Relationships>",
            f'<Relationship Id="rId{next_rel}" Type="{rel_type}" Target="slides/slide{number}.xml"/></Relationships>',
        )
        slide_ids.append(f'<p:sldId id="{255 + number}" r:id="rId{next_rel}"/>')
        next_rel += 1
    presentation = re.sub(
        r"<p:sldIdLst>.*?</p:sldIdLst>", f"<p:sldIdLst>{''.join(slide_ids)}</p:sldIdLst>", presentation
    )
    parts["[Content_Types].xml"] = types.encode("utf-8")
    parts["ppt/_rels/presentation.xml.rels"] = rels.encode("utf-8")
    parts["ppt/presentation.xml"] = presentation.encode("utf-8")
    # [Content_Types].xml first, as Office writes it; the other parts in the source's order.
    write_zip(path, sorted(parts.items(), key=lambda item: item[0] != "[Content_Types].xml"))


def make_huge_pptx(path, source, pictures=6, side=3000):
    """make_big_pptx's `pictures` slides, each with a photo of its own (27 MB: noise, which does not
    compress), 160 MB in all, as a presentation of site photos a person reported."""
    make_big_pptx(path, source, slides=pictures)
    with zipfile.ZipFile(path) as z:
        parts = {info.filename: z.read(info.filename) for info in z.infolist()}
    rng = random.Random(160)
    row = side * 3
    for number in range(1, pictures + 1):
        noise = rng.randbytes(row * side)
        rows = b"".join(b"\x00" + noise[y * row : (y + 1) * row] for y in range(side))
        parts[f"ppt/media/foto{number}.png"] = png_file(side, side, rows, level=0)
        rels = f"ppt/slides/_rels/slide{number}.xml.rels"
        parts[rels] = parts[rels].replace(
            b"</Relationships>",
            b'<Relationship Id="rIdFoto" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" '
            + f'Target="../media/foto{number}.png"/></Relationships>'.encode(),
        )
        slide = f"ppt/slides/slide{number}.xml"
        parts[slide] = parts[slide].replace(
            b"</p:spTree>",
            b'<p:pic><p:nvPicPr><p:cNvPr id="900" name="Foto"/><p:cNvPicPr/><p:nvPr/></p:nvPicPr><p:blipFill>'
            b'<a:blip xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" r:embed="rIdFoto"/>'
            b"<a:stretch><a:fillRect/></a:stretch></p:blipFill><p:spPr><a:xfrm>"
            b'<a:off x="5000000" y="1500000"/><a:ext cx="3000000" cy="3000000"/></a:xfrm>'
            b'<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></p:spPr></p:pic></p:spTree>',
        )
    types = parts["[Content_Types].xml"]
    if b'Extension="png"' not in types:
        parts["[Content_Types].xml"] = types.replace(b"<Default ", b'<Default Extension="png" ContentType="image/png"/><Default ', 1)
    with zipfile.ZipFile(path, "w") as z:
        for name, data in parts.items():
            # Pictures are stored, as Office does: they are compressed already.
            z.writestr(name, data, zipfile.ZIP_STORED if name.startswith("ppt/media/") else zipfile.ZIP_DEFLATED)


# --------------------------------------------------------------------------------------------


def main(out, big=True):
    out.mkdir(parents=True, exist_ok=True)

    def p(name):
        return out / name

    make_docx(p(sample("mo-smoke-docx.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document")))
    make_odt(p(sample("mo-smoke-odt.odt", "application/vnd.oasis.opendocument.text")))
    make_rtf(p(sample("mo-smoke-rtf.rtf", "application/rtf")))
    make_md(p(sample("mo-smoke-md.md", "text/markdown")))
    # Read as documents through mo-convert; the VIEW filter does not list these types.
    make_epub(p(sample("mo-smoke-epub.epub", "application/epub+zip", route="explicit")))
    make_eml(p(sample("mo-smoke-eml.eml", "message/rfc822", route="explicit")))
    make_vcf(p(sample("mo-smoke-vcf.vcf", "text/vcard", route="explicit")))
    make_ics(p(sample("mo-smoke-ics.ics", "text/calendar", route="explicit")))
    make_xlsx(p(sample("mo-smoke-xlsx.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")))
    make_csv(p(sample("mo-smoke-csv.csv", "text/csv")))
    # The legacy binary formats the app routes (.doc, .xls, .ppt): only .xls has a test file.
    shutil.copyfile(REPO / "rust/mo-grid/testdata/styled.xls", p(sample("mo-smoke-xls.xls", "application/vnd.ms-excel")))
    shutil.copyfile(
        REPO / "rust/mo-deck/testdata/grouped-text.pptx",
        p(sample("mo-smoke-pptx.pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation")),
    )
    shutil.copyfile(
        REPO / "rust/mo-deck/testdata/sample.odp",
        p(sample("mo-smoke-odp.odp", "application/vnd.oasis.opendocument.presentation")),
    )
    make_pdf(p(sample("mo-smoke-pdf.pdf", "application/pdf")))
    shutil.copyfile(REPO / "rust/mo-pdf/testdata/jspdf-form.pdf", p(sample("mo-smoke-pdfform.pdf", "application/pdf")))
    make_pdf_base14_turkish(p(sample("mo-smoke-pdf-base14.pdf", "application/pdf")))
    shutil.copyfile(REPO / "rust/mo-cad/tests/data/apartment.dxf", p(sample("mo-smoke-dxf.dxf", "image/vnd.dxf")))
    make_png(p(sample("mo-smoke-png.png", "image/png")))
    make_g4_tiff(p(sample("mo-smoke-tif.tif", "image/tiff")))
    make_txt(p(sample("mo-smoke-txt.txt", "text/plain")))
    make_zip(p(sample("mo-smoke-zip.zip", "application/zip")), out / "mo-smoke-docx.docx", out / "mo-smoke-txt.txt")

    if big:
        # Last, so a slow or failing large file cannot hide a regression in the small ones.
        make_big_xlsx(
            p(sample("mo-smoke-big-xlsx.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", size="big"))
        )
        make_big_docx(
            p(sample("mo-smoke-big-docx.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", size="big"))
        )
        make_big_pdf(p(sample("mo-smoke-big-pdf.pdf", "application/pdf", size="big")))
        make_big_pptx(
            p(sample("mo-smoke-big-pptx.pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", size="big")),
            REPO / "rust/mo-deck/testdata/grouped-text.pptx",
        )

    (out / "samples.tsv").write_text("".join("\t".join(s) + "\n" for s in SAMPLES), encoding="utf-8")
    for name, mime, route, expect, size in SAMPLES:
        print(f"{name:24} {(out / name).stat().st_size:>9} B  {route:8} {expect:16} {size:5} {mime}")

    by_name = {s[0]: s for s in SAMPLES}
    tr_rows = [(*by_name[name], step) for step, name in TR_SUBSET]
    for name, source, step in TR_RENAMED:
        name = unicodedata.normalize("NFC", name)
        shutil.copyfile(out / source, out / name)
        tr_rows.append((name, *by_name[source][1:], step))
    (out / "samples-tr.tsv").write_text("".join("\t".join(r) + "\n" for r in tr_rows), encoding="utf-8")
    print("second pass (tr-TR, font scale 2.0, dark):")
    for name, mime, route, expect, size, step in tr_rows:
        print(f"{name:24} {(out / name).stat().st_size:>9} B  {route:8} {expect:16} {step:14} {mime}")

    save_rows = make_save_samples(out)
    (out / "samples-save.tsv").write_text("".join("\t".join(r) + "\n" for r in save_rows), encoding="utf-8")
    print("save pass (edit and save over the file, or as a new PDF):")
    for name, mime, route, expect, size, step, case in save_rows:
        print(f"{name:24} {(out / name).stat().st_size:>9} B  {route:8} {step:18} {case:10} {mime}")

    recovery_rows = make_recovery_samples(out)
    (out / "samples-recovery.tsv").write_text("".join("\t".join(r) + "\n" for r in recovery_rows), encoding="utf-8")
    print("recovery pass (edit, stop the app without saving, reopen and restore or discard):")
    for name, mime, route, expect, size, step, case in recovery_rows:
        print(f"{name:24} {(out / name).stat().st_size:>9} B  {route:8} {step:18} {case:12} {mime}")

    print("new features pass (in Documents):", ", ".join(make_feature_samples(out / "features")))


if __name__ == "__main__":
    args = sys.argv[1:]
    small_only = "--small-only" in args
    args = [a for a in args if a != "--small-only"]
    if len(args) != 1 or args[0].startswith("-"):
        sys.exit(f"usage: {sys.argv[0]} [--small-only] OUTPUT_DIR")
    main(pathlib.Path(args[0]), big=not small_only)
