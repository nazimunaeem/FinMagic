package com.finmagic.ui.accounts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CashCalculatorEngineTest {

    @Test
    fun additionAndSubtraction_evaluatesCorrectly() {
        assertEquals(350.0, CashCalculatorEngine.evaluate("120+230")!!, 0.001)
        assertEquals(75.0, CashCalculatorEngine.evaluate("200-125")!!, 0.001)
        assertEquals(175.0, CashCalculatorEngine.evaluate("100+150-75")!!, 0.001)
    }

    @Test
    fun multiplicationAndDivision_respectsPrecedence() {
        assertEquals(260.0, CashCalculatorEngine.evaluate("100+40*4")!!, 0.001)
        assertEquals(150.0, CashCalculatorEngine.evaluate("200-100/2")!!, 0.001)
        assertEquals(600.0, CashCalculatorEngine.evaluate("150*4")!!, 0.001)
        assertEquals(125.0, CashCalculatorEngine.evaluate("500/4")!!, 0.001)
    }

    @Test
    fun divisionByZero_returnsNull() {
        assertNull(CashCalculatorEngine.evaluate("100/0"))
        assertNull(CashCalculatorEngine.evaluate("50+10/0"))
    }

    @Test
    fun operatorReplacementAndBackspace_workCleanly() {
        var expr = ""
        expr = CashCalculatorEngine.appendDigit(expr, "1")
        expr = CashCalculatorEngine.appendDigit(expr, "00")
        assertEquals("100", expr)

        expr = CashCalculatorEngine.appendOperator(expr, '+')
        assertEquals("100+", expr)
        // Holding + for - replaces trailing +
        expr = CashCalculatorEngine.appendOperator(expr, '-')
        assertEquals("100-", expr)

        expr = CashCalculatorEngine.appendDigit(expr, "2")
        expr = CashCalculatorEngine.appendDigit(expr, "5")
        assertEquals(75.0, CashCalculatorEngine.evaluate(expr)!!, 0.001)

        expr = CashCalculatorEngine.backspace(expr)
        assertEquals("100-2", expr)
    }

    @Test
    fun trailingOperator_returnsNullUntilCompleted() {
        assertNull(CashCalculatorEngine.evaluate("500+"))
        assertNull(CashCalculatorEngine.evaluate(""))
        assertEquals(0.0, CashCalculatorEngine.evaluate("0")!!, 0.001)
    }

    @Test
    fun formatting_handlesWholeAndFractionalValues() {
        assertEquals("500", CashCalculatorEngine.formatResult(500.0))
        assertEquals("125.5", CashCalculatorEngine.formatResult(125.5))
        assertEquals("125.75", CashCalculatorEngine.formatResult(125.75))
        assertEquals("৳1,500", CashCalculatorEngine.formatCurrencyDisplay(1500.0))
        assertEquals("৳1,500.50", CashCalculatorEngine.formatCurrencyDisplay(1500.5))
    }

    @Test
    fun decimalInputAndArithmetic_workCleanly() {
        // Leading decimal becomes "0."
        assertEquals("0.", CashCalculatorEngine.appendDigit("", "."))
        assertEquals("0.", CashCalculatorEngine.appendDigit("0", "."))

        // Duplicate decimal in same operand is ignored, allowed again after operator
        var expr = "12"
        expr = CashCalculatorEngine.appendDigit(expr, ".")
        expr = CashCalculatorEngine.appendDigit(expr, "5")
        expr = CashCalculatorEngine.appendDigit(expr, ".")
        assertEquals("12.5", expr)

        expr = CashCalculatorEngine.appendOperator(expr, '*')
        expr = CashCalculatorEngine.appendDigit(expr, ".")
        expr = CashCalculatorEngine.appendDigit(expr, "5")
        assertEquals("12.5*0.5", expr)
        assertEquals(6.25, CashCalculatorEngine.evaluate(expr)!!, 0.001)

        assertEquals(25.0, CashCalculatorEngine.evaluate("12.5*2")!!, 0.001)
        assertEquals(15.0, CashCalculatorEngine.evaluate("10.25+4.75")!!, 0.001)
    }
}

