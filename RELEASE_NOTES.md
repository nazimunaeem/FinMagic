## What's New in v2.5.0

- **Manual Entries for All Accounts:**
  - Enabled manual Expense, Income, and Transfer entries (with the calculator keypad) for every account, not just Cash.
  - Added an Account selector to the main Add Entry dialog (defaulting to Cash) and flexible From/To account selection for transfers, including linking matching SMS credits from any source account.
  - Enabled the Add Entry button and account-scoped Transfer dialog directly inside every account's detail screen.

---

## What's New in v2.4.0

- **Major Battery Efficiency Improvements:**
  - Pre-filtered incoming SMS in memory so OTPs, spam, and personal messages never wake the background scanner.
  - Changed periodic safety-net SMS scanning from every 15 minutes to every 6 hours with a 1-hour Doze flex window and battery-not-low constraint; real-time financial SMS still process promptly with burst coalescing.
  - Upgraded SMS scans to incremental timestamp tracking so already-parsed messages are skipped without redundant database writes or UI/backup churn, and gated heavy database cleanup to once per day.
  - Reduced due-date reminder checks from every 15 minutes to once per hour (with a 15-minute flex window) and skipped redundant DB queries when no rules or unpaid bills exist.
  - Throttled automatic GitHub update checks to once every 24 hours, increased auto-backup debounce to 15 seconds, reused a single background logging scope, fixed `BootReceiver` async handling, and removed unused exact-alarm manifest permissions.

---

## What's New in v2.3.0

- **Calculator Keypad in Cash Add Entry:** Moved the calculator keypad from Adjust Cash Balance into the Add Entry dialogs for Cash, and restored Adjust Cash Balance to a standard numeric field.
- **No Auto-Clearing Bills from SMS:** Stopped SMS payment messages from auto-marking bills as cleared/paid, automatically reverted previously auto-cleared SMS bills while keeping manually paid bills intact, and kept incoming payment alerts visible under Payments Received.
- **Accurate Card Outstanding Tracking:** Bill SMS statements no longer reset or re-adjust card outstanding. Outstanding now increases with card expenses and decreases only by full or partial payments made, keeping any remaining balance as outstanding.

---

## What's New in v2.2.0

- **Credit Card Outstanding Sync Fix:** Fixed manual outstanding adjustment tracking so subsequent City Bank / Amex POS SMS purchases and manual SMS reviews accurately add to live card outstanding balances.
- **Auto-Income Rules & USD/BDT Rate Persistence:** Restored preference storage, backup serialization, and ProGuard/R8 rules for user-defined auto-income rules and USD exchange rate configuration.

---

## What's New in v2.1.0

- **Fixed Monthly In/Out/Net & Carry-Over Calculation:** Carry amount now strictly follows `In - Out = Net = Next Month Carry` (positive carry adds to next month's `In`; negative net adds `|carry|` to next month's `Out`)
- **Marked Income Only in Charts & Stats:** Incoming transactions only count toward income statistics and category breakdowns when explicitly marked as income
- **Reorderable Categories:** Long-press and drag Cash Entry expense and income categories directly in Settings
- **Reorganized Settings:** Grouped into 7 collapsible Material 3 sections for cleaner navigation
- Faster app launch & smoother SMS scanning (batched DB writes & off-main-thread UI state)
- Fixed JSON backup/restore errors & Release R8 model parsing
- New dedicated Archived Accounts screen and long-press multi-select batch actions

---

### Performance & Startup
- **Eliminated First-Open Lag:** Deferred the initial startup scan slightly so the first UI frame renders immediately, moved `AccountsViewModel` state combination off the main thread, and removed redundant eager `SettingsViewModel` initializations.
- **Batched SMS Transactions:** Chunked SMS scan database writes into 25-item transactions with coroutine yields between chunks for smooth scrolling and UI responsiveness during background scans.

### Backup & Restore Reliability
- **Fixed JSON Backup/Restore Errors:** Added ProGuard/R8 `-keep` rules for backup, database, update, and web portal models so release builds serialize and deserialize cleanly.
- **Resilient JSON Parsing:** Added UTF-8 BOM stripping, helpful detection/error message if a CSV file is selected in JSON import, null-safe field sanitization, non-finite number (`NaN`/`Infinity`) sanitization, and fault-tolerant persistent MediaStore Downloads fallback.

### Account Management
- **Dedicated Archived Accounts Screen:** Added a standalone screen (`Archived Accounts`) reachable from the Accounts tab, My Accounts top bar, and Settings -> Accounts to review stored SMS, clean up messages, restore accounts, or permanently delete empty accounts.
- **Long-Press Multi-Selection:** Long-press any account card (excluding built-in Cash) in Accounts, My Accounts, or Archived Accounts to multi-select and batch **Archive**, **Restore**, or **Permanently Delete** (including stored SMS messages).

### Recent Additions Included
- **Search & Discovery:** Keyword search in SMS Review and a quick Search Key List in Transaction History.
- **Wi-Fi / Hotspot Web Portal:** View, add, and edit data from a browser on the same local network.
- **Cards & Liabilities:** Redesigned Cards tabs, prioritized active unpaid bills with red danger Pay Bill actions, and aggregated card outstanding totals into Account liabilities.
- **Auto-Updates & CSV Backups:** In-app GitHub release updater and saved CSV backup restoration fixes.
