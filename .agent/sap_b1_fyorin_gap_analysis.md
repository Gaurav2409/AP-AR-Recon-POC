# SAP B1 × Fyorin Integration Blueprint — Production Readiness Gap Analysis

**Version:** 1.0 | **Date:** February 2026 | **Status:** Critical Review
**Reviewer:** Architecture Review | **Severity Scale:** 🔴 Blocker · 🟡 Major · 🟢 Minor

---

## Executive Summary

The V1 blueprint is architecturally sound in its _intent_ — the data model mappings (OCRD→Beneficiary, OVPM→Payment, OBNK→Statement) and the saga-based orchestration pattern are correct. However, a production-readiness audit surfaced **5 blocker-grade gaps**, **6 major gaps**, and **4 minor gaps** that would cause the integration to fail in a real deployment. The most critical findings:

1. **SAP B1 has no native webhook or event push capability** — the blueprint assumed "Service Layer alerts" which do not exist
2. **Fyorin does not publish a public developer REST API** — their ERP integrations are pre-built connectors (NetSuite, Dynamics only); SAP B1 is not a supported ERP
3. **The Payment Wizard is a UI-only workflow** — it cannot be triggered or intercepted via the Service Layer API
4. **Exchange rate updates require a legacy bridge method** — not the REST endpoint assumed in the blueprint
5. **Bank Statement Processing (BSP) API is country-restricted** and requires explicit activation

This addendum corrects each gap with a researched, production-viable alternative.

---

## Gap Register

### 🔴 GAP-01: SAP B1 Has No Native Event Push / Webhooks

**What the blueprint assumed:**
> "SAP B1 Service Layer subscription handler" and "SAP B1 Service Layer alerts" would push events (new OVPM, new OPCH, BP changes) to the middleware in real time.

**What research found:**
The SAP B1 Service Layer is a stateless REST/OData API. It has **no built-in webhook, subscription, or event notification mechanism**. The SAP community confirms: _"currently it is not possible to do any kind of webhooks or notifications with the Service Layer"_ (SAP Community, 2022). This is fundamentally different from SAP S/4HANA's Event Mesh.

**Production-viable alternatives (ranked):**

| Option | Mechanism | Latency | Complexity | Recommended? |
|--------|-----------|---------|------------|--------------|
| **A. B1 Integration Framework (B1if)** | Event Sender subscribes to object types (e.g., type 46=Outgoing Payment, type 13=A/R Invoice). On transaction commit, B1if captures the event and can forward via HTTP POST to middleware. | Near real-time (seconds) | Medium — requires B1if setup, scenario development | ✅ **Primary** |
| **B. Transaction Notification Stored Procedures** | `SBO_SP_PostTransactionNotice` fires after every transaction commit. Custom logic can write to a staging table or call an external HTTP endpoint (via CLR/HANA XS). | Near real-time | Medium-High — database-level, no rollback safety | ✅ **Secondary / fallback** |
| **C. Polling via Service Layer** | Middleware polls `GET /OutgoingPayments?$filter=CreateDate gt '...'` every N minutes. | 1-5 min delay | Low | ✅ **Fallback for missed events** |
| **D. HANA Database Triggers** | HANA-only. Create triggers on OVPM/ORCT tables to write to a change queue table. Middleware polls the queue. | Near real-time | High — unsupported by SAP, voids support | ❌ Not recommended |

**Revised architecture:**
```
SAP B1 Transaction Commit
        │
        ├──► B1if Event Sender (object type filter)
        │         │
        │         ▼
        │    B1if HTTP Outbound Call ──► Middleware webhook endpoint
        │
        └──► SBO_SP_PostTransactionNotice (backup)
                  │
                  ▼
             Staging table (queue) ◄── Middleware polls every 60s
```

**Impact on blueprint:** Sections 9.2, 10.2 must be fully rewritten. The "SAP B1 → Middleware" event path changes from push to B1if-mediated push + polling fallback. The middleware no longer "subscribes" to Service Layer — it receives HTTP POSTs from B1if or polls staged changes.

---

### 🔴 GAP-02: Fyorin Does Not Publish a Public Developer REST API

**What the blueprint assumed:**
Detailed Fyorin API endpoints like `POST /payments`, `GET /accounts/{id}/balance`, `GET /fx/rates`, `GET /transactions`, with webhook event types like `payment.created`, `payment.completed`, `collection.received`.

**What research found:**
Fyorin's website describes API connectivity as _"out-of-the-box connectivity to your pre-existing bank, accounting tool or ERP of choice"_ but only names **NetSuite** and **Microsoft Dynamics** as native two-way integrations. There is:
- No public API reference documentation (no docs.fyorin.com or similar)
- No Swagger/OpenAPI specification published
- No sandbox/developer portal
- No mention of SAP Business One as a supported ERP

Fyorin positions itself as a treasury platform with pre-built connectors, not as a developer-facing API-first payments platform (contrast with Wise, Stripe, or Nium which publish full API docs).

**Impact:** The entire Fyorin-side of the integration (every API call, every webhook contract, every field mapping) is **speculative**. The blueprint's Fyorin API surface is a best-guess based on what treasury platforms typically offer, not on documented reality.

**Remediation options:**

| Option | Action | Timeline |
|--------|--------|----------|
| **A. Engage Fyorin directly** | Request API documentation, sandbox access, and confirm SAP B1 is supportable. Ask specifically: (1) Do you have a REST API for payments? (2) Do you support webhooks for payment status? (3) Can we get a sandbox? (4) What ERP connectors exist beyond NetSuite/Dynamics? | Week 0-1 |
| **B. Use Fyorin's existing connector model** | If Fyorin only offers pre-built connectors, the "middleware" layer may need to be a Fyorin-side adapter that maps SAP B1 data into a format Fyorin's existing ingestion layer understands (likely CSV/SFTP file-based, similar to bank file exchange). | Depends on Fyorin |
| **C. Substitute Fyorin with an API-first alternative** | If Fyorin cannot provide API access, consider alternatives with published APIs: **Wise Business API**, **Nium**, **Airwallex**, **Currencycloud (Visa)**, or **Banking Circle** — all of which publish full REST API docs, webhooks, and sandboxes. | Week 1-2 (evaluation) |

**Recommendation:** Option A first. If Fyorin cannot provide API docs and sandbox within 2 weeks, escalate to Option C. The blueprint's architecture is sound for any API-first payments platform — only the field mappings change.

---

### 🔴 GAP-03: Payment Wizard Is UI-Only — Not API-Accessible

**What the blueprint assumed:**
> "Payment Wizard creates batch payments... Middleware iterates VPM2 rows..." and "Payment Order Runs" can be intercepted/triggered programmatically.

**What research found:**
The SAP B1 Payment Wizard is a **multi-step UI wizard** (Banking → Payment Wizard) with 8 sequential screens. It is NOT exposed as a Service Layer endpoint or DI API service. You cannot:
- Programmatically start a Payment Wizard run
- Intercept the "Recommendation" step
- Trigger "Execute Payment Run" via API

What IS available via the Service Layer:
- `POST /VendorPayments` (create individual outgoing payments)
- `POST /OutgoingPayments` (same, with invoice allocation via PaymentInvoices collection)

**Revised approach:**

Instead of intercepting the Payment Wizard, the middleware must **replicate its logic**:

```
Middleware "Virtual Payment Wizard":

1. Query open A/P invoices:
   GET /PurchaseInvoices?$filter=DocumentStatus eq 'bost_Open'
     &$select=DocEntry,CardCode,DocTotal,DocCur,DocDueDate,DocDate

2. Group by vendor (CardCode) + currency (DocCur)

3. Apply selection criteria:
   - Due date <= payment run date + tolerance days
   - Minimum amount threshold
   - Vendor not on hold (OCRD.frozenFor eq 'tNO')

4. For each vendor group:
   POST /VendorPayments
   {
     "CardCode": "V001",
     "DocDate": "2026-02-22",
     "TransferAccount": "1010-EUR",
     "PaymentInvoices": [
       {"DocEntry": 1001, "InvoiceType": "it_PurchaseInvoice", "AppliedFC": 5000},
       {"DocEntry": 1002, "InvoiceType": "it_PurchaseInvoice", "AppliedFC": 3200}
     ]
   }

5. Each POST creates OVPM + VPM2 rows + automatic JE (OJDT)

6. B1if captures OVPM creation event → forwards to middleware → triggers Fyorin payment
```

**Impact on blueprint:** Section 5.3 (Payment Wizard Batches) must be rewritten. The middleware absorbs the batch grouping/selection logic. The user can still use the Payment Wizard manually for domestic payments — only Fyorin-routed cross-border payments use the middleware path.

---

### 🔴 GAP-04: Exchange Rate API Uses Legacy Bridge Method

**What the blueprint assumed:**
> `POST /ExchangeRates` — a standard REST endpoint to update rates in the ORTT table.

**What research found:**
There is **no `POST /ExchangeRates` REST endpoint** in the SAP B1 Service Layer. Exchange rate updates use one of two methods:

**Method 1: Service Layer bridge service (confirmed working)**
```
POST /SBOBobService_SetCurrencyRate
{
  "Currency": "USD",
  "Rate": "1.0842",
  "RateDate": "20260222"
}
```
- Sets ONE currency rate per call (not bulk)
- Rate is relative to the local currency
- Date format: YYYYMMDD (not ISO 8601)

**Method 2: DI API (programmatic)**
```csharp
SBObob.SetCurrencyRate("USD", DateTime.Now, 1.0842, true);
```

**Revised approach for FX sync:**
```
Middleware FX Rate Sync (every 15 min):

1. GET Fyorin FX rates (assuming API exists — see GAP-02)

2. For each currency pair:
   POST /Login → get session
   POST /SBOBobService_SetCurrencyRate
   {
     "Currency": "{target_ccy}",
     "Rate": "{rate_vs_local_ccy}",
     "RateDate": "{YYYYMMDD}"
   }
   → Repeat for each currency (sequential, not bulk)

3. Rate conversion note:
   - SAP B1 stores rates as: 1 Local Currency = X Foreign Currency
   - Fyorin likely provides: 1 Base = X Quote
   - Middleware must convert: if SAP local=EUR and Fyorin gives EUR/USD=1.08,
     then SAP rate = 1.08 (direct)
   - But if Fyorin gives USD/EUR=0.923, then SAP rate = 1/0.923 = 1.0834
```

**Impact on blueprint:** Section 7.3 endpoint changes from `/ExchangeRates` to `/SBOBobService_SetCurrencyRate`. Must handle sequential calls (one per currency pair) and rate direction conversion.

---

### 🔴 GAP-05: Bank Statement Processing API Is Country-Restricted and Requires Activation

**What the blueprint assumed:**
> Universal `POST /BankStatements` endpoint to import statement lines (OBNK rows).

**What research found:**
The BankStatements service via DI API (BankStatementsService) has critical constraints:
- **Country-specific**: Only available for Austria, Belgium, Czech Republic, Germany, Denmark, Finland, France, Netherlands, Norway, and Sweden
- **Requires explicit activation**: Administration → System Initialization → Company Details → Basic Initialization → "Install Bank Statement Process"
- **Not universal**: Companies in the US, UK, Malta, Spain, Italy, Greece (your target markets) may not have BSP available or may have a different implementation
- The Service Layer equivalent may have limited support vs. the DI API

**Revised approach:**

| Client Country | BSP Available? | Alternative |
|---------------|----------------|-------------|
| EU (listed countries) | Yes | Use BSP API after activation |
| EU (unlisted: Malta, Spain, Italy, Greece) | Possibly — check SAP B1 localization | If not: use BankPages or manual reconciliation import |
| US, UK | Typically no BSP | Use BankPages object + external reconciliation matching |

**Fallback: BankPages approach**
```
Instead of BSP, use the BankPages entity:
POST /BankPages
{
  "AccountCode": "1010-EUR",
  "Sequence": 1,
  "DueDate": "2026-02-22",
  "Debit": 5000.00,
  "Details": "OVPM-1234 | FY-TX-98765",
  "Reference": "FYORIN-98765"
}

Then trigger external reconciliation matching via:
POST /ExternalReconciliationsService_Reconcile
```

**Impact on blueprint:** Section 8 (Reconciliation) needs a country-detection layer. The "Fyorin as virtual bank statement provider" concept works, but the technical method varies by localization.

---

### 🟡 GAP-06: Service Layer Session Management & Rate Limits

**What the blueprint underestimated:**
The blueprint treats the Service Layer as a standard REST API. In production, SAP B1 Service Layer has significant operational constraints.

**Research findings:**

| Constraint | Detail | Production Impact |
|-----------|--------|-------------------|
| **Session-based auth** | `POST /Login` returns session cookie. Sessions expire after ~30 min of inactivity. | Middleware must implement session pooling with keep-alive pings |
| **Default page size: 20 records** | `GET /PurchaseInvoices` returns only 20 rows. Must use `$top` and `$skip` for pagination, or `odata.nextLink`. | Open invoice queries for Payment Wizard logic may require many calls |
| **Concurrent request limit: ~40** | Performance degrades beyond 40 concurrent requests. | Middleware must throttle parallel calls; batch operations not supported |
| **No multi-table joins** | Each endpoint returns one entity. Cannot join OVPM + VPM2 + OCRD in a single query. | Multiple sequential API calls needed per payment — increases latency |
| **No ad-hoc SQL** | Complex queries must be pre-saved in Query Manager, then called via `POST /SQLQueries('name')/List` | Reconciliation match queries need pre-defined stored queries |
| **Session drop = data loss risk** | If session drops mid-POST, partial data may be committed | Every write must be wrapped in idempotency check |

**Required middleware additions:**

```
Service Layer Connection Manager:
├── Session Pool (3-5 sessions, rotating)
├── Keep-Alive Timer (ping /Login every 25 min)
├── Rate Limiter (max 30 concurrent, queued beyond)
├── Pagination Handler (auto-follow odata.nextLink)
├── Retry-on-401 (auto re-login on session expiry)
└── Query Cache (pre-saved SQL queries for complex lookups)
```

---

### 🟡 GAP-07: Fyorin's Native ERP Connector Model vs. Custom API Integration

**Issue:** Fyorin describes _"two-way sync"_ with ERPs as a product feature, not a developer tool. Their integration model appears to be:

1. Fyorin provides a pre-built connector (e.g., for NetSuite via SuiteTalk, for Dynamics via Dataverse)
2. The connector handles data mapping, sync scheduling, and error handling
3. The customer configures it through Fyorin's UI — no middleware needed

**If this is the case for SAP B1:**
- Fyorin would need to BUILD a SAP B1 connector (since none exists today)
- OR we build a custom adapter that presents SAP B1 data in a format Fyorin's generic ingestion layer can consume (possibly via file export: CSV, MT940, ISO 20022 XML)

**Impact:** The middleware architecture might need to include a **file-based bridge** as an alternative to REST APIs:

```
SAP B1 → Middleware → Generate ISO 20022 pain.001 (payment initiation)
                    → SFTP upload to Fyorin

Fyorin  → Generate camt.053 (bank statement)
        → SFTP download → Middleware → Import to SAP B1 BSP
```

This is how most traditional treasury integrations work and may be more realistic than the REST-first approach if Fyorin doesn't expose APIs.

---

### 🟡 GAP-08: Missing Approval Workflow Before Payment Execution

**What the blueprint assumed:**
Payments flow directly from OVPM creation → Fyorin execution.

**Production reality:**
Most finance teams require **payment approval** before execution. SAP B1 has basic approval workflows (Administration → Approval Procedures) but these are UI-driven. The blueprint has no concept of:
- Dual approval for payments above a threshold
- Segregation of duties (creator ≠ approver ≠ executor)
- SOX/PSD2 compliance gates

**Required addition:**

```
OVPM Created (status: Draft/Pending)
       │
       ▼
Middleware checks approval rules:
├── Amount < €5,000 → Auto-approve
├── Amount €5,000-€50,000 → Single approval required
└── Amount > €50,000 → Dual approval required
       │
       ▼
Send approval request (email/Slack/Teams notification)
       │
       ▼
Approver confirms via UI or API callback
       │
       ▼
Middleware triggers Fyorin payment execution
```

---

### 🟡 GAP-09: No Handling of SAP B1 Document Numbering & Period Lock Conflicts

**Issue:** The blueprint doesn't address:

1. **Posting Period Locks**: If the middleware tries to create an ORCT with a posting date in a locked period, the Service Layer will reject with error -5002. This is common during month-end close when accounting locks past periods.

2. **Document Numbering Series**: SAP B1 uses configurable numbering series. If BSP creates payments with a different series than manual payments, numbering gaps appear and confuse auditors.

3. **Fiscal Year Boundaries**: ORCT/OVPM created near fiscal year end may trigger period-end closing conflicts.

**Required additions:**
- Middleware must query current open period before posting: `GET /PostingPeriods?$filter=Status eq 'pps_Open'`
- Middleware must use the correct document series (configurable per flow)
- Buffer zone: no automated posting during month-end close window (configurable blackout dates)

---

### 🟡 GAP-10: Incomplete Error Taxonomy for Financial Posting Failures

**Issue:** The blueprint's error handling (Section 11) covers network and API errors but misses **business logic errors** that SAP B1 will throw:

| Error Code | SAP B1 Message | Cause | Handling |
|-----------|---------------|-------|----------|
| -5002 | "Only transactions within a specified period allowed" | Posting date in locked period | Retry with current period date or queue for manual review |
| -2028 | "Budget error" | Exceeds defined budget for GL account | Alert finance, hold payment |
| -10 | "Object locked by another user" | Concurrent access to same BP or account | Retry after 5s backoff |
| -1108 | "Exchange rate for currency not defined" | Missing FX rate for posting date | Trigger FX sync first, then retry |
| -5001 | "Business partner blocked" | Vendor on hold | Alert AP, skip this vendor in batch |
| -1029 | "Due date must be later than posting date" | Invalid date combination | Correct dates, retry |
| -2035 | "Control account: posting not allowed" | Direct posting to AR/AP control account | Fix GL mapping, alert developer |

**Impact:** Section 11 needs a complete SAP B1 business error taxonomy with specific remediation actions per error code.

---

### 🟡 GAP-11: Multi-Entity / Multi-Company Not Addressed

**Issue:** SAP B1 is commonly deployed as one database per company (subsidiary). For multi-entity organizations (which is Fyorin's sweet spot for treasury consolidation), the blueprint doesn't address:

- How middleware authenticates to multiple SAP B1 company databases
- Intercompany payment netting
- Consolidated balance views across entities
- Cross-company journal entries

**Required addition:** The middleware needs a company registry:

```json
{
  "companies": [
    {
      "company_id": "EU_HQ",
      "sap_db": "SBODemo_EU",
      "sap_url": "https://sap-eu:50000/b1s/v2",
      "local_currency": "EUR",
      "fyorin_accounts": ["EUR-001", "USD-001"]
    },
    {
      "company_id": "UK_SUB",
      "sap_db": "SBODemo_UK",
      "sap_url": "https://sap-uk:50000/b1s/v2",
      "local_currency": "GBP",
      "fyorin_accounts": ["GBP-001"]
    }
  ]
}
```

---

### 🟢 GAP-12: Missing Data Migration & Initial Sync Strategy

**Issue:** The blueprint has a 16-week roadmap starting from "Week 1: Middleware scaffolding" but no mention of:
- Initial load of existing Business Partners (OCRD/CRD2) into Fyorin
- Historical open invoice sync
- Bank account mapping validation
- Parallel run strategy (run old bank process alongside Fyorin for 1-2 months)

---

### 🟢 GAP-13: No Monitoring & Alerting Specification

**Issue:** The blueprint mentions "Grafana + Prometheus" or "SAP Cloud ALM" in the technology options table but provides no specification for:
- What metrics to monitor (payment success rate, reconciliation match rate, sync lag)
- Alert thresholds (e.g., >3 failed payments in 1 hour → P1 alert)
- Dashboard design for the finance team vs. the operations team
- Audit log retention and query interface

---

### 🟢 GAP-14: Blueprint Assumes SAP B1 HANA Edition

**Issue:** Several architectural decisions assume SAP B1 is running on HANA:
- Service Layer is HANA-native (SQL Server deployment has Service Layer since v10.0 but with limitations)
- HANA XS for exchange rate scheduling
- Semantic Layer views for complex queries

If the customer runs SAP B1 on Microsoft SQL Server, the middleware must use DI API (COM-based, Windows-only) for some operations instead of Service Layer, significantly impacting the deployment topology.

---

### 🟢 GAP-15: No Rollback / Disaster Recovery Plan

**Issue:** The saga pattern describes compensating transactions but doesn't address:
- What happens if SAP B1 is down for maintenance while Fyorin payments are in-flight?
- How to replay events after a middleware crash (event sourcing / journal)
- Database backup coordination between SAP B1 and middleware state store
- RTO/RPO targets for the integration layer

---

## Revised Architecture Summary

```
┌──────────────────────────────────────────────────────────────────┐
│                      SAP BUSINESS ONE                             │
│                                                                   │
│  Service Layer (REST/OData v4)     B1if (Integration Framework)  │
│  ├── GET/POST business objects     ├── Event Sender (object       │
│  ├── Session-based auth            │   type subscriptions)        │
│  ├── 20-record pagination          ├── HTTP outbound to           │
│  └── SBOBobService bridge          │   middleware                 │
│                                    └── Scenario monitoring        │
│                                                                   │
│  SBO_SP_PostTransactionNotice (DB-level backup)                  │
│  └── Writes to staging queue table                               │
└──────────────────────────┬──────────────────┬────────────────────┘
                           │                  │
              Service Layer REST        B1if HTTP POST
              (polling + on-demand)     (near real-time push)
                           │                  │
┌──────────────────────────┴──────────────────┴────────────────────┐
│                    INTEGRATION MIDDLEWARE                          │
│                                                                   │
│  ┌─────────────────────┐  ┌──────────────────────────────────┐   │
│  │ SL Connection Mgr   │  │ Event Ingestion Layer            │   │
│  │ • Session pool (5)  │  │ • B1if webhook receiver          │   │
│  │ • Keep-alive pings  │  │ • Staging table poller (60s)     │   │
│  │ • Pagination handler│  │ • Fyorin webhook receiver        │   │
│  │ • Rate limiter (30) │  │ • Deduplication (idempotency)    │   │
│  └─────────────────────┘  └──────────────────────────────────┘   │
│                                                                   │
│  ┌─────────────────────┐  ┌──────────────────────────────────┐   │
│  │ Virtual Pay Wizard  │  │ Approval Engine                  │   │
│  │ • Query open AP     │  │ • Threshold rules                │   │
│  │ • Group by vendor   │  │ • Dual approval for >€50K        │   │
│  │ • Apply criteria    │  │ • Notification dispatch          │   │
│  │ • Create OVPM+VPM2  │  │ • Audit trail                   │   │
│  └─────────────────────┘  └──────────────────────────────────┘   │
│                                                                   │
│  ┌─────────────────────┐  ┌──────────────────────────────────┐   │
│  │ Company Registry    │  │ Period/Error Guard               │   │
│  │ • Multi-DB auth     │  │ • Check open posting period      │   │
│  │ • Currency mapping  │  │ • SAP B1 error taxonomy          │   │
│  │ • Account registry  │  │ • Blackout date calendar         │   │
│  └─────────────────────┘  └──────────────────────────────────┘   │
│                                                                   │
│  ┌────────────────────────────────────────────────────────────┐  │
│  │ FX Rate Sync (SBOBobService_SetCurrencyRate, sequential)  │  │
│  │ Reconciliation (BSP where available, BankPages fallback)  │  │
│  │ Saga Orchestrator + DLQ + Audit Log                       │  │
│  └────────────────────────────────────────────────────────────┘  │
└──────────────────────────────────┬───────────────────────────────┘
                                   │
                            REST API or File-based
                            (TBD pending Fyorin API access)
                                   │
┌──────────────────────────────────┴───────────────────────────────┐
│                         FYORIN PLATFORM                           │
│                                                                   │
│  Option A: REST API (if available)                               │
│  ├── Payments, Accounts, FX, Transactions endpoints              │
│  └── Webhooks for payment lifecycle events                       │
│                                                                   │
│  Option B: File-based (if API not available)                     │
│  ├── pain.001 XML upload via SFTP (payment initiation)           │
│  ├── camt.053 XML download (bank statements)                    │
│  └── CSV balance/rate exports                                    │
│                                                                   │
│  Option C: Pre-built connector (if Fyorin builds one for SAP B1) │
│  └── Fyorin manages the sync — middleware reduces to thin proxy  │
└──────────────────────────────────────────────────────────────────┘
```

---

## Priority Action Items

| # | Action | Owner | Deadline | Blocker? |
|---|--------|-------|----------|----------|
| 1 | **Contact Fyorin** — request API docs, sandbox, SAP B1 support status | Product/BD | Week 0 | 🔴 Yes |
| 2 | **Confirm SAP B1 version & DB** — HANA vs SQL Server, B1if installed? | Technical | Week 0 | 🔴 Yes |
| 3 | **Confirm target countries** — Check BSP availability for Malta, Spain, Italy, Greece | Functional | Week 0 | 🔴 Yes |
| 4 | **Prototype B1if Event Sender** — Set up event forwarding for OVPM (type 46) | Developer | Week 1-2 | 🔴 Yes |
| 5 | **Build SL Connection Manager** — Session pool, pagination, rate limiting | Developer | Week 1-2 | 🟡 High |
| 6 | **Implement Virtual Payment Wizard** — Replace Payment Wizard dependency | Developer | Week 3-4 | 🟡 High |
| 7 | **FX rate sync via SBOBobService** — Sequential per-currency updates | Developer | Week 2 | 🟡 High |
| 8 | **Design approval workflow** — Rules engine for payment authorization | Architect | Week 2-3 | 🟡 High |
| 9 | **SAP B1 error taxonomy** — Map all business error codes to handling strategies | Functional | Week 2 | 🟡 Medium |
| 10 | **Data migration plan** — Initial BP, open invoice, bank account sync | Functional | Week 3 | 🟢 Medium |

---

## Conclusion

The V1 blueprint correctly identified the right SAP B1 tables, the right integration patterns (saga, event-driven), and the right data flows. What it missed is the **operational reality** of both platforms:

- SAP B1 is a traditional SMB ERP with limited integration primitives — it requires workarounds (B1if, stored procedures, polling) that enterprise ERPs handle natively.
- Fyorin is a treasury platform optimized for pre-built ERP connectors, not a payments API platform — the availability of a programmatic API is unconfirmed and is the single biggest blocker.

**The architecture is 70% valid.** The remaining 30% requires platform-specific engineering that can only be finalized after confirming Fyorin's API surface and the customer's SAP B1 deployment details. The priority action items above should unblock the critical path within 2 weeks.
