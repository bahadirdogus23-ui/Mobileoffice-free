package org.mobileofficefree.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * The Bado icons as Compose vectors, each built on first use from [BadoIconData] (so startup does
 * not pay for icons a screen never shows). Draw them with `Icon(BadoIcons.Undo, …)`: the colour
 * comes from the tint, so they follow the theme.
 */
object BadoIcons {
    /** The stroke width on the 24-unit grid. */
    const val STROKE = 1.8f

    private val cache = HashMap<String, ImageVector>()

    /** The icon called [name] in [BadoIconData]. */
    fun named(name: String): ImageVector = synchronized(cache) { cache.getOrPut(name) { build(BadoIconData[name]) } }

    private fun PathBuilder.replay(d: String) {
        for (op in SvgPath.parse(d)) {
            when (op) {
                is SvgPath.Op.Move -> moveTo(op.x, op.y)
                is SvgPath.Op.Line -> lineTo(op.x, op.y)
                is SvgPath.Op.Cubic -> curveTo(op.x1, op.y1, op.x2, op.y2, op.x, op.y)
                is SvgPath.Op.Arc -> arcTo(op.rx, op.ry, op.rotation, op.large, op.sweep, op.x, op.y)
                SvgPath.Op.Close -> close()
            }
        }
    }

    private fun build(spec: IconSpec): ImageVector {
        val b = ImageVector.Builder(name = "Bado.${spec.name}", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        if (spec.strokes.isNotEmpty()) {
            b.path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) { replay(spec.strokes) }
        }
        if (spec.fills.isNotEmpty()) {
            b.path(fill = SolidColor(Color.Black)) { replay(spec.fills) }
        }
        return b.build()
    }

    val Back get() = named("Back")
    val Close get() = named("Close")
    val More get() = named("More")
    val Search get() = named("Search")
    val Settings get() = named("Settings")
    val Undo get() = named("Undo")
    val Redo get() = named("Redo")
    val Check get() = named("Check")
    val Plus get() = named("Plus")
    val Minus get() = named("Minus")
    val Edit get() = named("Edit")
    val Draw get() = named("Draw")
    val Sign get() = named("Sign")
    val Lock get() = named("Lock")
    val Redact get() = named("Redact")
    val Compress get() = named("Compress")
    val Form get() = named("Form")
    val Scan get() = named("Scan")
    val SearchText get() = named("SearchText")
    val Convert get() = named("Convert")
    val Print get() = named("Print")
    val Share get() = named("Share")
    val Pages get() = named("Pages")
    val Reading get() = named("Reading")
    val TextSize get() = named("TextSize")
    val Attach get() = named("Attach")
    val Play get() = named("Play")
    val ChevronLeft get() = named("ChevronLeft")
    val ChevronRight get() = named("ChevronRight")
    val ChevronDown get() = named("ChevronDown")
    val ChevronUp get() = named("ChevronUp")
    val ArrowUp get() = named("ArrowUp")
    val ArrowDown get() = named("ArrowDown")
    val Camera get() = named("Camera")
    val Image get() = named("Image")
    val Merge get() = named("Merge")
    val Folder get() = named("Folder")
    val Document get() = named("Document")
    val Sheet get() = named("Sheet")
    val Slides get() = named("Slides")
    val Template get() = named("Template")
    val Trash get() = named("Trash")
    val Rename get() = named("Rename")
    val Duplicate get() = named("Duplicate")
    val Info get() = named("Info")
    val Home get() = named("Home")
    val Sort get() = named("Sort")
    val Filter get() = named("Filter")
    val Moon get() = named("Moon")
    val Sun get() = named("Sun")
    val Contrast get() = named("Contrast")
    val VolumeKeys get() = named("VolumeKeys")
    val ScreenBlock get() = named("ScreenBlock")
    val Incognito get() = named("Incognito")
    val History get() = named("History")
    val Person get() = named("Person")
    val Heart get() = named("Heart")
    val Coffee get() = named("Coffee")
    val Megaphone get() = named("Megaphone")
    val Bug get() = named("Bug")
    val Help get() = named("Help")
    val Mail get() = named("Mail")
    val Layers get() = named("Layers")
    val Seal get() = named("Seal")
    val Pulse get() = named("Pulse")
    val Code get() = named("Code")
    val Palette get() = named("Palette")
    val Star get() = named("Star")
    val Table get() = named("Table")
    val Chart get() = named("Chart")
    val Note get() = named("Note")
    val List get() = named("List")
    val Fill get() = named("Fill")
    val Borders get() = named("Borders")
    val MergeCells get() = named("MergeCells")
    val SplitCells get() = named("SplitCells")
    val AlignLeft get() = named("AlignLeft")
    val AlignCenter get() = named("AlignCenter")
    val AlignRight get() = named("AlignRight")
    val Ruler get() = named("Ruler")
    val Download get() = named("Download")
    val Save get() = named("Save")
    val Rotate get() = named("Rotate")
    val RotateLeft get() = named("RotateLeft")
    val Keyboard get() = named("Keyboard")
    val Cut get() = named("Cut")
    val Paste get() = named("Paste")
    val Highlighter get() = named("Highlighter")
    val Fit get() = named("Fit")
    val Text get() = named("Text")
    val Shapes get() = named("Shapes")
    val Wrap get() = named("Wrap")
    val Eye get() = named("Eye")
    val Grid get() = named("Grid")
    val Rows get() = named("Rows")
    val Sparkle get() = named("Sparkle")
    val Archive get() = named("Archive")
    val OpenWith get() = named("OpenWith")
    val Conditional get() = named("Conditional")
    val Select get() = named("Select")
    val Snap get() = named("Snap")
    val EyeOff get() = named("EyeOff")

    /**
     * The icon that replaces a symbol character older code passes to [ToolItem] and the editing
     * tools (`"⎙"` → print…), so every tool bar draws the same set; null keeps the character
     * (letters such as "K", "İ", "A−" are typography, not icons).
     */
    fun forGlyph(glyph: String): ImageVector? = GLYPHS[glyph.trim()]?.let(::named)

    private val GLYPHS: Map<String, String> = mapOf(
        "✎" to "Edit", "✏" to "Draw", "✍" to "Sign", "📎" to "Attach", "▶" to "Play",
        "🔒" to "Lock", "▬" to "Redact", "⇲" to "Compress",
        "☑" to "Form", "🔍" to "Scan", "⌕" to "Search", "⇄" to "Convert", "⎙" to "Print",
        "⇪" to "Share", "⤴" to "Share", "ⓘ" to "Info", "📑" to "Merge", "🗑" to "Trash",
        "⧉" to "Duplicate", "⟳" to "Rotate", "⟲" to "RotateLeft", "☰" to "List", "☀" to "Sun",
        "☾" to "Moon", "⇩" to "Download", "⤢" to "Fit", "📏" to "Ruler", "↩" to "Wrap",
        "⌨" to "Keyboard", "↶" to "Undo", "↷" to "Redo", "💾" to "Save", "✓" to "Check",
        "⬚" to "Select", "✂" to "Cut", "📋" to "Paste", "📄" to "Document", "⇤" to "AlignLeft", "≡" to "AlignCenter",
        "⇥" to "AlignRight", "+" to "Plus", "＋" to "Plus", "−" to "Minus", "🎨" to "Fill",
        "⊞" to "MergeCells", "⊟" to "SplitCells", "📊" to "Chart", "🗒" to "Note", "📷" to "Camera",
        "🖼" to "Image", "📂" to "Folder", "⚙" to "Settings", "⋮" to "More", "✕" to "Close",
        "←" to "Back", "▲" to "ArrowUp", "▼" to "ArrowDown", "◀" to "ChevronLeft", "⌂" to "Home",
        "🖍" to "Highlighter", "•" to "List", "↗" to "OpenWith", "▦" to "Table", "⊡" to "Borders", "◧" to "Conditional",
    )
}

/** The Bado icon of a home-list file action (the ⋮ sheet and the selection bar). */
val FileAction.icon: ImageVector
    get() = when (this) {
        FileAction.OPEN -> BadoIcons.Document
        FileAction.EDIT -> BadoIcons.Edit
        FileAction.SHARE -> BadoIcons.Share
        FileAction.OPEN_WITH -> BadoIcons.OpenWith
        FileAction.OPEN_FOLDER -> BadoIcons.Folder
        FileAction.RENAME -> BadoIcons.Rename
        FileAction.DUPLICATE -> BadoIcons.Duplicate
        FileAction.MERGE -> BadoIcons.Merge
        FileAction.DETAILS -> BadoIcons.Info
        FileAction.SELECT -> BadoIcons.Select
        FileAction.FORGET -> BadoIcons.Close
        FileAction.DELETE -> BadoIcons.Trash
    }
