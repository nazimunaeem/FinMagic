package com.finmagic.data.repository

import com.finmagic.data.local.AutoIncomeRule
import com.finmagic.data.local.entity.AccountTransaction
import com.finmagic.data.sms.parsers.TxnCategory

object AutoIncomeRuleMatcher {

    fun hasCriteria(rule: AutoIncomeRule): Boolean =
        rule.keyword.isNotBlank() || !rule.category.isNullOrBlank() || rule.accountId != null

    fun matches(
        rule: AutoIncomeRule,
        direction: String,
        category: String?,
        counterparty: String?,
        smsBody: String?,
        accountId: Long,
        transferId: Long?
    ): Boolean {
        if (!rule.enabled) return false
        if (!hasCriteria(rule)) return false
        if (direction != AccountTransaction.DIRECTION_IN) return false
        if (transferId != null) return false
        if (category.equals(TxnCategory.DIRECT_SET, ignoreCase = true)) return false

        if (rule.accountId != null && rule.accountId != accountId) return false

        val ruleCategory = rule.category?.trim()
        if (!ruleCategory.isNullOrEmpty() && !category.equals(ruleCategory, ignoreCase = true)) {
            return false
        }

        val kw = rule.keyword.trim()
        if (kw.isNotEmpty()) {
            val inCounterparty = counterparty?.contains(kw, ignoreCase = true) == true
            val inSmsBody = smsBody?.contains(kw, ignoreCase = true) == true
            if (!inCounterparty && !inSmsBody) return false
        }

        return true
    }

    fun matchesAny(
        rules: List<AutoIncomeRule>,
        direction: String,
        category: String?,
        counterparty: String?,
        smsBody: String?,
        accountId: Long,
        transferId: Long?
    ): Boolean = rules.any { rule ->
        matches(
            rule = rule,
            direction = direction,
            category = category,
            counterparty = counterparty,
            smsBody = smsBody,
            accountId = accountId,
            transferId = transferId
        )
    }
}
