# OptiMint Phase 1 Backend (SANDBOX / SIMULATED)

Zero-cost serverless backend for OptiMint built with **AWS SAM** and **Python 3.12 (`arm64`)**.

> **SANDBOX / SIMULATED NOTICE:** All rupee balances, atomic ₹1 Merkle vouchers, bill settlements, and simulated sovereign-backed capital-preservation sweeps are strictly **SANDBOX / SIMULATED**. No real money, banking rails, or paid AWS services (no AWS KMS, EC2, RDS, NAT Gateway, OpenSearch, or provisioned capacity) are used.

## Architecture & Project Layout

```text
backend/
├── template.yaml                 # SAM HTTP API + 3 PAY_PER_REQUEST DynamoDB tables + SNS + 5 Lambdas
├── samconfig.toml                # SAM build/deploy configuration
├── agent/
│   └── liquidity_agent.py        # Strands Agents liquidity, watch bills & elder sweep assistant
├── scripts/
│   ├── test_local.py             # In-process end-to-end verification with mocked DynamoDB/SNS
│   ├── budget_guard.py           # $1.00 USD monthly AWS Budget alert guardrail
│   └── verify_e2e_live.py        # Live HttpApi + DynamoDB + ADB logcat smoke verification
└── src/
    ├── requirements.txt          # cryptography, boto3
    ├── crypto_vault.py           # ECDSA SECP256R1 (P-256) + SHA-256 atomic ₹1 Merkle tree
    ├── common.py                 # Shared DynamoDB, SNS, CORS, and validation helpers
    └── handlers/
        ├── mint.py               # POST /mint
        ├── reconcile.py          # POST /reconcile
        ├── state.py              # GET /state?holder_id=...
        ├── bills_create.py       # POST /bills/create
        ├── bills.py              # POST /bills/pay
        └── sweep.py              # POST /sweep/consent
```

## API Endpoints

- **`POST /mint`**: Validates `{ holder_id, amount_inr }` (`1..50000`), mints atomic ₹1 Merkle leaves with ECDSA P-256 issuer signature, and writes to `OptiMintVouchers`.
- **`POST /bills/create`**: Creates a dynamic due bill `{ holder_id, title, amount_inr, due_date, biller_tag }` in `OptiMintBillsAndSweeps` and notifies SNS.
- **`POST /reconcile`**: Verifies ECDSA P-256 signatures and enforces `max_hops <= 5`. Uses DynamoDB `ConditionExpression: attribute_not_exists(nonce_hash)` on `OptiMintSpentNonces` to atomically block double-spends/screenshot replays (`HTTP 409 REPLAY_BLOCKED`) without crashing the batch, and publishes a summary to `OptiMintAlertsTopic`.
- **`GET /state?holder_id=...`**: Dynamically aggregates active unspent ₹1 leaf balance, spent nonces with multi-hop chains, blocked replay count, dashboard + smartwatch due bills, protected elder principal floor, and simulated sovereign-backed capital-preservation sweep records.
- **`POST /bills/pay`**: Marks a due bill `PAID` across `WATCH`, `DASHBOARD`, or `OPTIBEAM_OFFLINE` channels, conditionally burns an optional offline nonce, and notifies SNS.
- **`POST /sweep/consent`**: Enforces `proposed_sweep_inr <= max(0, cached_balance_inr - protected_principal_floor)`, verifies the holder's ECDSA P-256 consent signature, stores the `SANDBOX / SIMULATED sovereign-backed capital-preservation sweep` record, and notifies SNS.

## Phase 3: Strands Agent Providers (Free / Open)

Configure `backend/agent/liquidity_agent.py` via environment variables (no hardcoded keys):
- **Local Ollama (Default):** `OLLAMA_HOST=http://localhost:11434` and `OLLAMA_MODEL=<model>` (zero API key, zero AWS credits).
- **Optional Groq OpenAI-compatible Free Tier:** `GROQ_API_KEY=<key>` and `GROQ_MODEL=<model>` (optional `GROQ_BASE_URL`).
- Set `API_BASE_URL=<deployed_http_api_url>` so all agent tools call live endpoints (`GET /state`, `POST /bills/create`, `POST /bills/pay`, `POST /sweep/consent`).

## Local Verification (Zero AWS Cost)

Run the end-to-end local test suite from the repository root:

```bash
python backend/scripts/test_local.py
```

## AWS SAM Build, Budget Guard & Live Deploy

```bash
cd backend
sam validate --lint
sam build --use-container   # Recommended on Windows so cryptography builds for Linux arm64
sam deploy --guided
python scripts/budget_guard.py
python scripts/verify_e2e_live.py --api-url <deployed_http_api_url>
```
