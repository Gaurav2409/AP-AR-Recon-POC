# SAP Business One × Fyorin Integration Architecture Blueprint

**Version:** 1.0 | **Date:** February 2026 | **Status:** Draft
**Scope:** Core Subset — Payments · Multi-Currency Accounts · Reconciliation
**Pattern:** Bidirectional Full Sync + Event-Driven

---

## Table of Contents

1. [Executive Summary](#1-executive-summary)
2. [System Landscape](#2-system-landscape)
3. [Integration Principles](#3-integration-principles)
4. [Data Model Mapping](#4-data-model-mapping)
5. [Integration Flow 1: Payments (Outgoing)](#5-integration-flow-1-payments-outgoing)
6. [Integration Flow 2: Payments (Incoming / Collections)](#6-integration-flow-2-payments-incoming--collections)
7. [Integration Flow 3: Multi-Currency Accounts](#7-integration-flow-3-multi-currency-accounts)
8. [Integration Flow 4: Reconciliation](#8-integration-flow-4-reconciliation)
9. [Middleware Architecture](#9-middleware-architecture)
10. [Event Model & Webhooks](#10-event-model--webhooks)
11. [Error Handling & Retry Strategy](#11-error-handling--retry-strategy)
12. [Security & Compliance](#12-security--compliance)
13. [Deployment Topology](#13-deployment-topology)
14. [Implementation Roadmap](#14-implementation-roadmap)

---

## 1. Executive Summary

This blueprint defines the integration architecture between **SAP Business One** (on-premise or cloud ERP) and **Fyorin** (global payments and treasury platform) to enable:

- **Automated outgoing payments** — A/P Invoices in SAP B1 trigger cross-border payments via Fyorin, eliminating manual bank transfers and reducing payment cycle time.
- **Automated incoming payment capture** — Fyorin collections and inbound transfers flow back into SAP B1 as Incoming Receipts (ORCT), auto-clearing open A/R invoices.
- **Multi-currency account orchestration** — Fyorin's multi-currency business accounts sync with SAP B1's dual-currency ledger (local + system currency), providing real-time FX rates and balance visibility.
- **Automated reconciliation** — Fyorin transaction confirmations feed SAP B1's Bank Statement Processing (BSP) to auto-match journal entry lines, reducing month-end close effort.

### Value Proposition

| Metric | Before Integration | After Integration |
|--------|-------------------|-------------------|
| Payment processing time | 2-5 days (manual bank portal) | < 4 hours (automated) |
| Reconciliation effort | 3-5 days/month manual matching | Same-day auto-reconciliation |
| FX visibility | Spot rate at payment time only | Real-time rates + locked rates |
| Payment failure resolution | Manual investigation | Event-driven auto-retry + alerts |
| Multi-entity consolidation | Manual Excel export | Real-time system currency sync |

---

## 2. System Landscape

```
┌─────────────────────────────────────────────────────────────────────────┐
│                        SAP BUSINESS ONE                                 │
│                                                                         │
│  ┌──────────┐  ┌──────────┐  ┌──────────┐  ┌──────────┐  ┌──────────┐ │
│  │  OCRD    │  │  OPCH    │  │  OJDT    │  │  OVPM    │  │  OBNK    │ │
│  │  CRD2    │  │  OINV    │  │  JDT1    │  │  VPM2    │  │  OMTH    │ │
│  │  OACT    │  │          │  │          │  │  ORCT    │  │          │ │
│  │ Master   │  │ Open     │  │ General  │  │ Payments │  │ Bank     │ │
│  │ Data     │  │ Items    │  │ Ledger   │  │          │  │ Stmts    │ │
│  └────┬─────┘  └────┬─────┘  └────┬─────┘  └────┬─────┘  └────┬─────┘ │
│       │              │              │              │              │      │
│  ─────┴──────────────┴──────────────┴──────────────┴──────────────┴──── │
│                        SAP B1 Service Layer (OData / DI API)            │
└─────────────────────────────────┬───────────────────────────────────────┘
                                  │
                          HTTPS / REST
                                  │
┌─────────────────────────────────┴───────────────────────────────────────┐
│                     INTEGRATION MIDDLEWARE                               │
│                                                                         │
│  ┌─────────────┐  ┌──────────────┐  ┌──────────────┐  ┌─────────────┐ │
│  │ Event       │  │ Transformation│  │ Orchestration│  │ State       │ │
│  │ Router      │  │ Engine       │  │ Engine       │  │ Store       │ │
│  │             │  │ (Mapping)    │  │ (Saga/BPMN)  │  │ (Idempotency│ │
│  └─────────────┘  └──────────────┘  └──────────────┘  └─────────────┘ │
│                                                                         │
│  ┌─────────────────────────────────────────────────────────────────┐   │
│  │              Dead Letter Queue · Retry Engine · Audit Log       │   │
│  └─────────────────────────────────────────────────────────────────┘   │
└─────────────────────────────────┬───────────────────────────────────────┘
                                  │
                          HTTPS / REST
                                  │
┌─────────────────────────────────┴───────────────────────────────────────┐
│                            FYORIN PLATFORM                              │
│                                                                         │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐                  │
│  │ Payments API │  │ Multi-Ccy    │  │ Reconciliation│                  │
│  │              │  │ Accounts API │  │ API           │                  │
│  │ • Payables   │  │ • Balances   │  │ • Tx Matching │                  │
│  │ • Collections│  │ • FX Rates   │  │ • Statements  │                  │
│  │ • Status     │  │ • Transfers  │  │ • Reports     │                  │
│  └──────────────┘  └──────────────┘  └──────────────┘                  │
│                                                                         │
│  ┌─────────────────────────────────────────────────────────────────┐   │
│  │                    Webhooks (Event Notifications)                │   │
│  └─────────────────────────────────────────────────────────────────┘   │
└─────────────────────────────────────────────────────────────────────────┘
```

---

## 3. Integration Principles

### 3.1 Architectural Principles

| Principle | Description |
|-----------|-------------|
| **SAP B1 as System of Record** | SAP B1 owns the financial ledger (OJDT/JDT1). Fyorin is the execution layer for payments and FX. All transactions must ultimately post back to SAP B1's journal. |
| **Idempotency everywhere** | Every API call carries an idempotency key (SAP B1 DocEntry or TransId). Duplicate events are safely ignored. |
| **Event-driven first, polling as fallback** | Primary: Fyorin webhooks + SAP B1 Service Layer alerts. Fallback: Scheduled polling every 5 minutes for missed events. |
| **Saga pattern for cross-system transactions** | Multi-step flows (e.g., "create payment → execute → confirm → post JE") use compensating transactions on failure. |
| **Currency fidelity** | All amounts transmitted with ISO 4217 currency code + original amount + local currency equivalent. SAP B1's dual-currency posting (local + system) preserved. |
| **Audit trail** | Every integration event logged with correlation ID, timestamps, source/target payloads, and status. |

### 3.2 Integration Patterns Used

| Pattern | Where Applied |
|---------|---------------|
| **Event-Carried State Transfer** | Fyorin webhook → middleware → SAP B1 (payment confirmations, FX rate updates) |
| **Request-Reply** | SAP B1 → middleware → Fyorin (payment initiation, balance inquiry) |
| **Saga (Orchestrated)** | End-to-end payment flow with compensation on failure |
| **Change Data Capture** | SAP B1 Service Layer subscriptions on OPCH, OINV, OVPM, ORCT |
| **Batch Sync** | Nightly full reconciliation sync, exchange rate table refresh |

---

## 4. Data Model Mapping

### 4.1 Master Data Mapping

| SAP B1 Entity | SAP B1 Table | Fyorin Entity | Sync Direction | Trigger |
|---------------|-------------|---------------|----------------|---------|
| Business Partner | OCRD | Beneficiary / Counterparty | SAP → Fyorin | On BP create/update |
| BP Bank Details | CRD2 | Beneficiary Bank Account | SAP → Fyorin | On CRD2 create/update |
| House Bank Account | OACT (bank GL) | Fyorin Multi-Ccy Account | Fyorin → SAP | On account opening |
| Chart of Accounts | OACT | Reporting Category | SAP → Fyorin (ref) | Initial setup |
| Currency Definitions | OCRN | Supported Currencies | Bidirectional | On activation |

### 4.2 Transactional Data Mapping

#### Outgoing Payments (SAP B1 → Fyorin)

| SAP B1 Field | Table.Column | Fyorin API Field | Notes |
|-------------|-------------|-----------------|-------|
| Vendor Code | OVPM.CardCode | `beneficiary_id` | Pre-synced from OCRD |
| Payment Amount | OVPM.DocTotal | `amount` | In document currency |
| Document Currency | OVPM.DocCur | `currency` | ISO 4217 |
| Transfer Account | OVPM.TrsfrAcct | `source_account_id` | Mapped to Fyorin account |
| Invoice Reference | VPM2.InvoiceId | `reference` | OPCH.DocEntry for traceability |
| Posting Date | OVPM.DocDate | `value_date` | Determines FX rate |
| Payment Method | OVPM.PayMethCod | `payment_rail` | Maps to SWIFT/SEPA/Local |
| Vendor Bank Code | CRD2.BankCode | `beneficiary_bank.swift_code` | |
| Vendor Bank Account | CRD2.Account | `beneficiary_bank.account_number` | |
| JE Transaction ID | OVPM.TransId | `metadata.sap_trans_id` | For reconciliation |
| DocEntry | OVPM.DocEntry | `idempotency_key` | Prevents duplicates |

#### Incoming Payments (Fyorin → SAP B1)

| Fyorin API Field | SAP B1 Field | Table.Column | Notes |
|-----------------|-------------|-------------|-------|
| `transaction_id` | Reference | ORCT.Ref1 | Fyorin's unique ID |
| `amount` | Payment Amount | ORCT.DocTotal | In transaction currency |
| `currency` | Document Currency | ORCT.DocCur | ISO 4217 |
| `sender_reference` | BP Ref Number | ORCT.NumAtCard | For invoice matching |
| `credited_account_id` | Transfer Account | ORCT.TrsfrAcct | Mapped Fyorin → SAP GL |
| `value_date` | Posting Date | ORCT.DocDate | |
| `matched_invoice` | Invoice Selection | — | Used to auto-select OINV rows |
| `fx_rate` | Exchange Rate | ORCT.DocRate | Fyorin's applied rate |

#### Reconciliation (Fyorin → SAP B1)

| Fyorin API Field | SAP B1 Field | Table.Column | Notes |
|-----------------|-------------|-------------|-------|
| `statement_line.date` | Value Date | OBNK.DueDate | |
| `statement_line.amount` | Amount | OBNK.Amount | Signed (+/-) |
| `statement_line.reference` | Details | OBNK.Details | Contains SAP ref for matching |
| `statement_line.currency` | Currency | OBNK.Currency | |
| `statement_line.balance` | Closing Balance | OBNK.ClosBal | |
| `matched_transaction_id` | Match Reference | OMTH.TransId | FK to OJDT for auto-match |

---

## 5. Integration Flow 1: Payments (Outgoing)

### 5.1 Flow: A/P Invoice → Fyorin Cross-Border Payment → JE Update

```
SAP B1                    Middleware                   Fyorin
──────                    ──────────                   ──────

1. User creates A/P
   Invoice (OPCH)
   with approved
   Payment Method
        │
        ▼
2. User creates Outgoing    ───────────────►
   Payment (OVPM) via       3. Transform OVPM
   Payment Wizard or           to Fyorin payload
   manual entry                    │
                                   ▼
                            4. POST /payments
                               {                    ───────────────►
                                 idempotency_key:    5. Validate
                                   "OVPM-{DocEntry}",   beneficiary
                                 amount, currency,   6. Compliance
                                 beneficiary_id,        screening
                                 source_account_id,  7. Execute via
                                 payment_rail,          payment rail
                                 value_date,            (SWIFT/SEPA/
                                 reference              Local)
                               }                        │
                                                        ▼
                            ◄───────────────────────  8. Webhook:
                            9. Receive webhook          payment.created
                               payment.created          {status: pending,
                               Update state store       fyorin_tx_id}
                                   │
                                   │         (async - minutes to hours)
                                   │
                            ◄───────────────────────  10. Webhook:
                            11. Receive webhook           payment.completed
                                payment.completed         {status: completed,
                                    │                      fx_rate, fees,
                                    ▼                      settlement_date}
                            12. Transform to SAP
                                B1 update payload
        │
        ▼
13. Update OVPM status   ◄─────────────────
    (via UDF or remarks)
14. If FX diff exists:
    Post exchange rate
    difference JE to
    OJDT (realized gain/loss)
15. Store Fyorin tx_id
    in OVPM.U_FyorinRef

        │
        ▼
   [Payment Complete]

─── ON FAILURE ─────────────────────────────────────

                            ◄───────────────────────  F1. Webhook:
                            F2. Receive webhook           payment.failed
                                payment.failed            {status: failed,
                                    │                      error_code,
                                    ▼                      reason}
                            F3. Log to DLQ
                            F4. Alert operations
        │
        ▼
F5. Flag OVPM with      ◄─────────────────
    failure status
    (UDF U_FyorinStatus
     = "FAILED")
F6. Notify AP team
    via SAP B1 alert
```

### 5.2 Payment Rail Selection Logic

| SAP B1 Payment Method | Vendor Country | Currency | Fyorin Rail |
|----------------------|----------------|----------|-------------|
| Bank Transfer - Domestic | Same as company | Local | Local ACH / Faster Payments / SEPA CT |
| Bank Transfer - International | Different | Foreign | SWIFT gpi |
| Bank Transfer - EU | EU/EEA | EUR | SEPA Credit Transfer |
| Bank Transfer - EU (non-EUR) | EU/EEA | Non-EUR | SWIFT or local rail |

Selection is derived from: `OVPM.PayMethCod` + `CRD2.BankCode` (country from SWIFT/BIC) + `OVPM.DocCur`

### 5.3 Handling SAP B1 Payment Wizard Batches

When the Payment Wizard creates batch payments:

1. Payment Wizard groups invoices per vendor → creates one OVPM per vendor
2. Each OVPM contains multiple VPM2 allocation rows (one per invoice)
3. Middleware iterates VPM2 rows to build consolidated `reference` field
4. Single Fyorin payment per OVPM (not per invoice)
5. Fyorin `reference` carries comma-separated OPCH.DocEntry values for vendor's remittance advice

For **Payment Order Runs** (bank file, no JE yet):
- Middleware intercepts the Payment Order → sends to Fyorin
- Fyorin executes → confirms back
- Middleware triggers "Execute Payment Run" in SAP B1 to create actual OVPM + JE

---

## 6. Integration Flow 2: Payments (Incoming / Collections)

### 6.1 Flow: Fyorin Inbound Payment → SAP B1 Incoming Receipt

```
Fyorin                     Middleware                  SAP B1
──────                     ──────────                  ──────

1. Customer pays via
   Fyorin collection
   link / bank transfer
   to Fyorin multi-ccy
   account
        │
        ▼
2. Fyorin detects     ───────────────►
   credited funds        3. Receive webhook
   Webhook:                 collection.received
   collection.received      │
   {                        ▼
     amount,             4. Extract sender
     currency,              reference
     sender_name,           (NumAtCard / invoice #)
     sender_reference,      │
     credited_account,      ▼
     value_date          5. Lookup OINV by
   }                        reference or
                            customer match
                            (query OCRD by
                             sender_name →
                             find open OINV)
                                │
                                ▼
                         6. Build ORCT payload:
                            - CardCode from match
                            - DocDate = value_date
                            - DocCur = currency
                            - TrsfrAcct = mapped GL
                            - Select matching OINV(s)
                            - DocRate = Fyorin FX rate
                                │
                                ▼
                         7. POST to SAP B1      ───────────────►
                            Service Layer           8. SAP B1 creates
                            /IncomingPayments          ORCT
                                                    9. Auto JE posted
                                                       (Debit: house bank
                                                        Credit: customer)
                                                    10. System reconciliation
                                                        auto-matches ORCT
                                                        with OINV(s)
                                                    11. OINV status → Closed
                                                        │
                                                        ▼
                                                   [Payment Received
                                                    & Reconciled]
```

### 6.2 Customer Matching Strategy

| Priority | Method | Logic |
|----------|--------|-------|
| 1 | Structured Reference | Fyorin collection link embeds `OINV.DocEntry` → exact match |
| 2 | BP Reference Number | `sender_reference` matches `OINV.NumAtCard` |
| 3 | Amount + Currency Match | Find open OINV where DocTotal = amount AND DocCur = currency |
| 4 | Customer Name Fuzzy Match | `sender_name` fuzzy-matched against `OCRD.CardName` |
| 5 | Unmatched → Payment on Account | Create ORCT without invoice selection; flag for manual review |

### 6.3 Partial Payments

- If Fyorin `amount` < OINV `DocTotal`: Create ORCT with partial amount
- SAP B1 handles partial reconciliation automatically (adjusts Balance Due)
- Middleware tracks remaining balance; subsequent collections auto-allocated

---

## 7. Integration Flow 3: Multi-Currency Accounts

### 7.1 Account Mapping

```
┌─────────────────────────────────────────────────────────────────┐
│                    ACCOUNT MAPPING TABLE                         │
│                                                                 │
│  Fyorin Account              SAP B1 G/L Account (OACT)         │
│  ─────────────────           ──────────────────────────         │
│  EUR Business Account   ──►  1010-EUR  (House Bank EUR)        │
│  USD Business Account   ──►  1010-USD  (House Bank USD)        │
│  GBP Business Account   ──►  1010-GBP  (House Bank GBP)        │
│                                                                 │
│  Account currency in OACT set to matching foreign currency      │
│  or "All Currencies" for the primary house bank                 │
│                                                                 │
│  Control: OACT.LocManTran = N (not a control account)          │
│  These are active accounts under Assets → Bank drawer           │
└─────────────────────────────────────────────────────────────────┘
```

### 7.2 Balance Synchronization (Fyorin → SAP B1)

**Frequency:** Event-driven on balance change + daily full sync at 23:00 UTC

```
Fyorin                     Middleware                  SAP B1
──────                     ──────────                  ──────

1. Balance change event ───────────────►
   (or daily poll):        2. GET /accounts
   {                          /{account_id}/balance
     account_id,              │
     currency: "EUR",         ▼
     available: 125000,    3. Compare with SAP B1
     pending: 5000,           GL balance for mapped
     as_of: timestamp         OACT account
   }                          │
                              ▼
                           4. If delta exists:
                              Post adjusting JE
                              (manual JE via OJDT)
                              to sync balances
                              │
                              ▼
                           5. Update UDF on OACT  ───────────────►
                              U_FyorinBalance         6. JE posted
                              U_FyorinPending          7. Balance synced
                              U_FyorinSyncTS
```

### 7.3 Exchange Rate Synchronization

**Frequency:** Every 15 minutes during business hours + on-demand before payment

```
Fyorin                     Middleware                  SAP B1
──────                     ──────────                  ──────

1. GET /fx/rates        ◄─────────────────
   ?base=EUR               2. Scheduled job
   &currencies=USD,GBP        (every 15 min)
   &type=indicative            │
        │                      ▼
        ▼                  3. Transform to SAP B1
3. Response:                  exchange rate format
   {EUR/USD: 1.0842,          │
    EUR/GBP: 0.8365}          ▼
                           4. Update SAP B1       ───────────────►
                              Exchange Rate Table      5. Rates available
                              (ORTT) via Service       for automatic JE
                              Layer                    currency conversion
                              /ExchangeRates
```

### 7.4 Inter-Account FX Transfers

When SAP B1 needs to fund a foreign currency account (e.g., convert EUR → USD):

1. Accountant initiates manual JE in SAP B1 (Debit USD bank, Credit EUR bank)
2. Middleware detects JE with both Fyorin-mapped accounts
3. Middleware calls Fyorin `POST /transfers` (internal account transfer with FX conversion)
4. Fyorin locks rate, executes conversion
5. Webhook `transfer.completed` → middleware updates JE with actual rate applied
6. If rate differs from JE rate → post exchange rate difference JE

---

## 8. Integration Flow 4: Reconciliation

### 8.1 Architecture: Fyorin as Virtual Bank Statement Provider

The key insight: Fyorin acts as the **bank** for SAP B1's Bank Statement Processing (BSP). Instead of importing traditional bank files (MT940/CAMT.053), the middleware generates BSP-compatible data from Fyorin's transaction feed.

```
Fyorin                     Middleware                  SAP B1
──────                     ──────────                  ──────

1. GET /transactions    ◄─────────────────
   ?account_id=xxx         2. Scheduled job
   &from=last_sync_ts         (every 30 min +
   &to=now                     end-of-day full)
        │                      │
        ▼                      ▼
3. Response:               4. Transform Fyorin
   [{                         transactions to
     tx_id,                   SAP B1 Bank Statement
     date,                    format (OBNK rows):
     amount,                  │
     currency,                ├─ Map tx to OBNK fields
     direction: in/out,       ├─ Inject SAP references
     reference,               │  from metadata
     counterparty,            ├─ Calculate running
     status,                  │  balance
     metadata: {              └─ Set match hints
       sap_trans_id,              │
       sap_doc_entry              ▼
     }                     5. Import Bank Statement ───────────────►
   }]                         via Service Layer         6. BSP receives
                              /BankStatements              statement lines
                              (or direct OBNK              (OBNK populated)
                               insert via DI API)          │
                                                           ▼
                                                       7. BSP auto-matching
                                                          engine runs:
                                                          │
                                                          ├─ Match by TransId
                                                          │  (exact: OBNK ref
                                                          │   = OJDT.TransId)
                                                          │
                                                          ├─ Match by amount
                                                          │  + date range
                                                          │
                                                          └─ Unmatched →
                                                             manual queue
                                                          │
                                                          ▼
                                                       8. Matched items:
                                                          OMTH records
                                                          created
                                                          (external
                                                           reconciliation
                                                           complete)
                                                          │
                                                          ▼
                                                       [Reconciled]
```

### 8.2 Reconciliation Match Keys

| Priority | Match Key | SAP B1 Source | Fyorin Source | Match Type |
|----------|-----------|---------------|--------------|------------|
| 1 | SAP TransId | OJDT.TransId (in OBNK.Details) | `metadata.sap_trans_id` | Exact |
| 2 | SAP DocEntry | OVPM/ORCT.DocEntry | `metadata.sap_doc_entry` | Exact |
| 3 | Amount + Date | JDT1.Debit/Credit + OJDT.RefDate | `amount` + `date` | Fuzzy (±1 day) |
| 4 | BP Reference | OVPM.NumAtCard | `reference` | String match |
| 5 | Amount only | JDT1.Debit/Credit | `amount` | Fuzzy (last resort) |

### 8.3 End-of-Day Reconciliation Report

Daily at 23:30 UTC, middleware generates a reconciliation summary:

```json
{
  "date": "2026-02-22",
  "account": "EUR-001",
  "sap_gl_account": "1010-EUR",
  "fyorin_closing_balance": 125000.00,
  "sap_closing_balance": 125000.00,
  "variance": 0.00,
  "total_transactions": 47,
  "auto_matched": 45,
  "manual_review": 2,
  "unmatched_items": [
    {"fyorin_tx_id": "FY-29381", "amount": 1500.00, "reason": "No SAP reference found"},
    {"fyorin_tx_id": "FY-29394", "amount": -320.50, "reason": "Amount mismatch (fee deducted)"}
  ]
}
```

---

## 9. Middleware Architecture

### 9.1 Component Design

```
┌─────────────────────────────────────────────────────────────────┐
│                    INTEGRATION MIDDLEWARE                         │
│                                                                 │
│  ┌─────────────────────────────────────────────────────────┐    │
│  │                   API Gateway / Router                    │    │
│  │  • Webhook ingestion (Fyorin → middleware)               │    │
│  │  • SAP B1 Service Layer subscription handler            │    │
│  │  • Rate limiting · Authentication · Request logging      │    │
│  └──────────────────────┬──────────────────────────────────┘    │
│                         │                                       │
│  ┌──────────┐  ┌────────┴───────┐  ┌──────────────────────┐   │
│  │ Event    │  │ Transformation │  │ Orchestration Engine │   │
│  │ Bus      │  │ Engine         │  │                      │   │
│  │          │  │                │  │ • Payment Saga       │   │
│  │ • Pub/Sub│  │ • SAP→Fyorin  │  │ • Recon Saga         │   │
│  │ • Topics:│  │   field maps  │  │ • Balance Sync Saga  │   │
│  │   payment│  │ • Fyorin→SAP  │  │ • Compensation logic │   │
│  │   recon  │  │   field maps  │  │ • State machine      │   │
│  │   balance│  │ • Currency    │  │                      │   │
│  │   fx_rate│  │   conversion  │  │                      │   │
│  │   error  │  │ • Validation  │  │                      │   │
│  └──────────┘  └───────────────┘  └──────────────────────┘   │
│                                                                 │
│  ┌─────────────────────────────────────────────────────────┐   │
│  │                   Persistence Layer                       │   │
│  │                                                          │   │
│  │  ┌──────────┐  ┌───────────┐  ┌──────────┐             │   │
│  │  │ State    │  │ Idempotency│  │ Audit    │             │   │
│  │  │ Store    │  │ Store     │  │ Log      │             │   │
│  │  │          │  │           │  │          │             │   │
│  │  │ Saga     │  │ Key:      │  │ Every    │             │   │
│  │  │ states,  │  │ DocEntry/ │  │ event,   │             │   │
│  │  │ mapping  │  │ TransId   │  │ transform│             │   │
│  │  │ tables,  │  │ → already │  │ API call │             │   │
│  │  │ sync     │  │   processed│ │ with     │             │   │
│  │  │ cursors  │  │           │  │ payloads │             │   │
│  │  └──────────┘  └───────────┘  └──────────┘             │   │
│  └─────────────────────────────────────────────────────────┘   │
│                                                                 │
│  ┌─────────────────────────────────────────────────────────┐   │
│  │              Scheduler / Cron Jobs                        │   │
│  │  • FX rate sync (every 15 min)                           │   │
│  │  • Balance reconciliation (every 30 min)                 │   │
│  │  • Full transaction sync (daily 23:00)                   │   │
│  │  • Missed webhook recovery poll (every 5 min)            │   │
│  └─────────────────────────────────────────────────────────┘   │
└─────────────────────────────────────────────────────────────────┘
```

### 9.2 Technology Options

| Component | Option A (Lightweight) | Option B (Enterprise) |
|-----------|----------------------|----------------------|
| Runtime | Node.js / TypeScript | SAP Integration Suite |
| Event Bus | Redis Streams | SAP Event Mesh / Kafka |
| State Store | PostgreSQL | SAP HANA (if B1 HANA) |
| Scheduler | node-cron + Bull MQ | SAP BTP Job Scheduling |
| Deployment | Docker on VM / K8s | SAP BTP Cloud Foundry |
| Monitoring | Grafana + Prometheus | SAP Cloud ALM |

### 9.3 SAP B1 Service Layer Connection

```
Authentication: Session-based (POST /Login)
Base URL: https://{server}:{port}/b1s/v1

Key Endpoints Used:
  POST   /Login                      → Session token
  GET    /Invoices?$filter=...       → Query OINV/OPCH
  POST   /IncomingPayments           → Create ORCT
  POST   /OutgoingPayments           → Create OVPM
  GET    /JournalEntries?$filter=... → Query OJDT
  POST   /JournalEntries             → Post manual JE
  PATCH  /BusinessPartners('{code}') → Update OCRD
  POST   /BankStatements             → Import OBNK rows
  GET    /ExchangeRates              → Read rates
  POST   /ExchangeRates              → Update rates (ORTT)
```

---

## 10. Event Model & Webhooks

### 10.1 Fyorin → Middleware (Webhooks)

| Event | Trigger | Middleware Action |
|-------|---------|-------------------|
| `payment.created` | Payment submitted to rail | Update state → "in_progress" |
| `payment.completed` | Funds delivered | Update SAP B1: mark OVPM complete, post FX diff if any |
| `payment.failed` | Rail rejection | Alert AP team, flag OVPM, log to DLQ |
| `payment.returned` | Beneficiary bank return | Create reversal in SAP B1 (cancel OVPM + compensating JE) |
| `collection.received` | Inbound funds credited | Create ORCT in SAP B1, auto-match OINV |
| `account.balance_updated` | Balance change | Trigger balance sync flow |
| `transfer.completed` | Inter-account FX done | Update JE with actual rate |
| `statement.ready` | Daily statement available | Trigger full reconciliation sync |

### 10.2 SAP B1 → Middleware (Service Layer Alerts)

| SAP B1 Event | Table | Middleware Action |
|-------------|-------|-------------------|
| A/P Invoice Added | OPCH | Index for future payment matching |
| A/R Invoice Added | OINV | Create Fyorin collection link (if configured) |
| Outgoing Payment Added | OVPM | Trigger Fyorin payment initiation |
| BP Master Data Changed | OCRD/CRD2 | Sync beneficiary to Fyorin |
| Manual JE Posted (inter-bank) | OJDT | Trigger Fyorin inter-account transfer |

### 10.3 Webhook Security

- **Signature Verification**: HMAC-SHA256 on request body with shared secret
- **Replay Protection**: Timestamp check (reject if > 5 min old) + idempotency key dedup
- **IP Allowlisting**: Fyorin's webhook source IPs (if provided)
- **TLS 1.3**: Mandatory for all webhook endpoints

---

## 11. Error Handling & Retry Strategy

### 11.1 Retry Policy

| Error Type | Retry Strategy | Max Retries | Backoff |
|-----------|---------------|-------------|---------|
| Network timeout | Immediate retry | 3 | Exponential: 1s, 5s, 25s |
| Fyorin 429 (rate limit) | Wait + retry | 5 | Respect `Retry-After` header |
| Fyorin 500 (server error) | Delayed retry | 5 | Exponential: 10s, 30s, 90s, 270s, 810s |
| SAP B1 session expired | Re-login + retry | 2 | Immediate after new session |
| SAP B1 lock conflict | Delayed retry | 3 | Fixed: 5s, 10s, 20s |
| Validation error (4xx) | No retry → DLQ | 0 | Alert immediately |
| Payment compliance hold | No retry → manual | 0 | Alert compliance team |

### 11.2 Compensation / Saga Rollback

| Saga Step | Compensation Action |
|-----------|-------------------|
| Fyorin payment created but SAP B1 update fails | Retry SAP B1 update 3x → if still fails, queue for manual resolution (payment still valid) |
| SAP B1 OVPM created but Fyorin payment fails | Cancel OVPM in SAP B1 (Data → Cancel), post reversal JE |
| Fyorin collection received but ORCT creation fails | Retry ORCT creation → if fails, create as Payment on Account (no invoice match) |
| Balance sync detects irreconcilable variance | Flag for manual investigation, do NOT auto-adjust if variance > threshold (default: 100 units local currency) |

### 11.3 Dead Letter Queue (DLQ)

Failed events that exhaust retries are persisted to DLQ with:
- Original event payload
- All retry attempt timestamps + error responses
- Correlation ID linking to SAP B1 document
- Suggested remediation action
- Priority level (P1: payment stuck, P2: recon mismatch, P3: sync delay)

---

## 12. Security & Compliance

### 12.1 Authentication

| System | Method | Details |
|--------|--------|---------|
| SAP B1 Service Layer | Session + HTTPS | B1 session token, 30-min TTL, auto-refresh |
| Fyorin API | OAuth 2.0 / API Key | Bearer token in Authorization header |
| Middleware ↔ both systems | mTLS | Client certificates for production |
| Webhook endpoints | HMAC-SHA256 | Shared secret per webhook subscription |

### 12.2 Data Protection

| Concern | Mitigation |
|---------|------------|
| PII in transit | TLS 1.3 everywhere; no PII in URL params |
| PII at rest | AES-256 encryption for state store; bank details encrypted |
| Audit compliance | Immutable audit log; 7-year retention |
| Access control | RBAC on middleware; SAP B1 authorization by form |
| Secrets management | Vault / Key Management Service; no hardcoded credentials |

### 12.3 Compliance Considerations

| Regulation | Relevance | Middleware Handling |
|-----------|-----------|-------------------|
| PSD2 (EU) | Strong Customer Authentication for payments | Fyorin handles SCA; middleware passes through |
| GDPR | BP personal data in transit | Data minimization; only transmit required fields |
| SOX (if applicable) | Segregation of duties for payment approval | SAP B1 approval workflows before OVPM creation |
| AML/KYC | Beneficiary screening | Fyorin's built-in compliance; middleware logs screening results |

---

## 13. Deployment Topology

### Option A: On-Premise SAP B1 + Cloud Middleware

```
┌──────────────────────┐         ┌──────────────────────┐
│  Customer Data Center │         │     Cloud (BTP/AWS)   │
│                       │         │                       │
│  SAP B1 Server        │  VPN/  │  Middleware Container  │
│  (HANA or SQL)        │◄──────►│  (Docker / K8s)       │
│                       │ IPSec  │                       │
│  Service Layer        │         │  PostgreSQL           │
│  (port 50000)         │         │  Redis                │
│                       │         │  Monitoring           │
└──────────────────────┘         └───────────┬───────────┘
                                              │
                                         HTTPS (internet)
                                              │
                                   ┌──────────┴───────────┐
                                   │    Fyorin Platform    │
                                   │    (Cloud)            │
                                   └──────────────────────┘
```

### Option B: SAP B1 Cloud + Cloud Middleware

```
┌──────────────────────┐    ┌──────────────────┐    ┌──────────────────┐
│  SAP B1 Cloud        │    │  Middleware       │    │  Fyorin Platform │
│  (SAP-hosted HANA)   │◄──►│  (same cloud     │◄──►│  (Cloud)         │
│                       │    │   region)        │    │                  │
│  Service Layer (HTTPS)│    │  Low latency     │    │  APIs + Webhooks │
└──────────────────────┘    └──────────────────┘    └──────────────────┘
```

---

## 14. Implementation Roadmap

### Phase 1: Foundation (Weeks 1-4)

| Week | Deliverable |
|------|------------|
| 1 | Middleware scaffolding; SAP B1 Service Layer connectivity; Fyorin API sandbox access |
| 2 | Master data sync: OCRD/CRD2 → Fyorin beneficiaries; Account mapping table |
| 3 | Exchange rate sync (ORTT ↔ Fyorin FX rates); Balance polling |
| 4 | End-to-end connectivity test; Webhook endpoint deployed with signature verification |

### Phase 2: Outgoing Payments (Weeks 5-8)

| Week | Deliverable |
|------|------------|
| 5 | OVPM → Fyorin payment flow (single payment, domestic) |
| 6 | Cross-border payments with FX; Payment rail selection logic |
| 7 | Payment Wizard batch integration; Payment Order Run flow |
| 8 | Failure handling, compensation, DLQ; UAT with AP team |

### Phase 3: Incoming Payments (Weeks 9-11)

| Week | Deliverable |
|------|------------|
| 9 | Fyorin collection → ORCT creation; Customer matching engine |
| 10 | Partial payment handling; Payment on Account fallback |
| 11 | Collection link generation from OINV; UAT with AR team |

### Phase 4: Reconciliation (Weeks 12-14)

| Week | Deliverable |
|------|------------|
| 12 | Fyorin transaction feed → OBNK import (virtual bank statement) |
| 13 | BSP auto-matching rules; End-of-day reconciliation report |
| 14 | Balance reconciliation with variance alerts; Month-end close testing |

### Phase 5: Hardening & Go-Live (Weeks 15-16)

| Week | Deliverable |
|------|------------|
| 15 | Performance testing; Security audit; Monitoring dashboards |
| 16 | Go-live with parallel run (manual + automated); Cutover to full automation |

---

## Appendix A: SAP B1 UDF (User-Defined Fields) Required

| Table | UDF Name | Type | Purpose |
|-------|---------|------|---------|
| OVPM | U_FyorinRef | Alphanumeric(50) | Fyorin transaction ID |
| OVPM | U_FyorinStatus | Alphanumeric(20) | PENDING / COMPLETED / FAILED |
| ORCT | U_FyorinRef | Alphanumeric(50) | Fyorin collection/tx ID |
| ORCT | U_FyorinMatchConf | Alphanumeric(10) | AUTO / MANUAL / PARTIAL |
| OACT | U_FyorinAcctId | Alphanumeric(50) | Mapped Fyorin account ID |
| OACT | U_FyorinBalance | Decimal | Last synced Fyorin balance |
| OACT | U_FyorinSyncTS | DateTime | Last balance sync timestamp |
| OCRD | U_FyorinBenefId | Alphanumeric(50) | Fyorin beneficiary ID |

## Appendix B: Glossary

| Term | Definition |
|------|-----------|
| BSP | Bank Statement Processing — SAP B1's automated bank reconciliation module |
| DLQ | Dead Letter Queue — persistent storage for failed events |
| JE | Journal Entry (OJDT/JDT1) |
| OVPM / ORCT | Outgoing Payment / Incoming Receipt tables in SAP B1 |
| Saga | Distributed transaction pattern using compensating actions |
| UDF | User-Defined Field — custom fields added to SAP B1 tables |
| Service Layer | SAP B1's RESTful OData API for CRUD operations |
| DI API | SAP B1's COM/SDK-based data interface (alternative to Service Layer) |
