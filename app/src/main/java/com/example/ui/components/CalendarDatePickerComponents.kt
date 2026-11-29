package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.domain.util.DateAndFormatUtils

/**
 * Reusable date entry field that automatically opens a themed Material 3 Calendar DatePickerDialog
 * whenever tapped — never summoning the soft keyboard or letting users mistype date strings.
 * Works consistently across all Android OEMs with explicit colors and zero tonal tint drift.
 */
@Composable
fun CalendarDateField(
    label: String,
    displayText: String,
    selectedEpochMs: Long?,
    onDateSelected: (Long) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Select date",
    preserveTimeOfDayFrom: Long? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onAccentColor: Color = MaterialTheme.colorScheme.onPrimary,
    containerColor: Color = Color.Transparent,
    dialogSurfaceColor: Color = MaterialTheme.colorScheme.surface,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    mutedColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    borderColor: Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
    cornerRadius: Int = 14,
    testTag: String? = null
) {
    var showCalendar by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(cornerRadius.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clip(shape)
            .semantics(mergeDescendants = true) {
                contentDescription = "$label: ${displayText.ifBlank { placeholder }}. Tap to open calendar."
            }
            .clickable(role = Role.Button) { showCalendar = true }
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        OutlinedTextField(
            value = displayText,
            onValueChange = {},
            readOnly = true,
            enabled = false,
            singleLine = true,
            label = {
                Text(
                    text = label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            placeholder = {
                Text(
                    text = placeholder,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            trailingIcon = {
                Icon(
                    imageVector = Icons.Rounded.CalendarMonth,
                    contentDescription = "Open calendar for $label",
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
            },
            shape = shape,
            colors = OutlinedTextFieldDefaults.colors(
                disabledTextColor = textColor,
                disabledContainerColor = containerColor,
                disabledBorderColor = borderColor,
                disabledLabelColor = mutedColor,
                disabledPlaceholderColor = mutedColor.copy(alpha = 0.75f),
                disabledTrailingIconColor = accentColor
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }

    if (showCalendar) {
        AppCalendarDatePickerDialog(
            initialLocalEpochMs = selectedEpochMs ?: System.currentTimeMillis(),
            preserveTimeOfDayFrom = preserveTimeOfDayFrom,
            surfaceColor = dialogSurfaceColor,
            textColor = textColor,
            mutedColor = mutedColor,
            accentColor = accentColor,
            onAccentColor = onAccentColor,
            onDismiss = { showCalendar = false },
            onDateSelected = { pickedLocalEpochMs ->
                showCalendar = false
                onDateSelected(pickedLocalEpochMs)
            }
        )
    }
}

/**
 * Explicitly themed Material 3 Calendar DatePickerDialog that renders identically across OEMs
 * (Samsung, Xiaomi, Vivo, Oppo, Pixel) with tonalElevation = 0.dp and exact surface/accent tokens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppCalendarDatePickerDialog(
    initialLocalEpochMs: Long,
    onDismiss: () -> Unit,
    onDateSelected: (Long) -> Unit,
    preserveTimeOfDayFrom: Long? = null,
    surfaceColor: Color = MaterialTheme.colorScheme.surface,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    mutedColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onAccentColor: Color = MaterialTheme.colorScheme.onPrimary
) {
    val initialUtcMillis = remember(initialLocalEpochMs) {
        DateAndFormatUtils.localEpochToUtcPickerMillis(initialLocalEpochMs)
    }
    val datePickerState = rememberDatePickerState(
        initialSelectedDateMillis = initialUtcMillis
    )

    val pickerColors = DatePickerDefaults.colors(
        containerColor = surfaceColor,
        titleContentColor = mutedColor,
        headlineContentColor = textColor,
        weekdayContentColor = mutedColor,
        subheadContentColor = mutedColor,
        navigationContentColor = textColor,
        yearContentColor = textColor,
        currentYearContentColor = accentColor,
        selectedYearContentColor = onAccentColor,
        selectedYearContainerColor = accentColor,
        dayContentColor = textColor,
        disabledDayContentColor = mutedColor.copy(alpha = 0.38f),
        selectedDayContentColor = onAccentColor,
        selectedDayContainerColor = accentColor,
        todayContentColor = accentColor,
        todayDateBorderColor = accentColor,
        dividerColor = mutedColor.copy(alpha = 0.22f)
    )

    DatePickerDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 0.dp,
        colors = pickerColors,
        confirmButton = {
            TextButton(
                onClick = {
                    val chosenUtc = datePickerState.selectedDateMillis ?: initialUtcMillis
                    val localMs = DateAndFormatUtils.utcPickerMillisToLocalEpoch(
                        utcMillis = chosenUtc,
                        preserveTimeOfDayFrom = preserveTimeOfDayFrom
                    )
                    onDateSelected(localMs)
                },
                modifier = Modifier.testTag("calendar_picker_confirm_button")
            ) {
                Text(
                    text = "Select",
                    color = accentColor,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = {
                        val todayLocal = DateAndFormatUtils.utcPickerMillisToLocalEpoch(
                            utcMillis = DateAndFormatUtils.localEpochToUtcPickerMillis(System.currentTimeMillis()),
                            preserveTimeOfDayFrom = preserveTimeOfDayFrom
                        )
                        onDateSelected(todayLocal)
                    },
                    modifier = Modifier.testTag("calendar_picker_today_button")
                ) {
                    Text(
                        text = "Today",
                        color = mutedColor,
                        fontWeight = FontWeight.Medium
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("calendar_picker_cancel_button")
                ) {
                    Text(
                        text = "Cancel",
                        color = mutedColor
                    )
                }
            }
        }
    ) {
        DatePicker(
            state = datePickerState,
            colors = pickerColors,
            showModeToggle = true
        )
    }
}

/**
 * Consistent themed confirmation dialog for destructive actions (e.g., deleting an expense or income).
 */
@Composable
fun ConfirmDeleteDialog(
    title: String,
    message: String,
    confirmLabel: String = "Delete",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = cs.surface,
            contentColor = cs.onSurface,
            tonalElevation = 0.dp,
            border = BorderStroke(1.dp, cs.outline.copy(alpha = 0.35f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("confirm_delete_dialog")
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        tint = cs.error,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface
                    )
                }
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, cs.outline.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("confirm_delete_cancel_button")
                    ) {
                        Text(
                            text = "Cancel",
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Button(
                        onClick = onConfirm,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = cs.error,
                            contentColor = cs.onError
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("confirm_delete_confirm_button")
                    ) {
                        Text(
                            text = confirmLabel,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
