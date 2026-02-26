# Fyorin Connector for SAP Business One — Integration Architecture Blueprint

**Version:** 3.0 | **Date:** February 2026 | **Status:** Production-Ready Draft (Hardened)
**Scope:** Payables · Receivables · Multi-Currency Accounts · Reconciliation · FX
**Pattern:** Bidirectional Full Sync · Event-Driven · File-Based Fallback
**V2.1→V3.0 Delta:** Fatal transactional logic fixes, session management overhaul, airgap security architecture, UDF/UDT/UDV/UDO API provisioning, OData v4 syntax corrections

---

## Change Log (V2.1 → V3.0)

| # | Change | Severity | Sections Affected |
|---|--------|----------|-------------------|
| 1 | **Eliminated Virtual Payment Wizard** — connector no longer replicates batch logic; mandates native SAP B1 Payment Wizard for OVPM generation; connector strictly intercepts and executes | Fatal Fix | §1.2, §3.1, §8.1, §13 (replaced) |
| 2 | **Corrected Saga Rollback for Fiat Payments** — cross-border SWIFT/SEPA payments cannot be programmatically cancelled; SAP writeback failures now park in Suspense Ledger with P1 alert | Fatal Fix | §8.1, §15 |
| 3 | **Hardened Tier 2 Event Capture** — staging table is now unindexed heap; polling uses NOLOCK / READ_UNCOMMITTED to prevent cascading deadlocks | Fatal Fix | §7.4 |
| 4 | **Killed Keep-Alive Anti-Pattern** — replaced 30-min TTL / 25-min ping with aggressive session recycling (hard-kill every 500 requests or 2 hours) | Critical | §6.1, §6.2 |
| 5 | **OData v4 Syntax Correction** — `odata.nextLink` → `@odata.nextLink` per OData v4 spec | Major | §3.1, §6.1 |
| 6 | **Pagination Fallback** — added cursor-based `$filter=DocEntry gt X` fallback for expired `@odata.nextLink` tokens | Major | §6.1 |
| 7 | **Return-No-Content Optimization** — `Prefer: return-no-content` header on all POST writes to reduce HANA serialization overhead | Major | §6.3, §8.1 |
| 8 | **Airgap Security Architecture** — SAP B1 Service Layer (port 50000) never exposed to internet; two deployment models documented (BTP Cloud Connector + WSS polling agent) | Critical | §16, §17 |
| 9 | **UDF/UDT/UDV/UDO API Provisioning** — full Service Layer API payloads for auto-provisioning all SAP B1 customizations during setup wizard | Major | §5.5, §5.6, §5.7, §5.8 (new) |

---

## Table of Contents

1. [Connector Product Vision](#1-connector-product-vision)
2. [System Landscape](#2-system-landscape)
3. [SAP B1 Platform Constraints & Workarounds](#3-sap-b1-platform-constraints--workarounds)
4. [Connector Interface Contract (Fyorin Side)](#4-connector-interface-contract-fyorin-side)
5. [Data Model Mapping](#5-data-model-mapping)
6. [SAP B1 Service Layer Connection Manager](#6-sap-b1-service-layer-connection-manager)
7. [SAP B1 Event Capture Layer](#7-sap-b1-event-capture-layer)
8. [Flow 1: Payables — A/P Invoice → Cross-Border Payment](#8-flow-1-payables)
9. [Flow 2: Receivables — Inbound Funds → A/R Clearing](#9-flow-2-receivables)
10. [Flow 3: Multi-Currency Accounts & FX](#10-flow-3-multi-currency-accounts--fx)
11. [Flow 4: Reconciliation & Bank Statement Sync](#11-flow-4-reconciliation--bank-statement-sync)
12. [Approval Workflow Engine](#12-approval-workflow-engine)
13. [Native Payment Wizard Integration (Batch Payments)](#13-native-payment-wizard-integration)
14. [Multi-Company Registry](#14-multi-company-registry)
15. [Error Handling, Suspense Ledger & SAP B1 Error Taxonomy](#15-error-handling--sap-b1-error-taxonomy)
16. [Security, Compliance & Airgap Architecture](#16-security--compliance)
17. [Deployment Topology](#17-deployment-topology)
18. [Data Migration & Initial Sync](#18-data-migration--initial-sync)
19. [Monitoring, Alerting & Observability](#19-monitoring-alerting--observability)
20. [Implementation Roadmap (20 Weeks)](#20-implementation-roadmap)

---

## 1. Connector Product Vision

### 1.1 What This Is

This document specifies the **Fyorin Connector for SAP Business One** — a production-grade integration component that enables Fyorin to offer SAP Business One as a natively supported ERP, alongside the existing NetSuite and Microsoft Dynamics connectors.

The connector is not middleware in the traditional sense. It is a **product component** owned by Fyorin that:

- Ships as a deployable service (Docker container or SAP BTP app)
- Is configured through a setup wizard (no custom code for the end customer)
- Presents SAP B1 financial data in the canonical format Fyorin's platform already consumes
- Handles all SAP B1 platform idiosyncrasies invisibly (session management, pagination, event polling, period locks)
- **Never exposes SAP B1 Service Layer to the public internet** — all communication flows through an airgap (§16.4, §17)

### 1.2 Positioning vs. Existing Connectors

| Capability | NetSuite Connector | Dynamics Connector | **SAP B1 Connector (this doc)** |
|-----------|-------------------|-------------------|-------------------------------|
| ERP API style | SuiteTalk REST + RESTlets | Dataverse OData v4 | Service Layer OData v4 + B1if + SBOBobService bridges |
| Event capture | SuiteScript User Events / Saved Search polling | Dataverse Webhooks + Azure Service Bus | **B1if Event Sender + PostTransactionNotice SP + Polling fallback** (SAP B1 has no native webhooks) |
| Payment creation | SuiteTalk VendorPayment | Dynamics Payment Journal API | Service Layer `POST /VendorPayments` |
| Bank statement import | SuiteTalk BankStatementImport | Dynamics BankStatementLine | **Country-dependent**: BSP API (EU subset) or BankPages + ExternalReconciliation (universal) |
| FX rate sync | SuiteTalk CurrencyRate | Dynamics ExchangeRate entity | **SBOBobService_SetCurrencyRate** (legacy bridge, one currency per call) |
| Batch payments | SuiteScript Mass Update | Dynamics Payment Proposal | **Native SAP B1 Payment Wizard** — finance team runs in B1 UI; connector intercepts resulting OVPM documents (§13) |
| Multi-company | OneWorld subsidiaries (single DB) | Multi-entity Dataverse | **Multiple SAP B1 databases** (one per company, separate Service Layer instances) |
| Auth model | Token-based OAuth 2.0 | Azure AD OAuth 2.0 | **Session-based** (aggressive recycling: hard-kill every 500 reqs or 2 hrs) |

### 1.3 Value for Fyorin

| Metric | Value |
|--------|-------|
| SAP B1 install base | 80,000+ customers globally (SAP confirmed, 2025) |
| Primary segment | Mid-market (€5M-€500M revenue) — Fyorin's sweet spot |
| Cross-border intensity | High — SAP B1 customers in 170+ countries |
| Competitor gap | No treasury platform has a native SAP B1 connector today |
| Revenue potential | €500K-€2M ARR from connector-driven customer acquisition (estimated) |

### 1.4 Key Architecture Decisions (Overview)

#### Recent Decisions (V2.1 → V3.0 Hardening)

| Decision | V2.1 | V3.0 (Hardened) | Rationale |
|----------|------|-----------------|-----------|
| Batch payments | Virtual Payment Wizard (connector-side batch logic) | **Native Payment Wizard mandate** — connector intercepts OVPM, does not replicate SAP selection logic | Building a custom Payment Wizard violates domain boundaries; SAP B1's native wizard has accounting logic (credit notes, rounding, withholding tax) that is dangerous to replicate |
| Saga rollback (fiat) | Compensating cancel on Fyorin if SAP writeback fails | **Suspense Ledger + P1 alert** — fiat SWIFT/SEPA payments cannot be cancelled once submitted to the banking network | "Cancel" is a naive assumption for cross-border wire transfers; funds in flight cannot be recalled programmatically |
| Session management | 30-min TTL, 25-min keep-alive pings | **Aggressive recycling**: hard-kill + regenerate B1SESSION every 500 requests or 2 hours, whichever comes first | Keep-alive pings hold HANA memory for idle sessions; aggressive recycling prevents memory bloat in production workloads |
| Event capture (Tier 2) | Indexed staging table | **Unindexed heap table** + `NOLOCK` / `READ_UNCOMMITTED` polling reads | Index maintenance on INSERT within the SP's synchronous transaction scope risks cascading deadlocks on the main ERP thread |
| Pagination | `@odata.nextLink` only | `@odata.nextLink` primary + **cursor-based `$filter=DocEntry gt X` fallback** | Server-side nextLink tokens can expire under heavy throttling; cursor fallback ensures completion |
| POST writes | Standard POST → full object returned | **`Prefer: return-no-content`** header → 204 response | Eliminates HANA object serialization overhead on every write; critical for batch payment flows |
| Network security | Service Layer on HTTPS | **Airgap mandatory** — SL port 50000 never internet-exposed; two secure tunnel models documented | Production SAP B1 instances behind corporate firewalls must never have inbound ports opened |
| SAP B1 customizations | Manual UDF creation mentioned | **Full API provisioning** — UDFs, UDTs, UDVs, UDOs all created via Service Layer API during setup wizard | Enables zero-touch deployment; adapter can programmatically provision all required customizations |

#### Foundational Decisions (V1 → V2.1)

| Decision | V1 (Speculative) | V2.1 (Production-Ready) | Rationale |
|----------|-----------------|---------------------|-----------|
| SAP B1 event capture | "Service Layer alerts" (don't exist) | **B1if Event Sender + SP_PostTransactionNotice + polling** | SAP B1 has no native webhooks; B1if is the only supported event mechanism |
| Fyorin API surface | Assumed public REST API | **Connector Interface Contract** — defines what Fyorin must expose; supports REST and file-based modes | Fyorin's API is not public; connector must work with whatever Fyorin provides |
| FX rate sync | `POST /ExchangeRates` | **SBOBobService_SetCurrencyRate** (one per currency, sequential) | No bulk FX rate REST endpoint exists |
| Bank statement import | Universal `POST /BankStatements` | **Country-aware**: BSP API (supported EU) vs BankPages + ExternalReconciliation (universal) | BSP is country-restricted; BankPages is the universal fallback |
| Service Layer connection | Standard REST calls | **Connection Manager** with session pool, rate limiter | SL has 30-min session timeout, 20-record pages, ~40 concurrent request ceiling |
| Payment approval | Not addressed | **Approval Workflow Engine** with configurable threshold rules | SOX/PSD2 compliance requires payment authorization gates |
| Multi-company | Single company | **Company Registry** with multi-DB auth and per-entity Fyorin account mapping | Fyorin's treasury consolidation requires multi-entity support |

---

## 2. System Landscape

```
┌───────────────────────────────────────────────────────────────────────────┐
│                        SAP BUSINESS ONE (per company)                     │
│                                                                           │
│  ┌─────────────┐ ┌─────────────┐ ┌─────────────┐ ┌─────────────────────┐│
│  │ OCRD / CRD2 │ │ OPCH / OINV │ │ OJDT / JDT1 │ │ OVPM / VPM2 / ORCT ││
│  │ OACT        │ │             │ │             │ │ OBNK / OMTH        ││
│  │ Master Data │ │ Open Items  │ │ Gen. Ledger │ │ Payments & Banking ││
│  └──────┬──────┘ └──────┬──────┘ └──────┬──────┘ └──────────┬──────────┘│
│         └────────────────┴──────────────┴────────────────────┘           │
│                                    │                                     │
│  ┌─────────────────────────────────┴──────────────────────────────────┐  │
│  │                  SAP B1 SERVICE LAYER (OData v4)                    │  │
│  │  Base: https://{host}:50000/b1s/v2                                │  │
│  │  Auth: Session-based (POST /Login → B1SESSION + ROUTEID cookies)  │  │
│  │  Limits: 20 records/page, ~40 concurrent, aggressive session      │  │
│  │          recycling (500 reqs / 2 hrs)                             │  │
│  │                                                                    │  │
│  │  ⛔ PORT 50000 IS NEVER EXPOSED TO THE PUBLIC INTERNET.            │  │
│  │  All inbound traffic arrives via secure tunnel (§16.4, §17).      │  │
│  └─────────────────────────────────┬──────────────────────────────────┘  │
│                                    │                                     │
│  ┌─────────────────────────────────┴──────────────────────────────────┐  │
│  │           B1 INTEGRATION FRAMEWORK (B1if)                          │  │
│  │  Event Sender: Subscribes to object types (13, 18, 24, 46, 165)   │  │
│  │  Outbound: HTTP POST to connector webhook endpoint                │  │
│  │  Fallback: SBO_SP_PostTransactionNotice → heap staging table      │  │
│  └────────────────────────────────────────────────────────────────────┘  │
└──────────────────────────────────────┬────────────────────────────────────┘
                                       │
              ┌────────────────────────┴────────────────────────┐
              │  SECURE TUNNEL (never direct internet exposure)  │
              │                                                  │
              │  Model A: SAP Cloud Connector (outbound TLS      │
              │           reverse tunnel via SAP BTP)            │
              │  Model B: WSS polling agent (persistent          │
              │           outbound WebSocket dial-out)           │
              └────────────────────────┬────────────────────────┘
                                       │
┌──────────────────────────────────────┴────────────────────────────────────┐
│              FYORIN CONNECTOR FOR SAP BUSINESS ONE                        │
│              (Deployable Service — Docker / SAP BTP / VM)                │
│                                                                           │
│  ┌──────────────────────────────────────────────────────────────────────┐│
│  │                    CONNECTOR CORE                                     ││
│  │                                                                      ││
│  │  ┌──────────────────┐  ┌──────────────────┐  ┌───────────────────┐  ││
│  │  │ SL Connection    │  │ Event Capture    │  │ Company           │  ││
│  │  │ Manager          │  │ Layer            │  │ Registry          │  ││
│  │  │ • Session pool   │  │ • B1if receiver  │  │ • Multi-DB auth   │  ││
│  │  │ • Aggressive     │  │ • SP poll (60s)  │  │ • Account maps    │  ││
│  │  │   recycling      │  │ • SL poll (5min) │  │ • Currency maps   │  ││
│  │  │ • Pagination     │  │ • Dedup engine   │  │ • Period tracking │  ││
│  │  │ • Rate limiter   │  │                  │  │                   │  ││
│  │  └──────────────────┘  └──────────────────┘  └───────────────────┘  ││
│  │                                                                      ││
│  │  ┌──────────────────┐  ┌──────────────────┐  ┌───────────────────┐  ││
│  │  │ Transformation   │  │ Approval         │  │ Suspense          │  ││
│  │  │ Engine           │  │ Workflow Engine   │  │ Ledger            │  ││
│  │  │ • SAP→Fyorin map │  │ • Threshold rules│  │ • Parked txns     │  ││
│  │  │ • Fyorin→SAP map │  │ • Dual approval  │  │ • P1 alerts       │  ││
│  │  │ • Currency conv  │  │ • Notification    │  │ • Manual recon    │  ││
│  │  │ • Validation     │  │ • Audit trail     │  │ • Audit trail     │  ││
│  │  └──────────────────┘  └──────────────────┘  └───────────────────┘  ││
│  │                                                                      ││
│  │  ┌──────────────────────────────────────────────────────────────┐    ││
│  │  │ Saga Orchestrator · DLQ · Idempotency Store · Audit Log     │    ││
│  │  └──────────────────────────────────────────────────────────────┘    ││
│  └──────────────────────────────────────────────────────────────────────┘│
│                                                                           │
│  ┌──────────────────────────────────────────────────────────────────────┐│
│  │                 FYORIN CONNECTOR INTERFACE                            ││
│  │                 (Abstracts Fyorin's actual API/file protocol)         ││
│  │                                                                      ││
│  │  Mode A: REST API (if Fyorin exposes endpoints)                      ││
│  │  ├── POST /payments, GET /accounts, GET /fx-rates, GET /txns         ││
│  │  └── Webhook receiver for payment.*, collection.*, transfer.*        ││
│  │                                                                      ││
│  │  Mode B: File Exchange (if Fyorin uses bank-style protocols)         ││
│  │  ├── pain.001 XML → SFTP upload (payment initiation)                ││
│  │  ├── camt.053 XML ← SFTP download (bank statements)                ││
│  │  └── CSV ← download (balances, FX rates)                           ││
│  │                                                                      ││
│  │  Mode C: Fyorin SDK / Internal Connector API                         ││
│  │  └── (If Fyorin provides an internal connector framework)            ││
│  └──────────────────────────────────────────────────────────────────────┘│
└──────────────────────────────────────┬────────────────────────────────────┘
                                       │
                              REST / SFTP / SDK
                                       │
┌──────────────────────────────────────┴────────────────────────────────────┐
│                          FYORIN PLATFORM                                   │
│                                                                           │
│  ┌────────────┐ ┌──────────────┐ ┌────────────┐ ┌──────────────────────┐ │
│  │ Payments   │ │ Multi-Ccy    │ │ Reconcile  │ │ Treasury Dashboard   │ │
│  │ Engine     │ │ Accounts     │ │ Engine     │ │ (Unified Cash View)  │ │
│  │            │ │ & FX         │ │            │ │                      │ │
│  │ SWIFT/SEPA │ │ 100+ ccys   │ │ Auto-match │ │ Power BI sync        │ │
│  │ ACH/Local  │ │ Lock rates   │ │ Statements │ │ Cash forecasting     │ │
│  └────────────┘ └──────────────┘ └────────────┘ └──────────────────────┘ │
└───────────────────────────────────────────────────────────────────────────┘
```

---

## 3. SAP B1 Platform Constraints & Workarounds

This section documents every SAP B1 limitation discovered during production-readiness review and the connector's engineered workaround. This is the core knowledge that differentiates the SAP B1 connector from the NetSuite/Dynamics connectors.

### 3.1 Constraint Registry

| # | Constraint | Impact | Connector Workaround | Section |
|---|-----------|--------|---------------------|---------|
| C-01 | **No native webhooks or event push** | Cannot subscribe to SAP B1 changes in real time | B1if Event Sender (primary) + PostTransactionNotice SP (secondary) + Service Layer polling (fallback) | §7 |
| C-02 | **Session-based authentication** (no OAuth, dual-cookie) | Sessions consume HANA memory; missing ROUTEID causes random 401s in clustered SL | **Aggressive session recycling**: hard-kill + regenerate B1SESSION every 500 requests or 2 hours; always send both B1SESSION + ROUTEID cookies | §6 |
| C-03 | **Default 20-record pagination** | Large queries require many round-trips; `$skip` degrades exponentially on HANA | Auto-pagination via `@odata.nextLink` (note the `@` prefix per OData v4 spec); cursor-based `$filter=DocEntry gt X` fallback if nextLink token expires; configurable `$top` (max 1000) | §6 |
| C-04 | **~40 concurrent request ceiling** | Performance degrades; requests queue server-side | Rate limiter: max 30 concurrent, exponential backoff queue | §6 |
| C-05 | **No multi-table joins** | Cannot query OVPM + VPM2 + OCRD in one call | Sequential queries with in-memory join; pre-cached master data | §6 |
| C-06 | **No ad-hoc SQL via Service Layer** | Complex reconciliation queries impossible via OData | Pre-saved queries in Query Manager; call via `POST /SQLQueries('{name}')/List` | §11 |
| C-07 | **Payment Wizard is UI-only** | Cannot trigger batch payments programmatically | **Finance team uses native Payment Wizard** in SAP B1 UI to generate OVPM documents; connector intercepts and executes these via Fyorin (§13) | §13 |
| C-08 | **FX rate update via legacy bridge only** | No `POST /ExchangeRates`; must use `SBOBobService_SetCurrencyRate` (one currency per call) | Sequential rate updates with error handling per currency pair; rate direction conversion (Fyorin→SAP) | §10 |
| C-09 | **BSP is country-restricted** | Available in ~20 localizations (AT, BE, CH, CZ, DE, DK, ES, FI, FR, KR, NL, NO, PL, RU, SE, SG, SK + others added per release); NOT confirmed for US, UK, MT, GR, IT | Country detection: use BSP where activated; fallback to BankPages + ExternalReconciliation for unsupported countries | §11 |
| C-10 | **BSP requires explicit activation** | Disabled by default | Connector setup wizard checks activation status; provides guided instructions | §11 |
| C-11 | **Posting period locks** | Middleware writes rejected if posting date falls in locked period | Pre-check: query `PostingPeriods` for open status before every write; configurable blackout calendar | §15 |
| C-12 | **One database per company** | Multi-entity requires multiple SL connections | Company Registry with per-company credentials, session pools, and currency/account mappings | §14 |
| C-13 | **Document numbering series** | Auto-numbered documents may conflict | Connector uses dedicated numbering series per flow (configurable during setup) | §18 |
| C-14 | **HANA vs SQL Server differences** | Service Layer available on both since v10.0, but HANA has XS engine | Connector detects DB type at setup; adjusts scheduling and SP syntax | §17 |
| C-15 | **Cross-border fiat payments are irrevocable** | SWIFT/SEPA wire transfers cannot be cancelled once submitted to banking network | Saga pattern uses **Suspense Ledger** (not compensating cancel) for SAP writeback failures; P1 alert for manual treasury reconciliation | §8, §15 |
| C-16 | **Service Layer port 50000 must not be internet-exposed** | Direct exposure creates attack surface for ERP compromise | **Airgap mandatory**: two secure tunnel models (SAP Cloud Connector or WSS polling agent) | §16.4, §17 |

---

## 4. Connector Interface Contract (Fyorin Side)

Since Fyorin does not publish a public API, this section defines the **interface contract** — the minimal set of capabilities the connector requires from Fyorin, expressed in two modes. Fyorin's engineering team chooses which mode to implement.

### 4.1 Mode A: REST API Interface

If Fyorin exposes REST endpoints (preferred), the connector requires:

#### 4.1.1 Endpoints Required

```
PAYMENTS
  POST   /api/v1/payments                    → Initiate outgoing payment
  GET    /api/v1/payments/{id}               → Get payment status
  POST   /api/v1/payments/{id}/cancel        → Cancel pending payment (⚠ only before banking submission)

COLLECTIONS
  POST   /api/v1/collections                 → Create collection request / payment link
  GET    /api/v1/collections/{id}            → Get collection status

ACCOUNTS
  GET    /api/v1/accounts                    → List multi-currency accounts
  GET    /api/v1/accounts/{id}/balance       → Real-time balance
  GET    /api/v1/accounts/{id}/transactions  → Transaction feed (paginated)
  POST   /api/v1/accounts/transfer           → Inter-account FX transfer

FX RATES
  GET    /api/v1/fx-rates                    → Current rates for all pairs
  POST   /api/v1/fx-rates/lock               → Lock a rate for a specific payment

BENEFICIARIES
  POST   /api/v1/beneficiaries               → Create / update beneficiary (from SAP BP)
  GET    /api/v1/beneficiaries/{id}          → Get beneficiary status (compliance check)
```

#### 4.1.2 Webhook Events Required

```
payment.submitted    → Payment accepted by Fyorin, pending banking
payment.completed    → Funds delivered to beneficiary
payment.failed       → Payment rejected / returned
payment.returned     → Funds returned after initial delivery

collection.received  → Inbound funds credited to Fyorin account
collection.pending   → Funds detected but not yet cleared

transfer.completed   → Inter-account FX transfer executed
transfer.failed      → FX transfer failed

account.balance_updated → Real-time balance change notification
```

#### 4.1.3 Webhook Payload Structure

```json
{
  "event_type": "payment.completed",
  "event_id": "evt_abc123",
  "timestamp": "2026-02-22T14:30:00Z",
  "data": {
    "payment_id": "pay_xyz789",
    "amount": 5000.00,
    "currency": "USD",
    "fx_rate": 1.0842,
    "fees": { "amount": 12.50, "currency": "EUR" },
    "settlement_date": "2026-02-22",
    "metadata": {
      "sap_company": "SBODemo_EU",
      "sap_doc_entry": "1234",
      "sap_trans_id": "5678"
    }
  },
  "signature": "hmac-sha256-of-body"
}
```

### 4.2 Mode B: File Exchange Interface

If Fyorin operates via bank-style file exchange (common in treasury platforms):

| Direction | Format | Protocol | Frequency | Content |
|-----------|--------|----------|-----------|---------|
| **Connector → Fyorin** | ISO 20022 `pain.001.001.03` (Payment Initiation) | SFTP push | On-demand (per payment batch) | Outgoing payment instructions |
| **Connector → Fyorin** | CSV | SFTP push | On BP create/update | Beneficiary data |
| **Fyorin → Connector** | ISO 20022 `camt.053.001.02` (Bank Statement) | SFTP pull | Daily + on-demand | Transaction feed for reconciliation |
| **Fyorin → Connector** | ISO 20022 `camt.052.001.02` (Intraday Report) | SFTP pull | Every 30 min | Balance and pending transactions |
| **Fyorin → Connector** | `pain.002.001.03` (Payment Status Report) | SFTP pull | On-demand | Payment confirmation/rejection |
| **Fyorin → Connector** | CSV | SFTP pull | Every 15 min | FX rates |

#### 4.2.1 pain.001 Payment Initiation (Connector Output)

```xml
<?xml version="1.0" encoding="UTF-8"?>
<Document xmlns="urn:iso:std:iso:20022:tech:xsd:pain.001.001.03">
  <CstmrCdtTrfInitn>
    <GrpHdr>
      <MsgId>SAPB1-BATCH-20260222-001</MsgId>
      <CreDtTm>2026-02-22T10:00:00</CreDtTm>
      <NbOfTxs>3</NbOfTxs>
      <CtrlSum>15200.00</CtrlSum>
      <InitgPty><Nm>Company EU HQ</Nm></InitgPty>
    </GrpHdr>
    <PmtInf>
      <PmtInfId>OVPM-1234</PmtInfId>
      <PmtMtd>TRF</PmtMtd>
      <ReqdExctnDt>2026-02-22</ReqdExctnDt>
      <Dbtr>
        <Nm>Company EU HQ</Nm>
        <PstlAdr><Ctry>MT</Ctry></PstlAdr>
      </Dbtr>
      <DbtrAcct><Id><IBAN>MT84FYORIN12345678EUR</IBAN></Id></DbtrAcct>
      <CdtTrfTxInf>
        <PmtId>
          <InstrId>OVPM-1234</InstrId>
          <EndToEndId>OPCH-5678,OPCH-5679</EndToEndId>
        </PmtId>
        <Amt><InstdAmt Ccy="USD">5000.00</InstdAmt></Amt>
        <CdtrAgt><FinInstnId><BIC>CHASUS33</BIC></FinInstnId></CdtrAgt>
        <Cdtr><Nm>Vendor Corp Inc</Nm></Cdtr>
        <CdtrAcct><Id><Othr><Id>12345678</Id></Othr></Id></CdtrAcct>
        <RmtInf><Ustrd>INV-5678, INV-5679</Ustrd></RmtInf>
      </CdtTrfTxInf>
    </PmtInf>
  </CstmrCdtTrfInitn>
</Document>
```

### 4.3 Mode C: Fyorin Internal SDK

If Fyorin provides a connector SDK (similar to how Plaid or Stripe provides SDKs for partners):

```typescript
// Hypothetical Fyorin Connector SDK
import { FyorinConnector, PaymentRequest, WebhookHandler } from '@fyorin/connector-sdk';

const connector = new FyorinConnector({
  apiKey: process.env.FYORIN_API_KEY,
  environment: 'production',
  connectorId: 'sap-b1',
});

// Push payment
const payment = await connector.payments.create({
  amount: 5000,
  currency: 'USD',
  beneficiaryId: 'ben_123',
  sourceAccountId: 'acc_eur_001',
  reference: 'OVPM-1234',
  metadata: { sap_company: 'SBODemo_EU', sap_doc_entry: '1234' },
});

// Register webhook handler
connector.webhooks.on('payment.completed', async (event) => {
  // Process in connector
});
```

---

## 5. Data Model Mapping

### 5.1 Master Data Mapping

| SAP B1 Entity | Table | Key Fields | Fyorin Entity | Sync Direction | Trigger |
|--------------|-------|------------|---------------|----------------|---------|
| Business Partner (Vendor) | OCRD | CardCode, CardType='V', CardName | Beneficiary | SAP → Fyorin | B1if event (type 2) or poll |
| BP Bank Details | CRD2 | CardCode, LineNum, BankCode, Account, IBAN | Beneficiary Bank Account | SAP → Fyorin | B1if event (type 2) or poll |
| Business Partner (Customer) | OCRD | CardCode, CardType='C', CardName | Payer / Counterparty | SAP → Fyorin | B1if event (type 2) or poll |
| House Bank Account | OACT | AcctCode (bank GL), AcctName | Fyorin Multi-Ccy Account | Fyorin → SAP | Connector setup (one-time mapping, maintained in Company Registry) |
| Chart of Accounts | OACT | AcctCode, GroupCode | Reporting Category | Reference only | Initial setup |
| Currency | OCRN | CurrCode, CurrName | Supported Currencies | Bidirectional | Initial sync + on-demand |

### 5.2 Field-Level Mapping: Outgoing Payment (SAP B1 → Fyorin)

| SAP B1 Field | Source | Fyorin Field | Transform |
|-------------|--------|-------------|-----------|
| OVPM.DocEntry | PK | `idempotency_key` | Prefix: `"OVPM-{DocEntry}"` |
| OVPM.CardCode | FK→OCRD | `beneficiary_id` | Lookup pre-synced beneficiary by CardCode |
| OVPM.DocTotal | Amount | `amount` | Decimal, 2dp |
| OVPM.DocCur | Currency | `currency` | ISO 4217 (SAP B1 uses 3-letter codes natively) |
| OVPM.TrsfrAcct | FK→OACT | `source_account_id` | Lookup via Company Registry account map |
| OVPM.DocDate | Date | `value_date` | ISO 8601 date |
| OVPM.TrsfrDate | Date | `execution_date` | Nullable; defaults to value_date |
| OVPM.PayMethCod | Payment method | `payment_rail` | Map: see §8.2 rail selection |
| VPM2[].InvoiceId | FK→OPCH | `reference` | Join invoice DocEntry values: `"OPCH-5678,OPCH-5679"` |
| CRD2.BankCode | Vendor bank | `beneficiary_bank.swift_code` | Lookup via CardCode + default bank line |
| CRD2.Account | Vendor acct | `beneficiary_bank.account_number` | |
| CRD2.IBAN | Vendor IBAN | `beneficiary_bank.iban` | Preferred over account_number if present |
| OVPM.TransId | FK→OJDT | `metadata.sap_trans_id` | For reconciliation round-trip |
| Company Registry | Config | `metadata.sap_company` | Company identifier for multi-entity |

### 5.3 Field-Level Mapping: Incoming Payment (Fyorin → SAP B1)

| Fyorin Field | SAP B1 Field | Target | Transform |
|-------------|-------------|--------|-----------|
| `transaction_id` | Ref1 | ORCT.Ref1 | Store Fyorin ID for traceability |
| `amount` | DocTotal | ORCT.DocTotal | |
| `currency` | DocCur | ORCT.DocCur | |
| `value_date` | DocDate | ORCT.DocDate | ISO 8601 → SAP date |
| `sender_reference` | NumAtCard | ORCT.NumAtCard | Used for invoice matching |
| `credited_account_id` | TrsfrAcct | ORCT.TrsfrAcct | Reverse lookup via Company Registry |
| `fx_rate` | DocRate | ORCT.DocRate | Convert to SAP B1 rate direction |
| `matched_invoices[]` | PaymentInvoices | ORCT sub-collection | Array of `{DocEntry, InvoiceType, AppliedFC}` |
| `transaction_id` | U_FyorinRef | ORCT UDF | Custom field for Fyorin reference |
| `metadata.match_confidence` | U_FyorinMatchConf | ORCT UDF | AUTO / MANUAL / PARTIAL / ON_ACCOUNT / UNMATCHED |

### 5.4 Field-Level Mapping: Bank Statement (Fyorin → SAP B1)

| Fyorin Field | SAP B1 Field | Target | Notes |
|-------------|-------------|--------|-------|
| `statement_line.date` | DueDate | OBNK.DueDate | |
| `statement_line.amount` | Amount | OBNK.Amount | Positive = credit, Negative = debit |
| `statement_line.reference` | Details | OBNK.Details | Inject SAP DocEntry for match hints |
| `statement_line.currency` | — | Implicit from AcctCode | OBNK inherits currency from bank GL |
| `statement_line.counterparty` | CardCode | OBNK lookup | Map to BP if possible |
| `statement_line.balance` | ClosBal | OBNK.ClosBal | End-of-statement line only |

### 5.5 UDFs (User-Defined Fields) Required on SAP B1

The connector setup wizard auto-creates these UDFs via `POST /UserFieldsMD`:

| SAP Table | Table ID | UDF Name | Type | Length | Purpose |
|-----------|----------|---------|------|--------|---------|
| OVPM | `OVPM` | U_FyorinRef | Alpha | 254 | Fyorin payment/transaction ID (UUIDv4 + prefix) |
| OVPM | `OVPM` | U_FyorinStatus | Alpha | 20 | Payment lifecycle state (see UDVs below) |
| OVPM | `OVPM` | U_FyorinRail | Alpha | 20 | Payment rail used (see UDVs below) |
| OVPM | `OVPM` | U_FyorinFees | Decimal | — | Fees charged by Fyorin on this payment |
| ORCT | `ORCT` | U_FyorinRef | Alpha | 254 | Fyorin collection/transaction ID |
| ORCT | `ORCT` | U_FyorinMatchConf | Alpha | 10 | Auto-match confidence (see UDVs below) |
| OACT | `OACT` | U_FyorinAcctId | Alpha | 254 | Mapped Fyorin multi-currency account ID |
| OACT | `OACT` | U_FyorinLastSync | DateTime | — | Last balance sync timestamp |
| OCRD | `OCRD` | U_FyorinBenefId | Alpha | 254 | Fyorin beneficiary ID for this BP |
| OCRD | `OCRD` | U_FyorinSyncTS | DateTime | — | Last beneficiary sync timestamp |

#### 5.5.1 UDF API Provisioning — Service Layer Payloads

Each UDF is created via `POST /UserFieldsMD`. The setup wizard iterates over the following payloads:

```json
// 1. OVPM — U_FyorinRef
{
  "Name": "FyorinRef",
  "Type": "db_Alpha",
  "Size": 254,
  "Description": "Fyorin payment/transaction ID",
  "TableName": "OVPM",
  "EditSize": 254
}

// 2. OVPM — U_FyorinStatus (with ValidValues — see §5.6)
{
  "Name": "FyorinStatus",
  "Type": "db_Alpha",
  "Size": 20,
  "Description": "Fyorin payment lifecycle state",
  "TableName": "OVPM",
  "EditSize": 20,
  "ValidValuesMD": [
    { "Value": "PENDING", "Description": "Payment created, not yet submitted" },
    { "Value": "SUBMITTED", "Description": "Submitted to Fyorin" },
    { "Value": "COMPLETED", "Description": "Funds delivered" },
    { "Value": "FAILED", "Description": "Payment failed" },
    { "Value": "RETURNED", "Description": "Funds returned" },
    { "Value": "REJECTED", "Description": "Rejected by approval or compliance" },
    { "Value": "CANCELLED", "Description": "Cancelled before submission" }
  ]
}

// 3. OVPM — U_FyorinRail (with ValidValues)
{
  "Name": "FyorinRail",
  "Type": "db_Alpha",
  "Size": 20,
  "Description": "Payment rail selected by connector",
  "TableName": "OVPM",
  "EditSize": 20,
  "ValidValuesMD": [
    { "Value": "SWIFT", "Description": "SWIFT gpi international wire" },
    { "Value": "SEPA_SCT", "Description": "SEPA Credit Transfer" },
    { "Value": "SEPA_INST", "Description": "SEPA Instant Credit Transfer" },
    { "Value": "ACH", "Description": "US ACH transfer" },
    { "Value": "FPS", "Description": "UK Faster Payments" },
    { "Value": "LOCAL", "Description": "Local domestic rail" },
    { "Value": "STABLECOIN", "Description": "Stablecoin rail (where permitted)" }
  ]
}

// 4. OVPM — U_FyorinFees
{
  "Name": "FyorinFees",
  "Type": "db_Float",
  "SubType": "st_Price",
  "Description": "Fees charged by Fyorin on this payment",
  "TableName": "OVPM"
}

// 5. ORCT — U_FyorinRef
{
  "Name": "FyorinRef",
  "Type": "db_Alpha",
  "Size": 254,
  "Description": "Fyorin collection/transaction ID",
  "TableName": "ORCT",
  "EditSize": 254
}

// 6. ORCT — U_FyorinMatchConf (with ValidValues)
{
  "Name": "FyorinMatchConf",
  "Type": "db_Alpha",
  "Size": 10,
  "Description": "Reconciliation match confidence from connector",
  "TableName": "ORCT",
  "EditSize": 10,
  "ValidValuesMD": [
    { "Value": "AUTO", "Description": "Automatically matched by structured reference" },
    { "Value": "MANUAL", "Description": "Manually matched by finance team" },
    { "Value": "PARTIAL", "Description": "Partial payment matched" },
    { "Value": "ON_ACCOUNT", "Description": "Payment on account, no invoice linked" },
    { "Value": "UNMATCHED", "Description": "Unable to match, pending review" }
  ]
}

// 7. OACT — U_FyorinAcctId
{
  "Name": "FyorinAcctId",
  "Type": "db_Alpha",
  "Size": 254,
  "Description": "Mapped Fyorin multi-currency account ID",
  "TableName": "OACT",
  "EditSize": 254
}

// 8. OACT — U_FyorinLastSync
{
  "Name": "FyorinLastSync",
  "Type": "db_Date",
  "SubType": "st_Time",
  "Description": "Last balance sync timestamp",
  "TableName": "OACT"
}

// 9. OCRD — U_FyorinBenefId
{
  "Name": "FyorinBenefId",
  "Type": "db_Alpha",
  "Size": 254,
  "Description": "Fyorin beneficiary ID for this BP",
  "TableName": "OCRD",
  "EditSize": 254
}

// 10. OCRD — U_FyorinSyncTS
{
  "Name": "FyorinSyncTS",
  "Type": "db_Date",
  "SubType": "st_Time",
  "Description": "Last beneficiary sync timestamp",
  "TableName": "OCRD"
}
```

> **Idempotency Note:** Before creating each UDF, the setup wizard calls `GET /UserFieldsMD?$filter=TableName eq '{table}' and Name eq '{name}'`. If it returns a result, the UDF already exists — skip creation. This makes the setup wizard re-runnable.

### 5.6 UDVs (User-Defined Valid Values)

UDVs are registered inline with the UDF via the `ValidValuesMD` array in the `POST /UserFieldsMD` payload (shown above in §5.5.1). This enforces data integrity in both the SAP B1 UI and API.

**Summary of all UDVs:**

| UDF | Valid Values | Purpose |
|-----|-------------|---------|
| U_FyorinStatus (OVPM) | `PENDING` · `SUBMITTED` · `COMPLETED` · `FAILED` · `RETURNED` · `REJECTED` · `CANCELLED` | Payment lifecycle. Set by connector on webhook callbacks. Drives SAP B1 reporting filters and AP team dashboards. |
| U_FyorinRail (OVPM) | `SWIFT` · `SEPA_SCT` · `SEPA_INST` · `ACH` · `FPS` · `LOCAL` · `STABLECOIN` | Payment rail selected by connector's rail-selection engine (§8.2). Enables per-rail cost tracking and SLA analysis in SAP. |
| U_FyorinMatchConf (ORCT) | `AUTO` · `MANUAL` · `PARTIAL` · `ON_ACCOUNT` · `UNMATCHED` | Reconciliation match confidence from the 5-tier matching engine. Finance team filters ORCT by this to review low-confidence matches. |

### 5.7 UDT (User-Defined Table) — Event Queue

The connector requires one UDT for the Tier 2 event capture staging table.

#### 5.7.1 UDT API Provisioning

```json
// Step 1: Create the table definition
// POST /UserTablesMD
{
  "TableName": "FYORIN_EVENT_QUEUE",
  "TableDescription": "Fyorin Connector Event Queue (Tier 2)",
  "TableType": "bott_NoObject"
}
```

> **Note:** This creates the `U_FYORIN_EVENT_QUEUE` table (SAP B1 auto-prefixes `U_`). `TableType: bott_NoObject` means it's a standalone table not linked to any UDO.

#### 5.7.2 UDT Column Provisioning

After creating the UDT, add columns via `POST /UserFieldsMD` targeting the UDT:

```json
// Column 1: U_ObjectType
{
  "Name": "ObjectType",
  "Type": "db_Numeric",
  "Description": "SAP B1 object type code (2,13,18,24,46,165)",
  "TableName": "FYORIN_EVENT_QUEUE"
}

// Column 2: U_ObjectKey
{
  "Name": "ObjectKey",
  "Type": "db_Alpha",
  "Size": 254,
  "Description": "DocEntry or CardCode of the changed object",
  "TableName": "FYORIN_EVENT_QUEUE",
  "EditSize": 254
}

// Column 3: U_Action
{
  "Name": "Action",
  "Type": "db_Alpha",
  "Size": 10,
  "Description": "ADD or UPDATE",
  "TableName": "FYORIN_EVENT_QUEUE",
  "EditSize": 10,
  "ValidValuesMD": [
    { "Value": "ADD", "Description": "New document created" },
    { "Value": "UPDATE", "Description": "Existing document modified" }
  ]
}

// Column 4: U_Timestamp
{
  "Name": "Timestamp",
  "Type": "db_Date",
  "SubType": "st_Time",
  "Description": "Event timestamp (UTC)"
}

// Column 5: U_Processed
{
  "Name": "Processed",
  "Type": "db_Alpha",
  "Size": 1,
  "Description": "'N' pending, 'Y' consumed by connector",
  "TableName": "FYORIN_EVENT_QUEUE",
  "EditSize": 1,
  "DefaultValue": "N",
  "ValidValuesMD": [
    { "Value": "N", "Description": "Pending — not yet consumed" },
    { "Value": "Y", "Description": "Consumed by connector" }
  ]
}
```

> ⛔ **CRITICAL: Unindexed Heap Table Mandate**
>
> The `U_FYORIN_EVENT_QUEUE` table **MUST remain an unindexed heap**. Do NOT add any indexes
> (including on `U_Processed` or `U_Timestamp`). Rationale:
>
> - The `SBO_SP_PostTransactionNotice` stored procedure executes **synchronously within the
>   main database transaction** of the document being committed.
> - Any index maintenance on INSERT (B-tree rebalancing, page splits) risks extending the
>   critical section and causing cascading deadlocks on the ERP thread.
> - The table will never exceed ~10,000 rows (pruned nightly), so sequential scan on poll
>   is acceptable and safe.
>
> The connector's polling engine compensates by using `NOLOCK` / `READ_UNCOMMITTED` reads (§7.4).

#### 5.7.3 UDT Maintenance Policy

| Task | Frequency | Method |
|------|-----------|--------|
| Prune `U_Processed = 'Y'` rows older than 7 days | Nightly (via connector cron) | `DELETE FROM "U_FYORIN_EVENT_QUEUE" WHERE "U_Processed" = 'Y' AND "U_Timestamp" < DATEADD(DAY, -7, CURRENT_TIMESTAMP)` |
| Row count alert | Continuous | If count > 10,000 → P2 alert to ops team |
| Table rebuild (if ever fragmented) | Monthly maintenance window | HANA: `ALTER TABLE "U_FYORIN_EVENT_QUEUE" REORGANIZE`; MSSQL: `ALTER TABLE [U_FYORIN_EVENT_QUEUE] REBUILD` |

### 5.8 UDOs (User-Defined Objects) — Optional

UDOs in SAP B1 allow registering custom business objects that participate in the authorization, find, and form infrastructure. For V3.0, UDOs are **optional** — the connector operates purely via UDFs on standard documents and one standalone UDT. However, if future requirements demand custom forms in the SAP B1 UI (e.g., a "Fyorin Payment Status" form), UDOs can be provisioned:

#### 5.8.1 UDO API Provisioning (Future — Not Required for MVP)

```json
// POST /UserObjectsMD
// Example: Register the event queue as a UDO for SAP B1 Find/Form integration
{
  "Code": "FYORIN_EVT",
  "Name": "Fyorin Event Queue",
  "TableName": "FYORIN_EVENT_QUEUE",
  "ObjectType": "bott_NoObject",
  "CanFind": "tYES",
  "CanDelete": "tYES",
  "CanCancel": "tNO",
  "CanClose": "tNO",
  "CanLog": "tYES",
  "ManageSeries": "tNO",
  "UserObjectMD_FindColumns": [
    { "ColumnAlias": "U_ObjectType", "ColumnDescription": "Object Type" },
    { "ColumnAlias": "U_ObjectKey", "ColumnDescription": "Object Key" },
    { "ColumnAlias": "U_Processed", "ColumnDescription": "Processed" }
  ]
}
```

> **When to use UDOs:** Only if the customer's SAP B1 admin team wants to browse/query the event queue directly from within the SAP B1 client UI. For V3.0, all monitoring is via Grafana dashboards (§19), so this is deferred.

---

## 6. SAP B1 Service Layer Connection Manager

The Connection Manager is the most critical infrastructure component. It abstracts away all SAP B1 Service Layer operational limitations.

### 6.1 Architecture

```
┌──────────────────────────────────────────────────────────────────┐
│               SERVICE LAYER CONNECTION MANAGER                    │
│                                                                  │
│  ┌────────────────────────────────────────────────────────────┐  │
│  │                    SESSION POOL                             │  │
│  │                                                            │  │
│  │  Session 1: { b1session: abc, routeid: .node0,             │  │
│  │              requests: 347, created: T-1h20m, busy }       │  │
│  │  Session 2: { b1session: def, routeid: .node1,             │  │
│  │              requests: 12, created: T-5m, free }           │  │
│  │  Session 3: { b1session: ghi, routeid: .node0,             │  │
│  │              requests: 499, created: T-45m, free }         │  │
│  │              ↑ WILL BE RECYCLED ON NEXT USE (≥500 reqs)    │  │
│  │  Session 4: { b1session: jkl, routeid: .node1,             │  │
│  │              requests: 200, created: T-1h58m, busy }       │  │
│  │              ↑ WILL BE RECYCLED AFTER CURRENT OP (≥2hrs)   │  │
│  │                                                            │  │
│  │  ⚠ CRITICAL: Both B1SESSION and ROUTEID cookies MUST be   │  │
│  │  sent on every request. ROUTEID ensures load-balancer      │  │
│  │  stickiness in clustered SL deployments.                   │  │
│  │                                                            │  │
│  │  Pool size: configurable (default 5 per company DB)        │  │
│  │                                                            │  │
│  │  ⛔ SESSION RECYCLING (replaces keep-alive):               │  │
│  │  Hard-kill + regenerate B1SESSION when:                    │  │
│  │    • Request count ≥ 500, OR                               │  │
│  │    • Session age ≥ 2 hours                                 │  │
│  │  Whichever comes first. This prevents HANA memory bloat    │  │
│  │  from long-lived idle sessions.                            │  │
│  │                                                            │  │
│  │  On 401 → immediate recycle + re-login + replay request    │  │
│  └────────────────────────────────────────────────────────────┘  │
│                                                                  │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────────────┐  │
│  │ Rate Limiter │  │ Pagination   │  │ Query Helper         │  │
│  │              │  │ Handler      │  │                      │  │
│  │ Max: 30      │  │              │  │ • Pre-saved SQL via  │  │
│  │ concurrent   │  │ Primary:     │  │   Query Manager      │  │
│  │              │  │ @odata.next  │  │ • Complex joins      │  │
│  │ Queue:       │  │ Link (OData  │  │   resolved via       │  │
│  │ FIFO with    │  │ v4 spec —    │  │   multi-step fetch   │  │
│  │ priority     │  │ note the @   │  │ • $expand where      │  │
│  │ (payments    │  │ prefix!)     │  │   supported          │  │
│  │  > recon     │  │              │  │                      │  │
│  │  > sync)     │  │ Fallback:    │  │                      │  │
│  │              │  │ Cursor-based │  │                      │  │
│  │              │  │ $filter=     │  │                      │  │
│  │              │  │ DocEntry     │  │                      │  │
│  │              │  │ gt {last}    │  │                      │  │
│  └──────────────┘  └──────────────┘  └──────────────────────┘  │
│                                                                  │
│  ┌────────────────────────────────────────────────────────────┐  │
│  │                  MASTER DATA CACHE                          │  │
│  │                                                            │  │
│  │  OCRD (Business Partners): Full cache, refresh every 1hr  │  │
│  │  CRD2 (Bank Details): Full cache, refresh with OCRD       │  │
│  │  OACT (Chart of Accounts): Full cache, refresh daily      │  │
│  │  Account Map (Fyorin ↔ SAP GL): In-memory, from Registry  │  │
│  │                                                            │  │
│  │  Purpose: Avoid repeated queries for master data lookups  │  │
│  │  that occur in every payment/receipt creation flow.        │  │
│  └────────────────────────────────────────────────────────────┘  │
└──────────────────────────────────────────────────────────────────┘
```

### 6.2 Session Lifecycle (Aggressive Recycling)

```
┌─────────┐     POST /Login          ┌───────────┐
│  INIT   │ ──────────────────────►  │  ACTIVE   │
└─────────┘  {UserName,Password,     └─────┬─────┘
              CompanyDB}                    │
              ← Set-Cookie:                │
                B1SESSION=xyz;             │
                ROUTEID=.node0             │
              (⚠ BOTH cookies MUST be      │
               captured and stored)        │
                                           │
                               ┌───────────▼───────────┐
                               │  ACTIVE                │
                               │  Track:                │
                               │   • request_count++    │
                               │   • created_at         │
                               │  Send on EVERY request:│
                               │   Cookie: B1SESSION=xyz│
                               │           ROUTEID=.node0│
                               └───────────┬───────────┘
                                           │
                    ┌──────────────────────┴──────────────────────┐
                    │                                              │
              request_count < 500               request_count ≥ 500
              AND age < 2 hours                 OR age ≥ 2 hours
                    │                                  │
              ┌─────▼─────┐                   ┌───────▼───────┐
              │  CONTINUE  │                   │  RECYCLE      │
              │  USING     │                   │  POST /Logout │
              │  SESSION   │                   │  POST /Login  │
              └────────────┘                   │  (new session)│
                                               └───────┬───────┘
                                                        │
                                                 success → ACTIVE
                                                          (counter=0)
                                                 fail → DEAD (P2 alert)
```

> **Why aggressive recycling, not keep-alive?**
>
> The V2.1 pattern of pinging `GET /CompanyService` every 25 minutes to keep sessions alive
> results in persistent HANA memory allocation for sessions that may be idle. In production
> workloads processing 500+ payments/day, this creates measurable memory bloat. Recycling
> forces HANA to release the session's memory page and allocate fresh, reducing the risk of
> session-related memory leaks reported in SAP Note 2898652.

### 6.3 Key Service Layer Endpoints Used by Connector

> **Performance Optimization:** For all `POST` operations that create new documents
> (e.g., `POST /VendorPayments`, `POST /IncomingPayments`, `POST /JournalEntries`),
> the connector sends the `Prefer: return-no-content` HTTP header. This instructs the
> Service Layer to return `204 No Content` instead of serializing the full document object
> back, reducing HANA network I/O by ~70% per write. The `DocEntry` of the created
> document is available in the `Location` response header.

```
AUTHENTICATION
  POST   /Login                                    → Session token
  POST   /Logout                                   → Clean session close (for recycling)

MASTER DATA (Read)
  GET    /BusinessPartners?$filter=CardType eq 'cSupplier'   → Vendors
  GET    /BusinessPartners('{CardCode}')?$expand=BPBankAccounts → Vendor + bank
  GET    /ChartOfAccounts                           → GL accounts
  GET    /PostingPeriods?$filter=Status eq 'pps_Open' → Open periods

OPEN ITEMS (Read)
  GET    /PurchaseInvoices?$filter=DocumentStatus eq 'bost_Open' → Open AP
  GET    /Invoices?$filter=DocumentStatus eq 'bost_Open'         → Open AR

PAYMENTS (Write — with Prefer: return-no-content)
  POST   /VendorPayments                           → Create outgoing payment (OVPM)
    Headers: { "Prefer": "return-no-content" }     → Returns 204 + Location header
  POST   /IncomingPayments                         → Create incoming receipt (ORCT)
    Headers: { "Prefer": "return-no-content" }     → Returns 204 + Location header
  PATCH  /VendorPayments({DocEntry})               → Update UDFs on OVPM
  PATCH  /IncomingPayments({DocEntry})              → Update UDFs on ORCT

JOURNAL ENTRIES (Write — with Prefer: return-no-content)
  POST   /JournalEntries                           → Post manual JE (FX diff, balance adj)
    Headers: { "Prefer": "return-no-content" }     → Returns 204 + Location header

BANK STATEMENTS (Write — country-dependent)
  POST   /BankStatements                           → BSP import (where available)
  POST   /BankPages                                → Universal bank page import

RECONCILIATION (Write)
  POST   /ExternalReconciliationsService_Reconcile → Trigger external reconciliation

FX RATES (Write — legacy bridge)
  POST   /SBOBobService_SetCurrencyRate            → Set one currency rate
  POST   /SBOBobService_GetCurrencyRate            → Get one currency rate

QUERIES (Read — for complex lookups)
  POST   /SQLQueries('{queryName}')/List            → Execute pre-saved query

UDF/UDT/UDO MANAGEMENT (Setup — one-time provisioning)
  POST   /UserFieldsMD                             → Create UDF during setup
  GET    /UserFieldsMD?$filter=...                 → Check UDF existence (idempotency)
  POST   /UserTablesMD                             → Create UDT during setup
  GET    /UserTablesMD?$filter=...                 → Check UDT existence (idempotency)
  POST   /UserObjectsMD                            → Create UDO (optional, future)
```

### 6.4 Pagination Strategy

```
Pagination Handler Logic:

1. Initial request:
   GET /VendorPayments?$filter=...&$top=1000&$orderby=DocEntry asc

2. Check response for @odata.nextLink:
   (⚠ Note: '@odata.nextLink', NOT 'odata.nextLink' — the @ prefix
    is MANDATORY per OData v4 specification)
   
   IF response["@odata.nextLink"] exists:
     → Follow the link directly (it contains server-side cursor state)
     → Continue until no @odata.nextLink in response
   
3. FALLBACK — if @odata.nextLink token expires (HTTP 400/410):
   (This can happen under heavy throttling or long-running paginations)
   
   → Switch to cursor-based pagination:
     Remember last DocEntry from previous page
     GET /VendorPayments
       ?$filter=DocEntry gt {last_doc_entry} and {original_filter}
       &$top=1000
       &$orderby=DocEntry asc
   → Continue until result count < $top (indicates last page)

4. NEVER use $skip — exponential performance degradation on HANA.
```

---

## 7. SAP B1 Event Capture Layer

This is the most architecturally novel component of the SAP B1 connector. Since SAP B1 has no native webhooks, the connector implements a **three-tier event capture system** with guaranteed delivery.

### 7.1 Three-Tier Architecture

```
           Tier 1: B1if Event Sender (Primary — Near Real-Time)
           ┌─────────────────────────────────────────────────┐
           │ SAP B1 Transaction Commit                        │
           │        │                                         │
           │        ▼                                         │
           │ B1if Event Sender                                │
           │ (subscribed to object types:                     │
           │  2=BP, 13=Invoice, 18=AP Invoice,               │
           │  24=IncomingPayment, 46=OutgoingPayment,        │
           │  165=JournalEntry)                               │
           │        │                                         │
           │        ▼                                         │
           │ B1if Scenario: Transform → HTTP POST             │
           │ to connector endpoint:                           │
           │ POST https://connector:8443/events/b1if         │
           │ {                                                │
           │   "objectType": 46,                              │
           │   "objectKey": "1234",                           │
           │   "action": "A",  // A=Add, U=Update, D=Delete  │
           │   "companyDB": "SBODemo_EU",                     │
           │   "timestamp": "2026-02-22T14:30:00"             │
           │ }                                                │
           └─────────────────────────────────────────────────┘

           Tier 2: PostTransactionNotice SP (Secondary — Near Real-Time)
           ┌─────────────────────────────────────────────────┐
           │ SBO_SP_PostTransactionNotice fires after commit  │
           │        │                                         │
           │        ▼                                         │
           │ Custom logic: INSERT INTO U_FYORIN_EVENT_QUEUE   │
           │ (ObjectType, ObjectKey, Action, Timestamp,       │
           │  Processed = 'N')                                │
           │                                                  │
           │ ⛔ TABLE IS UNINDEXED HEAP — no index            │
           │    maintenance during INSERT to prevent           │
           │    cascading deadlocks on ERP transaction thread  │
           │                                                  │
           │ Connector polls this table every 60 seconds:     │
           │                                                  │
           │ MSSQL:                                           │
           │   SELECT * FROM U_FYORIN_EVENT_QUEUE WITH(NOLOCK)│
           │   WHERE U_Processed = 'N'                        │
           │   ORDER BY U_Timestamp                           │
           │                                                  │
           │ HANA:                                            │
           │   SET TRANSACTION ISOLATION LEVEL                │
           │     READ UNCOMMITTED;                            │
           │   SELECT * FROM "U_FYORIN_EVENT_QUEUE"           │
           │   WHERE "U_Processed" = 'N'                      │
           │   ORDER BY "U_Timestamp"                         │
           │                                                  │
           │ After processing: UPDATE SET U_Processed = 'Y'   │
           └─────────────────────────────────────────────────┘

           Tier 3: Service Layer Polling (Fallback — 5-Minute Cycle)
           ┌─────────────────────────────────────────────────┐
           │ Every 5 minutes, connector polls:                │
           │                                                  │
           │ GET /VendorPayments                              │
           │   ?$filter=CreateDate gt '{last_poll_ts}'        │
           │   &$orderby=CreateDate asc                       │
           │                                                  │
           │ GET /IncomingPayments                            │
           │   ?$filter=CreateDate gt '{last_poll_ts}'        │
           │                                                  │
           │ Dedup: check against processed events from       │
           │ Tier 1 and Tier 2 using DocEntry as key          │
           └─────────────────────────────────────────────────┘
```

### 7.2 Event Deduplication

All three tiers feed into a single **Dedup Engine**:

```
Event arrives (from any tier)
       │
       ▼
Compute dedup key: "{companyDB}:{objectType}:{objectKey}:{action}"
       │
       ▼
Check idempotency store (Redis/PostgreSQL):
  - Key exists AND processed? → DROP (duplicate)
  - Key exists AND in-progress? → DROP (already handling)
  - Key not found? → ACCEPT → write key with status "in-progress"
       │
       ▼
Route to appropriate handler based on objectType:
  2  → BP Sync Handler (master data)
  13 → AR Invoice Handler (collection link creation)
  18 → AP Invoice Handler (index for future payment matching)
  46 → Outgoing Payment Handler (trigger Fyorin payment)
  24 → Incoming Payment Handler (if manually created, sync to Fyorin)
```

### 7.3 B1if Setup Requirements

The connector setup wizard generates the following B1if configuration:

| B1if Setting | Value | Notes |
|-------------|-------|-------|
| Event Sender: Object Types | 2, 13, 18, 24, 46, 165 | BP, AR Inv, AP Inv, Incoming Pmt, Outgoing Pmt, JE |
| Event Sender: Actions | A (Add), U (Update) | Delete not needed (SAP B1 cancels, doesn't delete) |
| Outbound Channel | HTTP POST | Target: connector webhook URL |
| Scenario: Retry | 3 attempts, 30s interval | B1if has built-in retry |
| Scenario: Monitoring | Enabled | For troubleshooting via B1if admin |
| Data Retrieval | Service Layer (preferred) or JDBC | B1if retrieves full object data on event |

### 7.4 PostTransactionNotice Stored Procedure

> ⛔ **SYNCHRONOUS EXECUTION WARNING**: `SBO_SP_PostTransactionNotice` executes
> within the main database transaction of the document being committed. Any slow
> operation here will block the entire SAP B1 system for all users. Safeguards:
>
> - INSERT must be ultralight — single row into an **unindexed heap table** (no B-tree maintenance)
> - `U_FYORIN_EVENT_QUEUE` must have **NO INDEXES** (see §5.7 for rationale)
> - Connector polling uses `NOLOCK` (MSSQL) / `READ_UNCOMMITTED` (HANA) to guarantee
>   zero lock contention with the ERP transaction thread
> - Table must be periodically pruned (delete processed='Y' rows older than 7 days)
> - If queue table grows beyond 10,000 rows, alert ops team
> - NEVER add HTTP calls, file I/O, or complex logic inside this SP
> - This is Tier 2 (backup) — B1if Event Sender (Tier 1) handles 95%+ of events

```sql
-- SQL Server version
-- Add to existing SBO_SP_PostTransactionNotice

IF @object_type IN (2, 13, 18, 24, 46, 165)
BEGIN
    INSERT INTO [dbo].[U_FYORIN_EVENT_QUEUE]
        (U_ObjectType, U_ObjectKey, U_Action, U_Timestamp, U_Processed)
    VALUES
        (@object_type, @list_of_cols_val_tab_del, 
         CASE @transaction_type WHEN 'A' THEN 'ADD' WHEN 'U' THEN 'UPDATE' END,
         GETDATE(), 'N')
END

-- HANA version
IF :object_type IN (2, 13, 18, 24, 46, 165) THEN
    INSERT INTO "U_FYORIN_EVENT_QUEUE"
        ("U_ObjectType", "U_ObjectKey", "U_Action", "U_Timestamp", "U_Processed")
    VALUES
        (:object_type, :list_of_cols_val_tab_del,
         CASE :transaction_type WHEN 'A' THEN 'ADD' WHEN 'U' THEN 'UPDATE' END,
         CURRENT_TIMESTAMP, 'N');
END IF;
```

---

## 8. Flow 1: Payables — A/P Invoice → Cross-Border Payment

### 8.1 End-to-End Sequence

```
SAP B1                  Connector                    Fyorin
──────                  ─────────                    ──────

1. AP team creates
   Outgoing Payment
   (OVPM) via native
   SAP B1 UI or native
   Payment Wizard (§13)
        │
        ▼
2. Transaction committed
   → B1if Event (type 46)
   → SP writes to heap queue
        │                    ┌──────────────────┐
        └───────────────────►│ 3. Event Capture │
                             │    Layer          │
                             │    dedup + route  │
                             └────────┬─────────┘
                                      │
                                      ▼
                             4. Fetch full OVPM:
                                GET /VendorPayments({DocEntry})
                                ?$expand=VendorPayment_PaymentInvoices
                                      │
                                      ▼
                             5. Fetch vendor bank:
                                GET /BusinessPartners('{CardCode}')
                                ?$expand=BPBankAccounts
                                (or use master data cache)
                                      │
                                      ▼
                             6. Period guard:
                                Verify OVPM.DocDate is in
                                open posting period
                                      │
                                      ▼
                             7. Approval check (§12):
                                IF amount > threshold
                                → Park in approval queue
                                → Wait for approval callback
                                ELSE → proceed
                                      │
                                      ▼
                             8. Transform OVPM → Fyorin
                                payment payload (§5.2)
                                      │
                                      ▼
                             9. Select payment rail   ──────────────────►
                                (§8.2) and submit:     10. Fyorin validates
                                                           beneficiary
                                Mode A: POST /payments 11. Compliance / AML
                                Mode B: Generate       12. Execute via rail
                                  pain.001 + SFTP          (SWIFT/SEPA/Local)
                                      │
                                      ▼
                             13. Update SAP B1 UDFs:
                                 PATCH /VendorPayments({DocEntry})
                                 {
                                   "U_FyorinRef": "{fyorin_payment_id}",
                                   "U_FyorinStatus": "SUBMITTED",
                                   "U_FyorinRail": "SEPA_SCT"
                                 }
                                      │
                                      │ ── async (minutes to days) ──
                                      │
                             ◄────────────────────── 14. Fyorin callback:
                             15. Receive callback:       payment.completed
                                 (Mode A: webhook)       {status, fx_rate,
                                 (Mode B: pain.002        fees, settlement}
                                  status file poll)
                                      │
                                      ▼
                             16. Update SAP B1:
                                 PATCH /VendorPayments({DocEntry})
                                 {
                                   "U_FyorinStatus": "COMPLETED",
                                   "U_FyorinFees": 12.50
                                 }
                                      │
                                      ▼
                             17. FX rate difference?
                                 IF OVPM.DocRate ≠ fyorin_fx_rate
                                 → POST /JournalEntries
                                   (Prefer: return-no-content)
                                   (realized exchange gain/loss)
                                   Debit/Credit: Exchange Rate
                                   Differences account
                                      │
                                      ▼
                             [PAYMENT COMPLETE]

─── ON FAILURE (Fyorin side) ──────────────────────────────────

                             ◄────────────────────── F1. payment.failed
                             F2. Update UDF:             {error_code,
                                 U_FyorinStatus =         reason}
                                 "FAILED"
                             F3. Log to DLQ with
                                 full error context
                             F4. Alert AP team:
                                 (email / SAP B1 alert
                                  via AlertService)

─── ON FAILURE (SAP writeback after Fyorin submission) ────────

   ⛔ CRITICAL: For fiat payments (SWIFT/SEPA/ACH), the Fyorin
   payment CANNOT be cancelled once submitted to the banking
   network. The connector MUST NOT attempt a compensating cancel.

                             F5. SAP B1 PATCH fails
                                 (e.g., -10 lock, -5002 period,
                                  network timeout after retries)
                                      │
                                      ▼
                             F6. PARK in Suspense Ledger:
                                 {
                                   "fyorin_payment_id": "pay_xyz789",
                                   "sap_doc_entry": 1234,
                                   "sap_company": "SBODemo_EU",
                                   "fyorin_status": "COMPLETED",
                                   "sap_status": "WRITEBACK_FAILED",
                                   "error": { ... },
                                   "retry_count": 3,
                                   "parked_at": "2026-02-22T15:00:00Z"
                                 }
                                      │
                                      ▼
                             F7. Fire P1 ALERT to treasury team:
                                 "Payment pay_xyz789 (€5,000 to
                                  Vendor Corp Inc) has been executed
                                  by Fyorin but the SAP B1 status
                                  update failed. Manual reconciliation
                                  required."
                                      │
                                      ▼
                             F8. Connector retries SAP writeback
                                 hourly (up to 24 hours), then
                                 requires manual resolution via
                                 ops dashboard
```

### 8.2 Payment Rail Selection Logic

```
INPUT:
  vendor_country  = derive from CRD2.BankCode (first 2 chars of SWIFT/BIC = ISO country)
  company_country = from Company Registry config
  currency        = OVPM.DocCur
  amount          = OVPM.DocTotal

RULES (evaluated top-to-bottom, first match wins):
  
  IF currency = "EUR" AND vendor_country IN EU/EEA countries
     → SEPA Credit Transfer (SCT)
     
  IF vendor_country = company_country AND currency = local_currency
     → Local rail (e.g., Faster Payments UK, BACS UK, ACH US, BECS AU)
     
  IF amount < 50000 AND vendor_country has local rail support
     → Local rail via Fyorin's correspondent network
     
  ELSE
     → SWIFT gpi (universal fallback)

OUTPUT:
  rail: "SEPA_SCT" | "SEPA_INST" | "ACH" | "FPS" | "LOCAL" | "SWIFT"
  estimated_arrival: based on rail (SEPA: T+1, LOCAL: T+0 to T+1, SWIFT: T+1 to T+3)
```

---

## 9. Flow 2: Receivables — Inbound Funds → A/R Clearing

### 9.1 End-to-End Sequence

```
Fyorin                     Connector                   SAP B1
──────                     ─────────                   ──────

1. Customer pays via
   Fyorin collection link
   or direct bank transfer
   to Fyorin account
        │
        ▼
2. Funds credited to     ────────────────►
   Fyorin account           3. Receive notification:
                               Mode A: webhook
                                 collection.received
                               Mode B: camt.052 intraday
                                 report poll
                                      │
                                      ▼
                            4. Extract payment details:
                               amount, currency,
                               sender_name,
                               sender_reference,
                               value_date
                                      │
                                      ▼
                            5. CUSTOMER MATCHING
                               (5-tier strategy):

                               Tier 1: Structured Reference
                               └─ Collection link embeds
                                  OINV.DocEntry → exact match

                               Tier 2: BP Reference Number
                               └─ sender_reference matches
                                  OINV.NumAtCard

                               Tier 3: Amount + Currency
                               └─ Find open OINV where
                                  DocTotal = amount AND
                                  DocCur = currency

                               Tier 4: Customer Name Match
                               └─ Fuzzy match sender_name
                                  against OCRD.CardName
                                  (Levenshtein distance ≤ 3)

                               Tier 5: Unmatched
                               └─ Create as Payment on
                                  Account (no invoice
                                  selection); flag for
                                  manual review
                                      │
                                      ▼
                            6. Period guard:
                               Verify value_date in open
                               posting period
                                      │
                                      ▼
                            7. Build ORCT payload:     ────────────────►
                               POST /IncomingPayments      8. SAP B1 creates
                               (Prefer: return-no-content)    ORCT document
                               {                           9. Auto JE posted:
                                 "CardCode": "{matched}",     Debit: bank GL
                                 "DocDate": "{value_date}",   Credit: customer
                                 "DocCur": "{currency}",  10. Internal recon
                                 "TransferAccount":            auto-matches
                                   "{mapped_bank_gl}",         ORCT with OINV(s)
                                 "DocRate": {fx_rate},     11. OINV status →
                                 "PaymentInvoices": [          Closed (if fully
                                   {                           paid)
                                     "DocEntry": 5678,
                                     "InvoiceType":
                                       "it_Invoice",
                                     "AppliedFC": 5000
                                   }
                                 ],
                                 "U_FyorinRef":
                                   "{fyorin_tx_id}",
                                 "U_FyorinMatchConf":
                                   "AUTO"
                               }
                                                         [RECEIPT CREATED
                                                          & RECONCILED]
```

### 9.2 Partial Payments

When Fyorin `amount` < OINV `DocTotal`:
- Connector sets `AppliedFC` to the partial amount
- SAP B1 handles partial reconciliation natively (adjusts Balance Due on OINV)
- Subsequent collections auto-allocated to remaining balance
- U_FyorinMatchConf = "PARTIAL"

### 9.3 Collection Link Generation (Optional)

When a new A/R Invoice is created in SAP B1:
- B1if captures event (object type 13)
- Connector calls Fyorin to generate a collection link (Mode A) or creates a structured reference (Mode B)
- Connector updates OINV with collection link in a UDF (U_FyorinCollectionURL)
- Link can be included in dunning letters or emailed to customer

---

## 10. Flow 3: Multi-Currency Accounts & FX

### 10.1 Account Mapping

Configured during connector setup; stored in Company Registry:

```json
{
  "company": "SBODemo_EU",
  "local_currency": "EUR",
  "system_currency": "USD",
  "account_map": [
    {
      "fyorin_account_id": "acc_eur_001",
      "fyorin_currency": "EUR",
      "sap_gl_account": "1010100",
      "sap_gl_name": "House Bank EUR - Fyorin",
      "sap_account_currency": "EUR"
    },
    {
      "fyorin_account_id": "acc_usd_001",
      "fyorin_currency": "USD",
      "sap_gl_account": "1010200",
      "sap_gl_name": "House Bank USD - Fyorin",
      "sap_account_currency": "USD"
    },
    {
      "fyorin_account_id": "acc_gbp_001",
      "fyorin_currency": "GBP",
      "sap_gl_account": "1010300",
      "sap_gl_name": "House Bank GBP - Fyorin",
      "sap_account_currency": "GBP"
    }
  ]
}
```

### 10.2 FX Rate Synchronization

**Frequency:** Daily batch at 06:00 local time (configurable) + on-demand before live payment execution
**Method:** `POST /SBOBobService_SetCurrencyRate` (one call per currency pair)

> **Why daily, not every 15 minutes:** Calling `SBOBobService_SetCurrencyRate` sequentially
> for 20+ currencies every 15 minutes creates significant Service Layer load. The global
> system rate table is used for document valuation, not real-time pricing. For live payments,
> the connector passes the Fyorin-locked rate directly into the specific OVPM/OJDT `DocRate`
> field rather than updating the global table.

```
Connector FX Sync Job:

1. GET Fyorin rates (Mode A: API / Mode B: CSV file poll)
   → Response: { EUR/USD: 1.0842, EUR/GBP: 0.8365, ... }

2. Determine SAP B1 local currency from Company Registry
   → local_ccy = "EUR"

3. For each target currency in account_map:

   a. Convert rate to SAP B1 direction:
      SAP B1 expects: "1 local currency = X foreign currency"
      
      If Fyorin gives EUR/USD = 1.0842 and local = EUR:
        SAP rate = 1.0842 ✓ (direct)
      
      If Fyorin gives USD/EUR = 0.9224 and local = EUR:
        SAP rate for USD = 1 / 0.9224 = 1.0841 (invert)

   b. POST /SBOBobService_SetCurrencyRate
      {
        "Currency": "USD",
        "Rate": "1.0842",
        "RateDate": "20260222"     // Format: YYYYMMDD (not ISO 8601!)
      }
      
      → Repeat for each currency
      → Sequential calls (not parallel — bridge service limitation)
      → Log each result; alert on failure

4. Verify: POST /SBOBobService_GetCurrencyRate
   { "Currency": "USD", "RateDate": "20260222" }
   → Confirm rate was persisted
```

### 10.3 Balance Synchronization

**Frequency:** Event-driven (from Fyorin) + daily full sync at 23:00 UTC

```
Connector Balance Sync Job:

1. For each account in account_map:
   
   a. Get Fyorin balance (Mode A: GET /accounts/{id}/balance / Mode B: camt.052 parse)
      → { available: 125000.00, pending: 5000.00 }
   
   b. Get SAP B1 GL balance:
      GET /ChartOfAccounts('{sap_gl_account}')
      → Current balance from SAP B1 perspective
   
   c. Compare:
      IF |fyorin_balance - sap_balance| > variance_threshold (default: 100 local ccy units)
      → Flag for investigation (do NOT auto-adjust — dangerous for audit)
      → Log variance in reconciliation report
      
      IF variance is within threshold:
      → Update UDFs on GL account:
         PATCH /ChartOfAccounts('{sap_gl_account}')
         { "U_FyorinLastSync": "2026-02-22T23:00:00" }

2. Generate daily balance reconciliation summary (§19)
```

### 10.4 Inter-Account FX Transfers

When SAP B1 accountant needs to convert EUR → USD:

```
1. Accountant creates manual JE in SAP B1:
   Debit:  1010200 (USD bank GL)  Amount: 10,000 USD
   Credit: 1010100 (EUR bank GL)  Amount: 9,224 EUR (at current rate)

2. B1if captures JE event (type 165)

3. Connector detects both GL accounts are Fyorin-mapped:
   → This is an inter-account FX transfer

4. Submit to Fyorin:
   Mode A: POST /accounts/transfer
           { from: "acc_eur_001", to: "acc_usd_001",
             amount: 9224, from_ccy: "EUR", to_ccy: "USD" }
   Mode B: Generate pain.001 with internal transfer reference

5. Fyorin locks rate, executes conversion

6. On completion:
   IF fyorin_actual_rate ≠ JE_rate:
   → Post exchange rate difference JE
```

---

## 11. Flow 4: Reconciliation & Bank Statement Sync

### 11.1 Country-Aware Reconciliation Strategy

```
Connector Setup → Detect Company Country
       │
       ├── BSP "Install Bank Statement Processing" flag
       │   available AND activated?
       │   (Known supported: AT, BE, CH, CZ, DE, DK, ES, FI,
       │    FR, KR, NL, NO, PL, RU, SE, SG, SK + expanding)
       │   │
       │   YES → BSP Mode (§11.2)
       │         Use BankStatements API (DI API service)
       │         Full BSP auto-matching + payment creation
       │
       │   NO → Universal Mode (§11.3)
       │
       └── Flag not available or country not in BSP list
           (e.g., Malta, Greece, UK, US, etc.)
           │
           └── Universal Mode (§11.3)
                Use BankPages + ExternalReconciliationsService
                Connector-side matching logic
```

### 11.2 BSP Mode (Supported Countries)

```
Fyorin                     Connector                   SAP B1
──────                     ─────────                   ──────

1. Transaction feed      ────────────────►
   (Mode A: GET /txns)     2. Transform to SAP B1
   (Mode B: camt.053)         BankStatement format:
                               {
                                 "BankAccountKey": "1010100",
                                 "StatementDate": "2026-02-22",
                                 "BankStatementRows": [
                                   {
                                     "ExternalBankStatementNo": 1,
                                     "ValueDate": "2026-02-22",
                                     "Amount": -5000.00,
                                     "Details": "OVPM-1234|FY-98765",
                                     "Reference": "OVPM-1234"
                                   },
                                   ...
                                 ]
                               }
                                      │
                                      ▼
                            3. POST to SAP B1:     ────────────────►
                               /BankStatements         4. BSP engine runs:
                               (DI API service)           • Import rows (OBNK)
                                                         • Auto-match by ref
                                                         • Create payments
                                                           where needed
                                                         • Internal + external
                                                           reconciliation
                                                         • OMTH records
                                                           created
```

### 11.3 Universal Mode (All Countries)

```
Fyorin                     Connector                   SAP B1
──────                     ─────────                   ──────

1. Transaction feed      ────────────────►
   (same as BSP mode)      2. For each transaction:
                               
                               a. Import as BankPage:
                                  POST /BankPages
                                  {
                                    "AccountCode": "1010100",
                                    "Sequence": {auto_increment},
                                    "DueDate": "2026-02-22",
                                    "Debit": 5000.00,  // or Credit
                                    "Details": "OVPM-1234|FY-98765"
                                  }
                               
                               b. Match against JE lines:
                                  Connector runs matching logic:
                                  
                                  Priority 1: OVPM/ORCT DocEntry
                                    in Details field → exact match
                                    to OJDT.TransId via OVPM.TransId
                                  
                                  Priority 2: Amount + Date
                                    JDT1.Debit/Credit = Amount
                                    AND |JDT1.RefDate - TxDate| ≤ 1
                                  
                                  Priority 3: BP Reference
                                    Match reference string
                                  
                               c. If matched:        ────────────────►
                                  POST /External         3. SAP B1 creates
                                  Reconciliations           OMTH record
                                  Service_Reconcile         (external recon)
                                  
                               d. If unmatched:
                                  Queue for manual review
                                  Include in daily report
```

### 11.4 Reconciliation Match Keys

| Priority | Match Key | SAP B1 Source | Fyorin Source | Type |
|----------|-----------|---------------|--------------|------|
| 1 | SAP DocEntry | OVPM/ORCT.DocEntry (in OBNK.Details) | `metadata.sap_doc_entry` | Exact |
| 2 | SAP TransId | OJDT.TransId | `metadata.sap_trans_id` | Exact |
| 3 | Amount + Date | JDT1.Debit/Credit + OJDT.RefDate | `amount` + `date` | Fuzzy (±1 day) |
| 4 | BP Reference | OVPM.NumAtCard | `reference` | String |
| 5 | Amount only | JDT1.Debit/Credit | `amount` | Fuzzy (last resort) |

### 11.5 End-of-Day Reconciliation Report

Generated daily at 23:30 UTC per company:

```json
{
  "report_date": "2026-02-22",
  "company": "SBODemo_EU",
  "accounts": [
    {
      "sap_gl": "1010100",
      "fyorin_account": "acc_eur_001",
      "currency": "EUR",
      "fyorin_closing_balance": 125000.00,
      "sap_gl_balance": 125000.00,
      "variance": 0.00,
      "total_transactions": 47,
      "auto_matched": 44,
      "partial_matched": 1,
      "manual_review_required": 2,
      "unmatched": [
        {
          "fyorin_tx_id": "FY-29381",
          "amount": 1500.00,
          "direction": "credit",
          "reason": "No SAP reference found — possibly manual bank transfer"
        },
        {
          "fyorin_tx_id": "FY-29394",
          "amount": -320.50,
          "direction": "debit",
          "reason": "Amount mismatch (bank fee deducted by correspondent)"
        }
      ]
    }
  ]
}
```

---

## 12. Approval Workflow Engine

### 12.1 Rule Configuration

```json
{
  "company": "SBODemo_EU",
  "rules": [
    {
      "name": "Auto-approve small domestic",
      "conditions": {
        "amount_lte": 5000,
        "currency": "EUR",
        "rail": "SEPA_SCT"
      },
      "action": "auto_approve"
    },
    {
      "name": "Single approval mid-range",
      "conditions": {
        "amount_gt": 5000,
        "amount_lte": 50000
      },
      "action": "single_approval",
      "approvers": ["finance_manager@company.com"],
      "timeout_hours": 24,
      "timeout_action": "escalate"
    },
    {
      "name": "Dual approval large payments",
      "conditions": {
        "amount_gt": 50000
      },
      "action": "dual_approval",
      "approvers_level_1": ["finance_manager@company.com"],
      "approvers_level_2": ["cfo@company.com"],
      "timeout_hours": 48,
      "timeout_action": "reject"
    }
  ]
}
```

### 12.2 Approval Flow

```
Payment arrives at Approval Engine
       │
       ▼
Evaluate rules (first match wins)
       │
       ├── auto_approve → proceed to Fyorin submission immediately
       │
       ├── single_approval
       │    ├── Send notification (email + optional Slack/Teams webhook)
       │    ├── Include: vendor name, amount, currency, invoice refs, rail
       │    ├── Approval link: https://connector:8443/approve/{token}
       │    ├── Reject link: https://connector:8443/reject/{token}
       │    │
       │    ├── Approved → proceed to Fyorin submission
       │    ├── Rejected → update OVPM UDF: U_FyorinStatus = "REJECTED"
       │    └── Timeout → escalate or reject per config
       │
       └── dual_approval
            ├── Level 1 approval first
            ├── Then Level 2 approval
            └── Both required before Fyorin submission
```

---

## 13. Native Payment Wizard Integration (Batch Payments)

> **V3.0 CHANGE:** The V2.1 "Virtual Payment Wizard" that replicated SAP B1's batch selection
> logic has been **eliminated**. Building a custom Payment Wizard violates domain boundaries
> and is dangerous because SAP B1's native wizard handles accounting complexities (credit note
> netting, withholding tax, rounding differences, payment method routing) that are non-trivial
> to replicate correctly. Getting any of these wrong corrupts the customer's GL.
>
> **The correct architecture:** The finance team uses SAP B1's native Payment Wizard (UI-only)
> to select invoices, group payments, and generate OVPM documents. The connector then
> intercepts these OVPM documents via the standard event capture pipeline (§7) and executes
> them through Fyorin.

### 13.1 How It Works

```
┌─────────────────────────────────────────────────────────────┐
│                   NATIVE SAP B1 PAYMENT WIZARD               │
│                   (Finance team operates in SAP B1 UI)       │
│                                                              │
│  1. Finance user opens Payment Wizard in SAP B1              │
│  2. Selects vendors, due date range, payment method          │
│  3. Wizard handles: credit note netting, withholding tax,    │
│     rounding, payment grouping, numbering series             │
│  4. Finance user reviews and confirms                        │
│  5. Wizard creates OVPM documents (one per vendor/currency)  │
│  6. Each OVPM triggers B1if event (type 46)                 │
│                                                              │
│  ⚠ The connector does NOT participate in steps 1-5.          │
│  The connector's role begins at step 6.                      │
└──────────────────────┬──────────────────────────────────────┘
                       │
                       │ B1if events (one per OVPM)
                       │
                       ▼
┌─────────────────────────────────────────────────────────────┐
│              CONNECTOR: BATCH INTERCEPT & EXECUTE             │
│                                                              │
│  7. Event Capture Layer receives OVPM events                 │
│  8. For each OVPM:                                           │
│     a. Standard payables flow (§8.1): fetch, validate,       │
│        transform, select rail, submit to Fyorin              │
│     b. Track batch correlation: if multiple OVPMs created     │
│        within 60-second window from same user → group as      │
│        "Payment Wizard Batch" for reporting                  │
│  9. Approval engine (§12) applies per payment                │
│ 10. All payments execute through Fyorin independently        │
│ 11. Batch execution report generated (see §13.2)             │
└─────────────────────────────────────────────────────────────┘
```

### 13.2 Batch Execution Report

After detecting a Payment Wizard batch (multiple OVPM events within a short window), the connector generates a summary:

```json
{
  "batch_id": "BATCH-20260222-001",
  "detected_from": "payment_wizard",
  "sap_user": "AP_USER01",
  "total_payments": 5,
  "total_amount_eur": 23450.00,
  "total_amount_usd": 12000.00,
  "payments": [
    {
      "sap_doc_entry": 1234,
      "vendor": "V001",
      "currency": "EUR",
      "amount": 8200.00,
      "rail": "SEPA_SCT",
      "fyorin_status": "SUBMITTED"
    },
    {
      "sap_doc_entry": 1235,
      "vendor": "V002",
      "currency": "USD",
      "amount": 12000.00,
      "rail": "SWIFT",
      "fyorin_status": "SUBMITTED"
    }
  ],
  "generated_at": "2026-02-22T09:15:00Z"
}
```

### 13.3 Scheduled Batch Reminders (Optional)

While the connector no longer triggers batch payments, it can assist the finance team by sending scheduled reminders:

```json
{
  "schedule": "0 8 * * MON",
  "action": "batch_reminder",
  "company": "SBODemo_EU",
  "notification": {
    "channel": "email",
    "recipients": ["ap_team@company.com"],
    "template": "open_invoices_summary",
    "query": {
      "endpoint": "/PurchaseInvoices",
      "filter": "DocumentStatus eq 'bost_Open' and DocDueDate le '{today+7d}'",
      "summary_fields": ["count", "total_by_currency", "vendor_count"]
    }
  }
}
```

This sends a weekly email: *"There are 47 open invoices (€125K EUR, $48K USD) from 12 vendors due within 7 days. Please run the Payment Wizard in SAP B1 to process."*

---

## 14. Multi-Company Registry

### 14.1 Registry Schema

```json
{
  "registry_version": "2.0",
  "companies": [
    {
      "company_id": "EU_HQ",
      "display_name": "European Headquarters (Malta)",
      "sap_config": {
        "service_layer_url": "https://sap-eu.company.com:50000/b1s/v2",
        "company_db": "SBODemo_EU",
        "username": "FYORIN_SVC",
        "password_vault_key": "sap-eu-pwd",
        "db_type": "HANA",
        "b1if_installed": true,
        "bsp_available": false,
        "session_pool_size": 5,
        "session_recycle_requests": 500,
        "session_recycle_hours": 2
      },
      "local_currency": "EUR",
      "system_currency": "USD",
      "fyorin_config": {
        "entity_id": "ent_eu_001",
        "accounts": [
          { "fyorin_id": "acc_eur_001", "currency": "EUR", "sap_gl": "1010100" },
          { "fyorin_id": "acc_usd_001", "currency": "USD", "sap_gl": "1010200" }
        ]
      },
      "approval_rules": "...(see §12)",
      "batch_reminders": "...(see §13.3)",
      "open_periods": { "current": "2026-02", "locked_before": "2026-01" },
      "document_series": {
        "outgoing_payment": "FYO-OP",
        "incoming_payment": "FYO-IP",
        "journal_entry": "FYO-JE"
      }
    },
    {
      "company_id": "UK_SUB",
      "display_name": "UK Subsidiary",
      "sap_config": {
        "service_layer_url": "https://sap-uk.company.com:50000/b1s/v2",
        "company_db": "SBODemo_UK",
        "username": "FYORIN_SVC",
        "password_vault_key": "sap-uk-pwd",
        "db_type": "MSSQL",
        "b1if_installed": true,
        "bsp_available": false,
        "session_pool_size": 3,
        "session_recycle_requests": 500,
        "session_recycle_hours": 2
      },
      "local_currency": "GBP",
      "system_currency": "USD",
      "fyorin_config": {
        "entity_id": "ent_uk_001",
        "accounts": [
          { "fyorin_id": "acc_gbp_001", "currency": "GBP", "sap_gl": "1010100" }
        ]
      },
      "approval_rules": "...(see §12)",
      "batch_reminders": "...(see §13.3)"
    }
  ]
}
```

### 14.2 Connection Management Per Company

Each company in the registry gets:
- Its own Service Layer session pool (§6) with aggressive recycling
- Its own event capture pipeline (§7)
- Its own approval rules (§12)
- Isolated error handling, DLQ, and Suspense Ledger per company

---

## 15. Error Handling, Suspense Ledger & SAP B1 Error Taxonomy

### 15.1 SAP B1 Business Error Taxonomy

| Error Code | Message Pattern | Cause | Connector Handling | Auto-Retry? |
|-----------|----------------|-------|-------------------|-------------|
| -5002 | "Only transactions within a specified period" | Posting date in locked period | Retry with first day of current open period; if fails → DLQ + alert | Yes (once, date adjusted) |
| -2028 | "Budget exceeded" | GL account budget limit | DLQ + alert finance team; hold payment | No |
| -10 | "Object locked by another user" | Concurrent document access | Retry after 5s exponential backoff | Yes (3 attempts) |
| -1108 | "Exchange rate not defined for currency" | Missing FX rate for posting date | Trigger FX sync (§10.2), then retry | Yes (after FX sync) |
| -5001 | "Business partner frozen" | Vendor on hold in SAP B1 | Skip vendor; alert AP team | No |
| -1029 | "Due date must be later than posting date" | Invalid date combination | Correct dates (due date = posting date + 1); retry | Yes (once, dates fixed) |
| -2035 | "Control account: posting not allowed" | Direct posting to AR/AP control account | Alert developer (misconfigured GL mapping) | No |
| -8019 | "Document already exists" | Duplicate DocEntry | Idempotency check passed but SAP detected dupe | No (safe to ignore — already created) |
| -1200 | "Credit limit exceeded" | Customer over credit limit (for collections) | Create receipt anyway (payment clears debt) | Yes (override flag) |

### 15.2 Suspense Ledger

> **V3.0 ADDITION:** The Suspense Ledger replaces the naive saga rollback / compensating cancel
> pattern for fiat payment failures. When a payment has been successfully submitted to Fyorin
> (and therefore to the banking network via SWIFT/SEPA/ACH), it **cannot be cancelled
> programmatically**. If the subsequent SAP B1 writeback fails, the transaction is "parked"
> here for manual resolution.

```
┌──────────────────────────────────────────────────────────┐
│                    SUSPENSE LEDGER                         │
│                                                          │
│  Purpose: Hold transactions where Fyorin has executed     │
│  the payment but SAP B1 status update failed.            │
│                                                          │
│  Each entry contains:                                     │
│  ┌────────────────────────────────────────────────────┐  │
│  │ {                                                  │  │
│  │   "suspense_id": "SUS-20260222-001",              │  │
│  │   "company": "SBODemo_EU",                        │  │
│  │   "flow": "outgoing_payment",                     │  │
│  │   "sap_doc_entry": 1234,                          │  │
│  │   "fyorin_payment_id": "pay_xyz789",              │  │
│  │   "fyorin_status": "COMPLETED",                   │  │
│  │   "sap_writeback_status": "FAILED",               │  │
│  │   "amount": 5000.00,                              │  │
│  │   "currency": "EUR",                              │  │
│  │   "vendor": "V001 - Vendor Corp Inc",             │  │
│  │   "error": {                                      │  │
│  │     "code": -10,                                  │  │
│  │     "message": "Object locked by another user",   │  │
│  │     "last_retry": "2026-02-22T15:45:00Z"         │  │
│  │   },                                              │  │
│  │   "retry_count": 3,                               │  │
│  │   "next_retry": "2026-02-22T16:45:00Z",          │  │
│  │   "parked_at": "2026-02-22T15:00:00Z",           │  │
│  │   "priority": "P1",                               │  │
│  │   "assigned_to": null,                            │  │
│  │   "resolution": null                              │  │
│  │ }                                                  │  │
│  └────────────────────────────────────────────────────┘  │
│                                                          │
│  Lifecycle:                                               │
│  1. PARKED — automatic retries (hourly, up to 24 hours)  │
│  2. ESCALATED — retries exhausted; P1 alert sent         │
│  3. RESOLVED — manual or automatic resolution recorded   │
│                                                          │
│  Resolution methods:                                      │
│  a. Auto-resolve: retry succeeds → SAP B1 updated        │
│  b. Manual: treasury team applies OVPM update manually    │
│  c. Journal: if OVPM cannot be updated, post a manual JE │
│     to reflect the payment in SAP B1's GL                │
└──────────────────────────────────────────────────────────┘
```

### 15.3 Retry Policy Matrix

| Error Source | Retry Strategy | Max Retries | Backoff | Escalation |
|-------------|---------------|-------------|---------|------------|
| SAP B1 network timeout | Immediate | 3 | 1s, 5s, 25s | Suspense Ledger (if post-Fyorin) or DLQ (if pre-Fyorin) |
| SAP B1 session expired (401) | Recycle session + replay | 2 | Immediate | DLQ if login fails |
| SAP B1 object lock (-10) | Delayed | 5 | 5s, 10s, 20s, 40s, 80s | Suspense Ledger / DLQ after 5 |
| SAP B1 business error (other) | No retry | 0 | — | DLQ + alert immediately |
| Fyorin API timeout | Immediate | 3 | 2s, 10s, 30s | DLQ after 3 (payment NOT yet submitted) |
| Fyorin rate limit (429) | Respect Retry-After | 5 | Per header | DLQ after 5 |
| Fyorin server error (500) | Delayed | 5 | 10s, 30s, 90s, 270s, 810s | DLQ after 5 |
| Fyorin validation error (4xx) | No retry | 0 | — | DLQ + alert |
| SAP writeback after Fyorin success | Hourly | 24 | 1 hour | **Suspense Ledger → P1 alert** |
| File exchange: SFTP connection failure | Delayed | 5 | 30s, 60s, 120s, 300s, 600s | DLQ + P1 alert |

### 15.4 Dead Letter Queue (DLQ)

For failures that occur **before** the payment reaches Fyorin (pre-submission errors):

```json
{
  "dlq_entry_id": "DLQ-20260222-001",
  "company": "SBODemo_EU",
  "flow": "outgoing_payment",
  "correlation_id": "OVPM-1234",
  "original_event": { "objectType": 46, "objectKey": "1234" },
  "error": {
    "source": "sap_b1",
    "code": -2028,
    "message": "Budget error for account 5010100",
    "timestamp": "2026-02-22T14:35:22Z"
  },
  "retry_attempts": [
    { "attempt": 1, "timestamp": "2026-02-22T14:35:22Z", "result": "same_error" }
  ],
  "suggested_action": "Increase budget for GL 5010100 or manually approve payment",
  "priority": "P2",
  "assigned_to": null,
  "resolved": false
}
```

---

## 16. Security, Compliance & Airgap Architecture

### 16.1 Authentication Matrix

| Connection | Method | Details |
|-----------|--------|---------|
| Connector → SAP B1 Service Layer | Session-based + HTTPS | B1SESSION + ROUTEID cookies; aggressive session recycling (500 reqs / 2 hrs); ROUTEID mandatory for load-balancer stickiness |
| Connector → SAP B1 Database (SP polling) | JDBC/ODBC | Read-only DB user for event queue table; `NOLOCK` / `READ_UNCOMMITTED` isolation |
| Connector → Fyorin (Mode A) | OAuth 2.0 / API Key | Bearer token; auto-refresh |
| Connector → Fyorin (Mode B) | mTLS + SFTP key auth | Client certificate + SSH key pair |
| Fyorin → Connector (webhooks) | HMAC-SHA256 | Shared secret; timestamp validation (±5 min) |
| B1if → Connector (events) | HTTPS + API key | Custom header: `X-B1if-Key: {secret}` |

### 16.2 Data Protection

| Concern | Implementation |
|---------|---------------|
| PII in transit | TLS 1.3 mandatory; no PII in URL parameters or logs |
| PII at rest | AES-256 for state store; bank details encrypted separately |
| Credential storage | HashiCorp Vault / AWS Secrets Manager / Azure Key Vault |
| SAP B1 credentials | Never logged; stored in vault only; accessed via vault API |
| Audit log | Immutable append-only; 7-year retention; includes full payloads (encrypted) |
| RBAC | Connector admin vs. operator vs. viewer roles; mapped to SAP B1 authorization |

### 16.3 Compliance

| Regulation | How Connector Handles It |
|-----------|------------------------|
| PSD2 (EU) | SCA handled by Fyorin; connector passes through auth status |
| GDPR | Data minimization (only required fields transmitted); deletion propagation |
| SOX | Segregation of duties enforced by Approval Engine (§12); audit trail |
| AML/KYC | Fyorin handles beneficiary screening; connector logs screening results |
| ISO 20022 | Native support in Mode B file exchange (pain.001, camt.053) |

### 16.4 Airgap Security Architecture

> ⛔ **MANDATORY RULE:** The SAP B1 Service Layer (port 50000) is **NEVER** exposed to the
> public internet. SAP B1 instances are production ERPs containing financial data, tax
> records, and PII. Opening inbound ports to the internet is an unacceptable risk regardless
> of TLS/auth.
>
> All connector ↔ SAP B1 communication flows through one of two secure tunnel models:

#### Model A: SAP-Native (SAP BTP + Cloud Connector)

Recommended when the customer already has or is willing to adopt SAP BTP.

```
┌──────────────────────────────────────────────────────────────────┐
│                     CORPORATE NETWORK (PRIVATE)                   │
│                                                                  │
│  ┌─────────────────┐      ┌─────────────────────────────────┐   │
│  │ SAP B1 Server   │      │ SAP Cloud Connector (SCC)       │   │
│  │ Service Layer   │◄────►│                                 │   │
│  │ :50000          │ LAN  │ Establishes OUTBOUND TLS        │   │
│  │                 │      │ reverse tunnel to SAP BTP       │   │
│  │ ⛔ No inbound   │      │                                 │   │
│  │    internet     │      │ ⚠ Only outbound connection      │   │
│  │    ports open   │      │   required — no firewall        │   │
│  └─────────────────┘      │   rules for inbound traffic     │   │
│                           └──────────────┬──────────────────┘   │
└──────────────────────────────────────────┼──────────────────────┘
                                           │ Outbound TLS tunnel
                                           │ (HTTPS/443 only)
                                           │
┌──────────────────────────────────────────┼──────────────────────┐
│                      SAP BTP                                     │
│                                          │                       │
│  ┌───────────────────────────────────────▼───────────────────┐  │
│  │ Cloud Connector destination: sap-b1-eu                    │  │
│  │ Virtual host: sap-b1-eu.cloud:50000                       │  │
│  │ Maps to: sap-eu.company.com:50000 (internal)             │  │
│  └───────────────────────────────────────┬───────────────────┘  │
│                                          │                       │
│  ┌───────────────────────────────────────▼───────────────────┐  │
│  │ Fyorin SAP B1 Connector (Cloud Foundry / Kyma)            │  │
│  │                                                           │  │
│  │ Calls SL via virtual host:                                │  │
│  │   https://sap-b1-eu.cloud:50000/b1s/v2/...              │  │
│  │                                                           │  │
│  │ SCC transparently tunnels to on-premise SL                │  │
│  └───────────────────────────────────────────────────────────┘  │
└──────────────────────────────────────────────────────────────────┘
```

#### Model B: Hyperscaler / AWS (WSS Local Polling Agent)

Recommended for non-SAP cloud deployments or when the customer refuses BTP.

```
┌──────────────────────────────────────────────────────────────────┐
│                     CORPORATE NETWORK (PRIVATE)                   │
│                                                                  │
│  ┌─────────────────┐      ┌─────────────────────────────────┐   │
│  │ SAP B1 Server   │      │ Fyorin Local Agent              │   │
│  │ Service Layer   │◄────►│ (lightweight Docker container)  │   │
│  │ :50000          │ LAN  │                                 │   │
│  │                 │      │ Establishes PERSISTENT OUTBOUND │   │
│  │ ⛔ No inbound   │      │ WebSocket (WSS) to Fyorin cloud │   │
│  │    internet     │      │                                 │   │
│  │    ports open   │      │ Agent polls SL on LAN           │   │
│  └─────────────────┘      │ Relays requests/responses       │   │
│                           │ via WSS tunnel                  │   │
│                           │                                 │   │
│                           │ ⚠ Only outbound WSS/443         │   │
│                           │   required — no firewall        │   │
│                           │   rules for inbound traffic     │   │
│                           └──────────────┬──────────────────┘   │
└──────────────────────────────────────────┼──────────────────────┘
                                           │ Outbound WSS/443
                                           │ (persistent dial-out)
                                           │
┌──────────────────────────────────────────┼──────────────────────┐
│            FYORIN CLOUD (AWS / Azure / GCP)                      │
│                                          │                       │
│  ┌───────────────────────────────────────▼───────────────────┐  │
│  │ WSS Gateway                                               │  │
│  │ Accepts persistent connections from on-premise agents     │  │
│  │ Routes SL API calls through the tunnel                    │  │
│  └───────────────────────────────────────┬───────────────────┘  │
│                                          │                       │
│  ┌───────────────────────────────────────▼───────────────────┐  │
│  │ Fyorin SAP B1 Connector                                    │  │
│  │ Issues SL calls → WSS Gateway → Agent → SL → response     │  │
│  └───────────────────────────────────────────────────────────┘  │
└──────────────────────────────────────────────────────────────────┘
```

**Agent specification:**
- Lightweight Docker container (< 50MB image)
- No local state (stateless relay)
- Auto-reconnect on WSS disconnect (exponential backoff)
- Heartbeat every 30s; auto-restart if heartbeat fails
- Authenticated: agent presents a signed JWT on connect
- Customer deploys via `docker run fyorin/sap-b1-agent:latest --token=<jwt>`

---

## 17. Deployment Topology

### 17.1 Option A: SAP BTP (Recommended for SAP B1 Cloud)

Uses **Model A (SAP Cloud Connector)** airgap from §16.4.

```
┌──────────────────┐    ┌──────────────────────────┐    ┌──────────────┐
│ SAP B1 Cloud     │    │ SAP BTP                  │    │ Fyorin       │
│ (SAP-hosted)     │◄──►│ Cloud Foundry / Kyma     │◄──►│ Platform     │
│                  │SCC │                          │    │              │
│ Service Layer    │    │ Connector container      │    │ APIs/SFTP    │
│ B1if             │    │ PostgreSQL (state)       │    │ Webhooks     │
│                  │    │ Redis (sessions/cache)   │    │              │
└──────────────────┘    └──────────────────────────┘    └──────────────┘
```

### 17.2 Option B: Docker / Kubernetes (On-Premise or Cloud-Agnostic)

Uses **Model B (WSS Local Agent)** airgap from §16.4.

```
┌──────────────────┐    ┌──────────────────────────┐    ┌──────────────┐
│ SAP B1 Server    │    │ Fyorin Cloud              │    │ Fyorin       │
│ (On-premise)     │    │ (AWS/Azure/GCP)           │    │ Platform     │
│                  │LAN │                          │    │              │
│ Service Layer    │◄──►│ fyorin-sap-connector:v3   │◄──►│              │
│ B1if             │    │ postgres:15               │    │              │
│                  │    │ redis:7                   │    │              │
│ Local Agent ─────┼WSS►│ wss-gateway               │    │              │
│ (Docker)         │    │ grafana + prometheus       │    │              │
└──────────────────┘    └──────────────────────────┘    └──────────────┘
```

### 17.3 Tech Stack

| Component | Technology | Rationale |
|-----------|-----------|-----------|
| Runtime | Node.js 20 / TypeScript | Fyorin's likely stack; strong OData libraries; async-first |
| State Store | PostgreSQL 15 | Saga states, idempotency keys, DLQ, Suspense Ledger, audit log |
| Cache / Session | Redis 7 | SL session pool (with request counters for recycling), master data cache, rate limiter state |
| Event Queue | Bull MQ (Redis-backed) | Event processing, retry scheduling |
| Scheduler | node-cron + Bull MQ Repeatable | FX sync, balance sync, polling jobs, batch reminders |
| File Exchange | ssh2-sftp-client (npm) | Mode B SFTP operations |
| XML Generation | fast-xml-parser | pain.001, camt.053 ISO 20022 XML handling |
| Monitoring | Prometheus + Grafana | Metrics, dashboards, alerting |
| Logging | Pino (structured JSON) | Correlatable, queryable via Grafana Loki |
| WSS Agent (Model B) | Node.js + ws library | Lightweight outbound WebSocket relay |

---

## 18. Data Migration & Initial Sync

### 18.1 Phase 0: Pre-Go-Live Checklist

| # | Task | Method | Notes |
|---|------|--------|-------|
| 1 | Verify SAP B1 version and patch level | `GET /CompanyService_GetVersion` | Minimum: v10.0 FP2205 for OData v4 |
| 2 | Confirm DB type (HANA vs SQL Server) | Company Registry setup | Affects SP syntax and scheduling |
| 3 | Install / verify B1if | Admin console check | Required for event capture |
| 4 | Activate BSP (if applicable) | Admin → System Init → Company Details → Basic Init | Only for supported countries |
| 5 | **Auto-provision UDFs** | Setup wizard runs `POST /UserFieldsMD` for each (§5.5.1) | Idempotent — checks existence first |
| 6 | **Auto-provision UDT** | Setup wizard runs `POST /UserTablesMD` + column UDFs (§5.7) | Creates `U_FYORIN_EVENT_QUEUE` |
| 7 | Deploy PostTransactionNotice SP | Manual DB deployment (§7.4) | Cannot be automated via SL API |
| 8 | Configure B1if Event Sender | B1if admin console (§7.3) | Semi-manual; setup wizard generates config |
| 9 | Create dedicated SAP B1 user | Admin → Users | `FYORIN_SVC` with Finance/Banking authorizations |
| 10 | Configure document numbering series | Admin → Numbering Series | Dedicated series for connector-created documents |
| 11 | **Deploy airgap tunnel** | SCC (Model A) or Local Agent (Model B) per §16.4 | Must be validated before connector can reach SL |
| 12 | **Validate `Prefer: return-no-content`** | Test `POST /VendorPayments` with header | Confirm SL version supports this optimization |

### 18.2 Initial Data Load

| Data | Direction | Method | Volume |
|------|-----------|--------|--------|
| Active Vendors (OCRD type V) | SAP → Fyorin | `GET /BusinessPartners?$filter=CardType eq 'cSupplier' and frozenFor eq 'tNO'` | Typically 100-5,000 |
| Vendor Bank Details (CRD2) | SAP → Fyorin | Included via `$expand=BPBankAccounts` | Same as vendors |
| Active Customers (OCRD type C) | SAP → Fyorin | `GET /BusinessPartners?$filter=CardType eq 'cCustomer' and frozenFor eq 'tNO'` | Typically 200-10,000 |
| Open AP Invoices (OPCH) | SAP → Connector state | `GET /PurchaseInvoices?$filter=DocumentStatus eq 'bost_Open'` | Needed for incoming payment matching context |
| Open AR Invoices (OINV) | SAP → Connector state | `GET /Invoices?$filter=DocumentStatus eq 'bost_Open'` | Needed for incoming payment matching |
| GL Account Mapping | Manual config | Company Registry setup | 3-10 bank GL accounts |
| Current FX Rates | Fyorin → SAP | FX sync job (§10.2) | All active currency pairs |

### 18.3 Parallel Run Strategy

| Week | Mode | Description |
|------|------|-------------|
| Week 17-18 | **Shadow mode** | Connector runs but does NOT submit to Fyorin; logs what it would do; finance team validates |
| Week 19 | **Dual mode** | Connector submits to Fyorin for 20% of payments (low-value, single-currency first); rest via manual bank process |
| Week 20 | **Full mode** | 100% of payments routed through Fyorin; manual bank process as emergency fallback only |

---

## 19. Monitoring, Alerting & Observability

### 19.1 Key Metrics

| Metric | Source | Alert Threshold |
|--------|--------|----------------|
| `payment_success_rate` | Saga completion events | < 95% over 1 hour → P1 |
| `payment_avg_latency` | Time: OVPM created → Fyorin confirmed | > 4 hours → P2 |
| `reconciliation_match_rate` | Auto-matched / total transactions | < 90% over 1 day → P2 |
| `reconciliation_variance` | |Fyorin balance - SAP balance| | > 1000 local ccy → P1 |
| `sl_session_recycles` | Session recycling events | > 20 in 10 min → P2 (may indicate SL instability) |
| `sl_request_queue_depth` | Rate limiter queue size | > 50 queued → P2 |
| `event_capture_lag` | Time: SAP commit → connector receives event | > 5 min → P2 |
| `dlq_depth` | Unresolved DLQ entries | > 0 for > 1 hour → P2; > 5 → P1 |
| `suspense_ledger_depth` | Unresolved Suspense Ledger entries | > 0 → P1 (always urgent) |
| `fx_sync_freshness` | Time since last successful FX rate update | > 24 hours → P2; > 48 hours → P1 |
| `event_queue_depth` | U_FYORIN_EVENT_QUEUE row count where Processed='N' | > 100 → P2; > 1000 → P1 |

### 19.2 Dashboards

**Finance Team Dashboard** (read-only, Grafana):
- Payments sent today (count, total by currency)
- Payments pending approval
- Receipts auto-matched today
- Open DLQ items requiring attention
- **Suspense Ledger items (P1 — requires immediate action)**
- Account balances (Fyorin vs SAP variance)

**Operations Dashboard** (Grafana):
- Service Layer session pool health (recycle frequency, pool utilization)
- Request throughput and latency (p50, p95, p99)
- Event capture lag per tier (B1if, SP, poll)
- Error rates by type
- Reconciliation match rate trend
- Airgap tunnel health (SCC connectivity or WSS agent heartbeat)

---

## 20. Implementation Roadmap (20 Weeks)

### Phase 1: Foundation (Weeks 1-5)

| Week | Deliverable | Dependencies |
|------|------------|-------------|
| 1 | **Connector scaffold**: Node.js/TS project; Docker setup; PostgreSQL + Redis; CI/CD pipeline; airgap agent skeleton | Dev environment |
| 2 | **SL Connection Manager**: Session pool with aggressive recycling (500 req / 2hr), `@odata.nextLink` + cursor-based pagination, rate limiter, `Prefer: return-no-content`; tested against SAP B1 sandbox | SAP B1 sandbox access + airgap tunnel |
| 3 | **Event Capture Layer**: B1if Event Sender setup; SP deployment (heap table, NOLOCK polling); SL polling fallback; dedup engine | B1if installed on sandbox |
| 4 | **Company Registry + Master Data Sync**: Multi-company config; OCRD/CRD2 → Fyorin beneficiary sync; master data cache; **auto-provisioning of UDFs/UDTs/UDVs** (§5.5-5.7) | Fyorin sandbox/API access |
| 5 | **Fyorin Connector Interface**: Mode A (REST) or Mode B (file) adapter; webhook receiver/SFTP client; FX rate sync via SBOBobService | Fyorin API/file specs confirmed |

### Phase 2: Payables (Weeks 6-10)

| Week | Deliverable |
|------|------------|
| 6 | **Single payment flow**: OVPM intercept → Fyorin payment (domestic, single currency, SEPA) |
| 7 | **Cross-border + FX**: Multi-currency payments; payment rail selection logic; FX rate difference JE |
| 8 | **Native Payment Wizard integration**: Batch event detection, correlation, batch reporting (§13) |
| 9 | **Approval Engine**: Threshold rules, notification dispatch, approval/reject callbacks |
| 10 | **Failure handling**: Full error taxonomy; DLQ; **Suspense Ledger** (replaces saga rollback); UAT with AP team |

### Phase 3: Receivables (Weeks 11-13)

| Week | Deliverable |
|------|------------|
| 11 | **Incoming payment flow**: Fyorin collection → ORCT creation; 5-tier customer matching |
| 12 | **Partial payments + on-account**: Edge cases; collection link generation from OINV |
| 13 | **UAT with AR team**: End-to-end receivables testing; matching accuracy validation |

### Phase 4: Reconciliation (Weeks 14-16)

| Week | Deliverable |
|------|------------|
| 14 | **Transaction feed → bank statement import**: Country-aware (BSP vs BankPages); match key injection |
| 15 | **Auto-matching engine**: 5-priority match logic; ExternalReconciliation API integration |
| 16 | **Balance reconciliation + EOD reports**: Variance detection; daily summary generation; month-end close testing |

### Phase 5: Hardening & Go-Live (Weeks 17-20)

| Week | Deliverable |
|------|------------|
| 17 | **Shadow mode**: Full pipeline running, no live payments; finance team validates outputs; **airgap tunnel stress test** |
| 18 | **Performance + security**: Load testing (500 payments/day); penetration test; credential rotation; Suspense Ledger drill |
| 19 | **Dual mode go-live**: 20% traffic through Fyorin; monitoring dashboards live |
| 20 | **Full go-live**: 100% traffic; manual fallback documented; ops handover complete |

---

## Appendix A: SAP B1 Object Type Codes (Event Capture)

| Object Type | SAP B1 Entity | Connector Usage |
|------------|---------------|-----------------|
| 2 | Business Partners (OCRD) | Beneficiary / payer sync |
| 13 | A/R Invoices (OINV) | Collection link generation |
| 18 | A/P Invoices (OPCH) | Index for payment matching |
| 24 | Incoming Payments (ORCT) | Sync manually-created receipts |
| 46 | Outgoing Payments (OVPM) | Trigger Fyorin payment |
| 165 | Journal Entries (OJDT) | Detect inter-account FX transfers |

## Appendix B: ISO 20022 Message Types (Mode B)

| Message | Code | Direction | Content |
|---------|------|-----------|---------|
| Payment Initiation | pain.001.001.03 | Connector → Fyorin | Outgoing payment instructions |
| Payment Status Report | pain.002.001.03 | Fyorin → Connector | Payment confirmation/rejection |
| Bank-to-Customer Statement | camt.053.001.02 | Fyorin → Connector | End-of-day transaction feed |
| Intraday Report | camt.052.001.02 | Fyorin → Connector | Intraday balances and transactions |

## Appendix C: SAP B1 Service Layer API — Full UDF/UDT/UDV/UDO Provisioning Reference

This appendix consolidates all Service Layer API calls the connector's setup wizard executes to provision SAP B1 customizations. These are documented in §5.5-5.8 but compiled here for adapter implementation.

### C.1 API Endpoints Used

| Operation | Endpoint | Method | Purpose |
|-----------|----------|--------|---------|
| Check UDF exists | `/UserFieldsMD?$filter=TableName eq '{t}' and Name eq '{n}'` | GET | Idempotency check before creation |
| Create UDF | `/UserFieldsMD` | POST | Create user-defined field with optional ValidValues |
| Check UDT exists | `/UserTablesMD?$filter=TableName eq '{t}'` | GET | Idempotency check before creation |
| Create UDT | `/UserTablesMD` | POST | Create user-defined table |
| Create UDO | `/UserObjectsMD` | POST | Register user-defined object (optional, future) |

### C.2 Provisioning Sequence

```
Setup Wizard Execution Order:

1. Create UDT: FYORIN_EVENT_QUEUE (POST /UserTablesMD)
2. Create UDT columns (POST /UserFieldsMD targeting FYORIN_EVENT_QUEUE):
   a. ObjectType (Numeric)
   b. ObjectKey (Alpha 254)
   c. Action (Alpha 10 + ValidValues: ADD, UPDATE)
   d. Timestamp (DateTime)
   e. Processed (Alpha 1 + ValidValues: N, Y)

3. Create UDFs on standard SAP tables:
   a. OVPM.FyorinRef (Alpha 254)
   b. OVPM.FyorinStatus (Alpha 20 + ValidValues: PENDING, SUBMITTED, COMPLETED, FAILED, RETURNED, REJECTED, CANCELLED)
   c. OVPM.FyorinRail (Alpha 20 + ValidValues: SWIFT, SEPA_SCT, SEPA_INST, ACH, FPS, LOCAL, STABLECOIN)
   d. OVPM.FyorinFees (Float/Price)
   e. ORCT.FyorinRef (Alpha 254)
   f. ORCT.FyorinMatchConf (Alpha 10 + ValidValues: AUTO, MANUAL, PARTIAL, ON_ACCOUNT, UNMATCHED)
   g. OACT.FyorinAcctId (Alpha 254)
   h. OACT.FyorinLastSync (DateTime)
   i. OCRD.FyorinBenefId (Alpha 254)
   j. OCRD.FyorinSyncTS (DateTime)

4. (Optional, future) Register UDO: FYORIN_EVT (POST /UserObjectsMD)

Each step: check existence first (GET with $filter), skip if exists, create if not.
Log all results. Fail setup if any critical UDF creation fails.
```

### C.3 Type Mapping Reference

| UDF Type | `Type` Value | `SubType` | Notes |
|----------|-------------|-----------|-------|
| Alphanumeric | `db_Alpha` | — | Requires `Size` and `EditSize` |
| Numeric (integer) | `db_Numeric` | — | For integer fields like ObjectType |
| Decimal (price/amount) | `db_Float` | `st_Price` | SAP B1 uses Float with Price subtype for money |
| Date/Time | `db_Date` | `st_Time` | For timestamp fields |

## Appendix D: Glossary

| Term | Definition |
|------|-----------|
| B1if | SAP Business One Integration Framework — middleware for event-driven integration |
| BSP | Bank Statement Processing — SAP B1's automated bank reconciliation (country-restricted) |
| DLQ | Dead Letter Queue — persistent storage for failed events (pre-Fyorin-submission failures) |
| OVPM / ORCT | Outgoing Payment / Incoming Receipt tables |
| pain.001 | ISO 20022 Payment Initiation XML message |
| camt.053 | ISO 20022 Bank-to-Customer Statement XML message |
| SBOBobService | Legacy bridge service in SAP B1 Service Layer for operations not exposed as REST entities |
| Saga | Distributed transaction pattern using compensating actions for cross-system consistency |
| SCC | SAP Cloud Connector — establishes secure outbound TLS tunnels from on-premise to SAP BTP |
| SL | SAP B1 Service Layer (REST/OData API) |
| SP | Stored Procedure (SBO_SP_PostTransactionNotice) |
| Suspense Ledger | Connector component that parks transactions where Fyorin executed successfully but SAP writeback failed; requires manual reconciliation |
| UDF | User-Defined Field (custom fields added to SAP B1 tables via `POST /UserFieldsMD`) |
| UDT | User-Defined Table (custom tables in SAP B1 via `POST /UserTablesMD`) |
| UDV | User-Defined Valid Values (dropdown constraints on UDFs, set via `ValidValuesMD` array) |
| UDO | User-Defined Object (custom business objects registered via `POST /UserObjectsMD`) |
| ROUTEID | Apache load-balancer stickiness cookie — mandatory alongside B1SESSION in clustered SL deployments |
| WSS | WebSocket Secure — protocol used by the local polling agent (Model B airgap) to dial out to Fyorin cloud |

## Appendix E: Peer Review Assessment Log (V2.1 → V3.0)

This blueprint was subjected to multiple architecture reviews. Below is the cumulative assessment.

### V2.1 Reviews (carried forward)

| # | Suggestion | Verdict | Evidence | Action Taken |
|---|-----------|---------|----------|-------------|
| 1 | **ROUTEID cookie missing from session management** | ✅ Accepted | SAP official docs: "the cookie items B1SESSION and ROUTEID are mandatory and shall both be set in each request header" | Updated session pool to store and send both cookies |
| 2 | **Replace Virtual Payment Wizard with PaymentWizardService API** | ❌ Rejected | `WizardPaymentMethods` configures payment method master data (OPYM), not batch execution. No `PaymentWizardService_GetList` exists. | Virtual Payment Wizard was retained in V2.1 |
| 3 | **PostTransactionNotice synchronous risk** | ✅ Accepted (partially) | SP executes within main DB transaction; heavy operations block ERP | Added sync risk warnings; emphasized ultralight INSERT |
| 4 | **BSP country list is outdated / wider than stated** | ✅ Accepted (partially) | Expanded to 17 known countries; no evidence for US/UK as claimed | Updated BSP list; kept BankPages fallback |
| 5 | **FX rate sync too frequent** | ✅ Accepted | 15-min sequential calls excessive | Changed to daily batch + on-demand |
| 6 | **UDF Alpha(50) too short** | ✅ Accepted | UUIDv4 + prefix can exceed 50 chars | Increased to 254 |
| 7 | **$skip pagination degrades on HANA** | ✅ Accepted | Standard HANA performance guidance | Switched to `@odata.nextLink` exclusively |

### V3.0 Reviews (new)

| # | Suggestion | Verdict | Evidence | Action Taken |
|---|-----------|---------|----------|-------------|
| 8 | **Eliminate Virtual Payment Wizard — use native SAP B1 Payment Wizard** | ✅ Accepted | SAP B1 Payment Wizard handles credit note netting, withholding tax, rounding — replicating this in connector is dangerous and unnecessary | §13 completely rewritten; connector intercepts OVPM, does not replicate batch logic |
| 9 | **Cross-border fiat payments cannot be cancelled** | ✅ Accepted | SWIFT/SEPA wire transfers in flight cannot be recalled via API; naive saga rollback is a fatal flaw | §8.1 failure path rewritten; Suspense Ledger added (§15.2) |
| 10 | **Tier 2 staging table must be unindexed heap** | ✅ Accepted | Index maintenance during synchronous SP execution risks cascading deadlocks on ERP thread | §5.7, §7.4 updated; NOLOCK/READ_UNCOMMITTED polling mandated |
| 11 | **Kill keep-alive, use aggressive session recycling** | ✅ Accepted | Keep-alive pings hold HANA memory for idle sessions; 500-req/2-hr recycling is standard for production SL workloads | §6.1, §6.2 completely rewritten |
| 12 | **OData v4 `@odata.nextLink` syntax** | ✅ Accepted | OData v4 spec requires `@` prefix; `odata.nextLink` is OData v3 syntax | Updated all references |
| 13 | **Pagination fallback for expired nextLink** | ✅ Accepted | Server-side nextLink tokens can expire under heavy throttling | §6.4 added cursor-based `$filter=DocEntry gt X` fallback |
| 14 | **`Prefer: return-no-content` optimization** | ✅ Accepted | Eliminates HANA object serialization on POST writes; standard optimization for high-volume SL integrations | §6.3 updated; all POST write operations now use this header |
| 15 | **Airgap: never expose port 50000** | ✅ Accepted | SAP B1 is a production ERP with financial data; direct internet exposure is an unacceptable security risk | §16.4 added with two deployment models (SCC + WSS agent) |
| 16 | **Document UDF/UDT/UDV/UDO API provisioning** | ✅ Accepted | Enables zero-touch setup; adapter can programmatically provision all customizations | §5.5-5.8 added with full Service Layer payloads; Appendix C consolidates |
