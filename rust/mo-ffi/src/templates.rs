//! Turkish starting documents for "New from template": petitions (general, resignation, leave),
//! an official letter, records (general, meeting minutes, site handover), a lease sample, a CV and
//! a lesson plan as Word files; a progress payment summary (hakediş), a price quote, a proforma
//! invoice and a budget as spreadsheets with live formulas. Each is built with the engines' own import and commands, so what the person
//! gets is an ordinary DOCX or XLSX they can change freely.

use mo_grid::GridDoc;
use mo_word::WordDoc;

use crate::MoError;

/// One template offered under New.
#[derive(uniffi::Record, Clone, Debug)]
pub struct DocTemplate {
    pub id: String,
    /// The file type it makes: "docx" or "xlsx".
    pub ext: String,
    pub title_tr: String,
    pub title_en: String,
    /// A file name to suggest when saving (Turkish, without the extension).
    pub file_name: String,
    /// The gallery group it is shown under: one of [`TEMPLATE_CATEGORIES`].
    pub category: String,
    /// One short sentence on what it is for, in Turkish and in English.
    pub description_tr: String,
    pub description_en: String,
}

/// The gallery groups, in the order shown: petitions, minutes, work and quotes, contract samples,
/// everything else. The app names them from its own string resources.
pub const TEMPLATE_CATEGORIES: [&str; 5] = ["dilekce", "tutanak", "is", "sozlesme", "genel"];

struct Entry {
    id: &'static str,
    ext: &'static str,
    category: &'static str,
    title_tr: &'static str,
    title_en: &'static str,
    file_name: &'static str,
    description_tr: &'static str,
    description_en: &'static str,
}

const LIST: &[Entry] = &[
    Entry {
        id: "dilekce",
        ext: "docx",
        category: "dilekce",
        title_tr: "Dilekçe (genel)",
        title_en: "Petition (general)",
        file_name: "Dilekçe",
        description_tr: "Bir kuruma her türlü istek için: tarih, makam, metin, imza ve ekler.",
        description_en: "Any request to an institution: date, addressee, body, signature and attachments.",
    },
    Entry {
        id: "istifa_dilekcesi",
        ext: "docx",
        category: "dilekce",
        title_tr: "İstifa dilekçesi",
        title_en: "Resignation letter",
        file_name: "İstifa dilekçesi",
        description_tr: "İşverene, ayrılış tarihini ve bildirim süresini belirten istifa.",
        description_en: "Resignation to an employer, with the leaving date and notice period.",
    },
    Entry {
        id: "izin_dilekcesi",
        ext: "docx",
        category: "dilekce",
        title_tr: "İzin dilekçesi",
        title_en: "Leave request",
        file_name: "İzin dilekçesi",
        description_tr: "Yıllık, mazeret ya da ücretsiz izin isteği; tarihler ve izin adresi.",
        description_en: "Annual, excused or unpaid leave request, with dates and an address while away.",
    },
    Entry {
        id: "resmi_yazi",
        ext: "docx",
        category: "dilekce",
        title_tr: "Resmî yazı",
        title_en: "Official letter",
        file_name: "Resmi yazı",
        description_tr: "Kurumdan kuruma yazı: sayı, konu, ilgi, dağıtım.",
        description_en: "Letter between institutions: number, subject, reference, distribution.",
    },
    Entry {
        id: "tutanak",
        ext: "docx",
        category: "tutanak",
        title_tr: "Tutanak",
        title_en: "Record (tutanak)",
        file_name: "Tutanak",
        description_tr: "Bir olayı ya da durumu tarih, yer ve tanıklarla kayda geçirmek için.",
        description_en: "Records an event or a situation with its date, place and witnesses.",
    },
    Entry {
        id: "toplanti_tutanagi",
        ext: "docx",
        category: "tutanak",
        title_tr: "Toplantı tutanağı",
        title_en: "Meeting minutes",
        file_name: "Toplantı tutanağı",
        description_tr: "Katılanlar, gündem, görüşmeler ve sorumlusu belli kararlar.",
        description_en: "Attendees, agenda, discussion and decisions with owners and due dates.",
    },
    Entry {
        id: "is_yeri_teslim_tutanagi",
        ext: "docx",
        category: "tutanak",
        title_tr: "İş yeri teslim tutanağı",
        title_en: "Site handover record",
        file_name: "İş yeri teslim tutanağı",
        description_tr: "İşin yapılacağı yerin yükleniciye teslimi: işin bilgileri, yerin durumu, imzalar.",
        description_en: "Handing the work site to the contractor: job details, site condition, signatures.",
    },
    Entry {
        id: "hakedis",
        ext: "xlsx",
        category: "is",
        title_tr: "Hakediş özeti",
        title_en: "Progress payment summary",
        file_name: "Hakediş",
        description_tr: "İş kalemleri, bu dönem ve kümülatif tutar; KDV, kesintiler ve ödenecek tutar formüllü.",
        description_en: "Work items, this period and cumulative amounts; VAT, deductions and amount payable as formulas.",
    },
    Entry {
        id: "teklif",
        ext: "xlsx",
        category: "is",
        title_tr: "Fiyat teklifi",
        title_en: "Price quote",
        file_name: "Fiyat teklifi",
        description_tr: "Kalemler, iskonto, tek hücreden değişen KDV oranı ve genel toplam.",
        description_en: "Items, discount, a VAT rate changed in one cell, and the grand total.",
    },
    Entry {
        id: "proforma",
        ext: "xlsx",
        category: "is",
        title_tr: "Proforma fatura",
        title_en: "Proforma invoice",
        file_name: "Proforma fatura",
        description_tr: "Satıcı, alıcı, kalemler, KDV ve ödeme bilgisi; mali değeri olmayan ön fatura.",
        description_en: "Seller, buyer, items, VAT and payment details; a preliminary invoice.",
    },
    Entry {
        id: "kira_sozlesmesi",
        ext: "docx",
        category: "sozlesme",
        title_tr: "Kira sözleşmesi (örnek)",
        title_en: "Lease agreement (sample)",
        file_name: "Kira sözleşmesi örneği",
        description_tr: "Konut kirası için iskelet metin. Yalnızca örnektir, hukuki danışmanlık değildir.",
        description_en: "A skeleton for a residential lease. A sample only, not legal advice.",
    },
    Entry {
        id: "ozgecmis",
        ext: "docx",
        category: "genel",
        title_tr: "Özgeçmiş (CV)",
        title_en: "CV",
        file_name: "Özgeçmiş",
        description_tr: "Deneyim, eğitim, yetenekler ve yabancı dil.",
        description_en: "Experience, education, skills and languages.",
    },
    Entry {
        id: "ders_plani",
        ext: "docx",
        category: "genel",
        title_tr: "Ders planı",
        title_en: "Lesson plan",
        file_name: "Ders planı",
        description_tr: "Günlük ders planı: kazanımlar, süreç, ölçme ve değerlendirme.",
        description_en: "Daily lesson plan: outcomes, process, assessment.",
    },
    Entry {
        id: "butce",
        ext: "xlsx",
        category: "genel",
        title_tr: "Aylık bütçe",
        title_en: "Monthly budget",
        file_name: "Aylık bütçe",
        description_tr: "Planlanan ve gerçekleşen gelir ile gider, farkları ve kalan.",
        description_en: "Planned and actual income and expenses, differences and what is left.",
    },
];

/// The gallery groups' ids in the order shown (see [`TEMPLATE_CATEGORIES`]).
#[uniffi::export]
pub fn template_categories() -> Vec<String> {
    TEMPLATE_CATEGORIES.iter().map(|c| c.to_string()).collect()
}

/// The templates offered under New, grouped by [`DocTemplate::category`] in the gallery's order.
#[uniffi::export]
pub fn document_templates() -> Vec<DocTemplate> {
    LIST.iter()
        .map(|e| DocTemplate {
            id: e.id.into(),
            ext: e.ext.into(),
            title_tr: e.title_tr.into(),
            title_en: e.title_en.into(),
            file_name: e.file_name.into(),
            category: e.category.into(),
            description_tr: e.description_tr.into(),
            description_en: e.description_en.into(),
        })
        .collect()
}

/// The rates the hakediş template starts with, as fractions (0.2 is 20 %). The person can set
/// their own in Settings; each is still one yellow cell to change in the file.
#[derive(uniffi::Record, Clone, Copy, Debug, PartialEq)]
pub struct HakedisRates {
    /// KDV oranı.
    pub vat: f64,
    /// KDV tevkifatı: the part of the VAT withheld (0.4 is 4/10).
    pub withholding: f64,
    /// Gelir vergisi stopajı.
    pub income_tax: f64,
    /// Teminat kesintisi.
    pub guarantee: f64,
}

impl HakedisRates {
    /// 20 % VAT, 4/10 VAT withholding, 5 % income tax, 5 % guarantee.
    pub const DEFAULT: HakedisRates = HakedisRates { vat: 0.2, withholding: 0.4, income_tax: 0.05, guarantee: 0.05 };
}

/// The rates the hakediş template starts with when the person has not set their own.
#[uniffi::export]
pub fn default_hakedis_rates() -> HakedisRates {
    HakedisRates::DEFAULT
}

/// The file for template `id` (see [`document_templates`]).
#[uniffi::export]
pub fn template_document(id: String) -> Result<Vec<u8>, MoError> {
    template_document_with_rates(id, HakedisRates::DEFAULT)
}

/// The file for template `id`, the hakediş one starting with `hakedis` as its rates (each a
/// fraction from 0 to 1; anything else is refused). Other templates ignore the rates.
#[uniffi::export]
pub fn template_document_with_rates(id: String, hakedis: HakedisRates) -> Result<Vec<u8>, MoError> {
    match id.as_str() {
        "dilekce" => word(&dilekce()),
        "istifa_dilekcesi" => word(&istifa()),
        "izin_dilekcesi" => word(&izin()),
        "ozgecmis" => word(OZGECMIS),
        "resmi_yazi" => word(RESMI_YAZI),
        "tutanak" => word(TUTANAK),
        "toplanti_tutanagi" => word(TOPLANTI),
        "is_yeri_teslim_tutanagi" => word(YER_TESLIM),
        "kira_sozlesmesi" => word(KIRA),
        "ders_plani" => word(DERS_PLANI),
        "butce" => sheet(&butce()),
        "proforma" => sheet(&proforma()),
        "teklif" => sheet(&teklif()),
        "hakedis" => hakedis_file(&hakedis),
        _ => Err(MoError::NotFound(format!("no template {id}"))),
    }
}

/// A Word file from an HTML outline, on A4 with 2.5 cm margins.
fn word(html: &str) -> Result<Vec<u8>, MoError> {
    let mut doc = WordDoc::open("sablon.html", html.as_bytes(), None)?;
    doc.execute("layout.size", r#"{"name":"A4"}"#)?;
    doc.execute("layout.margins", r#"{"preset":"normal"}"#)?;
    Ok(doc.export("sablon.docx")?)
}

/// A petition in the usual Turkish layout: the date top right, the addressee centred in capitals,
/// the body, "Gereğini arz ederim.", the signature on the right, then the petitioner's details and
/// the attachments on the left. Everything to fill in is in square brackets.
struct Petition {
    /// The addressee, one centred bold line each (in capitals).
    to: &'static [&'static str],
    /// A bold subject line under the addressee, if any.
    subject: Option<&'static str>,
    /// Body paragraphs, the last one ending with the closing formula.
    body: &'static [&'static str],
    /// Extra details under the petitioner's (label, placeholder).
    extra: &'static [(&'static str, &'static str)],
    attachments: &'static [&'static str],
}

const INDENT: &str = "&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;";

fn petition(p: &Petition) -> String {
    let mut h = String::from("<html><body>\n<p style=\"text-align:right\">[gg.aa.yyyy]</p>\n<p>&nbsp;</p>\n");
    for line in p.to {
        h += &format!("<p style=\"text-align:center\"><b>{line}</b></p>\n");
    }
    if let Some(s) = p.subject {
        h += &format!("<p>&nbsp;</p>\n<p><b>Konu:</b> {s}</p>\n");
    }
    h += "<p>&nbsp;</p>\n";
    for para in p.body {
        h += &format!("<p style=\"text-align:justify\">{INDENT}{para}</p>\n");
    }
    h += "<p>&nbsp;</p>\n<p style=\"text-align:right\">İmza</p>\n<p style=\"text-align:right\">[Ad Soyad]</p>\n<p>&nbsp;</p>\n";
    h += "<p><b>T.C. Kimlik No:</b> [11 haneli kimlik numarası]</p>\n";
    h += "<p><b>Adres:</b> [Mahalle, cadde/sokak, no, ilçe / il]</p>\n";
    h += "<p><b>Tel:</b> [05xx xxx xx xx]</p>\n";
    for (label, value) in p.extra {
        h += &format!("<p><b>{label}:</b> {value}</p>\n");
    }
    if !p.attachments.is_empty() {
        h += "<p>&nbsp;</p>\n<p><b>EKLER:</b></p>\n";
        for (i, a) in p.attachments.iter().enumerate() {
            h += &format!("<p>{}- {a}</p>\n", i + 1);
        }
    }
    h + "</body></html>"
}

fn dilekce() -> String {
    petition(&Petition {
        to: &["[KURUM ADI]", "[BİRİM ADI] MÜDÜRLÜĞÜNE"],
        subject: Some("[Dilekçenin konusu, kısaca]"),
        body: &[
            "[Kendinizi kısaca tanıtın: örneğin kurumunuzda [unvan] olarak çalışmaktayım / [il, ilçe] adresinde ikamet etmekteyim.]",
            "[İsteğinizi ve gerekçesini açık ve kısa cümlelerle yazın. Tarih, sayı, dosya numarası gibi bilgileri ekleyin.]",
            "Gereğini arz ederim.",
        ],
        extra: &[("E-posta", "[eposta@ornek.com]")],
        attachments: &["[Ek belgenin adı] ([sayfa sayısı] sayfa)", "[Ek belgenin adı]"],
    })
}

fn istifa() -> String {
    petition(&Petition {
        to: &["[ŞİRKET / KURUM ADI]", "İNSAN KAYNAKLARI MÜDÜRLÜĞÜNE"],
        subject: Some("İstifa"),
        body: &[
            "[gg.aa.yyyy] tarihinden bu yana şirketinizin [departman] bölümünde [unvan] olarak çalışmaktayım.",
            "[Kişisel nedenlerle / gerekçe] [gg.aa.yyyy] tarihi itibarıyla görevimden istifa ediyorum. Yasal bildirim süresine uyacağımı, zimmetimdeki eşya ve belgeleri ayrılış tarihine kadar teslim edeceğimi bildiririm. Çalıştığım süreye ait ücret ve yasal haklarımın tarafıma ödenmesini rica ederim.",
            "Gereğini arz ederim.",
        ],
        extra: &[("Sicil No", "[personel sicil numarası]")],
        attachments: &[],
    })
}

fn izin() -> String {
    petition(&Petition {
        to: &["[KURUM ADI]", "[BİRİM ADI] MÜDÜRLÜĞÜNE"],
        subject: Some("İzin talebi"),
        body: &[
            "Kurumunuzun [birim] biriminde [unvan] olarak görev yapmaktayım.",
            "[gg.aa.yyyy] – [gg.aa.yyyy] tarihleri arasında [gün sayısı] gün [yıllık / mazeret / ücretsiz] izin kullanmak istiyorum. İzinli olduğum süre içinde aşağıdaki adreste bulunacağım ve telefonla ulaşılabilir olacağım.",
            "Gereğini arz ederim.",
        ],
        extra: &[("İzin süresince adres", "[izinde bulunulacak adres]"), ("Yerime bakacak kişi", "[Ad Soyad, unvan]")],
        attachments: &["[Varsa: rapor, davetiye vb. belge]"],
    })
}

const TOPLANTI: &str = r#"<html><body>
<h1 style="text-align:center">TOPLANTI TUTANAĞI</h1>
<table border="1"><tr><td><b>Toplantı no</b></td><td>[Sayı]</td><td><b>Tarih</b></td><td>[gg.aa.yyyy]</td></tr>
<tr><td><b>Yer</b></td><td>[Toplantı yeri / çevrim içi]</td><td><b>Saat</b></td><td>[ss:dd] – [ss:dd]</td></tr>
<tr><td><b>Toplantı başkanı</b></td><td>[Ad Soyad]</td><td><b>Yazman</b></td><td>[Ad Soyad]</td></tr></table>
<h2>Katılanlar</h2>
<table border="1"><tr><td><b>Sıra</b></td><td><b>Ad Soyad</b></td><td><b>Unvan / Birim</b></td><td><b>İmza</b></td></tr>
<tr><td>1</td><td>[Ad Soyad]</td><td>[Unvan / Birim]</td><td></td></tr>
<tr><td>2</td><td>[Ad Soyad]</td><td>[Unvan / Birim]</td><td></td></tr>
<tr><td>3</td><td>[Ad Soyad]</td><td>[Unvan / Birim]</td><td></td></tr></table>
<p><b>Katılamayanlar:</b> [Ad Soyad (mazereti)]</p>
<h2>Gündem</h2>
<p>1. Açılış ve yoklama</p>
<p>2. [Gündem maddesi]</p>
<p>3. [Gündem maddesi]</p>
<p>4. Dilek ve temenniler, kapanış</p>
<h2>Görüşmeler</h2>
<p style="text-align:justify"><b>Madde 2:</b> [Görüşülenlerin özeti; kimin ne önerdiği.]</p>
<p style="text-align:justify"><b>Madde 3:</b> [Görüşülenlerin özeti.]</p>
<h2>Alınan kararlar</h2>
<table border="1"><tr><td><b>No</b></td><td><b>Karar</b></td><td><b>Sorumlu</b></td><td><b>Son tarih</b></td></tr>
<tr><td>1</td><td>[Karar metni]</td><td>[Ad Soyad]</td><td>[gg.aa.yyyy]</td></tr>
<tr><td>2</td><td>[Karar metni]</td><td>[Ad Soyad]</td><td>[gg.aa.yyyy]</td></tr></table>
<p>&nbsp;</p>
<p style="text-align:justify">İşbu tutanak toplantıya katılanlarca okunarak imza altına alınmıştır. Bir sonraki toplantı: [gg.aa.yyyy, ss:dd, yer].</p>
<p>&nbsp;</p>
<table><tr><td style="text-align:center"><b>Toplantı başkanı</b><br/>[Ad Soyad]<br/>İmza</td><td style="text-align:center"><b>Yazman</b><br/>[Ad Soyad]<br/>İmza</td></tr></table>
</body></html>"#;

const YER_TESLIM: &str = r#"<html><body>
<h1 style="text-align:center">İŞ YERİ TESLİM TUTANAĞI</h1>
<table border="1"><tr><td><b>İşin adı</b></td><td>[İşin adı]</td></tr>
<tr><td><b>İşveren / İdare</b></td><td>[Kurum ya da firma adı]</td></tr>
<tr><td><b>Yüklenici</b></td><td>[Firma adı]</td></tr>
<tr><td><b>Sözleşme tarihi ve no</b></td><td>[gg.aa.yyyy] · [Sözleşme no]</td></tr>
<tr><td><b>İşin yeri</b></td><td>[İl, ilçe, ada / parsel, adres]</td></tr>
<tr><td><b>Teslim tarihi</b></td><td>[gg.aa.yyyy]</td></tr>
<tr><td><b>İşin süresi / bitiş tarihi</b></td><td>[gün] takvim günü · [gg.aa.yyyy]</td></tr></table>
<p>&nbsp;</p>
<p style="text-align:justify">&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;Yukarıda bilgileri yazılı işin yapılacağı yer, sözleşme ve eklerindeki belgelere göre [gg.aa.yyyy] tarihinde yerinde incelenerek yükleniciye ya da yetkili temsilcisine aşağıda belirtilen durumu ile teslim edilmiştir. İşin süresi teslim tarihinden başlar.</p>
<h2>Yerin durumu</h2>
<p style="text-align:justify">[Arazinin / binanın mevcut durumu, engeller, mevcut yapı ve tesisler, enerji ve su bağlantısı.]</p>
<h2>Röper ve kontrol noktaları</h2>
<table border="1"><tr><td><b>Nokta</b></td><td><b>Y (sağa)</b></td><td><b>X (yukarı)</b></td><td><b>Kot (m)</b></td></tr>
<tr><td>[R1]</td><td>[000000,00]</td><td>[0000000,00]</td><td>[000,00]</td></tr>
<tr><td>[R2]</td><td>[000000,00]</td><td>[0000000,00]</td><td>[000,00]</td></tr></table>
<h2>Teslim edilen belgeler</h2>
<p>1- [Vaziyet planı / aplikasyon krokisi]</p>
<p>2- [Proje paftaları]</p>
<p>3- [Diğer belge]</p>
<p>&nbsp;</p>
<p style="text-align:justify">İşbu tutanak [sayı] nüsha olarak düzenlenip taraflarca okunarak imza altına alınmıştır.</p>
<p>&nbsp;</p>
<table border="1"><tr><td style="text-align:center"><b>Teslim eden</b><br/>(İşveren / İdare adına)</td><td style="text-align:center"><b>Kontrol</b></td><td style="text-align:center"><b>Teslim alan</b><br/>(Yüklenici adına)</td></tr>
<tr><td style="text-align:center">[Ad Soyad]<br/>[Unvan]<br/>İmza</td><td style="text-align:center">[Ad Soyad]<br/>[Unvan]<br/>İmza</td><td style="text-align:center">[Ad Soyad]<br/>[Unvan]<br/>İmza</td></tr></table>
</body></html>"#;

const KIRA: &str = r#"<html><body>
<h1 style="text-align:center">KİRA SÖZLEŞMESİ (ÖRNEK)</h1>
<table border="1"><tr><td><b>ÖRNEKTİR, HUKUKİ DANIŞMANLIK DEĞİLDİR.</b> Bu metin yalnızca bir başlangıç iskeletidir; her duruma uymaz ve güncel mevzuatı yansıttığı garanti edilmez. İmzalamadan önce kendi durumunuza göre düzenleyin ve gerekirse bir hukukçuya danışın.</td></tr></table>
<h2>Kiralanan</h2>
<table border="1"><tr><td><b>Mahallesi</b></td><td>[Mahalle]</td></tr>
<tr><td><b>Cadde / sokak, no</b></td><td>[Cadde / sokak], [Bina no] / [Daire no]</td></tr>
<tr><td><b>İlçe / il</b></td><td>[İlçe] / [İl]</td></tr>
<tr><td><b>Kiralananın cinsi</b></td><td>[Konut / işyeri]</td></tr>
<tr><td><b>Kullanım amacı</b></td><td>[Mesken olarak oturma]</td></tr>
<tr><td><b>Kiralananla birlikte teslim edilen demirbaşlar</b></td><td>[Kombi, ankastre ocak, ... ya da "yok"]</td></tr></table>
<h2>Taraflar</h2>
<table border="1"><tr><td></td><td><b>Kiraya veren</b></td><td><b>Kiracı</b></td></tr>
<tr><td><b>Ad Soyad / Unvan</b></td><td>[Ad Soyad]</td><td>[Ad Soyad]</td></tr>
<tr><td><b>T.C. Kimlik No</b></td><td>[11 haneli kimlik numarası]</td><td>[11 haneli kimlik numarası]</td></tr>
<tr><td><b>Adres</b></td><td>[Adres]</td><td>[Adres]</td></tr>
<tr><td><b>Tel</b></td><td>[05xx xxx xx xx]</td><td>[05xx xxx xx xx]</td></tr></table>
<h2>Kira koşulları</h2>
<table border="1"><tr><td><b>Kira başlangıç tarihi</b></td><td>[gg.aa.yyyy]</td></tr>
<tr><td><b>Kira süresi</b></td><td>[1 (bir) yıl]</td></tr>
<tr><td><b>Aylık kira bedeli</b></td><td>[0,00] TL ([yazıyla] Türk lirası)</td></tr>
<tr><td><b>Yıllık kira bedeli</b></td><td>[0,00] TL</td></tr>
<tr><td><b>Ödeme günü ve şekli</b></td><td>Her ayın [gün]. günü, [banka adı] [IBAN: TR.. .... .... .... .... .... ..] hesabına</td></tr>
<tr><td><b>Güvence bedeli (depozito)</b></td><td>[0,00] TL</td></tr></table>
<h2>Genel şartlar (örnek)</h2>
<p style="text-align:justify">1. Kiracı, kiralananı sözleşmede yazılı amaç dışında kullanamaz ve kiraya verenin yazılı izni olmadan başkasına kiralayamaz.</p>
<p style="text-align:justify">2. Kira bedeli yukarıda yazılı gün ve hesaba ödenir. Yenilenen kira yıllarında artış, yürürlükteki mevzuatın izin verdiği sınırı aşmamak üzere taraflarca belirlenir.</p>
<p style="text-align:justify">3. Kiralananın olağan kullanımından doğan küçük bakım ve temizlik giderleri kiracıya, esaslı onarımlar kiraya verene aittir.</p>
<p style="text-align:justify">4. Elektrik, su, doğalgaz, internet ve aidat gibi kullanım giderleri [kiracıya / kiraya verene] aittir.</p>
<p style="text-align:justify">5. Kiracı, sözleşme sona erdiğinde kiralananı teslim aldığı durumda, olağan yıpranma dışında hasarsız olarak geri verir. Güvence bedeli, hasar ve borç yoksa teslimde iade edilir.</p>
<p style="text-align:justify">6. Bu sözleşmede hüküm bulunmayan hâllerde yürürlükteki mevzuat uygulanır.</p>
<h2>Özel şartlar</h2>
<p style="text-align:justify">[Evcil hayvan, tadilat, eşyalı kiralama, erken çıkış gibi tarafların ayrıca kararlaştırdığı şartlar.]</p>
<p>&nbsp;</p>
<p style="text-align:justify">İşbu sözleşme [gg.aa.yyyy] tarihinde [sayı] nüsha olarak düzenlenmiş, taraflarca okunarak imzalanmıştır.</p>
<p>&nbsp;</p>
<table><tr><td style="text-align:center"><b>Kiraya veren</b><br/>[Ad Soyad]<br/>İmza</td><td style="text-align:center"><b>Kiracı</b><br/>[Ad Soyad]<br/>İmza</td><td style="text-align:center"><b>Kefil (varsa)</b><br/>[Ad Soyad]<br/>İmza</td></tr></table>
</body></html>"#;

const OZGECMIS: &str = r#"<html><body>
<h1>Adınız Soyadınız</h1>
<p>Meslek / unvan · Şehir · 05.. ... .. .. · eposta@ornek.com</p>
<h2>Hakkımda</h2>
<p>Deneyiminizi, güçlü yönlerinizi ve hedefinizi iki üç cümleyle anlatın.</p>
<h2>İş deneyimi</h2>
<p><b>Pozisyon</b> — Şirket adı, Şehir (Ay Yıl – Ay Yıl)</p>
<ul><li>Sorumluluk ya da başarı (rakamla: “satışları %20 artırdım”)</li><li>Sorumluluk ya da başarı</li></ul>
<p><b>Pozisyon</b> — Şirket adı, Şehir (Ay Yıl – Ay Yıl)</p>
<ul><li>Sorumluluk ya da başarı</li></ul>
<h2>Eğitim</h2>
<p><b>Bölüm</b> — Üniversite / Lise (Yıl – Yıl)</p>
<h2>Yetenekler</h2>
<ul><li>Bilgisayar: Word, Excel, …</li><li>Ehliyet: B sınıfı</li></ul>
<h2>Yabancı dil</h2>
<table border="1"><tr><td><b>Dil</b></td><td><b>Okuma</b></td><td><b>Yazma</b></td><td><b>Konuşma</b></td></tr>
<tr><td>İngilizce</td><td>İyi</td><td>Orta</td><td>Orta</td></tr></table>
<h2>Referanslar</h2>
<p>Adı Soyadı — Unvan, Kurum · 05.. ... .. ..</p>
</body></html>"#;

const RESMI_YAZI: &str = r#"<html><body>
<p style="text-align:center"><b>T.C.</b></p>
<p style="text-align:center"><b>……………………………… VALİLİĞİ / KAYMAKAMLIĞI</b></p>
<p style="text-align:center"><b>……………………………… Müdürlüğü</b></p>
<p>&nbsp;</p>
<table><tr><td>Sayı&nbsp;&nbsp;&nbsp;: ………………………</td><td style="text-align:right">…/…/20…</td></tr>
<tr><td>Konu&nbsp;&nbsp;: ………………………</td><td></td></tr></table>
<p>&nbsp;</p>
<p style="text-align:center"><b>……………………………… MÜDÜRLÜĞÜNE</b></p>
<p>&nbsp;</p>
<p style="text-align:justify"><b>İlgi:</b> a) …/…/20… tarihli ve ……… sayılı yazı.</p>
<p style="text-align:justify">&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;İlgi (a) yazı ile ……………………………………………………………………………………………………………… .</p>
<p style="text-align:justify">&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;Bilgilerinizi ve gereğini rica ederim.</p>
<p>&nbsp;</p>
<p style="text-align:right">Adı SOYADI</p>
<p style="text-align:right">Unvanı</p>
<p>&nbsp;</p>
<p><b>Ek:</b> ……………………… (… sayfa)</p>
<p><b>Dağıtım:</b></p>
<p>Gereği: ……………………… &nbsp;&nbsp;&nbsp;&nbsp; Bilgi: ………………………</p>
</body></html>"#;

const TUTANAK: &str = r#"<html><body>
<h1 style="text-align:center">TUTANAK</h1>
<table border="1"><tr><td><b>Tarih / Saat</b></td><td>…/…/20… · ..:..</td></tr>
<tr><td><b>Yer</b></td><td>……………………………</td></tr>
<tr><td><b>Konu</b></td><td>……………………………</td></tr></table>
<p>&nbsp;</p>
<p style="text-align:justify">&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;Yukarıda belirtilen tarih ve saatte, ……………………………… adresinde yapılan incelemede ……………………………………………………………………………………… olduğu görülmüştür.</p>
<p style="text-align:justify">&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;&nbsp;İşbu tutanak, aşağıda adları yazılı kişilerce birlikte düzenlenip okunarak imza altına alınmıştır.</p>
<p>&nbsp;</p>
<table border="1"><tr><td style="text-align:center"><b>Tutanağı düzenleyen</b></td><td style="text-align:center"><b>Üye</b></td><td style="text-align:center"><b>Üye</b></td></tr>
<tr><td style="text-align:center">Adı Soyadı<br/>Unvanı<br/>İmza</td><td style="text-align:center">Adı Soyadı<br/>Unvanı<br/>İmza</td><td style="text-align:center">Adı Soyadı<br/>Unvanı<br/>İmza</td></tr></table>
</body></html>"#;

const DERS_PLANI: &str = r#"<html><body>
<h1 style="text-align:center">GÜNLÜK DERS PLANI</h1>
<h2>Bölüm I</h2>
<table border="1"><tr><td><b>Ders</b></td><td>……………</td><td><b>Sınıf</b></td><td>……</td></tr>
<tr><td><b>Ünite / Tema</b></td><td>……………</td><td><b>Süre</b></td><td>40 + 40 dk</td></tr>
<tr><td><b>Konu</b></td><td>……………</td><td><b>Tarih</b></td><td>…/…/20…</td></tr></table>
<h2>Bölüm II</h2>
<table border="1"><tr><td><b>Kazanımlar</b></td><td>……………………………</td></tr>
<tr><td><b>Yöntem ve teknikler</b></td><td>Anlatım, soru-cevap, gösterip yaptırma</td></tr>
<tr><td><b>Araç-gereç</b></td><td>Ders kitabı, akıllı tahta, çalışma kâğıdı</td></tr></table>
<h2>Öğrenme-öğretme süreci</h2>
<p><b>Giriş (dikkat çekme, güdüleme):</b> ……………………………</p>
<p><b>Geliştirme:</b> ……………………………</p>
<p><b>Sonuç (özet, pekiştirme):</b> ……………………………</p>
<h2>Ölçme ve değerlendirme</h2>
<p>……………………………</p>
<h2>Bölüm IV · Açıklamalar</h2>
<p>……………………………</p>
<p>&nbsp;</p>
<table><tr><td style="text-align:center">Ders öğretmeni<br/>Adı Soyadı</td><td style="text-align:center">Okul müdürü<br/>Adı Soyadı</td></tr></table>
</body></html>"#;

/// A spreadsheet template: cell inputs, then formats over ranges, then column widths.
struct Sheet<'a> {
    cells: Vec<(u32, u32, &'a str)>,
    /// (command, JSON parameters without the range, range "A1:C3").
    formats: Vec<(&'a str, &'a str, &'a str)>,
    /// (columns "A:A", width in Excel pixels).
    widths: Vec<(&'static str, f64)>,
}

fn sheet(s: &Sheet<'_>) -> Result<Vec<u8>, MoError> {
    let mut g = GridDoc::blank();
    // Formulas are written with Turkish function names, as the app takes them.
    g.set_turkish(true);
    for &(r, c, v) in &s.cells {
        g.set_input(r, c, v)?;
    }
    for &(id, params, range) in &s.formats {
        let mut p: serde_json::Value = serde_json::from_str(params).map_err(|e| MoError::Save(e.to_string()))?;
        p["range"] = range.into();
        g.execute(id, &p.to_string())?;
    }
    for &(cols, width) in &s.widths {
        g.execute("home.columnWidth", &serde_json::json!({ "cols": cols, "width": width }).to_string())?;
    }
    Ok(g.save("sablon.xlsx")?)
}

/// Turkish lira amounts, "1.234,56 ₺" as the app shows them (the code itself is
/// locale-neutral, so Excel and LibreOffice show it in their own language).
const TL: &str = r##"{"code":"#,##0.00 \"₺\""}"##;
/// A rate such as VAT, "%20" the Turkish way.
const RATE: &str = r##"{"code":"%0"}"##;

/// Title, header and money formats every spreadsheet template shares.
fn common(title: &'static str, header: &'static str) -> Vec<(&'static str, &'static str, &'static str)> {
    vec![
        ("home.mergeCenter", "{}", title),
        ("home.bold", r#"{"on":true}"#, title),
        ("home.fontSize", r#"{"size":16}"#, title),
        ("home.bold", r#"{"on":true}"#, header),
        ("home.fillColor", r##"{"color":"#DDEBF7"}"##, header),
    ]
}

fn butce() -> Sheet<'static> {
    let mut cells = vec![
        (0, 0, "AYLIK BÜTÇE"),
        (1, 0, "Ay:"),
        (1, 1, "Ocak 2027"),
        (3, 0, "GELİRLER"),
        (3, 1, "Planlanan"),
        (3, 2, "Gerçekleşen"),
        (3, 3, "Fark"),
        (4, 0, "Maaş"),
        (5, 0, "Ek gelir"),
        (6, 0, "Diğer"),
        (7, 0, "Toplam gelir"),
        (9, 0, "GİDERLER"),
        (9, 1, "Planlanan"),
        (9, 2, "Gerçekleşen"),
        (9, 3, "Fark"),
        (10, 0, "Kira / aidat"),
        (11, 0, "Market"),
        (12, 0, "Faturalar (elektrik, su, doğalgaz)"),
        (13, 0, "İnternet / telefon"),
        (14, 0, "Ulaşım"),
        (15, 0, "Kredi kartı / taksit"),
        (16, 0, "Eğitim"),
        (17, 0, "Sağlık"),
        (18, 0, "Eğlence"),
        (19, 0, "Diğer"),
        (20, 0, "Toplam gider"),
        (22, 0, "KALAN (gelir − gider)"),
        (7, 1, "=TOPLA(B5:B7)"),
        (7, 2, "=TOPLA(C5:C7)"),
        (20, 1, "=TOPLA(B11:B20)"),
        (20, 2, "=TOPLA(C11:C20)"),
        (22, 1, "=B8-B21"),
        (22, 2, "=C8-C21"),
    ];
    // Difference = actual − planned on every line.
    const DIFFS: [&str; 15] = [
        "=C5-B5", "=C6-B6", "=C7-B7", "=C8-B8", "=C11-B11", "=C12-B12", "=C13-B13", "=C14-B14", "=C15-B15", "=C16-B16", "=C17-B17", "=C18-B18",
        "=C19-B19", "=C20-B20", "=C21-B21",
    ];
    let rows = [4u32, 5, 6, 7, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20];
    for (r, f) in rows.iter().zip(DIFFS) {
        cells.push((*r, 3, f));
    }
    let mut formats = common("A1:D1", "A4:D4");
    formats.extend([
        ("home.bold", r#"{"on":true}"#, "A10:D10"),
        ("home.fillColor", r##"{"color":"#FCE4D6"}"##, "A10:D10"),
        ("home.bold", r#"{"on":true}"#, "A8:D8"),
        ("home.bold", r#"{"on":true}"#, "A21:D21"),
        ("home.bold", r#"{"on":true}"#, "A23:C23"),
        ("home.fillColor", r##"{"color":"#E2EFDA"}"##, "A23:C23"),
        ("home.numberFormat", TL, "B5:D23"),
        ("home.borders", r#"{"preset":"all"}"#, "A4:D8"),
        ("home.borders", r#"{"preset":"all"}"#, "A10:D21"),
        ("home.borders", r#"{"preset":"thickOutside"}"#, "A23:C23"),
    ]);
    Sheet { cells, formats, widths: vec![("A:A", 260.0), ("B:D", 120.0)] }
}

fn proforma() -> Sheet<'static> {
    let mut cells = vec![
        (0, 0, "PROFORMA FATURA"),
        (2, 0, "Satıcı:"),
        (2, 1, "[Firma adı] · [Adres] · [Vergi dairesi / No]"),
        (3, 0, "Alıcı:"),
        (3, 1, "[Firma adı] · [Adres] · [Vergi dairesi / No]"),
        (4, 0, "Tarih:"),
        (4, 1, "[gg.aa.yyyy]"),
        (5, 0, "Proforma no:"),
        (5, 1, "PF-2027-001"),
        (7, 0, "Sıra"),
        (7, 1, "Mal / hizmet"),
        (7, 2, "Miktar"),
        (7, 3, "Birim"),
        (7, 4, "Birim fiyat"),
        (7, 5, "Tutar"),
        (8, 0, "1"),
        (8, 1, "[Ürün ya da hizmet]"),
        (8, 2, "1"),
        (8, 3, "Adet"),
        (8, 4, "0"),
        (18, 4, "Ara toplam"),
        (19, 3, "KDV oranı"),
        (19, 4, "0,2"),
        (20, 4, "Genel toplam"),
        (22, 0, "Ödeme: [gün] gün vadeli, banka havalesi (IBAN: [TR.. .... .... .... .... .... ..])"),
        (23, 0, "Bu belge proforma faturadır; mali değeri yoktur. Teklif geçerlilik süresi: 15 gün."),
    ];
    const AMOUNTS: [&str; 10] =
        ["=C9*E9", "=C10*E10", "=C11*E11", "=C12*E12", "=C13*E13", "=C14*E14", "=C15*E15", "=C16*E16", "=C17*E17", "=C18*E18"];
    for (i, f) in AMOUNTS.into_iter().enumerate() {
        cells.push((8 + i as u32, 5, f));
    }
    cells.extend([(18, 5, "=TOPLA(F9:F18)"), (19, 5, "=YUVARLA(F19*E20;2)"), (20, 5, "=F19+F20")]);
    let mut formats = common("A1:F1", "A8:F8");
    formats.extend([
        ("home.bold", r#"{"on":true}"#, "A3:A6"),
        ("home.borders", r#"{"preset":"all"}"#, "A8:F18"),
        ("home.numberFormat", TL, "E9:F18"),
        ("home.numberFormat", TL, "F19:F21"),
        ("home.bold", r#"{"on":true}"#, "E19:F21"),
        ("home.borders", r#"{"preset":"thickOutside"}"#, "E21:F21"),
        ("home.fillColor", r##"{"color":"#E2EFDA"}"##, "E21:F21"),
        ("home.numberFormat", RATE, "E20"),
        ("home.fillColor", r##"{"color":"#FFF2CC"}"##, "E20"),
    ]);
    Sheet { cells, formats, widths: vec![("A:A", 90.0), ("B:B", 260.0), ("C:D", 70.0), ("E:F", 120.0)] }
}

fn teklif() -> Sheet<'static> {
    let mut cells = vec![
        (0, 0, "FİYAT TEKLİFİ"),
        (2, 0, "Sayın:"),
        (2, 1, "[Müşteri / firma adı]"),
        (3, 0, "Tarih:"),
        (3, 1, "[gg.aa.yyyy]"),
        (4, 0, "Geçerlilik:"),
        (4, 1, "30 gün"),
        (5, 0, "KDV oranı:"),
        (5, 1, "0,2"),
        (6, 0, "Açıklama"),
        (6, 1, "Miktar"),
        (6, 2, "Birim fiyat"),
        (6, 3, "İskonto %"),
        (6, 4, "Tutar"),
        (7, 0, "[Kalem 1]"),
        (7, 1, "1"),
        (7, 2, "0"),
        (7, 3, "0"),
        (16, 3, "Toplam (KDV hariç)"),
        (17, 3, "KDV"),
        (18, 3, "Genel toplam"),
        (19, 0, "KDV oranını B6 hücresinden değiştirin; toplamlar kendiliğinden yeniden hesaplanır."),
        (20, 0, "Fiyatlarımıza montaj ve nakliye dahildir / hariçtir. Teslim süresi: [gün] iş günü."),
        (21, 0, "Saygılarımızla, [Firma adı] · [Yetkili Ad Soyad] · [05xx xxx xx xx]"),
    ];
    const AMOUNTS: [&str; 9] = [
        "=B8*C8*(1-D8/100)",
        "=B9*C9*(1-D9/100)",
        "=B10*C10*(1-D10/100)",
        "=B11*C11*(1-D11/100)",
        "=B12*C12*(1-D12/100)",
        "=B13*C13*(1-D13/100)",
        "=B14*C14*(1-D14/100)",
        "=B15*C15*(1-D15/100)",
        "=B16*C16*(1-D16/100)",
    ];
    for (i, f) in AMOUNTS.into_iter().enumerate() {
        cells.push((7 + i as u32, 4, f));
    }
    cells.extend([(16, 4, "=TOPLA(E8:E16)"), (17, 4, "=YUVARLA(E17*B6;2)"), (18, 4, "=E17+E18")]);
    let mut formats = common("A1:E1", "A7:E7");
    formats.extend([
        ("home.bold", r#"{"on":true}"#, "A3:A6"),
        ("home.numberFormat", RATE, "B6"),
        ("home.fillColor", r##"{"color":"#FFF2CC"}"##, "B6"),
        ("home.borders", r#"{"preset":"all"}"#, "A7:E16"),
        ("home.numberFormat", TL, "C8:C16"),
        ("home.numberFormat", TL, "E8:E19"),
        ("home.bold", r#"{"on":true}"#, "D17:E19"),
        ("home.borders", r#"{"preset":"thickOutside"}"#, "D19:E19"),
        ("home.fillColor", r##"{"color":"#E2EFDA"}"##, "D19:E19"),
    ]);
    Sheet { cells, formats, widths: vec![("A:A", 260.0), ("B:B", 70.0), ("C:C", 110.0), ("D:D", 120.0), ("E:E", 120.0)] }
}

/// Hakediş özeti: work items with contract, previous and this period's quantities; this period's
/// and cumulative amounts; then VAT, the usual deductions and the amount payable. Every rate is
/// one yellow cell to change (they depend on the contract); they start as `rates`.
fn hakedis_file(rates: &HakedisRates) -> Result<Vec<u8>, MoError> {
    let rates = [rates.vat, rates.withholding, rates.income_tax, rates.guarantee];
    // NaN is outside every range, so it is refused here too.
    if let Some(bad) = rates.iter().find(|r| !(0.0..=1.0).contains(*r)) {
        return Err(MoError::Command(format!("hakediş rate {bad} is not between 0 and 1")));
    }
    let texts = rates.map(rate_input);
    // "%0" shows whole percents; a rate such as 2,5 % gets as many decimals as it needs.
    let codes = rates.map(|r| {
        let decimals = percent_decimals(r);
        (decimals > 0).then(|| serde_json::json!({ "code": format!("%0.{}", "0".repeat(decimals)) }).to_string())
    });
    let mut s = hakedis(&texts);
    for (code, cell) in codes.iter().zip(RATE_CELLS) {
        if let Some(code) = code {
            s.formats.push(("home.numberFormat", code, cell));
        }
    }
    sheet(&s)
}

/// Where the hakediş rates are: VAT, VAT withholding, income tax, guarantee.
const RATE_CELLS: [&str; 4] = ["B23", "B24", "B25", "B26"];

/// A rate as the person would type it in a Turkish sheet: 0.4 → "0,4", 0.025 → "0,025". Rounded
/// to six decimals first, so 0.07000000000000001 is still "0,07".
fn rate_input(rate: f64) -> String {
    let r = (rate * 1e6).round() / 1e6;
    format!("{r}").replace('.', ",")
}

/// How many decimals the rate has as a percent (2.5 % → 1), at most four.
fn percent_decimals(rate: f64) -> usize {
    let millionths = (rate * 1e6).round() as u64;
    (0..4).find(|d| millionths.is_multiple_of(10u64.pow(4 - *d))).unwrap_or(4) as usize
}

/// The hakediş sheet with `rates` (VAT, VAT withholding, income tax, guarantee) as typed inputs.
fn hakedis(rates: &[String; 4]) -> Sheet<'_> {
    let mut cells = vec![
        (0, 0, "HAKEDİŞ ÖZETİ"),
        (2, 0, "İşin adı:"),
        (2, 1, "[İşin adı]"),
        (3, 0, "Yüklenici:"),
        (3, 1, "[Firma adı]"),
        (4, 0, "İşveren / İdare:"),
        (4, 1, "[Kurum ya da firma adı]"),
        (5, 0, "Hakediş no:"),
        (5, 1, "1"),
        (6, 0, "Dönem:"),
        (6, 1, "[gg.aa.yyyy] – [gg.aa.yyyy]"),
        (8, 0, "Sıra"),
        (8, 1, "İş kalemi"),
        (8, 2, "Birim"),
        (8, 3, "Sözleşme miktarı"),
        (8, 4, "Birim fiyat"),
        (8, 5, "Önceki miktar"),
        (8, 6, "Bu dönem miktar"),
        (8, 7, "Toplam miktar"),
        (8, 8, "Bu dönem tutarı"),
        (8, 9, "Kümülatif tutar"),
        (9, 0, "1"),
        (9, 1, "[Örnek kalem: betonarme betonu]"),
        (9, 2, "m³"),
        (9, 3, "100"),
        (9, 4, "2500"),
        (9, 5, "0"),
        (9, 6, "40"),
        (19, 1, "TOPLAM"),
        (19, 8, "=TOPLA(I10:I19)"),
        (19, 9, "=TOPLA(J10:J19)"),
        (21, 0, "ORANLAR"),
        (21, 1, "Sözleşmenize göre değiştirin"),
        (22, 0, "KDV oranı"),
        (22, 1, rates[0].as_str()),
        (23, 0, "KDV tevkifatı"),
        (23, 1, rates[1].as_str()),
        (24, 0, "Gelir vergisi stopajı"),
        (24, 1, rates[2].as_str()),
        (25, 0, "Teminat kesintisi"),
        (25, 1, rates[3].as_str()),
        (27, 0, "HAKEDİŞ İCMALİ"),
        (27, 1, "Tutar"),
        (28, 0, "Bu dönem yapılan iş"),
        (28, 1, "=I20"),
        (29, 0, "KDV"),
        (29, 1, "=YUVARLA(B29*B23;2)"),
        (30, 0, "KDV dahil tutar"),
        (30, 1, "=B29+B30"),
        (31, 0, "KDV tevkifatı"),
        (31, 1, "=YUVARLA(B30*B24;2)"),
        (32, 0, "Gelir vergisi stopajı"),
        (32, 1, "=YUVARLA(B29*B25;2)"),
        (33, 0, "Teminat kesintisi"),
        (33, 1, "=YUVARLA(B29*B26;2)"),
        (34, 0, "Toplam kesinti"),
        (34, 1, "=TOPLA(B32:B34)"),
        (35, 0, "YÜKLENİCİYE ÖDENECEK"),
        (35, 1, "=B31-B35"),
        (37, 0, "Kümülatif yapılan iş (bilgi)"),
        (37, 1, "=J20"),
        (39, 0, "Düzenleyen (Yüklenici)"),
        (39, 3, "Kontrol"),
        (39, 7, "Onaylayan (İşveren / İdare)"),
        (40, 0, "[Ad Soyad] · İmza"),
        (40, 3, "[Ad Soyad] · İmza"),
        (40, 7, "[Ad Soyad] · İmza"),
    ];
    // Per line: total quantity = previous + this period; this period's and cumulative amounts.
    const LINES: [[&str; 3]; 10] = [
        ["=F10+G10", "=G10*E10", "=H10*E10"],
        ["=F11+G11", "=G11*E11", "=H11*E11"],
        ["=F12+G12", "=G12*E12", "=H12*E12"],
        ["=F13+G13", "=G13*E13", "=H13*E13"],
        ["=F14+G14", "=G14*E14", "=H14*E14"],
        ["=F15+G15", "=G15*E15", "=H15*E15"],
        ["=F16+G16", "=G16*E16", "=H16*E16"],
        ["=F17+G17", "=G17*E17", "=H17*E17"],
        ["=F18+G18", "=G18*E18", "=H18*E18"],
        ["=F19+G19", "=G19*E19", "=H19*E19"],
    ];
    for (i, line) in LINES.iter().enumerate() {
        for (j, f) in line.iter().enumerate() {
            cells.push((9 + i as u32, 7 + j as u32, f));
        }
    }
    let mut formats = common("A1:J1", "A9:J9");
    formats.extend([
        ("home.bold", r#"{"on":true}"#, "A3:A7"),
        ("home.borders", r#"{"preset":"all"}"#, "A9:J20"),
        ("home.bold", r#"{"on":true}"#, "A20:J20"),
        ("home.numberFormat", TL, "E10:E19"),
        ("home.numberFormat", TL, "I10:J20"),
        ("home.bold", r#"{"on":true}"#, "A22:B22"),
        ("home.fillColor", r##"{"color":"#DDEBF7"}"##, "A22:B22"),
        ("home.numberFormat", RATE, "B23:B26"),
        ("home.fillColor", r##"{"color":"#FFF2CC"}"##, "B23:B26"),
        ("home.borders", r#"{"preset":"all"}"#, "A22:B26"),
        ("home.bold", r#"{"on":true}"#, "A28:B28"),
        ("home.fillColor", r##"{"color":"#DDEBF7"}"##, "A28:B28"),
        ("home.numberFormat", TL, "B29:B38"),
        ("home.borders", r#"{"preset":"all"}"#, "A28:B36"),
        ("home.bold", r#"{"on":true}"#, "A36:B36"),
        ("home.fillColor", r##"{"color":"#E2EFDA"}"##, "A36:B36"),
        ("home.borders", r#"{"preset":"thickOutside"}"#, "A36:B36"),
        ("home.bold", r#"{"on":true}"#, "A40:J40"),
    ]);
    Sheet { cells, formats, widths: vec![("A:A", 190.0), ("B:B", 240.0), ("C:C", 60.0), ("D:H", 100.0), ("I:J", 120.0)] }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_template_builds_and_reopens() {
        for t in document_templates() {
            let bytes = template_document(t.id.clone()).unwrap_or_else(|e| panic!("{}: {e:?}", t.id));
            let name = format!("a.{}", t.ext);
            if t.ext == "docx" {
                let doc = WordDoc::open(&name, &bytes, None).unwrap();
                assert!(doc.page_count() >= 1, "{}", t.id);
            } else {
                let g = GridDoc::open(&name, &bytes, None).unwrap();
                assert!(g.used_size(0).unwrap().rows > 10, "{}", t.id);
            }
        }
        assert!(template_document("yok".into()).is_err());
    }

    fn docx_xml(bytes: &[u8]) -> String {
        use std::io::Read;
        let mut z = zip::ZipArchive::new(std::io::Cursor::new(bytes)).unwrap();
        let mut s = String::new();
        z.by_name("word/document.xml").unwrap().read_to_string(&mut s).unwrap();
        s
    }

    /// A Turkish-mode grid opened from template `id`, as the app opens it.
    fn grid(id: &str) -> GridDoc {
        let bytes = template_document(id.into()).unwrap();
        let mut g = GridDoc::open("a.xlsx", &bytes, None).unwrap();
        g.set_turkish(true);
        g
    }

    fn shown(g: &GridDoc, a1: &str) -> String {
        let col = u32::from(a1.as_bytes()[0] - b'A');
        let row: u32 = a1[1..].parse::<u32>().unwrap() - 1;
        g.cell_texts(0, row, col, 1, 1).unwrap().remove(0)
    }

    fn input(g: &mut GridDoc, a1: &str, v: &str) {
        let col = u32::from(a1.as_bytes()[0] - b'A');
        let row: u32 = a1[1..].parse::<u32>().unwrap() - 1;
        g.set_input(row, col, v).unwrap();
    }

    #[test]
    fn gallery_groups_every_template() {
        let all = document_templates();
        let mut ids: Vec<&str> = all.iter().map(|t| t.id.as_str()).collect();
        ids.sort_unstable();
        ids.dedup();
        assert_eq!(ids.len(), all.len(), "ids are unique");
        for t in &all {
            assert!(TEMPLATE_CATEGORIES.contains(&t.category.as_str()), "{}", t.id);
            assert!(!t.description_tr.is_empty() && !t.description_en.is_empty(), "{}", t.id);
            assert!(t.ext == "docx" || t.ext == "xlsx", "{}", t.id);
        }
        for c in template_categories() {
            assert!(all.iter().any(|t| t.category == c), "empty group {c}");
        }
        // The official ones asked for are all there.
        for id in [
            "dilekce",
            "istifa_dilekcesi",
            "izin_dilekcesi",
            "tutanak",
            "toplanti_tutanagi",
            "is_yeri_teslim_tutanagi",
            "hakedis",
            "teklif",
            "kira_sozlesmesi",
        ] {
            assert!(all.iter().any(|t| t.id == id), "{id}");
        }
    }

    #[test]
    fn word_templates_hold_their_key_texts() {
        let expect: &[(&str, &[&str])] = &[
            ("dilekce", &["[gg.aa.yyyy]", "MÜDÜRLÜĞÜNE", "Gereğini arz ederim.", "[Ad Soyad]", "T.C. Kimlik No", "Adres", "Tel", "EKLER"]),
            ("istifa_dilekcesi", &["İNSAN KAYNAKLARI MÜDÜRLÜĞÜNE", "istifa ediyorum", "Gereğini arz ederim.", "[Ad Soyad]", "T.C. Kimlik No"]),
            ("izin_dilekcesi", &["izin kullanmak istiyorum", "Gereğini arz ederim.", "[Ad Soyad]", "İzin süresince adres", "EKLER"]),
            ("tutanak", &["TUTANAK", "imza altına alınmıştır"]),
            ("toplanti_tutanagi", &["TOPLANTI TUTANAĞI", "Katılanlar", "Gündem", "Alınan kararlar", "[Ad Soyad]"]),
            ("is_yeri_teslim_tutanagi", &["İŞ YERİ TESLİM TUTANAĞI", "Yüklenici", "Teslim eden", "Teslim alan", "[Ad Soyad]"]),
            ("kira_sozlesmesi", &["KİRA SÖZLEŞMESİ (ÖRNEK)", "ÖRNEKTİR, HUKUKİ DANIŞMANLIK DEĞİLDİR.", "Kiraya veren", "Kiracı", "T.C. Kimlik No"]),
        ];
        for (id, words) in expect {
            let bytes = template_document(id.to_string()).unwrap();
            // Through the engine: it reopens, and the words are in the document it reads.
            let doc = WordDoc::open("a.docx", &bytes, None).unwrap();
            assert!(doc.page_count() >= 1, "{id}");
            let text = crate::document_text("a.docx".into(), bytes.clone(), 1_000_000).unwrap();
            for w in *words {
                assert!(text.contains(w), "{id}: {w:?} missing");
            }
            // Placeholders only: no real identity or phone numbers (no run of ten or more digits).
            let mut run = 0;
            for c in text.chars() {
                run = if c.is_ascii_digit() { run + 1 } else { 0 };
                assert!(run < 10, "{id}: a long number in the template");
            }
        }
    }

    #[test]
    fn petitions_follow_the_official_layout() {
        for id in ["dilekce", "istifa_dilekcesi", "izin_dilekcesi"] {
            let xml = docx_xml(&template_document(id.into()).unwrap());
            // Each paragraph: from its own start tag to its end tag.
            let paragraphs: Vec<&str> = xml
                .split("</w:p>")
                .map(|s| {
                    let start = s.rfind("<w:p>").into_iter().chain(s.rfind("<w:p ")).max().unwrap_or(0);
                    &s[start..]
                })
                .collect();
            let para = |needle: &str| paragraphs.iter().find(|p| p.contains(needle)).copied().unwrap_or_else(|| panic!("{id}: {needle}"));
            let right = |p: &str| p.contains(r#"w:jc w:val="right""#) || p.contains(r#"w:jc w:val="end""#);
            // Date top right, addressee centred, signature on the right.
            assert!(right(para("[gg.aa.yyyy]")), "{id}: date");
            assert!(para("MÜDÜRLÜĞÜNE").contains(r#"w:jc w:val="center""#), "{id}: addressee");
            assert!(right(para(">[Ad Soyad]<")), "{id}: signature");
            // The date comes before the addressee, the closing formula before the signature.
            let at = |s: &str| xml.find(s).unwrap();
            assert!(at("[gg.aa.yyyy]") < at("MÜDÜRLÜĞÜNE") && at("arz ederim") < at(">[Ad Soyad]<"), "{id}: order");
        }
    }

    #[test]
    fn hakedis_computes_its_totals() {
        let mut g = grid("hakedis");
        // The sample line: 40 m³ × 2.500 = 100.000 this period; VAT 20 % = 20.000;
        // deductions 8.000 (4/10 of the VAT) + 5.000 + 5.000; payable 120.000 − 18.000.
        assert_eq!(shown(&g, "I20"), "100.000,00 ₺", "{}", shown(&g, "I20").escape_debug());
        assert_eq!(shown(&g, "B30"), "20.000,00 ₺");
        assert_eq!(shown(&g, "B35"), "18.000,00 ₺");
        assert_eq!(shown(&g, "B36"), "102.000,00 ₺");
        assert_eq!(shown(&g, "B23"), "%20");
        // Formulas, not numbers, and in Turkish as the formula bar shows them.
        assert_eq!(g.edit_text(0, 19, 8).unwrap(), "=TOPLA(I10:I19)");
        assert_eq!(g.edit_text(0, 29, 1).unwrap(), "=YUVARLA(B29*B23;2)");
        // A second line and a new VAT rate flow through to every total.
        input(&mut g, "E11", "1000");
        input(&mut g, "F11", "5");
        input(&mut g, "G11", "10");
        input(&mut g, "B23", "%10");
        assert_eq!(shown(&g, "H11"), "15");
        assert_eq!(shown(&g, "J20"), "115.000,00 ₺");
        assert_eq!(shown(&g, "B29"), "110.000,00 ₺");
        assert_eq!(shown(&g, "B30"), "11.000,00 ₺");
        // 121.000 − (4.400 + 5.500 + 5.500)
        assert_eq!(shown(&g, "B36"), "105.600,00 ₺");
        // Saved and reopened, the formulas and the result are still there.
        let bytes = g.save("a.xlsx").unwrap();
        let mut again = GridDoc::open("a.xlsx", &bytes, None).unwrap();
        again.set_turkish(true);
        assert_eq!(shown(&again, "B36"), "105.600,00 ₺");
        assert_eq!(again.edit_text(0, 35, 1).unwrap(), "=B31-B35");
    }

    /// A Turkish-mode grid opened from the hakediş template made with `rates`.
    fn hakedis_grid(rates: HakedisRates) -> GridDoc {
        let bytes = template_document_with_rates("hakedis".into(), rates).unwrap();
        let mut g = GridDoc::open("a.xlsx", &bytes, None).unwrap();
        g.set_turkish(true);
        g
    }

    #[test]
    fn hakedis_rates_are_typed_the_turkish_way() {
        // The defaults give exactly the inputs the template always had.
        let d = HakedisRates::DEFAULT;
        assert_eq!([d.vat, d.withholding, d.income_tax, d.guarantee].map(rate_input), ["0,2", "0,4", "0,05", "0,05"]);
        assert_eq!(rate_input(0.025), "0,025");
        // 7 % typed in the app arrives as 7.0 / 100.0 or, after arithmetic, a hair off it.
        assert_eq!(rate_input(0.1 * 0.7), "0,07");
        assert_eq!(rate_input(1.0), "1");
        assert_eq!(rate_input(0.0), "0");
        assert_eq!([0.2, 0.025, 0.0125, 0.123456, 1.0, 0.0].map(percent_decimals), [0, 1, 2, 4, 0, 0]);
    }

    #[test]
    fn hakedis_default_rates_are_the_old_template() {
        assert_eq!(default_hakedis_rates(), HakedisRates::DEFAULT);
        let plain = grid("hakedis");
        let with = hakedis_grid(HakedisRates::DEFAULT);
        for a1 in ["B23", "B24", "B25", "B26", "I20", "B30", "B32", "B33", "B34", "B35", "B36"] {
            assert_eq!(shown(&with, a1), shown(&plain, a1), "{a1}");
        }
        assert_eq!(shown(&with, "B24"), "%40");
        assert_eq!(shown(&with, "B25"), "%5");
        assert_eq!(shown(&with, "B36"), "102.000,00 ₺");
        // Other templates do not care about the rates.
        let other = HakedisRates { vat: 0.1, ..HakedisRates::DEFAULT };
        assert!(template_document_with_rates("teklif".into(), other).is_ok());
        assert!(template_document_with_rates("yok".into(), other).is_err());
    }

    #[test]
    fn hakedis_custom_rates_flow_into_the_totals() {
        let mut g = hakedis_grid(HakedisRates { vat: 0.2, withholding: 0.7, income_tax: 0.03, guarantee: 0.1 });
        assert_eq!(shown(&g, "B24"), "%70");
        assert_eq!(shown(&g, "B25"), "%3");
        assert_eq!(shown(&g, "B26"), "%10");
        // 100.000 this period; VAT 20.000; deductions 14.000 (7/10 of the VAT) + 3.000 + 10.000;
        // payable 120.000 − 27.000.
        assert_eq!(shown(&g, "B30"), "20.000,00 ₺");
        assert_eq!(shown(&g, "B32"), "14.000,00 ₺");
        assert_eq!(shown(&g, "B33"), "3.000,00 ₺");
        assert_eq!(shown(&g, "B34"), "10.000,00 ₺");
        assert_eq!(shown(&g, "B35"), "27.000,00 ₺");
        assert_eq!(shown(&g, "B36"), "93.000,00 ₺");
        // Still one yellow cell each: changing it recalculates.
        input(&mut g, "B26", "%5");
        assert_eq!(shown(&g, "B36"), "98.000,00 ₺");
        // A rate with decimals is kept and shown as it is: 2,5 % VAT is 2.500; deductions
        // 1.000 + 5.000 + 5.000; payable 102.500 − 11.000.
        let g = hakedis_grid(HakedisRates { vat: 0.025, ..HakedisRates::DEFAULT });
        assert_eq!(shown(&g, "B23"), "%2,5");
        assert_eq!(shown(&g, "B30"), "2.500,00 ₺");
        assert_eq!(shown(&g, "B36"), "91.500,00 ₺");
    }

    #[test]
    fn hakedis_refuses_rates_outside_zero_to_one() {
        for bad in [1.5, -0.01, f64::NAN, f64::INFINITY, f64::NEG_INFINITY] {
            for rates in [
                HakedisRates { vat: bad, ..HakedisRates::DEFAULT },
                HakedisRates { withholding: bad, ..HakedisRates::DEFAULT },
                HakedisRates { income_tax: bad, ..HakedisRates::DEFAULT },
                HakedisRates { guarantee: bad, ..HakedisRates::DEFAULT },
            ] {
                assert!(template_document_with_rates("hakedis".into(), rates).is_err(), "{rates:?}");
            }
        }
        // The edges are fine.
        let edges = HakedisRates { vat: 0.0, withholding: 1.0, income_tax: 0.0, guarantee: 1.0 };
        assert!(template_document_with_rates("hakedis".into(), edges).is_ok());
    }

    #[test]
    fn teklif_vat_rate_is_one_cell() {
        let mut g = grid("teklif");
        assert_eq!(shown(&g, "B6"), "%20");
        input(&mut g, "B8", "3");
        input(&mut g, "C8", "1000");
        assert_eq!(shown(&g, "E19"), "3.600,00 ₺");
        input(&mut g, "B6", "%10");
        assert_eq!(shown(&g, "E18"), "300,00 ₺");
        assert_eq!(shown(&g, "E19"), "3.300,00 ₺");
        let mut p = grid("proforma");
        input(&mut p, "E9", "250");
        input(&mut p, "C9", "4");
        assert_eq!(shown(&p, "F21"), "1.200,00 ₺");
        assert_eq!(shown(&p, "E20"), "%20");
        input(&mut p, "E20", "0,1");
        assert_eq!(shown(&p, "F21"), "1.100,00 ₺");
    }

    #[test]
    fn spreadsheet_templates_calculate() {
        let bytes = template_document("teklif".into()).unwrap();
        let mut g = GridDoc::open("a.xlsx", &bytes, None).unwrap();
        g.set_input(7, 1, "2").unwrap();
        g.set_input(7, 2, "100").unwrap();
        g.set_input(7, 3, "10").unwrap();
        let total = g.cell_texts(0, 18, 4, 1, 1).unwrap().remove(0);
        // 2 × 100 × 0,9 = 180; with 20 % VAT 216.
        assert!(total.contains("216"), "{total}");
        assert_eq!(g.merges(0).unwrap().first(), Some(&[0, 0, 0, 4]));
        let looks = g.cell_looks(0, 6, 0, 1, 1).unwrap();
        assert!(looks[0].bold && looks[0].fill != 0);
        let b = template_document("butce".into()).unwrap();
        let mut g = GridDoc::open("b.xlsx", &b, None).unwrap();
        g.set_input(4, 2, "30000").unwrap();
        g.set_input(10, 2, "12000").unwrap();
        let left = g.cell_texts(0, 22, 2, 1, 1).unwrap().remove(0);
        assert!(left.contains("18"), "{left}");
    }

    #[test]
    fn word_templates_are_a4_and_turkish() {
        let bytes = template_document("dilekce".into()).unwrap();
        let doc = WordDoc::open("a.docx", &bytes, None).unwrap();
        assert_eq!(doc.find("arz ederim").len(), 1);
        let xml = {
            use std::io::Read;
            let mut z = zip::ZipArchive::new(std::io::Cursor::new(&bytes)).unwrap();
            let mut s = String::new();
            z.by_name("word/document.xml").unwrap().read_to_string(&mut s).unwrap();
            s
        };
        assert!(xml.contains(r#"w:w="11906""#) || xml.contains(r#"w:w="11905""#), "A4 width");
        assert!(xml.contains("MÜDÜRLÜĞÜNE"));
    }

    #[test]
    fn document_text_reads_every_kind_for_searching() {
        let docx = template_document("dilekce".into()).unwrap();
        assert!(crate::document_text("a.docx".into(), docx, 100_000).unwrap().contains("arz ederim"));
        let xlsx = template_document("butce".into()).unwrap();
        let t = crate::document_text("b.xlsx".into(), xlsx, 100_000).unwrap();
        assert!(t.contains("Market"), "{t}");
        let vcf = b"BEGIN:VCARD\nFN:Zeynep Kaya\nEND:VCARD\n".to_vec();
        assert!(crate::document_text("k.vcf".into(), vcf, 100_000).unwrap().contains("Zeynep Kaya"));
        // Cut at the limit, on a character boundary.
        let long = "ğ".repeat(100).into_bytes();
        assert!(crate::document_text("x.txt".into(), long, 11).unwrap().chars().count() <= 11);
        // Turkish Windows-1254 text files are found by their words, not as "�".
        let tr = b"\xdestanbul \xfeubesi, \xddzmir \xe7ar\xfe\xfds\xfd".to_vec();
        assert_eq!(crate::document_text("not.txt".into(), tr, 1000).unwrap(), "Şstanbul şubesi, İzmir çarşısı\n");
    }

    /// Saving must not lose what was opened: every template's words survive open → save → open,
    /// twice over (the plan's "lossless save" check, on the files the app itself makes).
    #[test]
    fn saving_twice_keeps_every_word() {
        for t in document_templates() {
            let first = template_document(t.id.clone()).unwrap();
            let name = format!("a.{}", t.ext);
            let words = |bytes: &[u8]| crate::document_text(name.clone(), bytes.to_vec(), 1_000_000).unwrap();
            let before = words(&first);
            let mut bytes = first;
            for _ in 0..2 {
                bytes = if t.ext == "docx" {
                    WordDoc::open(&name, &bytes, None).unwrap().export(&name).unwrap()
                } else {
                    GridDoc::open(&name, &bytes, None).unwrap().save(&name).unwrap()
                };
            }
            assert_eq!(words(&bytes), before, "{}", t.id);
        }
    }
}
