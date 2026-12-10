package com.finmagic.data.repository

import com.finmagic.data.local.AutoIncomeRule
import com.finmagic.data.local.entity.AccountTransaction
import com.finmagic.data.sms.parsers.TxnCategory
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoIncomeRuleMatcherTest {

    @Test
    fun matchesKeywordInCounterpartyAndSmsBodyCaseInsensitive() {
        val rule = AutoIncomeRule(
            id = "r1",
            name = "Salary",
            keyword = "ACME CORP"
        )

        assertTrue(
            AutoIncomeRuleMatcher.matches(
                rule = rule,
                direction = AccountTransaction.DIRECTION_IN,
                category = null,
                counterparty = "Payroll from acme corp ltd",
                smsBody = null,
                accountId = 1L,
                transferId = null
            )
        )

        assertTrue(
            AutoIncomeRuleMatcher.matches(
                rule = rule,
                direction = AccountTransaction.DIRECTION_IN,
                category = null,
                counterparty = null,
                smsBody = "Your account credited by Acme Corp salary",
                accountId = 1L,
                transferId = null
            )
        )

        assertFalse(
            AutoIncomeRuleMatcher.matches(
                rule = rule,
                direction = AccountTransaction.DIRECTION_IN,
                category = null,
                counterparty = "Friend transfer",
                smsBody = "Sent BDT 500",
                accountId = 1L,
                transferId = null
            )
        )
    }

    @Test
    fun matchesCategoryAndAccountFilterAndEnforcesGuards() {
        val rule = AutoIncomeRule(
            id = "r2",
            name = "Freelance USD",
            keyword = "upwork",
            category = "Freelance",
            accountId = 5L,
            enabled = true
        )

        // Exact combination passes
        assertTrue(
            AutoIncomeRuleMatcher.matches(
                rule = rule,
                direction = AccountTransaction.DIRECTION_IN,
                category = "freelance",
                counterparty = "Upwork Escrow",
                smsBody = null,
                accountId = 5L,
                transferId = null
            )
        )

        // Wrong account rejected
        assertFalse(
            AutoIncomeRuleMatcher.matches(
                rule = rule,
                direction = AccountTransaction.DIRECTION_IN,
                category = "Freelance",
                counterparty = "Upwork Escrow",
                smsBody = null,
                accountId = 6L,
                transferId = null
            )
        )

        // Wrong category rejected
        assertFalse(
            AutoIncomeRuleMatcher.matches(
                rule = rule,
                direction = AccountTransaction.DIRECTION_IN,
                category = "Refund",
                counterparty = "Upwork Escrow",
                smsBody = null,
                accountId = 5L,
                transferId = null
            )
        )

        // Outgoing transaction rejected
        assertFalse(
            AutoIncomeRuleMatcher.matches(
                rule = rule,
                direction = AccountTransaction.DIRECTION_OUT,
                category = "Freelance",
                counterparty = "Upwork Escrow",
                smsBody = null,
                accountId = 5L,
                transferId = null
            )
        )

        // Internal transfer rejected
        assertFalse(
            AutoIncomeRuleMatcher.matches(
                rule = rule,
                direction = AccountTransaction.DIRECTION_IN,
                category = "Freelance",
                counterparty = "Upwork Escrow",
                smsBody = null,
                accountId = 5L,
                transferId = 99L
            )
        )

        // DirectSet rejected even if keyword matches
        val directSetRule = AutoIncomeRule(id = "r3", name = "Any", accountId = 5L)
        assertFalse(
            AutoIncomeRuleMatcher.matches(
                rule = directSetRule,
                direction = AccountTransaction.DIRECTION_IN,
                category = TxnCategory.DIRECT_SET,
                counterparty = null,
                smsBody = null,
                accountId = 5L,
                transferId = null
            )
        )
    }

    @Test
    fun disabledOrEmptyCriteriaRulesNeverMatch() {
        val disabledRule = AutoIncomeRule(
            id = "r4",
            name = "Disabled",
            keyword = "salary",
            enabled = false
        )
        val emptyCriteriaRule = AutoIncomeRule(
            id = "r5",
            name = "Blank",
            keyword = "   ",
            category = " ",
            accountId = null,
            enabled = true
        )

        assertFalse(
            AutoIncomeRuleMatcher.matchesAny(
                rules = listOf(disabledRule, emptyCriteriaRule),
                direction = AccountTransaction.DIRECTION_IN,
                category = "Salary",
                counterparty = "Salary",
                smsBody = "Salary credit",
                accountId = 1L,
                transferId = null
            )
        )
    }
}
