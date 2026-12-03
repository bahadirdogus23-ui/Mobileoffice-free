//! The table the caret is in, read out as cell texts and merged areas for a spreadsheet
//! ("Tabloyu Excel'e aktar", docs/VIZYON.md #10). Reading only: the document is not changed.

use wordcraft_doc::props::VMerge;
use wordcraft_doc::{Block, Blocks, Document, Pos, Table};

/// A table as a grid: `rows`×`cols` texts row by row (the cells a merged area covers are
/// empty) and its merged areas `[row, col, rows, cols]`.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct TableCells {
    pub rows: u32,
    pub cols: u32,
    pub cells: Vec<String>,
    pub merges: Vec<[u32; 4]>,
}

/// The innermost table holding `at`, as a grid.
pub fn table_at(doc: &Document, at: &Pos) -> Option<TableCells> {
    let (path, _, _) = at.path.cell()?;
    doc.table(at.story, &path).map(grid)
}

/// `t`'s cells placed on its column grid: a cell spanning columns or starting a vertical merge
/// is one merged area; the text of a cell is its paragraphs, one per line (nested tables' cells
/// one after another).
pub fn grid(t: &Table) -> TableCells {
    let rows = t.rows.len();
    let cols = t.cols();
    let mut cells = vec![String::new(); rows * cols];
    let mut merges = Vec::new();
    for (r, row) in t.rows.iter().enumerate() {
        for (i, cell) in row.cells.iter().enumerate() {
            if cell.props.vmerge == VMerge::Continue {
                continue;
            }
            let g = t.grid_col(r, i);
            if g >= cols {
                continue;
            }
            let span = cell.span().min(cols - g);
            let down = if cell.props.vmerge == VMerge::Restart { t.vertical_extent(r, i).map_or(1, |(_, n)| n.max(1)) } else { 1 };
            let down = down.min(rows - r);
            cells[r * cols + g] = blocks_text(&cell.blocks);
            if span > 1 || down > 1 {
                merges.push([r as u32, g as u32, down as u32, span as u32]);
            }
        }
    }
    TableCells { rows: rows as u32, cols: cols as u32, cells, merges }
}

fn blocks_text(blocks: &Blocks) -> String {
    let mut lines: Vec<String> = Vec::new();
    for b in blocks {
        match &**b {
            Block::Para(p) => lines.push(p.plain_text().replace(['\u{b}', '\u{c}'], "\n")),
            Block::Table(inner) => {
                let words: Vec<String> =
                    inner.rows.iter().flat_map(|row| row.cells.iter().map(|c| blocks_text(&c.blocks))).filter(|s| !s.is_empty()).collect();
                lines.push(words.join(" "));
            }
        }
    }
    while lines.last().is_some_and(String::is_empty) {
        lines.pop();
    }
    lines.join("\n").trim().to_string()
}
