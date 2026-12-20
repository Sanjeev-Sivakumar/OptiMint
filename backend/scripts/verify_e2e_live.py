"""Live end-to-end verification against deployed AWS SAM HttpApi and ADB device.

Executes real HTTP calls against --api-url using a unique timestamped holder_id,
audits template.yaml for zero paid/provisioned AWS resources, and checks adb logcat.
"""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any

_BACKEND_DIR = Path(__file__).resolve().parents[1]
_SRC_DIR = _BACKEND_DIR / "src"
if str(_SRC_DIR) not in sys.path:
    sys.path.insert(0, str(_SRC_DIR))

import crypto_vault  # noqa: E402


def _http_call(
    base_url: str, method: str, path: str, body: dict[str, Any] | None = None
) -> tuple[int, dict[str, Any], float]:
    url = f"{base_url.rstrip('/')}{path}"
    data = json.dumps(body).encode("utf-8") if body is not None else None
    headers = {"Content-Type": "application/json"} if body is not None else {}
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    start = time.perf_counter()
    try:
        with urllib.request.urlopen(req, timeout=20) as resp:
            elapsed_ms = (time.perf_counter() - start) * 1000.0
            return resp.status, json.loads(resp.read().decode("utf-8")), elapsed_ms
    except urllib.error.HTTPError as exc:
        elapsed_ms = (time.perf_counter() - start) * 1000.0
        raw = exc.read().decode("utf-8", errors="replace")
        parsed = json.loads(raw) if raw.strip().startswith("{") else {"raw": raw}
        return exc.code, parsed, elapsed_ms


def audit_template_zero_paid_resources(template_path: Path) -> dict[str, Any]:
    """Confirm template.yaml contains zero KMS, EC2, RDS, NAT, OpenSearch, or provisioned capacity."""
    raw = template_path.read_text(encoding="utf-8")
    forbidden_types = [
        "AWS::KMS::",
        "AWS::EC2::Instance",
        "AWS::EC2::NatGateway",
        "AWS::RDS::",
        "AWS::OpenSearchService::",
        "AWS::Elasticsearch::",
        "PROVISIONED",
        "ProvisionedThroughput",
        "bedrock:InvokeModel",
    ]
    found = [token for token in forbidden_types if token in raw]
    return {
        "zero_paid_resources_confirmed": len(found) == 0,
        "forbidden_matches": found,
        "uses_pay_per_request": "BillingMode: PAY_PER_REQUEST" in raw,
        "uses_arm64_256mb": "arm64" in raw and "MemorySize: 256" in raw,
    }


def check_adb_logcat(adb_path: str | None) -> dict[str, Any]:
    """Inspect adb devices and AndroidRuntime:E / OptiMint:* logcat if device attached."""
    exe = adb_path or "adb"
    try:
        devs = subprocess.run(
            [exe, "devices"], capture_output=True, text=True, timeout=10, check=False
        )
        lines = [
            ln.strip()
            for ln in devs.stdout.splitlines()[1:]
            if ln.strip() and "\tdevice" in ln
        ]
        if not lines:
            return {"device_attached": False, "crash_count": 0, "note": "No ADB device attached"}
        log = subprocess.run(
            [exe, "logcat", "-d", "-s", "AndroidRuntime:E", "OptiMint:*"],
            capture_output=True,
            text=True,
            timeout=10,
            check=False,
        )
        fatal_lines = [
            ln for ln in log.stdout.splitlines() if "FATAL EXCEPTION" in ln or "AndroidRuntime" in ln
        ]
        return {
            "device_attached": True,
            "devices": lines,
            "crash_count": len(fatal_lines),
            "sample_errors": fatal_lines[:5],
        }
    except Exception as exc:
        return {"device_attached": False, "crash_count": 0, "note": str(exc)}


def run_live_verification(api_url: str, adb_path: str | None = None) -> dict[str, Any]:
    holder_id = f"holder-live-{int(time.time())}"
    mint_amount = 300 + (int(time.time()) % 200)
    latencies_ms: dict[str, float] = {}

    # a) POST /mint
    code, mint_resp, ms = _http_call(
        api_url, "POST", "/mint", {"holder_id": holder_id, "amount_inr": mint_amount}
    )
    latencies_ms["post_mint_ms"] = round(ms, 2)
    assert code == 201, f"POST /mint failed ({code}): {mint_resp}"
    voucher = mint_resp["voucher"]
    assert voucher["leaf_count"] == mint_amount
    assert len(voucher["leaves"]) == mint_amount
    assert crypto_vault.verify_signature(
        {
            "voucher_id": voucher["voucher_id"],
            "holder_id": holder_id,
            "amount_inr": mint_amount,
            "leaf_count": mint_amount,
            "merkle_root": voucher["merkle_root"],
            "max_hops": 5,
            "sandbox_mode": True,
            "sandbox_label": "SANDBOX / SIMULATED",
        },
        voucher["issuer_signature"],
    )

    # b) POST /bills/create + GET /state
    bill_amount = 145
    code, create_bill_resp, ms = _http_call(
        api_url,
        "POST",
        "/bills/create",
        {
            "holder_id": holder_id,
            "title": "Winter Grid Utility",
            "amount_inr": bill_amount,
            "due_date": "2026-12-28",
            "biller_tag": "ELECTRICITY",
        },
    )
    latencies_ms["post_bills_create_ms"] = round(ms, 2)
    assert code == 201, f"POST /bills/create failed ({code}): {create_bill_resp}"
    bill_id = create_bill_resp["bill"]["item_id"]

    q = urllib.parse.urlencode({"holder_id": holder_id})
    code, state_1, ms = _http_call(api_url, "GET", f"/state?{q}")
    latencies_ms["get_state_initial_ms"] = round(ms, 2)
    assert code == 200, f"GET /state failed ({code}): {state_1}"
    assert any(
        b["item_id"] == bill_id and "dashboard" in b and "watch" in b
        for b in state_1["due_bills"]
    )

    # c) Reconnect batch: 3-hop transfer, replay block (409), and 6-hop rejection (400)
    hop_chain_3 = [holder_id, "Bus Conductor", "Vendor"]
    nonce_0 = voucher["leaves"][0]["nonce"]
    sig_3 = crypto_vault.sign_transfer(voucher["voucher_id"], nonce_0, hop_chain_3, 37)
    code, rec_ok, ms = _http_call(
        api_url,
        "POST",
        "/reconcile",
        {
            "holder_id": holder_id,
            "transfers": [
                {
                    "voucher_id": voucher["voucher_id"],
                    "nonce": nonce_0,
                    "hop_chain": hop_chain_3,
                    "amount_inr": 37,
                    "signature": sig_3,
                }
            ],
        },
    )
    latencies_ms["post_reconcile_3hop_ms"] = round(ms, 2)
    assert code == 200 and rec_ok["accepted_count"] == 1

    code, rec_replay, ms = _http_call(
        api_url,
        "POST",
        "/reconcile",
        {
            "holder_id": holder_id,
            "transfers": [
                {
                    "voucher_id": voucher["voucher_id"],
                    "nonce": nonce_0,
                    "hop_chain": hop_chain_3,
                    "amount_inr": 37,
                    "signature": sig_3,
                }
            ],
        },
    )
    latencies_ms["post_reconcile_replay_ms"] = round(ms, 2)
    assert code == 409 and rec_replay["results"][0]["status"] == "REPLAY_BLOCKED"

    nonce_1 = voucher["leaves"][1]["nonce"]
    hop_chain_6 = ["H1", "H2", "H3", "H4", "H5", "H6"]
    sig_6 = crypto_vault.sign_payload(
        crypto_vault.transfer_signing_payload(voucher["voucher_id"], nonce_1, hop_chain_6, 10)
    )
    code, rec_hop6, ms = _http_call(
        api_url,
        "POST",
        "/reconcile",
        {
            "holder_id": holder_id,
            "transfers": [
                {
                    "voucher_id": voucher["voucher_id"],
                    "nonce": nonce_1,
                    "hop_chain": hop_chain_6,
                    "amount_inr": 10,
                    "signature": sig_6,
                }
            ],
        },
    )
    latencies_ms["post_reconcile_6hop_ms"] = round(ms, 2)
    assert code == 400 and rec_hop6["results"][0]["code"] == "HOP_LIMIT_EXCEEDED"

    # d) POST /bills/pay (WATCH channel)
    code, pay_resp, ms = _http_call(
        api_url,
        "POST",
        "/bills/pay",
        {"item_id": bill_id, "holder_id": holder_id, "channel": "WATCH"},
    )
    latencies_ms["post_bills_pay_watch_ms"] = round(ms, 2)
    assert code == 200 and pay_resp["bill"]["status"] == "PAID"

    # e) POST /sweep/consent (floor violation -> 400, valid consent -> 201)
    priv, pub_pem = crypto_vault.generate_holder_keypair()
    bad_payload = crypto_vault.consent_signing_payload(
        holder_id, 12000, 7, 10000, 2500, "T+0_INSTANT", "QUARTERLY_SIMULATED"
    )
    code, bad_sweep, ms = _http_call(
        api_url,
        "POST",
        "/sweep/consent",
        {
            **bad_payload,
            "holder_public_key_pem": pub_pem,
            "consent_signature": crypto_vault.sign_payload(bad_payload, private_key=priv),
        },
    )
    latencies_ms["post_sweep_violation_ms"] = round(ms, 2)
    assert code == 400 and bad_sweep["error"] == "PRINCIPAL_FLOOR_VIOLATION"

    good_payload = crypto_vault.consent_signing_payload(
        holder_id, 12000, 7, 10000, 2000, "T+0_INSTANT", "QUARTERLY_SIMULATED"
    )
    code, good_sweep, ms = _http_call(
        api_url,
        "POST",
        "/sweep/consent",
        {
            **good_payload,
            "holder_public_key_pem": pub_pem,
            "consent_signature": crypto_vault.sign_payload(good_payload, private_key=priv),
        },
    )
    latencies_ms["post_sweep_consent_ms"] = round(ms, 2)
    assert code == 201
    assert (
        good_sweep["instrument_label"]
        == "SANDBOX / SIMULATED sovereign-backed capital-preservation sweep"
    )

    code, final_state, ms = _http_call(api_url, "GET", f"/state?{q}")
    latencies_ms["get_state_final_ms"] = round(ms, 2)
    assert code == 200
    assert final_state["active_leaf_balance_inr"] == mint_amount - 37
    assert final_state["blocked_replay_count"] == 1
    assert any(b["item_id"] == bill_id and b["status"] == "PAID" for b in final_state["due_bills"])

    template_audit = audit_template_zero_paid_resources(_BACKEND_DIR / "template.yaml")
    adb_check = check_adb_logcat(adb_path)

    return {
        "sandbox_label": "SANDBOX / SIMULATED",
        "live_api_url": api_url,
        "holder_id": holder_id,
        "minted_inr": mint_amount,
        "active_leaf_balance_inr": final_state["active_leaf_balance_inr"],
        "dynamodb_item_counts": {
            "vouchers": len(final_state["vouchers"]),
            "spent_nonces": len(final_state["spent_nonces"]),
            "due_bills": len(final_state["due_bills"]),
            "sweeps": final_state["simulated_sweep_bucket"]["sweep_count"],
        },
        "blocked_replay_count": final_state["blocked_replay_count"],
        "latencies_ms": latencies_ms,
        "template_audit": template_audit,
        "adb_logcat_check": adb_check,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="OptiMint Live AWS E2E Verification")
    parser.add_argument("--api-url", required=True, help="Deployed HTTP API base URL")
    parser.add_argument("--adb-path", default="", help="Optional path to adb binary")
    args = parser.parse_args()

    report = run_live_verification(args.api_url, adb_path=args.adb_path or None)
    print(json.dumps(report, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
