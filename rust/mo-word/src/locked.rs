//! Office files with a password. Word, Excel and PowerPoint lock their zip packages the same way
//! (MS-OFFCRYPTO: AES, the key made from the password), so WordCraft's lock serves all three.

use crate::WordError;
use wordcraft_docx::DocxError;

/// The extensions of the packages Office can lock.
const PACKAGES: [&str; 14] = ["docx", "docm", "dotx", "dotm", "xlsx", "xlsm", "xltx", "xltm", "pptx", "pptm", "ppsx", "ppsm", "potx", "potm"];

/// Whether `bytes` are an Office package locked with a password (whatever its name says).
pub fn is_locked(bytes: &[u8]) -> bool {
    wordcraft_docx::is_encrypted(bytes)
}

/// Whether a file called `name` can carry a password.
pub fn can_lock(name: &str) -> bool {
    let ext = name.rsplit('.').next().unwrap_or("").to_ascii_lowercase();
    PACKAGES.contains(&ext.as_str())
}

/// The package inside a locked file.
pub fn unlock(bytes: &[u8], password: Option<&str>) -> Result<Vec<u8>, WordError> {
    // An empty answer is no answer: it is asked for again instead of called wrong.
    wordcraft_docx::decrypt(bytes, password.filter(|p| !p.is_empty())).map_err(|e| match e {
        DocxError::PasswordRequired => WordError::NeedsPassword,
        DocxError::WrongPassword => WordError::WrongPassword,
        e => WordError::Open(e.to_string()),
    })
}

/// `package` locked with `password`, as Office's own "Encrypt with Password" does it.
pub fn lock(package: &[u8], password: &str) -> Result<Vec<u8>, WordError> {
    wordcraft_docx::encrypt(package, password).map_err(|e| WordError::Save(e.to_string()))
}
