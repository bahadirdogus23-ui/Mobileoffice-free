package org.mobileofficefree.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/*
 * The spreadsheet's data tools: Sort, the filter's conditions, Find's options, Paste Special,
 * Series, Data Validation, the conditional formatting rules, defined names, and what an error in a
 * cell means. Every change goes through a GridCraft command (SheetViewModel); the choices become
 * command parameters in SheetDataLogic.kt.
 */

/** A row of choices with a title over it (as the PDF setup sheet shows them). */
@Composable
private fun ChoiceRow(title: String, chips: @Composable () -> Unit) {
    Text(title, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
}

@Composable
private fun Pick(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

@Composable
private fun SwitchRow(title: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = on, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.weight(1f))
        Switch(on, onCheckedChange = null)
    }
}

/** A button that opens a menu of [options]; shows the chosen one. */
@Composable
private fun <T> MenuPicker(label: String, chosen: T, options: List<T>, name: @Composable (T) -> String, onPick: (T) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.described(label + ": " + name(chosen))) {
            Text(name(chosen), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (o in options) {
                BadoMenuItem(name(o), checked = o == chosen, onClick = {
                    open = false
                    onPick(o)
                })
            }
        }
    }
}

// ------------------------------------------------------------------------------------------ Sort

/** Excel's Sort dialog: the table around the cell (or the selected block), headings, several levels. */
@Composable
internal fun SortDialog(vm: SheetViewModel, target: SortTarget) {
    val block = target.block
    var header by remember(target) { mutableStateOf(looksLikeHeader(target.firstRow, target.secondRow)) }
    val levels = remember(target) { mutableStateListOf(SortLevel(vm.sheetState?.selectedCol?.coerceIn(block.left, block.right) ?: block.left)) }
    val columnLabel: @Composable (Int) -> String = { col ->
        val heading = target.firstRow.getOrNull(col - block.left)?.trim().orEmpty()
        if (header && heading.isNotEmpty()) heading else stringResource(R.string.sort_column_n, columnName(col))
    }
    AlertDialog(
        onDismissRequest = vm::closeSort,
        title = { Text(stringResource(R.string.sort_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.sort_range, block.a1), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                SwitchRow(stringResource(R.string.sort_header), header) { header = it }
                for ((i, level) in levels.withIndex()) {
                    Text(
                        stringResource(if (i == 0) R.string.sort_first_by else R.string.sort_then_by),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MenuPicker(
                            stringResource(R.string.sort_column),
                            level.col,
                            block.columns.toList(),
                            name = { columnLabel(it) },
                            onPick = { levels[i] = level.copy(col = it) },
                            modifier = Modifier.weight(1f),
                        )
                        if (levels.size > 1) {
                            BadoIconButton(BadoIcons.Close, stringResource(R.string.sort_remove_level), onClick = { levels.removeAt(i) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pick(stringResource(R.string.sort_ascending), !level.descending) { levels[i] = level.copy(descending = false) }
                        Pick(stringResource(R.string.sort_descending), level.descending) { levels[i] = level.copy(descending = true) }
                    }
                }
                if (levels.size < minOf(32, block.right - block.left + 1)) {
                    TextButton(onClick = {
                        val used = levels.map { it.col }.toSet()
                        levels.add(SortLevel(block.columns.firstOrNull { it !in used } ?: block.left))
                    }) { Text(stringResource(R.string.sort_add_level)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.applySort(levels.toList(), header) }) { Text(stringResource(R.string.sort_apply)) } },
        dismissButton = { TextButton(onClick = vm::closeSort) { Text(stringResource(R.string.cancel)) } },
    )
}

// ---------------------------------------------------------------------------------------- Filter

@Composable
private fun filterOpName(op: FilterOp): String = stringResource(
    when (op) {
        FilterOp.EQUALS -> R.string.filter_op_equals
        FilterOp.NOT_EQUALS -> R.string.filter_op_not_equals
        FilterOp.CONTAINS -> R.string.filter_op_contains
        FilterOp.NOT_CONTAINS -> R.string.filter_op_not_contains
        FilterOp.BEGINS -> R.string.filter_op_begins
        FilterOp.ENDS -> R.string.filter_op_ends
        FilterOp.GREATER -> R.string.filter_op_greater
        FilterOp.GREATER_EQ -> R.string.filter_op_greater_eq
        FilterOp.LESS -> R.string.filter_op_less
        FilterOp.LESS_EQ -> R.string.filter_op_less_eq
        FilterOp.BETWEEN -> R.string.filter_op_between
        FilterOp.TOP -> R.string.filter_op_top
        FilterOp.BOTTOM -> R.string.filter_op_bottom
        FilterOp.ABOVE_AVERAGE -> R.string.filter_op_above_average
        FilterOp.BELOW_AVERAGE -> R.string.filter_op_below_average
    },
)

/** The filter's condition: a comparison, a range, the top or bottom N, above or below average. */
@Composable
internal fun FilterConditionPane(vm: SheetViewModel) {
    var op by remember { mutableStateOf(FilterOp.GREATER) }
    var value by remember { mutableStateOf("") }
    var value2 by remember { mutableStateOf("") }
    var count by remember { mutableStateOf("10") }
    var percent by remember { mutableStateOf(false) }
    val rule = filterRuleJson(op, value, value2, count.toIntOrNull() ?: 0, percent)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MenuPicker(stringResource(R.string.filter_condition), op, FilterOp.entries, name = { filterOpName(it) }, onPick = { op = it })
        if (op.needsValue) {
            OutlinedTextField(
                value = value, onValueChange = { value = it }, singleLine = true,
                label = { Text(stringResource(if (op.needsSecond) R.string.filter_from else R.string.cf_value)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (op.needsSecond) {
            OutlinedTextField(
                value = value2, onValueChange = { value2 = it }, singleLine = true,
                label = { Text(stringResource(R.string.filter_to)) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (op.needsCount) {
            OutlinedTextField(
                value = count, onValueChange = { t -> count = t.filter { it.isDigit() }.take(6) }, singleLine = true,
                label = { Text(stringResource(R.string.filter_count)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            SwitchRow(stringResource(R.string.filter_percent), percent) { percent = it }
        }
        if (op == FilterOp.EQUALS || op == FilterOp.NOT_EQUALS) {
            Text(stringResource(R.string.filter_wildcard_hint), style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vm.hasFilter) OutlinedButton(onClick = vm::removeFilter) { Text(stringResource(R.string.filter_remove)) }
            Spacer(Modifier.weight(1f))
            androidx.compose.material3.Button(onClick = { rule?.let(vm::applyFilterRule) }, enabled = rule != null) { Text(stringResource(R.string.apply)) }
        }
    }
}

// ------------------------------------------------------------------------------------------ Find

/** Find's options: case, whole cell, formulas or values, this sheet or the whole workbook. */
@Composable
internal fun FindOptionsRow(vm: SheetViewModel, onChanged: () -> Unit) {
    val o = vm.findOptions
    val set: (org.mobileofficefree.engine.SheetFindOptions) -> Unit = {
        vm.findOptions = it
        onChanged()
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Pick(stringResource(R.string.find_match_case), o.matchCase) { set(o.copy(matchCase = !o.matchCase)) }
        Pick(stringResource(R.string.find_whole_cell), o.wholeCell) { set(o.copy(wholeCell = !o.wholeCell)) }
        Pick(stringResource(R.string.find_in_formulas), o.formulas) { set(o.copy(formulas = !o.formulas)) }
        Pick(stringResource(R.string.find_this_sheet), !o.workbook) { set(o.copy(workbook = !o.workbook)) }
    }
}

// ------------------------------------------------------------------------------- Paste Special

@Composable
private fun pasteName(what: PasteWhat): String = stringResource(
    when (what) {
        PasteWhat.ALL -> R.string.paste_all
        PasteWhat.VALUES -> R.string.paste_values
        PasteWhat.FORMULAS -> R.string.paste_formulas
        PasteWhat.FORMATS -> R.string.paste_formats
        PasteWhat.VALUES_AND_NUMBER_FORMATS -> R.string.paste_values_number_formats
        PasteWhat.ALL_EXCEPT_BORDERS -> R.string.paste_all_except_borders
        PasteWhat.COLUMN_WIDTHS -> R.string.paste_column_widths
    },
)

/** Excel's Paste Special: what to paste, transposed or not, skipping blanks or not. */
@Composable
internal fun PasteSpecialDialog(vm: SheetViewModel, onDismiss: () -> Unit) {
    var what by remember { mutableStateOf(PasteWhat.VALUES) }
    var transpose by remember { mutableStateOf(false) }
    var skipBlanks by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.paste_special)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for (w in PasteWhat.entries) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(value = what == w, role = Role.RadioButton) { what = w },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(selected = what == w, onClick = null)
                        Text(pasteName(w), Modifier.padding(start = 8.dp))
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                SwitchRow(stringResource(R.string.paste_transpose), transpose) { transpose = it }
                SwitchRow(stringResource(R.string.paste_skip_blanks), skipBlanks) { skipBlanks = it }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                vm.pasteSpecial(pasteSpecialJson(what, transpose, skipBlanks))
            }) { Text(stringResource(R.string.paste)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// ---------------------------------------------------------------------------------------- Series

/** Excel's Series: linear, growth or dates, by a step, up to a stop value. */
@Composable
internal fun SeriesDialog(vm: SheetViewModel, onDismiss: () -> Unit) {
    var form by remember { mutableStateOf(SeriesForm()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.series_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.series_hint), style = MaterialTheme.typography.bodySmall)
                ChoiceRow(stringResource(R.string.series_direction)) {
                    Pick(stringResource(R.string.series_down), form.direction == "columns") { form = form.copy(direction = "columns") }
                    Pick(stringResource(R.string.series_across), form.direction == "rows") { form = form.copy(direction = "rows") }
                }
                ChoiceRow(stringResource(R.string.series_type)) {
                    for ((type, label) in listOf("linear" to R.string.series_linear, "growth" to R.string.series_growth, "date" to R.string.series_date)) {
                        Pick(stringResource(label), form.type == type) { form = form.copy(type = type) }
                    }
                }
                if (form.type == "date") {
                    ChoiceRow(stringResource(R.string.series_unit)) {
                        for ((unit, label) in listOf("day" to R.string.series_day, "weekday" to R.string.series_weekday, "month" to R.string.series_month, "year" to R.string.series_year)) {
                            Pick(stringResource(label), form.unit == unit) { form = form.copy(unit = unit) }
                        }
                    }
                }
                OutlinedTextField(
                    value = form.step, onValueChange = { form = form.copy(step = it) }, singleLine = true,
                    label = { Text(stringResource(R.string.series_step)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                )
                OutlinedTextField(
                    value = form.stop, onValueChange = { form = form.copy(stop = it) }, singleLine = true,
                    label = { Text(stringResource(R.string.series_stop)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                vm.fillSeries(form)
            }, enabled = form.step.isNotBlank()) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// ------------------------------------------------------------------------------- Data Validation

@Composable
private fun validationKindName(kind: String): String = stringResource(
    when (kind) {
        "whole" -> R.string.validation_whole
        "decimal" -> R.string.validation_decimal
        "list" -> R.string.validation_list
        "date" -> R.string.validation_date
        "time" -> R.string.validation_time
        "textLength" -> R.string.validation_text_length
        "custom" -> R.string.validation_custom
        else -> R.string.validation_any
    },
)

@Composable
private fun validationOperatorName(op: String): String = stringResource(
    when (op) {
        "between" -> R.string.validation_between
        "notBetween" -> R.string.validation_not_between
        "equal" -> R.string.validation_equal
        "notEqual" -> R.string.validation_not_equal
        "greater" -> R.string.validation_greater
        "less" -> R.string.validation_less
        "greaterOrEqual" -> R.string.validation_greater_eq
        else -> R.string.validation_less_eq
    },
)

/** The rule read from a cell, in the dialog's terms. */
private fun formOf(rule: org.mobileofficefree.engine.SheetValidationRule?): ValidationForm = if (rule == null) {
    ValidationForm()
} else {
    ValidationForm(
        kind = rule.kind,
        operator = rule.operator.ifEmpty { "between" },
        formula1 = rule.formula1,
        formula2 = rule.formula2,
        ignoreBlank = rule.ignoreBlank,
        inputTitle = rule.inputTitle,
        inputMessage = rule.inputMessage,
        errorStyle = rule.errorStyle.ifEmpty { "stop" },
        errorTitle = rule.errorTitle,
        errorMessage = rule.errorMessage,
    )
}

/** Excel's Data Validation: what a cell accepts, the note shown on it and what a wrong value meets. */
@Composable
internal fun ValidationDialog(vm: SheetViewModel, dialog: ValidationTarget) {
    var form by remember(dialog) { mutableStateOf(formOf(dialog.rule)) }
    AlertDialog(
        onDismissRequest = vm::closeValidation,
        title = { Text(stringResource(R.string.validation_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(dialog.range, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                ChoiceRow(stringResource(R.string.validation_allow)) {
                    for (k in ValidationForm.KINDS) Pick(validationKindName(k), form.kind == k) { form = form.copy(kind = k) }
                }
                if (form.compares) {
                    ChoiceRow(stringResource(R.string.validation_data)) {
                        for (op in ValidationForm.OPERATORS) Pick(validationOperatorName(op), form.operator == op) { form = form.copy(operator = op) }
                    }
                }
                if (form.kind != "any") {
                    val first = when {
                        form.kind == "list" -> R.string.validation_source
                        form.kind == "custom" -> R.string.validation_formula
                        form.needsSecond -> R.string.validation_minimum
                        else -> R.string.cf_value
                    }
                    OutlinedTextField(
                        value = form.formula1, onValueChange = { form = form.copy(formula1 = it) },
                        label = { Text(stringResource(first)) },
                        supportingText = when (form.kind) {
                            "list" -> { { Text(stringResource(R.string.validation_source_hint)) } }
                            "date" -> { { Text(stringResource(R.string.validation_date_hint)) } }
                            else -> null
                        },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                    if (form.needsSecond) {
                        OutlinedTextField(
                            value = form.formula2, onValueChange = { form = form.copy(formula2 = it) }, singleLine = true,
                            label = { Text(stringResource(R.string.validation_maximum)) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                SwitchRow(stringResource(R.string.validation_ignore_blank), form.ignoreBlank) { form = form.copy(ignoreBlank = it) }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text(stringResource(R.string.validation_input_message), style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = form.inputTitle, onValueChange = { form = form.copy(inputTitle = it.take(32)) }, singleLine = true,
                    label = { Text(stringResource(R.string.validation_message_title)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = form.inputMessage, onValueChange = { form = form.copy(inputMessage = it.take(255)) },
                    label = { Text(stringResource(R.string.validation_message_text)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                ChoiceRow(stringResource(R.string.validation_error_alert)) {
                    for ((style, label) in listOf("stop" to R.string.validation_stop, "warning" to R.string.validation_warning, "information" to R.string.validation_information)) {
                        Pick(stringResource(label), form.errorStyle == style) { form = form.copy(errorStyle = style) }
                    }
                }
                OutlinedTextField(
                    value = form.errorTitle, onValueChange = { form = form.copy(errorTitle = it.take(32)) }, singleLine = true,
                    label = { Text(stringResource(R.string.validation_message_title)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = form.errorMessage, onValueChange = { form = form.copy(errorMessage = it.take(255)) },
                    label = { Text(stringResource(R.string.validation_message_text)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (dialog.rule != null) {
                    TextButton(onClick = vm::clearValidation) { Text(stringResource(R.string.validation_clear)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.applyValidation(form) }, enabled = form.complete) { Text(stringResource(R.string.apply)) } },
        dismissButton = { TextButton(onClick = vm::closeValidation) { Text(stringResource(R.string.cancel)) } },
    )
}

// ------------------------------------------------------------------- Conditional formatting rules

@Composable
private fun cfKindName(kind: CfKind): String = stringResource(
    when (kind) {
        CfKind.GREATER -> R.string.cf_kind_greater
        CfKind.LESS -> R.string.cf_kind_less
        CfKind.BETWEEN -> R.string.cf_kind_between
        CfKind.EQUAL -> R.string.cf_kind_equal
        CfKind.CONTAINS -> R.string.cf_kind_contains
        CfKind.DUPLICATE -> R.string.cf_kind_duplicate
        CfKind.UNIQUE -> R.string.cf_kind_unique
        CfKind.TOP -> R.string.cf_kind_top
        CfKind.BOTTOM -> R.string.cf_kind_bottom
        CfKind.ABOVE_AVERAGE -> R.string.cf_kind_above_average
        CfKind.BELOW_AVERAGE -> R.string.cf_kind_below_average
        CfKind.BLANKS -> R.string.cf_kind_blanks
        CfKind.ERRORS -> R.string.cf_kind_errors
        CfKind.COLOR_SCALE -> R.string.cf_color_scale
        CfKind.DATA_BAR -> R.string.cf_data_bars
    },
)

@Composable
private fun cfPresetName(preset: String): String = stringResource(
    when (preset) {
        "yellowFillDarkYellowText" -> R.string.cf_preset_yellow
        "greenFillDarkGreenText" -> R.string.cf_preset_green
        "lightRedFill" -> R.string.cf_preset_light_red_fill
        "redText" -> R.string.cf_preset_red_text
        "redBorder" -> R.string.cf_preset_red_border
        else -> R.string.cf_preset_red
    },
)

/** A rule as the list says it ("Şundan büyük: 10"); the engine's kind for rules the form does not make. */
@Composable
private fun cfRuleLabel(rule: CfRuleInfo): String {
    val kind = CfKind.of(rule)
    val name = kind?.let { cfKindName(it) } ?: when (rule.kind) {
        "IconSet" -> stringResource(R.string.cf_icons)
        "Expression" -> stringResource(R.string.cf_kind_formula)
        else -> rule.kind
    }
    val values = when (kind) {
        CfKind.TOP, CfKind.BOTTOM -> rule.values.drop(1)
        CfKind.ABOVE_AVERAGE, CfKind.BELOW_AVERAGE -> emptyList()
        else -> rule.values
    }
    return if (values.isEmpty()) name else name + ": " + values.joinToString(" – ")
}

/** The shown sheet's conditional formatting rules: add, change, delete, and their order (the first wins). */
@Composable
internal fun CfRulesDialog(vm: SheetViewModel, rules: List<CfRuleInfo>) {
    var editing by remember { mutableStateOf<CfRuleInfo?>(null) }
    var adding by remember { mutableStateOf(false) }
    val state = vm.sheetState
    val selection = state?.let { s -> selectionBounds(s).let { SheetBlock(it[0], it[1], it[2], it[3]) } }
    var onlyHere by remember { mutableStateOf(false) }
    val shown = if (onlyHere && selection != null) rules.filter { it.touches(selection) } else rules
    AlertDialog(
        onDismissRequest = vm::closeCfRules,
        title = { Text(stringResource(R.string.cf_rules_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (selection != null) {
                    SwitchRow(stringResource(R.string.cf_rules_only_selection), onlyHere) { onlyHere = it }
                }
                if (shown.isEmpty()) {
                    Text(stringResource(R.string.cf_rules_none), modifier = Modifier.padding(vertical = 12.dp))
                }
                for (rule in shown) {
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                        Text(cfRuleLabel(rule), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(rule.ranges.joinToString(", "), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BadoIconButton(BadoIcons.ArrowUp, stringResource(R.string.cf_rule_up), onClick = { vm.moveCfRule(rule.index, up = true) }, enabled = rule.index > 0)
                            BadoIconButton(BadoIcons.ArrowDown, stringResource(R.string.cf_rule_down), onClick = { vm.moveCfRule(rule.index, up = false) }, enabled = rule.index < rules.size - 1)
                            if (CfKind.of(rule) != null) {
                                BadoIconButton(BadoIcons.Edit, stringResource(R.string.cf_rule_edit), onClick = { editing = rule })
                            }
                            BadoIconButton(BadoIcons.Trash, stringResource(R.string.cf_rule_delete), onClick = { vm.deleteCfRule(rule.index) })
                        }
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = { adding = true }) { Text(stringResource(R.string.cf_rule_new)) } },
        dismissButton = { TextButton(onClick = vm::closeCfRules) { Text(stringResource(R.string.close)) } },
    )
    if (adding || editing != null) {
        CfRuleDialog(
            vm = vm,
            rule = editing,
            onDismiss = {
                adding = false
                editing = null
            },
        )
    }
}

/** One rule's form: what it looks for and how matching cells look. */
@Composable
private fun CfRuleDialog(vm: SheetViewModel, rule: CfRuleInfo?, onDismiss: () -> Unit) {
    val start = rule?.let { CfKind.of(it) } ?: CfKind.GREATER
    var kind by remember(rule) { mutableStateOf(start) }
    val isRank = start == CfKind.TOP || start == CfKind.BOTTOM
    var value by remember(rule) { mutableStateOf(if (rule != null && !isRank) rule.values.getOrElse(0) { "" }.removeSurrounding("\"") else "") }
    var value2 by remember(rule) { mutableStateOf(rule?.values?.getOrNull(1)?.takeIf { !isRank }.orEmpty()) }
    var count by remember(rule) { mutableStateOf(if (rule != null && isRank) rule.values.getOrElse(1) { "10" } else "10") }
    var preset by remember(rule) { mutableStateOf(CF_PRESETS[0]) }
    val ready = cfRuleJson(kind, value, value2, count.toIntOrNull() ?: 0, preset) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (rule == null) R.string.cf_rule_new else R.string.cf_rule_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    rule?.ranges?.joinToString(", ") ?: vm.sheetState?.let { formatRange(it) }.orEmpty(),
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodyMedium,
                )
                MenuPicker(stringResource(R.string.cf_rule_kind), kind, CfKind.entries, name = { cfKindName(it) }, onPick = { kind = it }, modifier = Modifier.padding(top = 8.dp))
                if (kind.needsValue) {
                    OutlinedTextField(
                        value = value, onValueChange = { value = it }, singleLine = true,
                        label = { Text(stringResource(if (kind.needsSecond) R.string.filter_from else R.string.cf_value)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (kind.needsSecond) {
                    OutlinedTextField(
                        value = value2, onValueChange = { value2 = it }, singleLine = true,
                        label = { Text(stringResource(R.string.filter_to)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (kind.needsCount) {
                    OutlinedTextField(
                        value = count, onValueChange = { t -> count = t.filter { it.isDigit() }.take(4) }, singleLine = true,
                        label = { Text(stringResource(R.string.filter_count)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (kind.styled) {
                    Text(stringResource(R.string.cf_rule_look), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    for (p in CF_PRESETS) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 44.dp).toggleable(value = preset == p, role = Role.RadioButton) { preset = p },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.material3.RadioButton(selected = preset == p, onClick = null)
                            Text(cfPresetName(p), Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                vm.saveCfRule(kind, value, value2, count.toIntOrNull() ?: 10, preset, rule)
            }, enabled = ready) { Text(stringResource(R.string.apply)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// ---------------------------------------------------------------------------------- Defined names

/** Excel's Name Manager, short: name the selection, and the workbook's names to go to or delete. */
@Composable
internal fun NamesDialog(vm: SheetViewModel, names: List<DefinedName>) {
    var name by remember { mutableStateOf("") }
    var sheetOnly by remember { mutableStateOf(false) }
    val trimmed = name.trim()
    val taken = names.any { it.name.equals(trimmed, ignoreCase = true) && (it.scope == "Workbook") == !sheetOnly }
    val valid = validDefinedName(trimmed) && !taken
    val here = vm.sheetState?.let { formatRange(it) }.orEmpty()
    AlertDialog(
        onDismissRequest = vm::closeNames,
        title = { Text(stringResource(R.string.names_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.names_define, here), style = MaterialTheme.typography.labelLarge)
                OutlinedTextField(
                    value = name, onValueChange = { name = it.take(255) }, singleLine = true,
                    isError = trimmed.isNotEmpty() && !valid,
                    supportingText = {
                        Text(
                            stringResource(
                                when {
                                    taken -> R.string.names_taken
                                    trimmed.isNotEmpty() && !valid -> R.string.names_invalid
                                    else -> R.string.names_hint
                                },
                            ),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                SwitchRow(stringResource(R.string.names_sheet_only), sheetOnly) { sheetOnly = it }
                TextButton(onClick = {
                    vm.defineName(trimmed, sheetOnly)
                    name = ""
                }, enabled = valid) { Text(stringResource(R.string.names_add)) }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                if (names.isEmpty()) {
                    Text(stringResource(R.string.names_none), modifier = Modifier.padding(vertical = 8.dp))
                }
                for (n in names) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(n.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val scope = if (n.scope == "Workbook") stringResource(R.string.names_workbook) else n.scope
                            Text(n.refersTo + " · " + scope, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (nameTarget(n.refersTo) != null) {
                            BadoIconButton(BadoIcons.Select, stringResource(R.string.names_go, n.name), onClick = {
                                if (vm.goToName(n)) vm.closeNames()
                            })
                        }
                        BadoIconButton(BadoIcons.Trash, stringResource(R.string.names_delete, n.name), onClick = { vm.deleteName(n) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = vm::closeNames) { Text(stringResource(R.string.close)) } },
    )
}

// ------------------------------------------------------------------ What the selected cell says

@Composable
private fun errorExplanation(kind: FormulaError): String = stringResource(
    when (kind) {
        FormulaError.DIV0 -> R.string.error_div0
        FormulaError.NA -> R.string.error_na
        FormulaError.NAME -> R.string.error_name
        FormulaError.REF -> R.string.error_ref
        FormulaError.VALUE -> R.string.error_value
        FormulaError.NUM -> R.string.error_num
        FormulaError.NULL -> R.string.error_null
        FormulaError.SPILL -> R.string.error_spill
        FormulaError.CALC -> R.string.error_calc
        FormulaError.CIRC -> R.string.error_circ
        FormulaError.OTHER -> R.string.error_other
    },
)

/** The formula bar's sign for a cell showing an error; a tap says what the error means. */
@Composable
internal fun CellErrorButton(code: String, turkish: Boolean) {
    val kind = formulaError(code) ?: return
    val shown = if (turkish) turkishErrorName(code) else code
    var open by remember { mutableStateOf(false) }
    Box {
        BadoIconButton(BadoIcons.Help, stringResource(R.string.a11y_cell_error, shown), onClick = { open = true }, tint = MaterialTheme.colorScheme.error)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Column(Modifier.widthIn(max = 320.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(if (shown != code) "$shown ($code)" else code, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                Text(errorExplanation(kind), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

/** The selected cell's input message (Data Validation), as Excel shows it beside the cell. */
@Composable
internal fun InputMessageButton(title: String, message: String) {
    if (title.isBlank() && message.isBlank()) return
    var open by remember { mutableStateOf(false) }
    val all = listOf(title, message).filter { it.isNotBlank() }.joinToString(": ")
    Box {
        BadoIconButton(BadoIcons.Info, stringResource(R.string.a11y_cell_input_message, all), onClick = { open = true }, tonal = true)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Column(Modifier.widthIn(max = 320.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
                if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleSmall)
                if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** A value list's search ignores case, accents and the dotted and dotless i (as Find does). */
internal fun filterLabelMatches(label: String, query: String): Boolean =
    query.isBlank() || label.searchFold().contains(query.trim().searchFold())

/** The tick list of a filter and its condition, as two choices at the top of the filter sheet. */
@Composable
internal fun FilterModeChips(condition: Boolean, onCondition: (Boolean) -> Unit) {
    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pick(stringResource(R.string.filter_by_values), !condition) { onCondition(false) }
        Pick(stringResource(R.string.filter_by_condition), condition) { onCondition(true) }
    }
}

/** A checkbox row (used by the value list). */
@Composable
internal fun TickRow(label: String, ticked: Boolean, onTick: (Boolean) -> Unit, trailing: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = ticked, role = Role.Checkbox, onValueChange = onTick), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = ticked, onCheckedChange = null)
        Text(label, modifier = Modifier.weight(1f).padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(trailing, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
