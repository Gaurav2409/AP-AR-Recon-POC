# Fyorin Connector for SAP Business One — Integration Architecture Blueprint

**Version:** 2.1 | **Date:** February 2026 | **Status:** Production-Ready Draft (Peer-Reviewed)
**Scope:** Payables · Receivables · Multi-Currency Accounts · Reconciliation · FX
**Pattern:** Bidirectional Full Sync · Event-Driven · File-Based Fallback
**V1→V2 Delta:** 5 blocker gaps resolved, 6 major gaps resolved, connector product model adopted
**V2→V2.1 Delta:** External architecture review incorporated (5 accepted, 1 partially accepted, 1 rejected with evidence — see Appendix D)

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
13. [Virtual Payment Wizard (Batch Payments)](#13-virtual-payment-wizard)
14. [Multi-Company Registry](#14-multi-company-registry)
15. [Error Handling & SAP B1 Error Taxonomy](#15-error-handling--sap-b1-error-taxonomy)
16. [Security & Compliance](#16-security--compliance)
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

### 1.2 Positioning vs. Existing Connectors

| Capability | NetSuite Connector | Dynamics Connector | **SAP B1 Connector (this doc)** |
|-----------|-------------------|-------------------|-------------------------------|
| ERP API style | SuiteTalk REST + RESTlets | Dataverse OData v4 | Service Layer OData v4 + B1if + SBOBobService bridges |
| Event capture | SuiteScript User Events / Saved Search polling | Dataverse Webhooks + Azure Service Bus | **B1if Event Sender + PostTransactionNotice SP + Polling fallback** (SAP B1 has no native webhooks) |
| Payment creation | SuiteTalk VendorPayment | Dynamics Payment Journal API | Service Layer `POST /VendorPayments` |
| Bank statement import | SuiteTalk BankStatementImport | Dynamics BankStatementLine | **Country-dependent**: BSP API (EU subset) or BankPages + ExternalReconciliation (universal) |
| FX rate sync | SuiteTalk CurrencyRate | Dynamics ExchangeRate entity | **SBOBobService_SetCurrencyRate** (legacy bridge, one currency per call) |
| Batch payments | SuiteScript Mass Update | Dynamics Payment Proposal | **Virtual Payment Wizard** (connector-side batch logic — SAP B1 Payment Wizard is UI-only) |
| Multi-company | OneWorld subsidiaries (single DB) | Multi-entity Dataverse | **Multiple SAP B1 databases** (one per company, separate Service Layer instances) |
| Auth model | Token-based OAuth 2.0 | Azure AD OAuth 2.0 | **Session-based** (30-min TTL, requires session pool + keep-alive) |

### 1.3 Value for Fyorin

| Metric | Value |
|--------|-------|
| SAP B1 install base | 80,000+ customers globally (SAP confirmed, 2025) |
| Primary segment | Mid-market (€5M-€500M revenue) — Fyorin's sweet spot |
| Cross-border intensity | High — SAP B1 customers in 170+ countries |
| Competitor gap | No treasury platform has a native SAP B1 connector today |
| Revenue potential | €500K-€2M ARR from connector-driven customer acquisition (estimated) |

### 1.4 Key Architecture Decisions (V1 → V2)

| Decision | V1 (Speculative) | V2 (Production-Ready) | Rationale |
|----------|-----------------|----------------------|-----------|
| SAP B1 event capture | "Service Layer alerts" (don't exist) | B1if Event Sender + SP_PostTransactionNotice + polling | SAP B1 has no native webhooks; B1if is the only supported event mechanism |
| Fyorin API surface | Assumed public REST API | **Connector Interface Contract** — defines what Fyorin must expose; supports REST and file-based modes | Fyorin's API is not public; connector must work with whatever Fyorin provides |
| Payment Wizard | "Intercept Payment Wizard via API" | **Virtual Payment Wizard** — connector replicates batch selection logic | SAP B1 Payment Wizard is UI-only, not API-accessible |
| FX rate sync | `POST /ExchangeRates` | `POST /SBOBobService_SetCurrencyRate` (one per currency, sequential) | No bulk FX rate REST endpoint exists |
| Bank statement import | Universal `POST /BankStatements` | Country-aware: BSP API (10 EU countries) vs BankPages + ExternalReconciliation (universal) | BSP is country-restricted; BankPages is the universal fallback |
| Service Layer connection | Standard REST calls | **Connection Manager** with session pool, keep-alive, pagination handler, rate limiter | SL has 30-min session timeout, 20-record pages, ~40 concurrent request ceiling |
| Payment approval | Not addressed | **Approval Workflow Engine** with configurable threshold rules | SOX/PSD2 compliance requires payment authorization gates |
| Multi-company | Single company | **Company Registry** with multi-DB auth and per-entity Fyorin account mapping | Fyorin's treasury consolidation requires multi-entity support |
| SL session stickiness | B1SESSION cookie only | **B1SESSION + ROUTEID** dual-cookie in session pool | ROUTEID is mandatory for Apache load-balancer stickiness in clustered SL; missing it causes random 401s (V2.1 fix) |
| FX rate frequency | Every 15 minutes | **Daily batch + on-demand** before live payments | Sequential SBOBobService calls for 20+ currencies every 15 min = excessive SL load; live rates go into OVPM.DocRate directly (V2.1 fix) |
| Pagination strategy | $top + $skip | **odata.nextLink exclusively** (never $skip) | $skip performance degrades exponentially on large HANA tables (V2.1 fix) |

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
│  │  Auth: Session-based (POST /Login → B1SESSION cookie)             │  │
│  │  Limits: 20 records/page, ~40 concurrent, 30-min session TTL      │  │
│  └─────────────────────────────────┬──────────────────────────────────┘  │
│                                    │                                     │
│  ┌─────────────────────────────────┴──────────────────────────────────┐  │
│  │           B1 INTEGRATION FRAMEWORK (B1if)                          │  │
│  │  Event Sender: Subscribes to object types (13, 18, 24, 46, 165)   │  │
│  │  Outbound: HTTP POST to connector webhook endpoint                │  │
│  │  Fallback: SBO_SP_PostTransactionNotice → staging table           │  │
│  └────────────────────────────────────────────────────────────────────┘  │
└──────────────────────────────────────┬────────────────────────────────────┘
                                       │
                    ┌──────────────────┴──────────────────┐
                    │  HTTPS (Service Layer)               │
                    │  HTTP POST (B1if events)             │
                    │  DB poll (staging table, 60s cycle)  │
                    └──────────────────┬──────────────────┘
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
│  │  │ • Keep-alive     │  │ • SP poll (60s)  │  │ • Account maps    │  ││
│  │  │ • Pagination     │  │ • SL poll (5min) │  │ • Currency maps   │  ││
│  │  │ • Rate limiter   │  │ • Dedup engine   │  │ • Period tracking │  ││
│  │  └──────────────────┘  └──────────────────┘  └───────────────────┘  ││
│  │                                                                      ││
│  │  ┌──────────────────┐  ┌──────────────────┐  ┌───────────────────┐  ││
│  │  │ Transformation   │  │ Approval         │  │ Virtual Payment   │  ││
│  │  │ Engine           │  │ Workflow Engine   │  │ Wizard            │  ││
│  │  │ • SAP→Fyorin map │  │ • Threshold rules│  │ • Batch grouping  │  ││
│  │  │ • Fyorin→SAP map │  │ • Dual approval  │  │ • Vendor selection│  ││
│  │  │ • Currency conv  │  │ • Notification    │  │ • Invoice alloc   │  ││
│  │  │ • Validation     │  │ • Audit trail     │  │ • OVPM creation   │  ││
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
| C-02 | **Session-based authentication** (30-min TTL, dual-cookie) | Sessions expire silently; missing ROUTEID cookie causes random 401s in clustered SL deployments | Session pool stores BOTH B1SESSION + ROUTEID cookies per session; keep-alive pings every 25 min; auto-relogin on 401 | §6 |
| C-03 | **Default 20-record pagination** | Large queries (open invoices, BP list) require many round-trips; `$skip` performance degrades exponentially on large HANA tables | Auto-pagination handler following `odata.nextLink` exclusively (never `$skip`); configurable `$top` (max 1000) | §6 |
| C-04 | **~40 concurrent request ceiling** | Performance degrades; requests queue server-side | Rate limiter: max 30 concurrent, exponential backoff queue | §6 |
| C-05 | **No multi-table joins** | Cannot query OVPM + VPM2 + OCRD in one call | Sequential queries with in-memory join; pre-cached master data | §6 |
| C-06 | **No ad-hoc SQL via Service Layer** | Complex reconciliation queries impossible via OData | Pre-saved queries in Query Manager; call via `POST /SQLQueries('{name}')/List` | §11 |
| C-07 | **Payment Wizard is UI-only** | Cannot trigger batch payments programmatically | Virtual Payment Wizard: connector replicates selection/grouping logic, creates individual `VendorPayments` via API | §13 |
| C-08 | **FX rate update via legacy bridge only** | No `POST /ExchangeRates`; must use `SBOBobService_SetCurrencyRate` (one currency per call) | Sequential rate updates with error handling per currency pair; rate direction conversion (Fyorin→SAP) | §10 |
| C-09 | **BSP is country-restricted** | Available in ~20 localizations (AT, BE, CH, CZ, DE, DK, ES, FI, FR, KR, NL, NO, PL, RU, SE, SG, SK + others added per release); NOT confirmed for US, UK, MT, GR, IT | Country detection: use BSP where `Install Bank Statement Processing` flag is available and activated; fallback to BankPages + ExternalReconciliation for unsupported countries | §11 |
| C-10 | **BSP requires explicit activation** | Disabled by default; `Install Bank Statement Process` checkbox | Connector setup wizard checks activation status; provides guided instructions | §11 |
| C-11 | **Posting period locks** | Middleware writes rejected if posting date falls in locked period | Pre-check: query `PostingPeriods` for open status before every write; configurable blackout calendar | §15 |
| C-12 | **One database per company** | Multi-entity requires multiple Service Layer connections | Company Registry with per-company credentials, session pools, and currency/account mappings | §14 |
| C-13 | **Document numbering series** | Auto-numbered documents may conflict with manual entries or cause gaps | Connector uses dedicated numbering series per flow (configurable during setup) | §18 |
| C-14 | **HANA vs SQL Server differences** | Service Layer available on both since v10.0, but HANA has XS engine and better performance | Connector detects DB type at setup; adjusts scheduling method (HANA XS job vs external cron) | §17 |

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
  POST   /api/v1/payments/{id}/cancel        → Cancel pending payment

COLLECTIONS
  POST   /api/v1/collections                 → Create collection request / payment link
  GET    /api/v1/collections/{id}            → Get collection status

ACCOUNTS
  GET    /api/v1/accounts                    → List multi-currency accounts
  GET    /api/v1/accounts/{id}/balance       → Get real-time balance
  POST   /api/v1/accounts/transfer           → Inter-account FX transfer

FX
  GET    /api/v1/fx/rates?base={ccy}&targets={ccy,ccy}  → Get indicative rates
  POST   /api/v1/fx/lock                     → Lock rate for payment

TRANSACTIONS
  GET    /api/v1/transactions?account={id}&from={ts}&to={ts}  → Transaction feed
  GET    /api/v1/transactions/{id}           → Transaction detail

BENEFICIARIES
  POST   /api/v1/beneficiaries               → Create beneficiary
  PATCH  /api/v1/beneficiaries/{id}          → Update beneficiary
  GET    /api/v1/beneficiaries/{id}          → Get beneficiary

WEBHOOKS
  POST   /api/v1/webhooks                    → Register webhook URL
  Events: payment.created, payment.completed, payment.failed, payment.returned
          collection.received, collection.failed
          transfer.completed
          account.balance_updated
          statement.ready
```

#### 4.1.2 Webhook Payload Contract

```json
{
  "event_type": "payment.completed",
  "event_id": "evt_abc123",
  "timestamp": "2026-02-22T14:30:00Z",
  "data": {
    "payment_id": "pay_xyz789",
    "status": "completed",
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
| `metadata.match_confidence` | U_FyorinMatchConf | ORCT UDF | AUTO / MANUAL / PARTIAL |

### 5.4 Field-Level Mapping: Bank Statement (Fyorin → SAP B1)

| Fyorin Field | SAP B1 Field | Target | Notes |
|-------------|-------------|--------|-------|
| `statement_line.date` | DueDate | OBNK.DueDate | |
| `statement_line.amount` | Amount | OBNK.Amount | Positive = credit, Negative = debit |
| `statement_line.reference` | Details | OBNK.Details | Inject SAP DocEntry for match hints |
| `statement_line.currency` | — | Implicit from AcctCode | OBNK inherits currency from bank GL |
| `statement_line.counterparty` | CardCode | OBNK lookup | Map to BP if possible |
| `statement_line.balance` | ClosBal | OBNK.ClosBal | End-of-statement line only |

### 5.5 UDF (User-Defined Fields) Required on SAP B1

The connector setup wizard auto-creates these UDFs:

| Table | UDF Name | Type | Length | Purpose |
|-------|---------|------|--------|---------|
| OVPM | U_FyorinRef | Alpha | 254 | Fyorin payment/transaction ID (sized for UUIDv4 + prefixes) |
| OVPM | U_FyorinStatus | Alpha | 20 | `PENDING` / `SUBMITTED` / `COMPLETED` / `FAILED` / `RETURNED` |
| OVPM | U_FyorinRail | Alpha | 20 | Payment rail used (SWIFT / SEPA / LOCAL) |
| OVPM | U_FyorinFees | Decimal | — | Fees charged by Fyorin |
| ORCT | U_FyorinRef | Alpha | 254 | Fyorin collection/transaction ID (sized for UUIDv4 + prefixes) |
| ORCT | U_FyorinMatchConf | Alpha | 10 | `AUTO` / `MANUAL` / `PARTIAL` / `ON_ACCOUNT` |
| OACT | U_FyorinAcctId | Alpha | 254 | Mapped Fyorin account ID |
| OACT | U_FyorinLastSync | DateTime | — | Last balance sync timestamp |
| OCRD | U_FyorinBenefId | Alpha | 254 | Fyorin beneficiary ID |
| OCRD | U_FyorinSyncTS | DateTime | — | Last beneficiary sync timestamp |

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
│  │              expires: T+25min, busy }                       │  │
│  │  Session 2: { b1session: def, routeid: .node1,             │  │
│  │              expires: T+20min, free }                       │  │
│  │  Session 3: { b1session: ghi, routeid: .node0,             │  │
│  │              expires: T+18min, free }                       │  │
│  │  Session 4: { b1session: jkl, routeid: .node1,             │  │
│  │              expires: T+12min, busy }                       │  │
│  │  Session 5: { b1session: mno, routeid: .node0,             │  │
│  │              expires: T+08min, free }                       │  │
│  │                                                            │  │
│  │  ⚠ CRITICAL: Both B1SESSION and ROUTEID cookies MUST be   │  │
│  │  sent on every request. ROUTEID ensures load-balancer      │  │
│  │  stickiness in clustered SL deployments. Missing ROUTEID   │  │
│  │  causes random 401 errors as requests route to nodes       │  │
│  │  that don't hold the session in memory.                    │  │
│  │                                                            │  │
│  │  Pool size: configurable (default 5 per company DB)        │  │
│  │  Refresh: sessions refreshed at 25-min mark (5 min buffer) │  │
│  │  Recovery: on 401/session-expired → auto-relogin, replay   │  │
│  └────────────────────────────────────────────────────────────┘  │
│                                                                  │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────────────┐  │
│  │ Rate Limiter │  │ Pagination   │  │ Query Helper         │  │
│  │              │  │ Handler      │  │                      │  │
│  │ Max: 30      │  │              │  │ • Pre-saved SQL via  │  │
│  │ concurrent   │  │ ⚠ Uses      │  │   Query Manager      │  │
│  │              │  │ odata.next   │  │ • Complex joins      │  │
│  │ Queue:       │  │ Link ONLY.  │  │   resolved via       │  │
│  │ FIFO with    │  │ NEVER $skip │  │   multi-step fetch   │  │
│  │ priority     │  │ ($skip perf │  │ • $expand where      │  │
│  │ (payments    │  │  degrades   │  │   supported          │  │
│  │  > recon     │  │  on HANA)   │  │                      │  │
│  │  > sync)     │  │              │  │                      │  │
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

### 6.2 Session Lifecycle

```
┌─────────┐     POST /Login          ┌───────────┐
│  INIT   │ ──────────────────────►  │  ACTIVE   │
└─────────┘  {UserName,Password,     └─────┬─────┘
              CompanyDB}                    │
              ← Set-Cookie:                │
                B1SESSION=xyz;             │
                ROUTEID=.node0             │
              (⚠ BOTH cookies MUST be      │
               captured and sent on        │
               EVERY subsequent request)   │
                                           │  every 25 min
                                     ┌─────▼─────┐
                                     │ KEEP-ALIVE │
                                     │ GET /      │
                                     │ CompanyService │
                                     │ Cookie:    │
                                     │  B1SESSION=xyz; │
                                     │  ROUTEID=.node0 │
                                     └─────┬─────┘
                                           │
                          ┌────────────────┴────────────────┐
                          │                                  │
                    success (200)                      fail (401)
                          │                                  │
                    ┌─────▼─────┐                   ┌───────▼───────┐
                    │  ACTIVE   │                   │  RE-LOGIN     │
                    │ (renewed) │                   │  POST /Login  │
                    └───────────┘                   └───────┬───────┘
                                                            │
                                                     success → ACTIVE
                                                     fail → DEAD (alert)
```

### 6.3 Key Service Layer Endpoints Used by Connector

```
AUTHENTICATION
  POST   /Login                                    → Session token
  POST   /Logout                                   → Clean session close

MASTER DATA (Read)
  GET    /BusinessPartners?$filter=CardType eq 'cSupplier'   → Vendors
  GET    /BusinessPartners('{CardCode}')?$expand=BPBankAccounts → Vendor + bank
  GET    /ChartOfAccounts                           → GL accounts
  GET    /PostingPeriods?$filter=Status eq 'pps_Open' → Open periods

OPEN ITEMS (Read)
  GET    /PurchaseInvoices?$filter=DocumentStatus eq 'bost_Open' → Open AP
  GET    /Invoices?$filter=DocumentStatus eq 'bost_Open'         → Open AR

PAYMENTS (Write)
  POST   /VendorPayments                           → Create outgoing payment (OVPM)
  POST   /IncomingPayments                         → Create incoming receipt (ORCT)
  PATCH  /VendorPayments({DocEntry})               → Update UDFs on OVPM
  PATCH  /IncomingPayments({DocEntry})              → Update UDFs on ORCT

JOURNAL ENTRIES (Write)
  POST   /JournalEntries                           → Post manual JE (FX diff, balance adj)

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

UDF MANAGEMENT (Setup)
  POST   /UserFieldsMD                             → Create UDF during setup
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
           │ Connector polls this table every 60 seconds:     │
           │ SELECT * FROM U_FYORIN_EVENT_QUEUE               │
           │ WHERE Processed = 'N' ORDER BY Timestamp         │
           │                                                  │
           │ After processing: UPDATE SET Processed = 'Y'     │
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

> ⚠ **SYNCHRONOUS EXECUTION WARNING**: `SBO_SP_PostTransactionNotice` executes
> within the main database transaction of the document being committed. Any slow
> operation here (locked queue table, large table scan, network call) will block
> the entire SAP B1 system for all users. Safeguards:
> - INSERT must be ultralight — single row into a lean table with no triggers
> - `U_FYORIN_EVENT_QUEUE` must have an index on `(U_Processed, U_Timestamp)`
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
   (OVPM) via B1 UI
   or Virtual Pay Wizard
   (§13)
        │
        ▼
2. Transaction committed
   → B1if Event (type 46)
   → SP writes to queue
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
                                Mode B: Generate        12. Execute via rail
                                  pain.001 + SFTP          (SWIFT/SEPA/Local)
                                      │
                                      ▼
                             13. Update SAP B1 UDFs:
                                 PATCH /VendorPayments({DocEntry})
                                 {
                                   "U_FyorinRef": "{fyorin_payment_id}",
                                   "U_FyorinStatus": "SUBMITTED",
                                   "U_FyorinRail": "SEPA"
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
                                   (realized exchange gain/loss)
                                   Debit/Credit: Exchange Rate
                                   Differences account (from OACT
                                   setup)
                                      │
                                      ▼
                             [PAYMENT COMPLETE]

─── ON FAILURE ───────────────────────────────────────────

                             ◄────────────────────── F1. payment.failed
                             F2. Update UDF:             {error_code,
                                 U_FyorinStatus =         reason}
                                 "FAILED"
                             F3. Log to DLQ with
                                 full error context
                             F4. Alert AP team:
                                 (email / SAP B1 alert
                                  via AlertService)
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
  rail: "SEPA" | "LOCAL" | "SWIFT"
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
                               {                              ORCT document
                                 "CardCode": "{matched}",  9. Auto JE posted:
                                 "DocDate": "{value_date}",    Debit: bank GL
                                 "DocCur": "{currency}",       Credit: customer
                                 "TransferAccount":         10. Internal recon
                                   "{mapped_bank_gl}",         auto-matches
                                 "DocRate": {fx_rate},         ORCT with OINV(s)
                                 "PaymentInvoices": [       11. OINV status →
                                   {                            Closed (if fully
                                     "DocEntry": 5678,          paid)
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
        "rail": "SEPA"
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

## 13. Virtual Payment Wizard (Batch Payments)

Since SAP B1's Payment Wizard is UI-only, the connector implements a programmable batch payment engine.

### 13.1 Batch Job Configuration

```json
{
  "batch_name": "Weekly vendor payments",
  "schedule": "0 9 * * MON",  // Every Monday 9 AM
  "company": "SBODemo_EU",
  "selection_criteria": {
    "card_type": "cSupplier",
    "payment_method": "BankTransfer",
    "due_date_lte": "+7d",  // Due within 7 days from now
    "min_amount": 100,
    "exclude_frozen_bps": true,
    "exclude_bps": ["V999"],  // Specific exclusions
    "include_credit_notes": true
  },
  "grouping": "per_vendor_per_currency",
  "approval_required": true,
  "transfer_account_map": {
    "EUR": "1010100",
    "USD": "1010200",
    "GBP": "1010300"
  }
}
```

### 13.2 Batch Execution Flow

```
1. QUERY open AP invoices:
   GET /PurchaseInvoices
     ?$filter=DocumentStatus eq 'bost_Open'
      and DocDueDate le '{due_date}'
      and DocTotal ge {min_amount}
     &$select=DocEntry,CardCode,DocTotal,DocCur,DocDueDate,NumAtCard
     &$orderby=CardCode,DocCur

2. FILTER:
   - Remove frozen vendors (OCRD.frozenFor eq 'tYES')
   - Remove excluded BPs
   - Include credit notes if configured

3. GROUP by CardCode + DocCur:
   Vendor V001 (EUR): [OPCH-1001: €5000, OPCH-1002: €3200] → Total: €8200
   Vendor V002 (USD): [OPCH-2001: $12000] → Total: $12000
   Vendor V003 (EUR): [OPCH-3001: €950, OPCH-3002: €1500] → Total: €2450

4. GENERATE payment batch summary for approval:
   {
     "batch_id": "BATCH-20260222-001",
     "total_vendors": 3,
     "total_amount_eur": 10650.00,
     "total_amount_usd": 12000.00,
     "payments": [
       { "vendor": "V001", "currency": "EUR", "total": 8200, "invoices": 2 },
       { "vendor": "V002", "currency": "USD", "total": 12000, "invoices": 1 },
       { "vendor": "V003", "currency": "EUR", "total": 2450, "invoices": 2 }
     ]
   }

5. APPROVAL (if required):
   → Send batch summary for approval via §12 engine
   → Wait for approval before proceeding

6. EXECUTE (after approval):
   For each vendor group:
   
   POST /VendorPayments
   {
     "CardCode": "V001",
     "DocDate": "2026-02-22",
     "DocCur": "EUR",
     "TransferAccount": "1010100",
     "PaymentInvoices": [
       { "DocEntry": 1001, "InvoiceType": "it_PurchaseInvoice", "AppliedFC": 5000 },
       { "DocEntry": 1002, "InvoiceType": "it_PurchaseInvoice", "AppliedFC": 3200 }
     ]
   }
   
   → SAP B1 creates OVPM + VPM2 rows + automatic JE
   → B1if captures OVPM event → triggers Fyorin payment (§8)

7. REPORT:
   Generate batch execution summary with DocEntry references
```

---

## 14. Multi-Company Registry

### 14.1 Registry Schema

```json
{
  "registry_version": "1.0",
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
        "session_pool_size": 5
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
      "batch_schedules": "...(see §13)",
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
        "session_pool_size": 3
      },
      "local_currency": "GBP",
      "system_currency": "USD",
      "fyorin_config": {
        "entity_id": "ent_uk_001",
        "accounts": [
          { "fyorin_id": "acc_gbp_001", "currency": "GBP", "sap_gl": "1010100" }
        ]
      }
    }
  ]
}
```

### 14.2 Connection Management Per Company

Each company in the registry gets:
- Its own Service Layer session pool (§6)
- Its own event capture pipeline (§7)
- Its own approval rules (§12)
- Its own batch schedules (§13)
- Isolated error handling and DLQ per company

---

## 15. Error Handling & SAP B1 Error Taxonomy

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

### 15.2 Retry Policy Matrix

| Error Source | Retry Strategy | Max Retries | Backoff | Escalation |
|-------------|---------------|-------------|---------|------------|
| SAP B1 network timeout | Immediate | 3 | 1s, 5s, 25s | DLQ after 3 |
| SAP B1 session expired (401) | Re-login + replay | 2 | Immediate | DLQ if login fails |
| SAP B1 object lock (-10) | Delayed | 5 | 5s, 10s, 20s, 40s, 80s | DLQ after 5 |
| SAP B1 business error (other) | No retry | 0 | — | DLQ + alert immediately |
| Fyorin API timeout | Immediate | 3 | 2s, 10s, 30s | DLQ after 3 |
| Fyorin rate limit (429) | Respect Retry-After | 5 | Per header | DLQ after 5 |
| Fyorin server error (500) | Delayed | 5 | 10s, 30s, 90s, 270s, 810s | DLQ after 5 |
| Fyorin validation error (4xx) | No retry | 0 | — | DLQ + alert |
| File exchange: SFTP connection failure | Delayed | 5 | 30s, 60s, 120s, 300s, 600s | DLQ + P1 alert |

### 15.3 Dead Letter Queue (DLQ)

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

## 16. Security & Compliance

### 16.1 Authentication Matrix

| Connection | Method | Details |
|-----------|--------|---------|
| Connector → SAP B1 Service Layer | Session-based + HTTPS | B1SESSION + ROUTEID cookies; session pool with rotation; ROUTEID mandatory for load-balancer stickiness |
| Connector → SAP B1 Database (SP polling) | JDBC/ODBC | Read-only DB user for event queue table |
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

---

## 17. Deployment Topology

### 17.1 Option A: SAP BTP (Recommended for SAP B1 Cloud)

```
┌──────────────────┐    ┌──────────────────────────┐    ┌──────────────┐
│ SAP B1 Cloud     │    │ SAP BTP                  │    │ Fyorin       │
│ (SAP-hosted)     │◄──►│ Cloud Foundry / Kyma     │◄──►│ Platform     │
│                  │    │                          │    │              │
│ Service Layer    │    │ Connector container      │    │ APIs/SFTP    │
│ B1if             │    │ PostgreSQL (state)       │    │ Webhooks     │
│                  │    │ Redis (sessions/cache)   │    │              │
└──────────────────┘    └──────────────────────────┘    └──────────────┘
```

### 17.2 Option B: Docker / Kubernetes (On-Premise or Cloud-Agnostic)

```
┌──────────────────┐    ┌──────────────────────────┐    ┌──────────────┐
│ SAP B1 Server    │    │ Docker Host / K8s Cluster │    │ Fyorin       │
│ (On-premise)     │◄──►│                          │◄──►│ Platform     │
│                  │VPN │ fyorin-sap-connector:v2   │    │              │
│ Service Layer    │    │ postgres:15               │    │              │
│ B1if             │    │ redis:7                   │    │              │
│                  │    │ grafana + prometheus       │    │              │
└──────────────────┘    └──────────────────────────┘    └──────────────┘
```

### 17.3 Tech Stack

| Component | Technology | Rationale |
|-----------|-----------|-----------|
| Runtime | Node.js 20 / TypeScript | Fyorin's likely stack; strong OData libraries; async-first |
| State Store | PostgreSQL 15 | Saga states, idempotency keys, DLQ, audit log |
| Cache / Session | Redis 7 | SL session pool, master data cache, rate limiter state |
| Event Queue | Bull MQ (Redis-backed) | Event processing, retry scheduling, batch jobs |
| Scheduler | node-cron + Bull MQ Repeatable | FX sync, balance sync, polling jobs, batch payments |
| File Exchange | ssh2-sftp-client (npm) | Mode B SFTP operations |
| XML Generation | fast-xml-parser | pain.001, camt.053 ISO 20022 XML handling |
| Monitoring | Prometheus + Grafana | Metrics, dashboards, alerting |
| Logging | Pino (structured JSON) | Correlatable, queryable via Grafana Loki |

---

## 18. Data Migration & Initial Sync

### 18.1 Phase 0: Pre-Go-Live Checklist

| # | Task | Method | Notes |
|---|------|--------|-------|
| 1 | Verify SAP B1 version and patch level | `GET /CompanyService_GetVersion` | Minimum: v10.0 FP2205 for OData v4 |
| 2 | Confirm DB type (HANA vs SQL Server) | Company Registry setup | Affects SP syntax and scheduling |
| 3 | Install / verify B1if | Admin console check | Required for event capture |
| 4 | Activate BSP (if applicable) | Admin → System Init → Company Details → Basic Init | Only for supported countries |
| 5 | Create UDFs | Connector setup wizard runs `POST /UserFieldsMD` for each | See §5.5 |
| 6 | Create UDT for event queue | `POST /UserTablesMD` → `U_FYORIN_EVENT_QUEUE` | For SP-based event capture |
| 7 | Deploy PostTransactionNotice SP | Manual DB deployment | See §7.4 |
| 8 | Configure B1if Event Sender | B1if admin console | See §7.3 |
| 9 | Create dedicated SAP B1 user | Admin → Users | `FYORIN_SVC` with Finance/Banking authorizations |
| 10 | Configure document numbering series | Admin → Numbering Series | Dedicated series for connector-created documents |

### 18.2 Initial Data Load

| Data | Direction | Method | Volume |
|------|-----------|--------|--------|
| Active Vendors (OCRD type V) | SAP → Fyorin | `GET /BusinessPartners?$filter=CardType eq 'cSupplier' and frozenFor eq 'tNO'` | Typically 100-5,000 |
| Vendor Bank Details (CRD2) | SAP → Fyorin | Included via `$expand=BPBankAccounts` | Same as vendors |
| Active Customers (OCRD type C) | SAP → Fyorin | `GET /BusinessPartners?$filter=CardType eq 'cCustomer' and frozenFor eq 'tNO'` | Typically 200-10,000 |
| Open AP Invoices (OPCH) | SAP → Connector state | `GET /PurchaseInvoices?$filter=DocumentStatus eq 'bost_Open'` | Needed for Virtual Payment Wizard |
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
| `sl_session_failures` | 401 responses / re-login attempts | > 5 in 10 min → P2 |
| `sl_request_queue_depth` | Rate limiter queue size | > 50 queued → P2 |
| `event_capture_lag` | Time: SAP commit → connector receives event | > 5 min → P2 |
| `dlq_depth` | Unresolved DLQ entries | > 0 for > 1 hour → P2; > 5 → P1 |
| `fx_sync_freshness` | Time since last successful FX rate update | > 24 hours → P2; > 48 hours → P1 |
| `batch_payment_failures` | Failed payments in batch run | > 0 → P2 alert to AP team |

### 19.2 Dashboards

**Finance Team Dashboard** (read-only, Grafana):
- Payments sent today (count, total by currency)
- Payments pending approval
- Receipts auto-matched today
- Open DLQ items requiring attention
- Account balances (Fyorin vs SAP variance)

**Operations Dashboard** (Grafana):
- Service Layer session pool health
- Request throughput and latency (p50, p95, p99)
- Event capture lag per tier (B1if, SP, poll)
- Error rates by type
- Reconciliation match rate trend

---

## 20. Implementation Roadmap (20 Weeks)

### Phase 1: Foundation (Weeks 1-5)

| Week | Deliverable | Dependencies |
|------|------------|-------------|
| 1 | **Connector scaffold**: Node.js/TS project; Docker setup; PostgreSQL + Redis; CI/CD pipeline | Dev environment |
| 2 | **SL Connection Manager**: Session pool, keep-alive, pagination, rate limiter; tested against SAP B1 sandbox | SAP B1 sandbox access |
| 3 | **Event Capture Layer**: B1if Event Sender setup; SP deployment; polling fallback; dedup engine | B1if installed on sandbox |
| 4 | **Company Registry + Master Data Sync**: Multi-company config; OCRD/CRD2 → Fyorin beneficiary sync; master data cache | Fyorin sandbox/API access |
| 5 | **Fyorin Connector Interface**: Mode A (REST) or Mode B (file) adapter; webhook receiver/SFTP client; FX rate sync via SBOBobService | Fyorin API/file specs confirmed |

### Phase 2: Payables (Weeks 6-10)

| Week | Deliverable |
|------|------------|
| 6 | **Single payment flow**: OVPM → Fyorin payment (domestic, single currency, SEPA) |
| 7 | **Cross-border + FX**: Multi-currency payments; payment rail selection logic; FX rate difference JE |
| 8 | **Virtual Payment Wizard**: Batch query, grouping, approval integration, batch execution |
| 9 | **Approval Engine**: Threshold rules, notification dispatch, approval/reject callbacks |
| 10 | **Failure handling**: Full error taxonomy; DLQ; compensation/saga rollback; UAT with AP team |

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
| 17 | **Shadow mode**: Full pipeline running, no live payments; finance team validates outputs |
| 18 | **Performance + security**: Load testing (500 payments/day); penetration test; credential rotation |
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

## Appendix C: Glossary

| Term | Definition |
|------|-----------|
| B1if | SAP Business One Integration Framework — middleware for event-driven integration |
| BSP | Bank Statement Processing — SAP B1's automated bank reconciliation (country-restricted) |
| DLQ | Dead Letter Queue — persistent storage for failed events |
| OVPM / ORCT | Outgoing Payment / Incoming Receipt tables |
| pain.001 | ISO 20022 Payment Initiation XML message |
| camt.053 | ISO 20022 Bank-to-Customer Statement XML message |
| SBOBobService | Legacy bridge service in SAP B1 Service Layer for operations not exposed as REST entities |
| Saga | Distributed transaction pattern using compensating actions for cross-system consistency |
| SL | SAP B1 Service Layer (REST/OData API) |
| SP | Stored Procedure (SBO_SP_PostTransactionNotice) |
| UDF | User-Defined Field (custom fields added to SAP B1 tables via UserFieldsMD) |
| UDT | User-Defined Table (custom tables in SAP B1 via UserTablesMD) |
| ROUTEID | Apache load-balancer stickiness cookie — mandatory alongside B1SESSION in clustered SL deployments |

## Appendix D: Peer Review Assessment Log

This blueprint was subjected to an external architecture review. Below is the assessment of each suggestion, including what was incorporated and what was rejected with rationale.

| # | Suggestion | Verdict | Evidence | Action Taken |
|---|-----------|---------|----------|-------------|
| 1 | **ROUTEID cookie missing from session management** | ✅ Accepted | SAP official docs: "the cookie items B1SESSION and ROUTEID are mandatory and shall both be set in each request header" (Working with SAP B1 Service Layer, §3.1.1) | Updated §3.1 C-02, §6.1 session pool, §6.2 lifecycle, §16.1 auth matrix |
| 2 | **Replace Virtual Payment Wizard with PaymentWizardService API** | ❌ Rejected | `WizardPaymentMethods` is a DI API / Service Layer entity for defining **payment method master data** (OPYM table: check, bank transfer, etc.). It is NOT an API for executing the Payment Wizard batch run. No `PaymentWizardService_GetList` endpoint exists in the Service Layer API reference. The reviewer conflated payment method configuration with batch payment execution. | Virtual Payment Wizard retained (§13) — remains the correct architecture |
| 3 | **PostTransactionNotice synchronous risk** | ✅ Accepted (partially) | SP does execute within the main DB transaction; heavy operations would block ERP. However, V2 already positions this as Tier 2 backup with B1if as primary. | Added sync risk warning box to §7.4; added queue table maintenance requirements; emphasized ultralight INSERT only |
| 4 | **BSP country list is outdated / wider than stated** | ✅ Accepted (partially) | SAP training material (B1_90_BSP_Intro.pdf) lists: AT, BE, CH, CZ, DE, DK, ES, FI, FR, KR, NL, NO, PL, RU, SE, SG, SK. However, no evidence found for US or UK support as reviewer claimed. | Expanded BSP list in §3.1 C-09 and §11.1; kept BankPages universal fallback for unsupported countries |
| 5 | **FX rate sync too frequent (15 min) and date format concern** | ✅ Accepted | Sequential `SBOBobService_SetCurrencyRate` calls for 20+ currencies every 15 min = excessive SL load. Global rate table is for document valuation, not real-time pricing. Live payment FX rates should go into OVPM.DocRate directly. | Changed to daily batch (§10.2); added on-demand sync before live trades; updated monitoring threshold (§19) |
| 6 | **UDF Alpha(50) too short for UUIDs with prefixes** | ✅ Accepted | UUIDv4 = 36 chars; with prefix like `FYO-PAY-` = 44+; could exceed 50. SAP B1 Alpha max = 254. | Increased all Alpha UDFs from 50 → 254 (§5.5) |
| 7 | **$skip pagination degrades on large HANA tables** | ✅ Accepted | Standard OData/HANA performance guidance — `$skip` causes full table scan to offset position. `odata.nextLink` uses server-side cursor. | Updated §3.1 C-03 and §6.1 pagination handler to mandate `odata.nextLink` exclusively |
