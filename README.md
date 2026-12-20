# OptiMint

Offline-first digital wallet, zero-risk elder capital shield, and regional voice companion built for **Fog Mode** commutes and low-connectivity environments across India.

## Core Capabilities

- **OptiBeam Optical Transfers (100% Airplane Mode):** Pre-mints atomic ₹1 Merkle leaves online via `POST /mint` and transfers exact custom rupee amounts between two phones using an animated RGB color lattice (`OptiBeamCodec.kt`) decoded concurrently on `Dispatchers.Default` via CameraX (`OptiBeamReceiverAnalyzer.kt`), plus a secondary Bluetooth LE GATT rail (`OptiMintBleTransport.kt`).
- **Hardware TEE Anti-Replay & 5-Hop Guard:** Holder keys live in `AndroidKeyStore` (ECDSA SECP256R1 / P-256). Claims burn spent nonces inside atomic Room SQLite `@Transaction` blocks (`OptiMintDb.kt`) to prevent screenshot or video replays while supporting up to 5 offline hops.
- **Consent-First Elder Capital Shield & ML Forecasting:** Calculates idle balances from timestamped local Room ledger history, keeps the holder-defined `protected_principal_floor` untouched, renders risk comparison, 10-month gold price predictions, and expected return charts (`InvestmentPredictor.kt`), and gates allocations behind `BiometricPrompt` + ECDSA P-256 consent signing.
- **Multilingual Voice & Automatic Bill Vault:** Supports Tamil, Hindi, Telugu, Malayalam, Kannada, and English voice commands (with phone and paired watch Bluetooth HFP routing) plus Vault autopay scheduling and Wearable notification actions.

## Repository Structure

```text
├── android-app/   # Native Kotlin + Jetpack Compose Android app & watch companion
└── backend/       # Zero-idle AWS SAM backend (Python 3.12 arm64) & Strands Agents assistant
```

## AWS Architecture

- **Amazon API Gateway (HTTP API):** `OptiMintHttpApi` exposing `POST /mint`, `POST /reconcile`, `GET /state`, `POST /bills/create`, `POST /bills/pay`, and `POST /sweep/consent`.
- **AWS Lambda (Python 3.12, arm64, 256 MB):** `MintFunction`, `BillsCreateFunction`, `ReconcileFunction`, `StateFunction`, `BillsFunction`, `SweepFunction`.
- **Amazon DynamoDB (On-Demand `PAY_PER_REQUEST`):** `OptiMintVouchers`, `OptiMintSpentNonces` (`attribute_not_exists(nonce_hash)` atomic double-spend guard), and `OptiMintBillsAndSweeps`.
- **Amazon SNS:** `OptiMintAlertsTopic` for due-bill alerts and reconnect reconciliation summaries.
- **AWS Strands Agents SDK:** `backend/agent/liquidity_agent.py` inspecting live API state for liquidity & elder sweep recommendations.
- **AWS SAM CLI:** `backend/template.yaml` & `backend/samconfig.toml`.

## Quick Verification

### Backend (Local Mocked DynamoDB/SNS)
```bash
python backend/scripts/test_local.py
```

### Android App (Unit Tests & Debug Build)
```bash
cd android-app
./gradlew testDebugUnitTest assembleDebug
```
