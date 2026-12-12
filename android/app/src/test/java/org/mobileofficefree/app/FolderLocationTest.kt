package org.mobileofficefree.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FolderLocationTest {
    private val ext = FolderLocation.EXTERNAL_STORAGE_AUTHORITY

    @Test
    fun aFilePathGivesItsFoldersDocumentId() {
        assertEquals("primary:Download", FolderLocation.folderDocumentId("/storage/emulated/0/Download/a.pdf"))
        assertEquals("primary:Documents/İş/2026", FolderLocation.folderDocumentId("/storage/emulated/0/Documents/İş/2026/Dilekçe.udf"))
        // Doubled and trailing slashes do not matter; other spellings of the phone's storage do not either.
        assertEquals("primary:Documents/Sub", FolderLocation.folderDocumentId("/storage/emulated/0//Documents/Sub/x.docx"))
        assertEquals("primary:Download", FolderLocation.folderDocumentId("/sdcard/Download/a.pdf"))
        assertEquals("primary:Download", FolderLocation.folderDocumentId("/storage/self/primary/Download/a.pdf"))
    }

    @Test
    fun aFileAtTheVolumesRootGivesTheRoot() {
        assertEquals("primary:", FolderLocation.folderDocumentId("/storage/emulated/0/a.pdf"))
        assertEquals("1234-ABCD:", FolderLocation.folderDocumentId("/storage/1234-ABCD/a.pdf"))
    }

    @Test
    fun anSdCardIsNamedByItsUuid() {
        assertEquals("1234-ABCD:Belgeler/Şantiye", FolderLocation.folderDocumentId("/storage/1234-ABCD/Belgeler/Şantiye/plan.dwg"))
        assertEquals("/storage/1234-ABCD/Belgeler/Şantiye", FolderLocation.pathOfDocumentId("1234-ABCD:Belgeler/Şantiye"))
    }

    @Test
    fun anotherUsersStorageFollowsTheGivenRoot() {
        assertEquals("primary:Download", FolderLocation.folderDocumentId("/storage/emulated/10/Download/a.pdf", "/storage/emulated/10"))
        // The first user's storage is not this user's "primary".
        assertNull(FolderLocation.folderDocumentId("/storage/emulated/0/Download/a.pdf", "/storage/emulated/10"))
    }

    @Test
    fun mediaStoreVolumesAndRelativePaths() {
        assertEquals("primary:Documents/Sub", FolderLocation.folderDocumentIdFromMedia("external_primary", "Documents/Sub/"))
        assertEquals("1234-ABCD:DCIM", FolderLocation.folderDocumentIdFromMedia("1234-abcd", "DCIM/"))
        assertEquals("primary:", FolderLocation.folderDocumentIdFromMedia("external_primary", ""))
        assertNull(FolderLocation.folderDocumentIdFromMedia("internal", "Documents/"))
        assertNull(FolderLocation.folderDocumentIdFromMedia("external_primary", "Documents/../Android/"))
    }

    @Test
    fun pickedDocumentsGiveTheirParent() {
        assertEquals("primary:a/b", FolderLocation.parentDocumentId("primary:a/b/c.pdf"))
        assertEquals("primary:", FolderLocation.parentDocumentId("primary:c.pdf"))
        assertEquals("home:Proje", FolderLocation.parentDocumentId("home:Proje/Hakediş.xlsx"))
        assertEquals("primary:a/b", FolderLocation.folderDocumentIdForDocument(ext, "primary:a/b/c.pdf"))
        assertEquals(
            "primary:Download",
            FolderLocation.folderDocumentIdForDocument(FolderLocation.DOWNLOADS_AUTHORITY, "raw:/storage/emulated/0/Download/a.pdf"),
        )
        assertEquals("/storage/emulated/0/a/b", FolderLocation.pathOfDocumentId("primary:a/b"))
        assertEquals("/storage/emulated/0", FolderLocation.pathOfDocumentId("primary:"))
        assertEquals("/storage/emulated/0/Documents/Proje", FolderLocation.pathOfDocumentId("home:Proje"))
    }

    @Test
    fun unsupportedInputsGiveNull() {
        assertNull(FolderLocation.folderDocumentId(""))
        assertNull(FolderLocation.folderDocumentId("relative/a.pdf"))
        assertNull(FolderLocation.folderDocumentId("/a.pdf"))
        assertNull(FolderLocation.folderDocumentId("/data/user/0/org.example/files/a.pdf"))
        assertNull(FolderLocation.folderDocumentId("/storage/emulated/0/../0/a.pdf"))
        assertNull(FolderLocation.folderDocumentId("/storage/emulated/a.pdf"))
        assertNull(FolderLocation.parentDocumentId("primary:"))
        assertNull(FolderLocation.parentDocumentId("nocolon"))
        assertNull(FolderLocation.parentDocumentId(":a/b.pdf"))
        // Ids without a path: the Downloads provider's "msf:" and cloud providers.
        assertNull(FolderLocation.folderDocumentIdForDocument(FolderLocation.DOWNLOADS_AUTHORITY, "msf:123"))
        assertNull(FolderLocation.folderDocumentIdForDocument("com.google.android.apps.docs.storage", "acc=1;doc=encoded=abc"))
        assertNull(FolderLocation.pathOfDocumentId("nocolon"))
    }
}
