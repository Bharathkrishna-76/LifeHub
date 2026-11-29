package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.example.domain.model.ExpenseCategory
import com.example.domain.model.ThemeMode
import com.example.domain.model.TransactionItem
import com.example.domain.model.TransactionType
import com.example.domain.util.DateAndFormatUtils
import com.example.ui.components.CalendarDateField
import com.example.ui.screens.ExpenseScreen
import com.example.ui.theme.LifeHubTheme
import com.example.ui.viewmodel.LifeHubUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TransactionEditDeleteAndCalendarTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun datePickerRoundTripPreservesLocalCalendarDay() {
        val localCal = Calendar.getInstance().apply {
            clear()
            set(2026, Calendar.NOVEMBER, 15, 14, 30, 0)
        }
        val originalMs = localCal.timeInMillis
        val utcPickerMs = DateAndFormatUtils.localEpochToUtcPickerMillis(originalMs)
        val restoredMs = DateAndFormatUtils.utcPickerMillisToLocalEpoch(
            utcMillis = utcPickerMs,
            preserveTimeOfDayFrom = originalMs
        )

        assertEquals("2026-11-15", DateAndFormatUtils.formatIsoDate(restoredMs))
        assertEquals("2026-11", DateAndFormatUtils.monthKeyFromEpoch(restoredMs))
        assertTrue(DateAndFormatUtils.isSameLocalDay(originalMs, restoredMs))
    }

    @Test
    fun parseFlexibleDateSupportsIsoAndDisplayFormats() {
        val fromIso = DateAndFormatUtils.parseFlexibleDateToLocalEpoch("2027-06-20")
        assertNotNull(fromIso)
        assertEquals("2027-06-20", DateAndFormatUtils.formatIsoDate(fromIso!!))

        val fromMonth = DateAndFormatUtils.parseFlexibleDateToLocalEpoch("2027-06")
        assertNotNull(fromMonth)
        assertEquals("2027-06-01", DateAndFormatUtils.formatIsoDate(fromMonth!!))
    }

    @Test
    fun calendarDateFieldAutoOpensPickerDialogAndReturnsSelection() {
        var pickedMs: Long? = null
        val initialMs = DateAndFormatUtils.localNoonDaysFromToday(0)

        composeTestRule.setContent {
            LifeHubTheme(themeMode = ThemeMode.DARK) {
                CalendarDateField(
                    label = "Target Date",
                    displayText = DateAndFormatUtils.formatFullDate(initialMs),
                    selectedEpochMs = initialMs,
                    onDateSelected = { pickedMs = it },
                    testTag = "test_calendar_field"
                )
            }
        }

        composeTestRule.onNodeWithTag("test_calendar_field").performClick()
        composeTestRule.onNodeWithTag("calendar_picker_confirm_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("calendar_picker_confirm_button").performClick()

        assertNotNull(pickedMs)
        assertTrue(DateAndFormatUtils.isSameLocalDay(initialMs, pickedMs!!))
    }

    @Test
    fun expenseAndIncomeRowsExposeEditDeleteMenuAndCalendarInEditSheet() {
        val now = System.currentTimeMillis()
        val monthKey = DateAndFormatUtils.currentMonthKey(now)
        val expense = TransactionItem(
            id = "tx_exp_1",
            userId = "test_user",
            title = "Typo Cofffe",
            amount = 250.0,
            type = TransactionType.EXPENSE,
            category = ExpenseCategory.FOOD,
            monthKey = monthKey,
            timestampEpochMs = now,
            note = "Morning"
        )
        val income = TransactionItem(
            id = "tx_inc_1",
            userId = "test_user",
            title = "Salry Typo",
            amount = 50000.0,
            type = TransactionType.INCOME,
            category = ExpenseCategory.SALARY,
            monthKey = monthKey,
            timestampEpochMs = now
        )
        val state = LifeHubUiState(
            selectedMonthKey = monthKey,
            transactions = listOf(expense, income),
            dailyTransactions = listOf(expense, income)
        )
        var deletedId: String? = null

        composeTestRule.setContent {
            LifeHubTheme(themeMode = ThemeMode.DARK) {
                ExpenseScreen(
                    state = state,
                    onShiftMonth = {},
                    onRefresh = {},
                    onLoadOlder = {},
                    onAddTransaction = { _, _, _, _, _, _, _, _, _, _ -> },
                    onUpdateTransaction = { _, _, _, _, _, _, _, _, _, _ -> },
                    onDeleteTransaction = { deletedId = it },
                    onAddReminder = { _, _, _, _, _, _, _ -> },
                    onToggleReminderPaid = {},
                    onDeleteReminder = {}
                )
            }
        }

        // Scroll LazyColumn to income row and open Edit sheet
        composeTestRule.onNodeWithTag("expense_list").performScrollToNode(hasTestTag("tx_row_tx_inc_1"))
        composeTestRule.onNodeWithTag("tx_row_tx_inc_1").performClick()
        composeTestRule.onNodeWithTag("tx_date_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("delete_tx_button").performScrollTo().assertIsDisplayed()

        // Tap Date field -> Calendar automatically opens
        composeTestRule.onNodeWithTag("tx_date_input").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("calendar_picker_confirm_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("calendar_picker_cancel_button").performClick()

        // Tap Delete button inside Edit sheet -> Confirmation dialog -> Confirm delete
        composeTestRule.onNodeWithTag("delete_tx_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("confirm_delete_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("confirm_delete_confirm_button").performClick()

        assertEquals("tx_inc_1", deletedId)

        // Scroll LazyColumn to expense row and open visible 3-dot menu -> Delete Entry -> Confirm
        composeTestRule.onNodeWithTag("expense_list").performScrollToNode(hasTestTag("tx_row_tx_exp_1"))
        composeTestRule.onNodeWithTag("tx_more_tx_exp_1").performClick()
        composeTestRule.onNodeWithText("Edit Entry").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delete Entry").performClick()
        composeTestRule.onNodeWithTag("confirm_delete_confirm_button").performClick()

        assertEquals("tx_exp_1", deletedId)
    }
}
