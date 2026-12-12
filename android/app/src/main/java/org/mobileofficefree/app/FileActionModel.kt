package org.mobileofficefree.app

import androidx.annotation.StringRes

/** Families whose screen has an editing mode of its own ("Edit" opens straight into it; a sheet is always editable). */
internal val editableKinds = setOf(DocumentKind.WORD, DocumentKind.SHEET, DocumentKind.SLIDES, DocumentKind.TEXT)

/** What decides, besides the files themselves, which actions are offered for them. */
data class FileActionScope(
    /** The list shows recently opened files (or picked folders' files): "Remove from list" applies. */
    val forgets: Boolean,
    /** The files are already selected (the selection bar's "More"): "Select" does not apply. */
    val selected: Boolean,
)

/**
 * Every action on the home list's files, in the one order both the row's ⋮ and the selection bar
 * (its buttons and its "More" sheet) show them, with the same names; TalkBack gets them as the row's
 * actions. [availableFor] says which apply to a set of files: one file gets the full set, several
 * files only what works on several. [destructive] ones come last and are shown in red. [inBar]: also
 * a button of the selection bar. [glyph] is the symbol shown beside the name.
 */
enum class FileAction(@StringRes val label: Int, val glyph: String, val destructive: Boolean = false, val inBar: Boolean = false) {
    OPEN(R.string.file_open, "📄"),
    EDIT(R.string.edit, "✎"),
    SHARE(R.string.share, "⤴", inBar = true),
    OPEN_WITH(R.string.file_open_with, "↗"),
    OPEN_FOLDER(R.string.file_open_folder, "📂"),
    RENAME(R.string.file_rename, "✏"),
    DUPLICATE(R.string.file_duplicate, "⧉"),
    MERGE(R.string.merge_selected, "📑", inBar = true),
    DETAILS(R.string.file_info, "ⓘ"),
    SELECT(R.string.file_select, "☑"),
    FORGET(R.string.remove_from_list, "✕"),
    DELETE(R.string.delete, "🗑", destructive = true, inBar = true);

    /** Whether this action applies to files of [kinds] (one entry per file). */
    fun availableFor(kinds: List<DocumentKind>, scope: FileActionScope): Boolean {
        val one = kinds.singleOrNull()
        return when (this) {
            OPEN, OPEN_WITH, OPEN_FOLDER, RENAME, DUPLICATE, DETAILS -> one != null
            EDIT -> one != null && one in editableKinds
            SHARE, DELETE -> kinds.isNotEmpty()
            // Combining needs two PDFs at least, and only PDFs (what is combined is what was chosen).
            MERGE -> kinds.size >= 2 && kinds.all { it == DocumentKind.PDF }
            SELECT -> kinds.isNotEmpty() && !scope.selected
            FORGET -> kinds.isNotEmpty() && scope.forgets
        }
    }

    companion object {
        /** The actions for files of [kinds], in order, destructive ones last. */
        fun availableForKinds(kinds: List<DocumentKind>, scope: FileActionScope): List<FileAction> =
            entries.filter { it.availableFor(kinds, scope) }.sortedBy { it.destructive }

        /** The actions for [files], in order, destructive ones last. */
        fun available(files: List<FileTarget>, scope: FileActionScope): List<FileAction> = availableForKinds(files.map { it.kind }, scope)
    }
}
