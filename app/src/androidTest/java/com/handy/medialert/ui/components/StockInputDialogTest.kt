package com.handy.medialert.ui.components

import android.content.Context
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.handy.medialert.R
import com.handy.medialert.data.entity.FrequencyType
import com.handy.medialert.data.entity.Medication
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

class StockInputDialogTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val strategyTitle = context.getString(R.string.restock_strategy_title)

    @Test
    fun addStockDialog_depletedMedication_defaultsToResetFromRestockDate() {
        val med = sampleMedication(
            currentStock = 1.0,
            startDate = LocalDate.now().minusDays(100)
        )
        composeRule.setContent {
            AddStockDialog(
                title = "补充库存",
                medication = med,
                onConfirm = { _, _, _ -> },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithTag("restock_strategy_reset").assertIsSelected()
        composeRule.onNodeWithTag("restock_strategy_keep").assertIsNotSelected()
    }

    @Test
    fun addStockDialog_notDepletedMedication_defaultsToKeepOriginalStart() {
        val med = sampleMedication(
            currentStock = 10.0,
            startDate = LocalDate.now()
        )
        composeRule.setContent {
            AddStockDialog(
                title = "补充库存",
                medication = med,
                onConfirm = { _, _, _ -> },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithTag("restock_strategy_keep").assertIsSelected()
        composeRule.onNodeWithTag("restock_strategy_reset").assertIsNotSelected()
    }

    @Test
    fun addStockDialog_clickingOptionSwitchesSelection() {
        val med = sampleMedication(
            currentStock = 10.0,
            startDate = LocalDate.now()
        )
        composeRule.setContent {
            AddStockDialog(
                title = "补充库存",
                medication = med,
                onConfirm = { _, _, _ -> },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithTag("restock_strategy_reset").performClick()
        composeRule.onNodeWithTag("restock_strategy_reset").assertIsSelected()
        composeRule.onNodeWithTag("restock_strategy_keep").assertIsNotSelected()
    }

    @Test
    fun reduceStockDialog_hidesRestockStrategySection() {
        val med = sampleMedication(
            currentStock = 10.0,
            startDate = LocalDate.now()
        )
        composeRule.setContent {
            ReduceStockDialog(
                title = "提前消耗",
                medication = med,
                onConfirm = { _, _ -> },
                onDismiss = {}
            )
        }

        composeRule.onNodeWithText(strategyTitle).assertDoesNotExist()
        composeRule.onNodeWithTag("restock_strategy_reset").assertDoesNotExist()
        composeRule.onNodeWithTag("restock_strategy_keep").assertDoesNotExist()
    }

    private fun sampleMedication(
        currentStock: Double,
        startDate: LocalDate
    ): Medication = Medication(
        id = 1L,
        genericName = "测试药品",
        packageUnit = "盒",
        dosageForm = "片",
        packageSize = 10.0,
        currentStock = currentStock,
        frequencyType = FrequencyType.EVERY_X_DAYS,
        frequencyValue = 1,
        dailyDosage = 1.0,
        startDate = startDate
    )
}
