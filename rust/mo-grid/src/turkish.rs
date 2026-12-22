//! Turkish spreadsheet conventions at the edges of the engine, as Excel in Turkish has them: a
//! decimal comma and a dot between thousands ("1.250,5"), `;` between a function's arguments, and
//! Turkish function names (`=TOPLA(A1;A2)`). The engine, its files and other programs keep the
//! English forms; these functions turn what a person types into them and back for showing.

/// Turkish function names and the English ones the engine and XLSX files use.
const NAMES: &[(&str, &str)] = &[
    ("TOPLA", "SUM"),
    ("ORTALAMA", "AVERAGE"),
    ("EĞER", "IF"),
    ("EĞERHATA", "IFERROR"),
    ("EĞERSAY", "COUNTIF"),
    ("ÇOKEĞERSAY", "COUNTIFS"),
    ("ETOPLA", "SUMIF"),
    ("ÇOKETOPLA", "SUMIFS"),
    ("EĞERORTALAMA", "AVERAGEIF"),
    ("DÜŞEYARA", "VLOOKUP"),
    ("YATAYARA", "HLOOKUP"),
    ("İNDİS", "INDEX"),
    ("KAÇINCI", "MATCH"),
    ("BUGÜN", "TODAY"),
    ("ŞİMDİ", "NOW"),
    ("TARİH", "DATE"),
    ("YIL", "YEAR"),
    ("AY", "MONTH"),
    ("GÜN", "DAY"),
    ("MAK", "MAX"),
    ("MİN", "MIN"),
    ("BAĞ_DEĞ_SAY", "COUNT"),
    ("BAĞ_DEĞ_DOLU_SAY", "COUNTA"),
    ("BOŞLUKSAY", "COUNTBLANK"),
    ("YUVARLA", "ROUND"),
    ("AŞAĞIYUVARLA", "ROUNDDOWN"),
    ("YUKARIYUVARLA", "ROUNDUP"),
    ("TAMSAYI", "INT"),
    ("MUTLAK", "ABS"),
    ("KAREKÖK", "SQRT"),
    ("ÇARPIM", "PRODUCT"),
    ("TOPLAÇARPIM", "SUMPRODUCT"),
    ("ORTANCA", "MEDIAN"),
    ("VE", "AND"),
    ("YADA", "OR"),
    ("DEĞİL", "NOT"),
    ("BİRLEŞTİR", "CONCATENATE"),
    ("UZUNLUK", "LEN"),
    ("SOLDAN", "LEFT"),
    ("SAĞDAN", "RIGHT"),
    ("PARÇAAL", "MID"),
    ("BÜYÜKHARF", "UPPER"),
    ("KÜÇÜKHARF", "LOWER"),
    ("KIRP", "TRIM"),
    ("METNEÇEVİR", "TEXT"),
    ("DEĞER", "VALUE"),
    ("YERİNEKOY", "SUBSTITUTE"),
    ("BUL", "FIND"),
    ("MOD", "MOD"),
    // POWER is KUVVET in Turkish Excel; ÜS is EXP.
    ("KUVVET", "POWER"),
    ("ÜS", "EXP"),
    ("PMT", "PMT"),
    ("DEVRE_FAİZORANI", "RATE"),
    ("ÇAPRAZARA", "XLOOKUP"),
    ("ÇOKEĞER", "IFS"),
    ("İLKEŞLEŞEN", "SWITCH"),
    ("EĞERYOKSA", "IFNA"),
    ("ÇOKEĞERORTALAMA", "AVERAGEIFS"),
    ("ÇOKEĞERMAK", "MAXIFS"),
    ("ÇOKEĞERMİN", "MINIFS"),
    ("METİNBİRLEŞTİR", "TEXTJOIN"),
    ("ARALIKBİRLEŞTİR", "CONCAT"),
    ("BENZERSİZ", "UNIQUE"),
    ("FİLTRE", "FILTER"),
    ("SIRALA", "SORT"),
    ("SERİAY", "EOMONTH"),
    ("SERİTARİH", "EDATE"),
    ("TAMİŞGÜNÜ", "NETWORKDAYS"),
    ("İŞGÜNÜ", "WORKDAY"),
    ("ETARİHLİ", "DATEDIF"),
    ("HAFTANINGÜNÜ", "WEEKDAY"),
    ("HAFTASAY", "WEEKNUM"),
    ("GÜNSAY", "DAYS"),
    ("SAAT", "HOUR"),
    ("DAKİKA", "MINUTE"),
    ("SANİYE", "SECOND"),
    ("ZAMAN", "TIME"),
    ("BÜYÜK", "LARGE"),
    ("KÜÇÜK", "SMALL"),
    ("STDSAPMA", "STDEV"),
    ("SATIR", "ROW"),
    ("SÜTUN", "COLUMN"),
    ("SATIRSAY", "ROWS"),
    ("SÜTUNSAY", "COLUMNS"),
    ("DOLAYLI", "INDIRECT"),
    ("KAYDIR", "OFFSET"),
    ("ARA", "LOOKUP"),
    ("EBOŞSA", "ISBLANK"),
    ("ESAYIYSA", "ISNUMBER"),
    ("EMETİNSE", "ISTEXT"),
    ("EHATALIYSA", "ISERROR"),
    ("YAZIM.DÜZENİ", "PROPER"),
    ("YİNELE", "REPT"),
    ("TEMİZ", "CLEAN"),
    ("DEĞİŞTİR", "REPLACE"),
    ("MBUL", "SEARCH"),
    ("ÖZDEŞ", "EXACT"),
    ("TAVANAYUVARLA", "CEILING"),
    ("TABANAYUVARLA", "FLOOR"),
    ("RASTGELEARADA", "RANDBETWEEN"),
    ("S_SAYI_ÜRET", "RAND"),
    ("NBD", "NPV"),
    ("GD", "FV"),
    ("BD", "PV"),
    ("TAKSİT_SAYISI", "NPER"),
    ("FAİZTUTARI", "IPMT"),
    // Dynamic arrays and lookup.
    ("ÇAPRAZEŞLEŞTİR", "XMATCH"),
    ("SIRALAÖLÇÜT", "SORTBY"),
    ("SIRALI", "SEQUENCE"),
    ("METİNBÖL", "TEXTSPLIT"),
    ("ÖNCEKİMETİN", "TEXTBEFORE"),
    ("SONRAKİMETİN", "TEXTAFTER"),
    ("DEVRİK_DÖNÜŞÜM", "TRANSPOSE"),
    ("ELEMAN", "CHOOSE"),
    ("ADRES", "ADDRESS"),
    ("ALANSAY", "AREAS"),
    ("KÖPRÜ", "HYPERLINK"),
    ("FORMÜLMETNİ", "FORMULATEXT"),
    // Math.
    ("ALTTOPLAM", "SUBTOTAL"),
    ("TOPLAMA", "AGGREGATE"),
    ("Pİ", "PI"),
    ("KYUVARLA", "MROUND"),
    ("NSAT", "TRUNC"),
    ("ÇİFT", "EVEN"),
    ("TEK", "ODD"),
    ("İŞARET", "SIGN"),
    ("ÇARPINIM", "FACT"),
    ("KOMBİNASYON", "COMBIN"),
    ("PERMÜTASYON", "PERMUT"),
    ("OBEB", "GCD"),
    ("OKEK", "LCM"),
    ("BÖLÜM", "QUOTIENT"),
    ("TOPKARE", "SUMSQ"),
    ("ROMEN", "ROMAN"),
    ("ARAP", "ARABIC"),
    ("TABAN", "BASE"),
    ("ONDALIK", "DECIMAL"),
    ("RADYAN", "RADIANS"),
    ("DERECE", "DEGREES"),
    ("TAVANAYUVARLA.MATEMATİK", "CEILING.MATH"),
    ("TABANAYUVARLA.MATEMATİK", "FLOOR.MATH"),
    // Statistics.
    ("RANK.EŞİT", "RANK.EQ"),
    ("RANK.ORT", "RANK.AVG"),
    ("STDSAPMA.S", "STDEV.S"),
    ("STDSAPMA.P", "STDEV.P"),
    ("STDSAPMAS", "STDEVP"),
    ("ENÇOK_OLAN", "MODE"),
    ("ENÇOK_OLAN.TEK", "MODE.SNGL"),
    ("ORTALAMAA", "AVERAGEA"),
    ("MAKA", "MAXA"),
    ("MİNA", "MINA"),
    ("KORELASYON", "CORREL"),
    ("TAHMİN", "FORECAST"),
    ("EĞİLİM", "TREND"),
    ("YÜZDEBİRLİK", "PERCENTILE"),
    ("DÖRTTEBİRLİK", "QUARTILE"),
    // Text.
    ("DAMGA", "CHAR"),
    ("KOD", "CODE"),
    ("SAYIDEĞERİ", "NUMBERVALUE"),
    ("SAYIDÜZENLE", "FIXED"),
    ("LİRA", "DOLLAR"),
    // Information and logic.
    ("EYOKSA", "ISNA"),
    ("EHATA", "ISERR"),
    ("EMANTIKSALSA", "ISLOGICAL"),
    ("EMETİNDEĞİLSE", "ISNONTEXT"),
    ("EREFSE", "ISREF"),
    ("EFORMÜLSE", "ISFORMULA"),
    ("ÇİFTMİ", "ISEVEN"),
    ("TEKMİ", "ISODD"),
    ("YOKSAY", "NA"),
    ("TÜR", "TYPE"),
    ("HÜCRE", "CELL"),
    ("HATA.TİPİ", "ERROR.TYPE"),
    ("ÖZELVEYA", "XOR"),
    // Date and time.
    ("YILORAN", "YEARFRAC"),
    ("TARİHSAYISI", "DATEVALUE"),
    ("ZAMANSAYISI", "TIMEVALUE"),
    ("ISOHAFTASAY", "ISOWEEKNUM"),
    ("TAMİŞGÜNÜ.ULUSL", "NETWORKDAYS.INTL"),
    ("İŞGÜNÜ.ULUSL", "WORKDAY.INTL"),
    ("GÜN360", "DAYS360"),
    // Financial.
    ("İÇ_VERİM_ORANI", "IRR"),
    ("D_İÇ_VERİM_ORANI", "MIRR"),
    ("AİÇVERİMORANI", "XIRR"),
    ("ANBD", "XNPV"),
    ("ANA_PARA_ÖDEMESİ", "PPMT"),
    ("TOPÖDENENFAİZ", "CUMIPMT"),
    ("TOPANAPARA", "CUMPRINC"),
    ("DA", "SLN"),
    ("AZALANBAKİYE", "DB"),
    ("ÇİFTAZALANBAKİYE", "DDB"),
    ("YAT", "SYD"),
    ("ETKİN", "EFFECT"),
    ("NOMİNAL", "NOMINAL"),
];

/// What the common functions do, in Turkish, by English name; the others keep the engine's
/// English description.
const DESCRIPTIONS: &[(&str, &str)] = &[
    ("SUM", "Sayıları toplar. Örnek: =TOPLA(A1:A10)"),
    ("AVERAGE", "Sayıların ortalamasını verir."),
    ("IF", "Koşul doğruysa bir değer, yanlışsa başka bir değer verir. Örnek: =EĞER(A1>50;\"Geçti\";\"Kaldı\")"),
    ("IFERROR", "Formül hata verirse yerine gösterilecek değeri verir."),
    ("IFNA", "Formül #YOK verirse yerine gösterilecek değeri verir."),
    ("IFS", "Sırayla koşullara bakar; ilk doğru koşulun değerini verir."),
    ("SWITCH", "Bir değeri listeyle karşılaştırır; ilk eşleşenin sonucunu verir."),
    ("COUNTIF", "Bir koşula uyan hücreleri sayar. Örnek: =EĞERSAY(B:B;\">100\")"),
    ("COUNTIFS", "Birden çok koşula uyan hücreleri sayar."),
    ("SUMIF", "Bir koşula uyan hücreleri toplar."),
    ("SUMIFS", "Birden çok koşula uyan hücreleri toplar."),
    ("AVERAGEIF", "Bir koşula uyan hücrelerin ortalamasını verir."),
    ("AVERAGEIFS", "Birden çok koşula uyan hücrelerin ortalamasını verir."),
    ("MAXIFS", "Koşullara uyan hücrelerin en büyüğünü verir."),
    ("MINIFS", "Koşullara uyan hücrelerin en küçüğünü verir."),
    ("VLOOKUP", "Tablonun ilk sütununda arar, aynı satırdaki başka bir sütunun değerini verir. Örnek: =DÜŞEYARA(A2;Fiyatlar!A:C;3;YANLIŞ)"),
    ("HLOOKUP", "Tablonun ilk satırında arar, aynı sütundaki başka bir satırın değerini verir."),
    ("XLOOKUP", "Bir aralıkta arar, karşılık gelen aralıktaki değeri verir; DÜŞEYARA'nın yenisi."),
    ("LOOKUP", "Bir satır ya da sütunda arar, karşılık gelen değeri verir."),
    ("INDEX", "Aralıkta belirtilen satır ve sütundaki değeri verir."),
    ("MATCH", "Bir değerin aralıktaki sırasını verir."),
    ("INDIRECT", "Metin olarak yazılmış bir başvurunun gösterdiği değeri verir."),
    ("OFFSET", "Bir başvurudan belirli satır ve sütun kaydırılmış aralığı verir."),
    ("TODAY", "Bugünün tarihini verir."),
    ("NOW", "Şu anki tarih ve saati verir."),
    ("DATE", "Yıl, ay ve günden tarih oluşturur."),
    ("TIME", "Saat, dakika ve saniyeden zaman oluşturur."),
    ("YEAR", "Tarihin yılını verir."),
    ("MONTH", "Tarihin ayını (1–12) verir."),
    ("DAY", "Tarihin gününü (1–31) verir."),
    ("HOUR", "Zamanın saatini verir."),
    ("MINUTE", "Zamanın dakikasını verir."),
    ("SECOND", "Zamanın saniyesini verir."),
    ("WEEKDAY", "Tarihin haftanın kaçıncı günü olduğunu verir."),
    ("WEEKNUM", "Tarihin yılın kaçıncı haftası olduğunu verir."),
    ("DAYS", "İki tarih arasındaki gün sayısını verir."),
    ("DATEDIF", "İki tarih arasındaki farkı gün, ay ya da yıl olarak verir (\"d\", \"m\", \"y\")."),
    ("EOMONTH", "Belirli sayıda ay sonraki ayın son gününü verir."),
    ("EDATE", "Belirli sayıda ay sonraki aynı günü verir."),
    ("NETWORKDAYS", "İki tarih arasındaki iş günlerini sayar (hafta sonları ve tatiller hariç)."),
    ("WORKDAY", "Belirli sayıda iş günü sonraki tarihi verir."),
    ("MAX", "En büyük sayıyı verir."),
    ("MIN", "En küçük sayıyı verir."),
    ("LARGE", "Aralıktaki k'ıncı en büyük değeri verir."),
    ("SMALL", "Aralıktaki k'ıncı en küçük değeri verir."),
    ("COUNT", "Sayı içeren hücreleri sayar."),
    ("COUNTA", "Boş olmayan hücreleri sayar."),
    ("COUNTBLANK", "Boş hücreleri sayar."),
    ("ROUND", "Sayıyı belirtilen basamağa yuvarlar. Örnek: =YUVARLA(A1;2)"),
    ("ROUNDDOWN", "Sayıyı aşağı (sıfıra doğru) yuvarlar."),
    ("ROUNDUP", "Sayıyı yukarı (sıfırdan uzağa) yuvarlar."),
    ("CEILING", "Sayıyı en yakın katına yukarı yuvarlar."),
    ("FLOOR", "Sayıyı en yakın katına aşağı yuvarlar."),
    ("INT", "Sayıyı aşağı doğru tamsayıya yuvarlar."),
    ("ABS", "Sayının mutlak değerini verir."),
    ("SQRT", "Sayının karekökünü verir."),
    ("POWER", "Sayının kuvvetini verir."),
    ("MOD", "Bölme işleminden kalanı verir."),
    ("PRODUCT", "Sayıları çarpar."),
    ("SUMPRODUCT", "Aralıkların karşılıklı elemanlarını çarpıp toplar."),
    ("MEDIAN", "Sayıların ortancasını verir."),
    ("STDEV", "Örneklemin standart sapmasını verir."),
    ("RAND", "0 ile 1 arasında rastgele sayı verir."),
    ("RANDBETWEEN", "İki sayı arasında rastgele tamsayı verir."),
    ("AND", "Bütün koşullar doğruysa DOĞRU verir."),
    ("OR", "Koşullardan biri doğruysa DOĞRU verir."),
    ("NOT", "Mantıksal değeri tersine çevirir."),
    ("CONCATENATE", "Metinleri birleştirir."),
    ("CONCAT", "Metinleri ve aralıkları birleştirir."),
    ("TEXTJOIN", "Metinleri araya bir ayırıcı koyarak birleştirir."),
    ("LEN", "Metnin karakter sayısını verir."),
    ("LEFT", "Metnin başından belirtilen sayıda karakter verir."),
    ("RIGHT", "Metnin sonundan belirtilen sayıda karakter verir."),
    ("MID", "Metnin ortasından, belirtilen yerden başlayarak karakter verir."),
    ("UPPER", "Metni büyük harfe çevirir."),
    ("LOWER", "Metni küçük harfe çevirir."),
    ("PROPER", "Her kelimenin ilk harfini büyük yapar."),
    ("TRIM", "Metindeki fazla boşlukları siler."),
    ("CLEAN", "Metindeki yazdırılamayan karakterleri siler."),
    ("TEXT", "Sayıyı belirtilen biçimde metne çevirir. Örnek: =METNEÇEVİR(A1;\"0,00\")"),
    ("VALUE", "Sayı gibi görünen metni sayıya çevirir."),
    ("SUBSTITUTE", "Metindeki bir parçayı başkasıyla değiştirir."),
    ("REPLACE", "Metnin belirli konumundaki karakterleri değiştirir."),
    ("FIND", "Bir metnin başka bir metin içindeki yerini verir (büyük-küçük harfe duyarlı)."),
    ("SEARCH", "Bir metnin başka bir metin içindeki yerini verir (büyük-küçük harfe duyarsız)."),
    ("EXACT", "İki metin tam olarak aynıysa DOĞRU verir."),
    ("REPT", "Metni belirtilen sayıda yineler."),
    ("UNIQUE", "Aralıktaki benzersiz değerleri verir."),
    ("FILTER", "Aralığı bir koşula göre süzer."),
    ("SORT", "Aralığı sıralar."),
    ("ROW", "Başvurunun satır numarasını verir."),
    ("COLUMN", "Başvurunun sütun numarasını verir."),
    ("ROWS", "Aralıktaki satır sayısını verir."),
    ("COLUMNS", "Aralıktaki sütun sayısını verir."),
    ("ISBLANK", "Hücre boşsa DOĞRU verir."),
    ("ISNUMBER", "Değer sayıysa DOĞRU verir."),
    ("ISTEXT", "Değer metinse DOĞRU verir."),
    ("ISERROR", "Değer hataysa DOĞRU verir."),
    ("PMT", "Kredinin dönemsel taksitini hesaplar. Örnek: =PMT(%2;12;-10000)"),
    ("RATE", "Kredinin dönemsel faiz oranını hesaplar."),
    ("NPV", "Nakit akışlarının net bugünkü değerini verir."),
    ("FV", "Yatırımın gelecekteki değerini verir."),
    ("PV", "Yatırımın bugünkü değerini verir."),
    ("NPER", "Kredinin kaç dönemde ödeneceğini verir."),
    ("IPMT", "Belirli bir taksitteki faiz tutarını verir."),
];

/// What a function is for: its name as typed, its arguments and what it does.
#[derive(Clone, Debug, PartialEq)]
pub struct FunctionDoc {
    /// The name as typed (Turkish when Turkish is on and it has one).
    pub name: String,
    /// How it is called, with the argument separator that is typed.
    pub signature: String,
    pub description: String,
    pub category: &'static str,
}

/// Every function the engine knows, the common ones first in their category's order, with
/// Turkish names, separators and descriptions when `turkish`.
pub fn function_docs(turkish: bool) -> Vec<FunctionDoc> {
    use gridcraft_functions::Category;
    let mut out: Vec<FunctionDoc> = gridcraft_functions::all()
        .iter()
        .map(|f| {
            let name = if turkish { turkish_name(f.name).unwrap_or(f.name) } else { f.name };
            let mut signature = f.signature.to_string();
            if turkish && let Some(rest) = signature.strip_prefix(f.name) {
                signature = format!("{name}{}", rest.replace(", ", "; "));
            }
            let description = turkish
                .then(|| DESCRIPTIONS.iter().chain(crate::turkish_docs::MORE_DESCRIPTIONS).find(|(e, _)| *e == f.name).map(|(_, d)| d.to_string()))
                .flatten()
                .unwrap_or_else(|| f.description.to_string());
            let category = match (f.category, turkish) {
                (Category::Financial, true) => "Finansal",
                (Category::Logical, true) => "Mantıksal",
                (Category::Text, true) => "Metin",
                (Category::DateTime, true) => "Tarih ve saat",
                (Category::Lookup, true) => "Arama ve başvuru",
                (Category::MathTrig, true) => "Matematik",
                (Category::Statistical, true) => "İstatistik",
                (Category::Engineering, true) => "Mühendislik",
                (Category::Information, true) => "Bilgi",
                (Category::Database, true) => "Veritabanı",
                (Category::Compatibility, true) => "Uyumluluk",
                (Category::Web, true) => "Web",
                (Category::Cube, true) => "Küp",
                (Category::AddIn, true) => "Eklenti",
                (Category::Financial, false) => "Financial",
                (Category::Logical, false) => "Logical",
                (Category::Text, false) => "Text",
                (Category::DateTime, false) => "Date and time",
                (Category::Lookup, false) => "Lookup and reference",
                (Category::MathTrig, false) => "Math and trigonometry",
                (Category::Statistical, false) => "Statistical",
                (Category::Engineering, false) => "Engineering",
                (Category::Information, false) => "Information",
                (Category::Database, false) => "Database",
                (Category::Compatibility, false) => "Compatibility",
                (Category::Web, false) => "Web",
                (Category::Cube, false) => "Cube",
                (Category::AddIn, false) => "Add-in",
            };
            FunctionDoc { name: name.to_string(), signature, description, category }
        })
        .collect();
    // Functions the evaluator implements itself and the function list leaves out (TEXT, LET…).
    for &en in gridcraft_engine::calc::SPECIAL_FUNCTIONS {
        if gridcraft_functions::lookup(en).is_none() {
            let name = if turkish { turkish_name(en).unwrap_or(en) } else { en };
            let description = turkish
                .then(|| DESCRIPTIONS.iter().chain(crate::turkish_docs::MORE_DESCRIPTIONS).find(|(e, _)| *e == en).map(|(_, d)| d.to_string()))
                .flatten()
                .unwrap_or_default();
            out.push(FunctionDoc { name: name.to_string(), signature: format!("{name}(…)"), description, category: "" });
        }
    }
    // The common ones (those with a Turkish name) first, then the rest; each part alphabetical.
    let common = |d: &FunctionDoc| NAMES.iter().any(|(t, e)| d.name == *t || d.name == *e);
    out.sort_by_key(|d| (!common(d), collation_key(&d.name)));
    out.dedup_by(|a, b| a.name == b.name);
    out
}

/// Logical constants, written without parentheses.
const CONSTANTS: &[(&str, &str)] = &[("DOĞRU", "TRUE"), ("YANLIŞ", "FALSE")];

/// Function names a person may type, for suggestions: the Turkish names when `turkish`, else the
/// English ones, in alphabetical order.
pub fn function_names(turkish: bool) -> Vec<&'static str> {
    let mut names: Vec<&'static str> = NAMES.iter().map(|(t, e)| if turkish { *t } else { *e }).collect();
    if turkish {
        names.sort_by_key(|n| collation_key(n));
    } else {
        names.sort_unstable();
    }
    names.dedup();
    names
}

/// Upper case the Turkish way (i → İ, ı → I), so "eğer" and "EĞER" are the same name.
fn upper_tr(s: &str) -> String {
    s.chars()
        .flat_map(|c| match c {
            'i' => vec!['İ'],
            'ı' => vec!['I'],
            c => c.to_uppercase().collect(),
        })
        .collect()
}

fn english_name(tr: &str) -> Option<&'static str> {
    let up = upper_tr(tr);
    NAMES.iter().chain(CONSTANTS).find(|(t, _)| *t == up).map(|(_, e)| *e)
}

fn turkish_name(en: &str) -> Option<&'static str> {
    let up = en.to_ascii_uppercase();
    NAMES.iter().chain(CONSTANTS).find(|(_, e)| *e == up).map(|(t, _)| *t)
}

/// Error values as Turkish Excel names them, and the English names the engine and files use.
const ERRORS: &[(&str, &str)] = &[
    ("#BÖL/0!", "#DIV/0!"),
    ("#DEĞER!", "#VALUE!"),
    ("#BAŞV!", "#REF!"),
    ("#AD?", "#NAME?"),
    ("#SAYI!", "#NUM!"),
    ("#YOK", "#N/A"),
    ("#BOŞ!", "#NULL!"),
    ("#TAŞMA!", "#SPILL!"),
];

/// The Turkish name of an error the engine shows ("#N/A" → "#YOK"); None for any other text.
pub(crate) fn error_display(text: &str) -> Option<&'static str> {
    ERRORS.iter().find(|(_, e)| *e == text).map(|(t, _)| *t)
}

/// Months and weekdays as Turkish Excel continues them in a series, long and short.
pub(crate) const FILL_LISTS: [&[&str]; 4] = [
    &["Ocak", "Şubat", "Mart", "Nisan", "Mayıs", "Haziran", "Temmuz", "Ağustos", "Eylül", "Ekim", "Kasım", "Aralık"],
    &["Oca", "Şub", "Mar", "Nis", "May", "Haz", "Tem", "Ağu", "Eyl", "Eki", "Kas", "Ara"],
    &["Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar"],
    &["Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz"],
];

/// The Turkish form of a date or time format the engine and Excel files use by default (the
/// built-in short date, `d-mmm-yy`, `h:mm AM/PM`…), which Turkish Excel shows day first, with a
/// 24-hour clock; None for any other format, which shows as its author wrote it.
pub(crate) fn turkish_date_format(code: &str) -> Option<&'static str> {
    Some(match code.to_ascii_lowercase().as_str() {
        "m/d/yyyy" | "mm/dd/yyyy" | "m/d/yyyy;@" => "dd.mm.yyyy",
        "m/d/yy" | "mm/dd/yy" | "mm-dd-yy" => "dd.mm.yy",
        "d-mmm-yy" | "dd-mmm-yy" => "dd.mmm.yy",
        "d-mmm" | "dd-mmm" => "dd.mmm",
        "mmm-yy" => "mmm.yy",
        "m/d/yyyy h:mm" | "m/d/yy h:mm" => "dd.mm.yyyy hh:mm",
        "h:mm am/pm" => "hh:mm",
        "h:mm:ss am/pm" => "hh:mm:ss",
        _ => return None,
    })
}

/// English month abbreviations in text the engine formatted, in Turkish ("05.Aug.26" →
/// "05.Ağu.26").
pub(crate) fn turkish_month_names(text: &str) -> String {
    const EN: [&str; 12] = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
    let mut out = String::with_capacity(text.len());
    let mut word = String::new();
    let flush = |word: &mut String, out: &mut String| {
        match EN.iter().position(|m| *m == word.as_str()) {
            Some(i) => out.push_str(FILL_LISTS[1][i]),
            None => out.push_str(word),
        }
        word.clear();
    };
    for c in text.chars() {
        if c.is_ascii_alphabetic() {
            word.push(c);
        } else {
            flush(&mut word, &mut out);
            out.push(c);
        }
    }
    flush(&mut word, &mut out);
    out
}

/// What a person typed in Turkish style as the engine takes it: a formula with English names,
/// `,` between arguments and decimal points; a number with a decimal point; a date typed day
/// first ("31.10.2026", "5/3/2026 14:30") month first; "DOĞRU", "#YOK" in English. Text and
/// anything else stay as typed.
pub fn to_engine(input: &str) -> String {
    if let Some(body) = input.strip_prefix('=') {
        return format!("={}", formula(body, true));
    }
    value_to_engine(input)
}

/// [`to_engine`] for a value, never a formula (a CSV field).
pub(crate) fn value_to_engine(input: &str) -> String {
    if input.starts_with('\'') {
        return input.to_string();
    }
    let up = upper_tr(input.trim());
    if let Some((_, en)) = ERRORS.iter().chain(CONSTANTS).find(|(t, _)| *t == up) {
        return en.to_string();
    }
    if let Some(date) = date_to_engine(input) {
        return date;
    }
    if let Some(n) = number_to_engine(input) {
        return n;
    }
    // Dotted digits that are no day-first date ("1.2.3", a version or a code) the engine would
    // read month first as one; they stay text, as typed.
    if dotted_digits(split_time(input.trim()).0) {
        return format!("'{input}");
    }
    input.to_string()
}

/// "a.b.c" with digits only.
fn dotted_digits(t: &str) -> bool {
    let parts: Vec<&str> = t.split('.').collect();
    parts.len() == 3 && parts.iter().all(|p| !p.is_empty() && p.bytes().all(|b| b.is_ascii_digit()))
}

/// A date and the time typed after it ("31.10.2026 14:30" → "31.10.2026", "14:30").
fn split_time(t: &str) -> (&str, Option<&str>) {
    match t.split_once(' ') {
        Some((date, time)) => (date, Some(time.trim())),
        None => (t, None),
    }
}

/// A date typed day first with `.`, `/` or `-` ("05.03.2026", "1.3.26", "31/10/2026",
/// "5/3", optionally with a time after it) as the engine reads it unambiguously, month first
/// with a four-digit year ("3/5/2026"). None when it is no valid date that way (versions like
/// "1.2.3", "32.01.2026", ISO dates, which the engine reads as they are).
pub(crate) fn date_to_engine(input: &str) -> Option<String> {
    let (date, time) = split_time(input.trim());
    if let Some(t) = time
        && (t.is_empty() || !t.contains(':') || !t.bytes().all(|b| b.is_ascii_digit() || b == b':' || b == b'.'))
    {
        return None;
    }
    let sep = date.chars().find(|c| matches!(c, '.' | '/' | '-'))?;
    let parts: Vec<&str> = date.split(sep).collect();
    if parts.iter().any(|p| p.is_empty() || p.len() > 4 || !p.bytes().all(|b| b.is_ascii_digit())) {
        return None;
    }
    let num = |p: &str| p.parse::<i64>().ok();
    let valid = |y: i64, m: i64, d: i64| {
        (1..=12).contains(&m)
            && (1900..=9999).contains(&y)
            && d >= 1
            && d <= i64::from(gridcraft_engine::core::date::days_in_month(y as i32, m as u32))
    };
    let tail = time.map(|t| format!(" {t}")).unwrap_or_default();
    match parts[..] {
        [d, m, y] if d.len() <= 2 && m.len() <= 2 && (y.len() == 2 || y.len() == 4) => {
            let (d, m, mut y) = (num(d)?, num(m)?, num(y)?);
            if y < 100 {
                // As Excel: 00–29 are 2000–2029, 30–99 are 1930–1999.
                y += if y < 30 { 2000 } else { 1900 };
            }
            valid(y, m, d).then(|| format!("{m}/{d}/{y}{tail}"))
        }
        // Day and month in the current year: not with dots, which write decimals ("12.5").
        [d, m] if sep != '.' && time.is_none() && d.len() <= 2 && m.len() <= 2 => {
            let (d, m) = (num(d)?, num(m)?);
            valid(gridcraft_engine::core::parse::current_year(), m, d).then(|| format!("{m}/{d}"))
        }
        _ => None,
    }
}

/// What the engine stores, shown for editing in Turkish style.
pub fn from_engine(stored: &str) -> String {
    if let Some(body) = stored.strip_prefix('=') {
        return format!("={}", formula(body, false));
    }
    if let Some((t, _)) = ERRORS.iter().chain(CONSTANTS).find(|(_, e)| *e == stored) {
        return t.to_string();
    }
    let number = stored.strip_suffix('%').unwrap_or(stored);
    if !number.is_empty() && number.parse::<f64>().is_ok() && !number.contains(['e', 'E']) {
        return stored.replace('.', ",");
    }
    stored.to_string()
}

/// "1.250,5", "1250,5", "-12,5%" as "1250.5", "1250.5", "-12.5%"; the Turkish percent sign
/// written first, "%20" and "%12,5", as "20%" and "12.5%"; None for anything else.
pub(crate) fn number_to_engine(input: &str) -> Option<String> {
    let t = input.trim();
    let leading = t.strip_prefix('%').map(|r| ("", r)).or_else(|| t.strip_prefix("-%").map(|r| ("-", r)));
    if let Some((sign, rest)) = leading {
        let rest = rest.trim_start();
        if rest.is_empty() || rest.contains(['%', '-']) {
            return None;
        }
        let moved = format!("{sign}{rest}%");
        return number_to_engine(&moved).or_else(|| rest.bytes().all(|b| b.is_ascii_digit()).then_some(moved));
    }
    let (body, percent) = match t.strip_suffix('%') {
        Some(b) => (b.trim_end(), "%"),
        None => (t, ""),
    };
    let (sign, digits) = match body.strip_prefix('-') {
        Some(rest) => ("-", rest),
        None => ("", body),
    };
    let (whole, frac) = match digits.split_once(',') {
        Some((w, f)) => (w, Some(f)),
        None => (digits, None),
    };
    if whole.is_empty() || frac.is_some_and(|f| f.is_empty() || !f.bytes().all(|b| b.is_ascii_digit())) {
        return None;
    }
    // Thousands dots must group by three after the first group ("1.250.000"), so that a date
    // like "31.10.2026" is never read as a number.
    let groups: Vec<&str> = whole.split('.').collect();
    let grouped = groups.len() > 1;
    let ok = groups.iter().all(|g| !g.is_empty() && g.bytes().all(|b| b.is_ascii_digit()))
        && (!grouped || (groups[0].len() <= 3 && groups[1..].iter().all(|g| g.len() == 3)));
    if !ok || (frac.is_none() && !grouped) {
        // Plain digits need no change; let the engine read them as typed.
        return None;
    }
    let mut out = format!("{sign}{}", groups.concat());
    if let Some(f) = frac {
        out.push('.');
        out.push_str(f);
    }
    out.push_str(percent);
    Some(out)
}

/// A formula body between the Turkish and English forms (`to_english` picks the direction):
/// function names, argument separators and decimal separators, leaving text in quotes alone.
fn formula(body: &str, to_english: bool) -> String {
    let chars: Vec<char> = body.chars().collect();
    let mut out = String::with_capacity(body.len());
    let mut i = 0;
    let digit = |j: usize| chars.get(j).is_some_and(char::is_ascii_digit);
    while i < chars.len() {
        let c = chars[i];
        if c == '"' {
            // A string literal, with "" for a quote inside it.
            out.push(c);
            i += 1;
            while i < chars.len() {
                out.push(chars[i]);
                if chars[i] == '"' {
                    if chars.get(i + 1) == Some(&'"') {
                        out.push('"');
                        i += 2;
                        continue;
                    }
                    i += 1;
                    break;
                }
                i += 1;
            }
            continue;
        }
        if c == '#' {
            // An error value: #YOK ↔ #N/A.
            let rest: String = chars[i..chars.len().min(i + 8)].iter().collect();
            let rest_up = upper_tr(&rest);
            let found = ERRORS.iter().find_map(|(t, e)| {
                let (from, to) = if to_english { (*t, *e) } else { (*e, *t) };
                rest_up.starts_with(from).then_some((from.chars().count(), to))
            });
            if let Some((len, to)) = found {
                out.push_str(to);
                i += len;
                continue;
            }
        }
        if c.is_alphabetic() || c == '_' {
            let start = i;
            while i < chars.len() && (chars[i].is_alphanumeric() || chars[i] == '_' || chars[i] == '.') {
                i += 1;
            }
            let word: String = chars[start..i].iter().collect();
            let call = chars.get(i) == Some(&'(');
            let renamed = if to_english { english_name(&word) } else { turkish_name(&word) };
            let constant = |w: &str| CONSTANTS.iter().any(|(t, e)| upper_tr(w) == *t || w.eq_ignore_ascii_case(e));
            match renamed {
                Some(name) if call || constant(&word) => out.push_str(name),
                _ => out.push_str(&word),
            }
            continue;
        }
        let between_digits = i > 0 && digit(i - 1) && digit(i + 1);
        match (c, to_english) {
            (';', true) => out.push(','),
            (',', true) if between_digits => out.push('.'),
            (',', false) => out.push(';'),
            ('.', false) if between_digits => out.push(','),
            _ => out.push(c),
        }
        i += 1;
    }
    out
}

/// The Turkish alphabet, for sorting: ç after c, ğ after g, ı before i, ö after o, ş after s,
/// ü after u.
const ALPHABET: &str = "abcçdefgğhıijklmnoöprsştuüvwxyz";

/// A sort key that orders text as a Turkish reader expects (case ignored).
pub fn collation_key(text: &str) -> Vec<u32> {
    text.chars()
        .flat_map(|c| match c {
            'I' => vec!['ı'],
            'İ' => vec!['i'],
            c => c.to_lowercase().collect(),
        })
        .map(|c| match ALPHABET.chars().position(|a| a == c) {
            // Letters after digits and punctuation, in alphabet order.
            Some(p) => 0x1_0000 + p as u32,
            None if c.is_alphabetic() => 0x2_0000 + c as u32,
            None => c as u32,
        })
        .collect()
}

/// A number the engine formatted ("1,250.50", "12.5%") with Turkish separators ("1.250,50").
pub fn number_display(text: &str) -> String {
    text.chars()
        .map(|c| match c {
            '.' => ',',
            ',' => '.',
            c => c,
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn numbers_typed_the_turkish_way() {
        assert_eq!(to_engine("1250,5"), "1250.5");
        assert_eq!(to_engine("1.250,75"), "1250.75");
        assert_eq!(to_engine("1.250.000"), "1250000");
        assert_eq!(to_engine("-12,5%"), "-12.5%");
        assert_eq!(to_engine("42"), "42");
        // The percent sign comes first in Turkish.
        assert_eq!(to_engine("%20"), "20%");
        assert_eq!(to_engine("%12,5"), "12.5%");
        assert_eq!(to_engine("-%5"), "-5%");
        assert_eq!(to_engine("%"), "%");
        assert_eq!(to_engine("%abc"), "%abc");
        // Dates are not numbers; typed day first, they go to the engine month first.
        assert_eq!(to_engine("31.10.2026"), "10/31/2026");
        assert_eq!(to_engine("1.2.3"), "'1.2.3");
        assert_eq!(to_engine("DOĞRU"), "TRUE");
        assert_eq!(to_engine("#yok"), "#N/A");
        assert_eq!(from_engine("#DIV/0!"), "#BÖL/0!");
        assert_eq!(to_engine("12.5"), "12.5");
        assert_eq!(to_engine("Ankara, Çankaya"), "Ankara, Çankaya");
        assert_eq!(from_engine("1250.5"), "1250,5");
        assert_eq!(from_engine("Merhaba. Nasılsın?"), "Merhaba. Nasılsın?");
    }

    #[test]
    fn formulas_typed_the_turkish_way() {
        assert_eq!(to_engine("=TOPLA(A1;A2)"), "=SUM(A1,A2)");
        assert_eq!(to_engine("=eğer(B2>1000,5;\"Yüksek; çok\";DOĞRU)"), "=IF(B2>1000.5,\"Yüksek; çok\",TRUE)");
        assert_eq!(to_engine("=DÜŞEYARA(A2;Sayfa2!A:B;2;YANLIŞ)"), "=VLOOKUP(A2,Sayfa2!A:B,2,FALSE)");
        assert_eq!(to_engine("=SUM(A1,A2)"), "=SUM(A1,A2)", "English still works");
        assert_eq!(from_engine("=IF(SUM(A1:A3)>2.5,\"a,b\",FALSE)"), "=EĞER(TOPLA(A1:A3)>2,5;\"a,b\";YANLIŞ)");
        // A cell named like a function is a reference, not a call.
        assert_eq!(to_engine("=AY1+1"), "=AY1+1");
    }

    #[test]
    fn sorts_in_turkish_alphabet_order() {
        let mut names = vec!["Zeynep", "şule", "Çiğdem", "cemil", "Işık", "İrem", "ılgın", "Ahmet", "Ömer", "osman"];
        names.sort_by_key(|n| collation_key(n));
        assert_eq!(names, ["Ahmet", "cemil", "Çiğdem", "ılgın", "Işık", "İrem", "osman", "Ömer", "şule", "Zeynep"]);
    }

    #[test]
    fn documents_every_function_in_turkish() {
        let docs = function_docs(true);
        assert!(docs.len() > 400, "{}", docs.len());
        let sum = docs.iter().find(|d| d.name == "TOPLA").unwrap();
        assert_eq!(sum.signature, "TOPLA(number1; [number2]; ...)");
        assert!(sum.description.starts_with("Sayıları toplar"));
        // Every function the engine lists has a Turkish description.
        let en = function_docs(false);
        let untranslated: Vec<&str> = gridcraft_functions::all()
            .iter()
            .filter(|f| !DESCRIPTIONS.iter().chain(crate::turkish_docs::MORE_DESCRIPTIONS).any(|(e, _)| *e == f.name))
            .map(|f| f.name)
            .collect();
        assert!(untranslated.is_empty(), "{untranslated:?}");
        assert!(en.iter().any(|d| d.name == "BESSELJ"));
        assert_eq!(sum.category, "Matematik");
        // The common ones come first.
        assert!(docs.iter().position(|d| d.name == "DÜŞEYARA").unwrap() < docs.iter().position(|d| d.name == "BESSELJ").unwrap());
        // Every Turkish name is a function the engine knows, and is typed back to it.
        for (tr, en) in NAMES {
            assert!(gridcraft_engine::calc::is_known_function(en), "{en}");
            assert_eq!(to_engine(&format!("={tr}(1)")), format!("={en}(1)"));
        }
        let en = function_docs(false);
        assert!(en.iter().any(|d| d.name == "VLOOKUP" && d.signature.contains(", ")));
        // So are the functions the evaluator implements itself.
        assert!(docs.iter().filter(|d| d.category.is_empty()).all(|d| !d.description.is_empty()), "special function without a description");
        assert!(docs.iter().any(|d| d.name == "ALTTOPLAM" && d.description.contains("ara toplam")));
        // A Turkish name never stands for a different English function, and each is listed once.
        for (tr, en) in NAMES {
            assert!(tr == en || !gridcraft_engine::calc::is_known_function(tr), "{tr} is also an English function");
            assert_eq!(NAMES.iter().filter(|(t, _)| t == tr).count(), 1, "{tr}");
            assert_eq!(NAMES.iter().filter(|(_, e)| e == en).count(), 1, "{en}");
        }
        // Error names both ways.
        for (tr, en) in ERRORS {
            assert_eq!(to_engine(&format!("=EĞERHATA(1/0;{tr})")), format!("=IFERROR(1/0,{en})"));
            assert_eq!(from_engine(&format!("=IFERROR(1/0,{en})")), format!("=EĞERHATA(1/0;{tr})"));
        }
    }

    #[test]
    fn offers_function_names_in_alphabet_order() {
        let tr = function_names(true);
        assert!(tr.iter().position(|n| *n == "ÇARPIM") > tr.iter().position(|n| *n == "BUL"));
        assert!(tr.contains(&"DÜŞEYARA") && !tr.contains(&"VLOOKUP"));
        assert!(function_names(false).contains(&"VLOOKUP"));
    }

    #[test]
    fn shown_numbers_swap_separators() {
        assert_eq!(number_display("1,250.50"), "1.250,50");
        assert_eq!(number_display("12.5%"), "12,5%");
    }
}
