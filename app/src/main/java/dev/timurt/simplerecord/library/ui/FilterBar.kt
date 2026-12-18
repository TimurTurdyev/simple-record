package dev.timurt.simplerecord.library.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.ui.SEP
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.library.data.CallFilter
import dev.timurt.simplerecord.library.data.DateInput
import dev.timurt.simplerecord.library.data.Period
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun FilterBar(filter: CallFilter, months: List<Pair<YearMonth, Int>>, onChange: (CallFilter) -> Unit, modifier: Modifier = Modifier) {
    var sheet by remember { mutableStateOf(false) }
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // One chip for everything else; its label says what is on, so the sheet is only for changing it.
        val summary = filterSummary(filter)
        FilterChip(
            selected = summary.isNotEmpty(),
            onClick = { sheet = true },
            label = {
                Text(
                    summary.ifEmpty { stringResource(R.string.filter_filters) },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 220.dp),
                )
            },
            trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, null, Modifier.size(18.dp)) },
        )
    }
    if (sheet) {
        FilterSheet(filter, months, onChange, onDismiss = { sheet = false })
    }
}

@Composable
private fun filterSummary(filter: CallFilter): String = listOfNotNull(
    filter.period.takeIf { it != Period.All }?.let { periodLabel(it) },
    filter.memos?.let { stringResource(if (it) R.string.direction_memo else R.string.filter_calls) },
    filter.direction?.let { stringResource(if (it == CallDirection.Incoming) R.string.filter_incoming else R.string.filter_outgoing) },
    stringResource(R.string.filter_with_text).takeIf { filter.transcribedOnly },
    stringResource(R.string.filter_starred).takeIf { filter.starredOnly },
    stringResource(R.string.filter_interrupted).takeIf { filter.interruptedOnly },
    stringResource(R.string.filter_spam).takeIf { filter.spamOnly },
).joinToString(", ")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(filter: CallFilter, months: List<Pair<YearMonth, Int>>, onChange: (CallFilter) -> Unit, onDismiss: () -> Unit) {
    var dates by remember { mutableStateOf(false) }
    val custom = filter.period is Period.Months || filter.period is Period.Days
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.filter_filters), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                if (filter.isActive) {
                    TextButton(onClick = { onChange(filter.copy(direction = null, period = Period.All, transcribedOnly = false, interruptedOnly = false, spamOnly = false, starredOnly = false, memos = null)) }) {
                        Text(stringResource(R.string.filter_reset))
                    }
                }
            }
            SectionTitle(stringResource(R.string.filter_period))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    Period.All, Period.Today, Period.Week, Period.Month,
                    Period.ThisMonth, Period.LastMonth, Period.ThreeMonths, Period.ThisYear,
                ).forEach { p -> FilterChip(selected = filter.period == p, onClick = { onChange(filter.copy(period = p)) }, label = { Text(periodLabel(p)) }) }
                FilterChip(
                    selected = custom,
                    onClick = { dates = true },
                    label = { Text(if (custom) periodLabel(filter.period) else stringResource(R.string.filter_other_dates)) },
                    trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, null, Modifier.size(18.dp)) },
                )
            }
            SectionTitle(stringResource(R.string.filter_show))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = filter.memos == false,
                    onClick = { onChange(filter.copy(memos = if (filter.memos == false) null else false)) },
                    label = { Text(stringResource(R.string.filter_calls)) },
                )
                FilterChip(
                    selected = filter.memos == true,
                    onClick = { onChange(filter.copy(memos = if (filter.memos == true) null else true)) },
                    label = { Text(stringResource(R.string.direction_memo)) },
                )
                DirectionChip(filter, CallDirection.Incoming, R.string.filter_incoming, onChange)
                DirectionChip(filter, CallDirection.Outgoing, R.string.filter_outgoing, onChange)
            }
            SectionTitle(stringResource(R.string.filter_only))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = filter.transcribedOnly,
                    onClick = { onChange(filter.copy(transcribedOnly = !filter.transcribedOnly)) },
                    label = { Text(stringResource(R.string.filter_with_text)) },
                )
                FilterChip(
                    selected = filter.starredOnly,
                    onClick = { onChange(filter.copy(starredOnly = !filter.starredOnly)) },
                    label = { Text(stringResource(R.string.filter_starred)) },
                )
                FilterChip(
                    selected = filter.interruptedOnly,
                    onClick = { onChange(filter.copy(interruptedOnly = !filter.interruptedOnly)) },
                    label = { Text(stringResource(R.string.filter_interrupted)) },
                )
                FilterChip(
                    selected = filter.spamOnly,
                    onClick = { onChange(filter.copy(spamOnly = !filter.spamOnly)) },
                    label = { Text(stringResource(R.string.filter_spam)) },
                )
            }
            Button(onClick = onDismiss, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text(stringResource(R.string.action_done)) }
        }
    }
    if (dates) {
        PeriodSheet(filter.period, months, onDismiss = { dates = false }) { onChange(filter.copy(period = it)) }
    }
}

@Composable
private fun DirectionChip(filter: CallFilter, direction: CallDirection, label: Int, onChange: (CallFilter) -> Unit) {
    FilterChip(
        selected = filter.direction == direction,
        onClick = { onChange(filter.copy(direction = if (filter.direction == direction) null else direction)) },
        label = { Text(stringResource(label)) },
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PeriodSheet(current: Period, months: List<Pair<YearMonth, Int>>, onDismiss: () -> Unit, onPick: (Period) -> Unit) {
    val pick = { p: Period ->
        onPick(p)
        onDismiss()
    }
    var range by remember { mutableStateOf((current as? Period.Months)?.let { it.from to it.to }) }
    // Set after the first month is tapped; the next tap closes the range.
    var anchor by remember { mutableStateOf<YearMonth?>(null) }
    val days = current as? Period.Days
    var fromText by remember { mutableStateOf(days?.from?.let(::toDigits).orEmpty()) }
    var toText by remember { mutableStateOf(days?.to?.let(::toDigits).orEmpty()) }
    val from = DateInput.parse(fromText, isEnd = false)
    val to = DateInput.parse(toText, isEnd = true)
    val typed = fromText.isNotEmpty() || toText.isNotEmpty()
    val typedValid = from != null && (toText.isEmpty() || to != null)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.filter_other_dates), style = MaterialTheme.typography.titleLarge)

            if (months.isNotEmpty()) {
                SectionTitle(stringResource(R.string.filter_by_months))
                months.groupBy { it.first.year }.forEach { (year, list) ->
                    Text(year.toString(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        list.forEach { (month, count) ->
                            val r = range
                            FilterChip(
                                selected = r != null && month in minOf(r.first, r.second)..maxOf(r.first, r.second),
                                onClick = {
                                    fromText = ""
                                    toText = ""
                                    val a = anchor
                                    if (a == null) {
                                        range = month to month
                                        anchor = month
                                    } else {
                                        range = a to month
                                        anchor = null
                                    }
                                },
                                label = { Text("${monthName(month)}$SEP$count") },
                            )
                        }
                    }
                }
                Text(stringResource(R.string.filter_months_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            SectionTitle(stringResource(R.string.filter_own_dates))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                DateField(stringResource(R.string.filter_from), fromText, isError = fromText.length >= 4 && from == null, Modifier.weight(1f)) {
                    fromText = it
                    range = null
                    anchor = null
                }
                DateField(stringResource(R.string.filter_to), toText, isError = toText.length >= 4 && to == null, Modifier.weight(1f)) {
                    toText = it
                    range = null
                    anchor = null
                }
            }
            Text(stringResource(R.string.filter_dates_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
                Button(
                    enabled = if (typed) typedValid else range != null,
                    onClick = {
                        val r = range
                        when {
                            typed && from != null -> pick(Period.Days(from, to ?: LocalDate.now()))
                            r != null -> pick(Period.Months(r.first, r.second))
                        }
                    },
                ) { Text(stringResource(R.string.action_apply)) }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun DateField(label: String, digits: String, isError: Boolean, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = digits,
        onValueChange = { onChange(it.filter(Char::isDigit).take(6)) },
        modifier = modifier,
        label = { Text(label) },
        placeholder = { Text(stringResource(R.string.filter_date_placeholder)) },
        isError = isError,
        singleLine = true,
        visualTransformation = DotsTransformation,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Next),
    )
}

/** Shows `010826` as `01.08.26` while the field keeps only digits. */
private object DotsTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val digits = text.text
        val dots = maxOf(0, (digits.length - 1) / 2)
        val mapping = object : OffsetMapping {
            override fun originalToTransformed(offset: Int) = offset + minOf(maxOf(0, (offset - 1) / 2), dots)
            override fun transformedToOriginal(offset: Int) = offset - minOf(offset / 3, dots)
        }
        return TransformedText(AnnotatedString(DateInput.format(digits)), mapping)
    }
}

private fun toDigits(day: LocalDate): String = day.format(DateTimeFormatter.ofPattern("ddMMyy"))

@Composable
private fun monthName(month: YearMonth): String {
    val locale = LocalConfiguration.current.locales[0]
    return month.format(DateTimeFormatter.ofPattern("LLL", locale)).trimEnd('.').replaceFirstChar { it.titlecase(locale) }
}

@Composable
private fun periodLabel(period: Period): String = when (period) {
    Period.All -> stringResource(R.string.filter_all_time)
    Period.Today -> stringResource(R.string.filter_today)
    Period.Week -> stringResource(R.string.filter_week)
    Period.Month -> stringResource(R.string.filter_month)
    Period.ThisMonth -> stringResource(R.string.filter_this_month)
    Period.LastMonth -> stringResource(R.string.filter_last_month)
    Period.ThreeMonths -> stringResource(R.string.filter_three_months)
    Period.ThisYear -> stringResource(R.string.filter_this_year)
    is Period.Months -> {
        val a = minOf(period.from, period.to)
        val b = maxOf(period.from, period.to)
        when {
            a == b -> "${monthName(a)} ${a.year}"
            a.year == b.year -> "${monthName(a)} - ${monthName(b)} ${b.year}"
            else -> "${monthName(a)} ${a.year} - ${monthName(b)} ${b.year}"
        }
    }
    is Period.Days -> {
        val thisYear = LocalDate.now().year
        val f = { d: LocalDate -> d.format(DateTimeFormatter.ofPattern(if (d.year == thisYear) "d.MM" else "d.MM.yy", Locale.ROOT)) }
        val a = minOf(period.from, period.to)
        val b = maxOf(period.from, period.to)
        if (a == b) f(a) else "${f(a)} - ${f(b)}"
    }
}
