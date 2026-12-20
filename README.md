# OptiMint

Offline-first optical cash wallet, zero-principal-loss elder capital shield, and multilingual voice companion built on AWS for **Fog Mode** commutes and low-connectivity communities across India.

## Demo video and Live endpoint

- **Walkthrough Video (1080p, 03:22):** https://youtu.be/5jKXGf9whkU *(recorded end-to-end 2-phone Airplane Mode transfer, Investments ML forecasting, Vault auto-bills, live Tamil/English voice assistant, serverless AWS architecture, and live `ap-south-1` AWS CLI verification)*
- **Live AWS HTTP API Endpoint (`ap-south-1` · stack `optimint-backend`):** `https://wiajza4fa6.execute-api.ap-south-1.amazonaws.com`
- **Quick Health / State Smoke Check:**
  ```bash
  curl "https://wiajza4fa6.execute-api.ap-south-1.amazonaws.com/state?holder_id=demo_holder"
  ```

## Problem and who it helps

At 6:00 AM in dense winter fog or along rural highways, cellular data and SMS drop to zero bars while many budget phones lack NFC hardware:

1. **Winter commuters and rural travelers** cannot complete exact low-value payments (such as a ₹37 bus ticket or ₹66 vendor fare) when cloud UPI spins indefinitely, and static QR screenshots invite offline double-spending fraud.
2. **Elders and families managing household finances at home** leave pension and idle balances sitting at 0% return because complex English menus and market volatility put their principal at risk, while recurring utility bills go unpaid across patchy connections.

OptiMint bridges both gaps inside one unified Android app backed by a zero-idle serverless AWS stack: commuters pay offline using animated screen light decoded via CameraX, while elders keep a hardware-protected principal floor untouched and earn simulated low-risk returns with regional voice guidance.

## Core features

- **OptiBeam Optical Cash (`100% Airplane Mode`):** Pre-mints signed atomic ₹1 Merkle voucher leaves online (`POST /mint`). Offline, the sender encodes custom rupee amounts, CRC-16 checksums, Merkle proofs, and ECDSA P-256 signatures into an animated `8×8` RGB optical lattice (`OptiBeamCodec.kt`) with corner finder anchors and glare white-balance calibration (`OptiBeamGridDetector.kt`), decoded concurrently via CameraX (`OptiBeamReceiverAnalyzer.kt`)—requiring zero cellular, Wi-Fi, or NFC. *(A secondary Bluetooth LE GATT transport module is also implemented in `OptiMintBleTransport.kt`.)*
- **Hardware TEE Anti-Replay & 5-Hop Guard:** Holder keys reside in `AndroidKeyStore` (`TeeKeystoreVault.kt`, ECDSA SECP256R1 / P-256). Claims burn spent nonces inside atomic Room SQLite `@Transaction` blocks (`OptiMintDb.kt`) to reject duplicate/screenshot replays offline, cap offline peer circulation at 5 hops, and enforce idempotent cloud settlement (`HTTP 409 REPLAY_BLOCKED`).
- **Consent-First Elder Capital Shield & ML Forecasting:** Dynamically computes idle balances from timestamped local Room ledger entries (`ElderSweepEngine.kt`), enforces `protected_principal_floor` both on-device and server-side, visualizes risk comparison, 10-month gold predictions, and expected return curves (`InvestmentPredictor.kt`), and gates allocations behind explicit elder confirmation + ECDSA P-256 consent signing (`POST /sweep/consent`).
- **Multilingual Voice Assistant & Vault Autopay:** Live voice banking demonstrated in Tamil and English (supporting Tamil, Hindi, Telugu, Malayalam, Kannada, and English in `VoiceNluClient.kt`) alongside Vault due-bill management, automated bill toggles (`POST /bills/create`, `POST /bills/pay`), automatic reconnect sync (`ConnectivityObserver.kt`, `SyncWorker.kt`), and companion wearable notification/voice modules (`watch/`).

## AWS architecture and stack

```text
  Offline Android Phones (Airplane Mode)
  [OptiBeam RGB + CameraX + Room SQLite + AndroidKeyStore P-256]
                       │
      Signal returns -> WorkManager (SyncWorker.kt)
                       ▼
        Amazon API Gateway (OptiMintHttpApi · HTTP API · ap-south-1)
                       │
     ┌─────────────────┼─────────────────┐
     ▼                 ▼                 ▼
  /mint &           /reconcile       /bills/* &
  /state            (ECDSA + 5-hop)  /sweep/consent
     │                 │                 │
     ▼                 ▼                 ▼
  6x AWS Lambda Functions (Python 3.12 · arm64 · 256 MB · 15s timeout)
     │                 │                 │
     ├─────────────────┴─────────────────┤
     ▼                                   ▼
  3x Amazon DynamoDB Tables           Amazon SNS
  (On-Demand PAY_PER_REQUEST)         (OptiMintAlertsTopic)
   • OptiMintVouchers
   • OptiMintSpentNonces
   • OptiMintBillsAndSweeps
     │
     ├──► Amazon CloudWatch Logs (/aws/lambda/optimint-backend-*, 7-day retention)
     ├──► AWS Budgets (OptiMint-ZeroCost-Guard-1USD · $1.00 alert guard)
     └──► AWS Strands Agents SDK (backend/agent/liquidity_agent.py)
```

### AWS open source

- **AWS Serverless Application Model (`AWS SAM CLI`):** Defines and deploys the entire infrastructure-as-code stack cleanly via [`backend/template.yaml`](backend/template.yaml) and [`backend/samconfig.toml`](backend/samconfig.toml) (`sam validate --lint`, `sam build --use-container`, `sam deploy`).
- **AWS Strands Agents SDK (`strands-agents`):** Powers [`backend/agent/liquidity_agent.py`](backend/agent/liquidity_agent.py), exposing live `@tool` wrappers (`inspect_holder_state`, `create_due_bill_live`, bill settlement, and sweep consent tools) backed by free/open local Ollama (`OLLAMA_HOST` / `OLLAMA_MODEL`) or free-tier Groq (`GROQ_API_KEY` / `GROQ_MODEL`) providers—querying real DynamoDB API state with zero AWS AI/inference spend.

### AWS services

All deployed resources run strictly under Free Tier / On-Demand pay-per-use with **zero provisioned or idle-cost services** (no KMS, EC2, RDS, NAT Gateway, OpenSearch, or provisioned throughput):

| Service | Resource Name | Configuration |
|---|---|---|
| **Amazon API Gateway** | `OptiMintHttpApi` | HTTP API with CORS (`GET`, `POST`, `OPTIONS`) across 6 routes |
| **AWS Lambda** | `MintFunction`, `BillsCreateFunction`, `ReconcileFunction`, `StateFunction`, `BillsFunction`, `SweepFunction` | Python `3.12`, `arm64` (Graviton2), `256 MB`, `15s` timeout |
| **Amazon DynamoDB** | `OptiMintVouchers`, `OptiMintSpentNonces`, `OptiMintBillsAndSweeps` | `PAY_PER_REQUEST` On-Demand billing; atomic `attribute_not_exists(nonce_hash)` anti-replay condition |
| **Amazon SNS** | `OptiMintAlertsTopic` | Publishes due-bill alerts, payment receipts, sweep consents, and reconciliation summaries |
| **Amazon CloudWatch** | `/aws/lambda/optimint-backend-{mint,bills-create,reconcile,state,bills-pay,sweep}` | Explicit `7`-day log retention (`RetentionInDays: 7`) |
| **AWS Budgets** | `OptiMint-ZeroCost-Guard-1USD` | `$1.00 USD` monthly budget threshold created by [`backend/scripts/budget_guard.py`](backend/scripts/budget_guard.py) |

## API routes

| Method & Path | Lambda Handler | Backing Stores | Purpose |
|---|---|---|---|
| `POST /mint` | `handlers.mint.lambda_handler` | `OptiMintVouchers` | Mints `1..50000` atomic ₹1 Merkle leaves signed with ECDSA SECP256R1 (`P-256`) and SHA-256 root. |
| `POST /reconcile` | `handlers.reconcile.lambda_handler` | `OptiMintVouchers`, `OptiMintSpentNonces`, `OptiMintAlertsTopic` | Verifies P-256 hop chains (`max_hops <= 5`), burns `nonce_hash` atomically (`409 REPLAY_BLOCKED` on duplicates), and publishes settlement alert to SNS. |
| `GET /state` | `handlers.state.lambda_handler` | All 3 DynamoDB tables | Aggregates live unspent balance, multi-hop nonces, blocked replay counter, pending/paid bills, protected principal floor, and simulated sweeps for `?holder_id=...`. |
| `POST /bills/create` | `handlers.bills_create.lambda_handler` | `OptiMintBillsAndSweeps`, `OptiMintAlertsTopic` | Persists a new dynamic due bill (`title`, `amount_inr`, `due_date`, `biller_tag`) and sends an SNS alert. |
| `POST /bills/pay` | `handlers.bills.lambda_handler` | `OptiMintBillsAndSweeps`, `OptiMintVouchers`, `OptiMintSpentNonces`, `OptiMintAlertsTopic` | Settles due bills across `WATCH`, `DASHBOARD`, or `OPTIBEAM_OFFLINE`, optionally burning an offline nonce atomically. |
| `POST /sweep/consent` | `handlers.sweep.lambda_handler` | `OptiMintBillsAndSweeps`, `OptiMintAlertsTopic` | Enforces `proposed_sweep_inr <= max(0, cached_balance_inr - protected_principal_floor)`, verifies holder P-256 signature, records sweep consent, and notifies SNS. |

## Repository structure

```text
.
├── .gitignore
├── README.md
├── android-app/
│   ├── build.gradle.kts
│   ├── settings.gradle.kts
│   ├── scripts/
│   │   └── install_and_grant.ps1                  # Installs debug APK & grants camera/BLE/mic permissions via ADB
│   └── app/src/
│       ├── main/java/com/optimint/sandbox/
│       │   ├── MainActivity.kt
│       │   ├── OptiMintApplication.kt
│       │   ├── ble/OptiMintBleTransport.kt        # Secondary Bluetooth LE GATT offline transport
│       │   ├── crypto/TeeKeystoreVault.kt         # AndroidKeyStore ECDSA P-256 keypair & signer
│       │   ├── data/OptiMintDb.kt & OptiMintPrefs.kt
│       │   ├── elder/ElderSweepEngine.kt          # Idle ledger computation & floor-protected sweep math
│       │   ├── ml/InvestmentPredictor.kt          # Risk comparison, 10-month gold & return curves
│       │   ├── network/OptiMintApiClient.kt       # HTTP client for API Gateway endpoints
│       │   ├── optibeam/                          # OptiBeamCodec.kt, OptiBeamGridDetector.kt, OptiBeamReceiverAnalyzer.kt
│       │   ├── sync/                              # ConnectivityObserver.kt & WorkManager SyncWorker.kt
│       │   ├── ui/                                # Jetpack Compose screens, theme, ViewModel
│       │   ├── voice/VoiceNluClient.kt            # Multilingual voice intent NLU & TTS orchestration
│       │   └── watch/                             # WatchVoiceManager.kt, WatchAssistActivity.kt, actions/notifications
│       ├── test/java/com/optimint/sandbox/        # JUnit unit tests (OptiBeamGridDetectorTest, UiTextCaseTest, VoiceNluClientTest)
│       └── androidTest/java/com/optimint/sandbox/ # AirplaneModeTransferInstrumentedTest.kt
└── backend/
    ├── README.md
    ├── template.yaml                              # AWS SAM template (HttpApi, 6 Lambdas, 3 DDB tables, SNS, 7d CloudWatch logs)
    ├── samconfig.toml                             # Stack deployment config (optimint-backend in ap-south-1)
    ├── agent/liquidity_agent.py                   # Open-source AWS Strands Agents assistant (Ollama / Groq)
    ├── scripts/
    │   ├── test_local.py                          # Zero-cost local verification (mocked DynamoDB & SNS)
    │   ├── budget_guard.py                        # $1.00 USD AWS Budgets alert script
    │   └── verify_e2e_live.py                     # Live HttpApi, replay-block, template audit & ADB check
    └── src/
        ├── requirements.txt                       # cryptography, boto3
        ├── common.py                              # DynamoDB, SNS & validation helpers
        ├── crypto_vault.py                        # ECDSA P-256 + SHA-256 atomic ₹1 Merkle builder/verifier
        └── handlers/                              # mint.py, bills_create.py, reconcile.py, state.py, bills.py, sweep.py
```

## Setup and verification

### 1. Local Backend Verification (Zero AWS Cost)

```bash
pip install -r backend/src/requirements.txt
python backend/scripts/test_local.py
```

### 2. Android Unit Tests & Debug APK Build

```bash
cd android-app
./gradlew testDebugUnitTest assembleDebug
```

*(Optional custom endpoint/voice configuration via Gradle properties or `android-app/local.properties`: `-POPTIMINT_API_BASE_URL=https://wiajza4fa6.execute-api.ap-south-1.amazonaws.com`.)*

### 3. Deploy AWS SAM Backend (`ap-south-1`) & Verify Live

```bash
cd backend
sam validate --lint
sam build --use-container
sam deploy
python scripts/budget_guard.py
python scripts/verify_e2e_live.py --api-url https://wiajza4fa6.execute-api.ap-south-1.amazonaws.com
```

### 4. Run Strands Agents Liquidity Assistant (Free / Local Provider)

```bash
# Using local Ollama (no API keys required)
export API_BASE_URL="https://wiajza4fa6.execute-api.ap-south-1.amazonaws.com"
export OLLAMA_HOST="http://localhost:11434"
export OLLAMA_MODEL="qwen2.5:7b"
python backend/agent/liquidity_agent.py
```

## Test ledger notice

> **SANDBOX / SIMULATED LEDGER NOTICE:** All rupee balances (`₹`), atomic ₹1 Merkle vouchers, due-bill settlements, investment return curves, and simulated sovereign-backed capital-preservation sweeps in OptiMint are strictly **SANDBOX / SIMULATED** (`OPTIMINT_SANDBOX_MODE="true"`, `OPTIMINT_SANDBOX_LABEL="SANDBOX / SIMULATED"`). No real currency, live UPI/NPCI rails, bank accounts, or regulated brokerage transactions are executed.
